package vdoc.cli;

import java.io.IOException;
import java.io.InputStream;
import java.io.PrintStream;
import java.lang.management.ManagementFactory;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;
import vdoc.core.Log;

/**
 * Runs one HTML conversion in a separate JVM ({@code vdoc __convert-worker}) so it can be bounded and
 * killed: a wall-clock limit for the whole conversion, a resident-memory limit checked while it runs,
 * a clean environment, and (unless disabled) the {@link Sandbox}. The worker writes only into its own
 * temporary folder; the caller reads the results from there.
 */
final class ConvertWorker {

    static final String COMMAND = "__convert-worker";

    /** Folder layout inside the worker's temporary folder. */
    record Work(Path dir, Path out, Path home, Path tmp) {
        static Work create() throws IOException {
            Path dir = Files.createTempDirectory("vdoc-convert-").toRealPath();
            Work w = new Work(dir, dir.resolve("out"), dir.resolve("home"), dir.resolve("tmp"));
            Files.createDirectories(w.out);
            Files.createDirectories(w.home);
            Files.createDirectories(w.tmp);
            return w;
        }

        void delete() {
            try (Stream<Path> s = Files.walk(dir)) {
                s.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
            } catch (IOException e) {
                Log.debug("worker", "could not delete %s: %s", dir, e.getMessage());
            }
        }
    }

    /**
     * @param maxMillis the whole conversion, start to finish
     * @param maxMemoryBytes resident memory of the worker and anything it starts
     * @param sandbox run inside {@link Sandbox}; false only with --no-sandbox
     * @param readable folders whose contents the page needs (a local page's site root)
     * @param bindPorts loopback ports the worker may listen on
     * @param connectPorts loopback ports the worker may connect to
     */
    record Limits(long maxMillis, long maxMemoryBytes, boolean sandbox, List<Path> readable,
                  List<Integer> bindPorts, List<Integer> connectPorts) {}

    /** The worker hit a limit and was stopped. */
    static final class LimitException extends IOException {
        LimitException(String msg) { super(msg); }
    }

    /** Caps what a runaway (or hostile) worker can print; -v logs are allowed more. */
    private static long maxRelayed() { return Log.on() ? 16L << 20 : 64L << 10; }

    private ConvertWorker() {}

    /** A loopback port that was free a moment ago, for the worker's server. */
    static int freePort() throws IOException {
        try (ServerSocket s = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            return s.getLocalPort();
        }
    }

    /**
     * Runs the worker with {@code args} (after the command name) and relays its stderr to {@code err}.
     * @return the worker's exit code
     */
    static int run(List<String> args, Work work, Limits limits, PrintStream err) throws IOException, InterruptedException {
        Path launcher = Path.of(ProcessHandle.current().info().command()
            .orElseThrow(() -> new IOException("can't find the java launcher for the conversion worker"))).toRealPath();
        List<String> classPath = List.of(System.getProperty("java.class.path").split(java.io.File.pathSeparator));
        long heapMb = Math.max(256, Math.min(1024, limits.maxMemoryBytes() / (2L << 20)));

        List<String> cmd = new ArrayList<>();
        if (limits.sandbox()) {
            Set<Path> readable = new LinkedHashSet<>();
            readable.add(Path.of(System.getProperty("java.home")).toRealPath());
            for (String e : classPath) {
                if (!e.isEmpty() && Files.exists(Path.of(e))) readable.add(Path.of(e).toRealPath());
            }
            for (Path p : limits.readable()) readable.add(p.toRealPath());
            String profile = Sandbox.macProfile(launcher, List.copyOf(readable), work.dir(), limits.bindPorts(), limits.connectPorts());
            Log.debug("worker", "sandbox profile:%n%s", profile);
            cmd.addAll(List.of(Sandbox.SANDBOX_EXEC.toString(), "-p", profile));
        }
        cmd.add(launcher.toString());
        cmd.addAll(jvmArgs());
        cmd.add("-Xmx" + heapMb + "m");
        cmd.add("-Djava.net.preferIPv4Stack=true"); // the sandbox's "localhost" doesn't match IPv4-mapped IPv6
        cmd.add("-Duser.home=" + work.home());     // JavaFX unpacks its natives and WebKit keeps data here
        cmd.add("-Djava.io.tmpdir=" + work.tmp());
        cmd.add("-cp");
        cmd.add(String.join(java.io.File.pathSeparator, classPath));
        cmd.add(Main.class.getName());
        if (Log.on()) cmd.add("-v");
        cmd.add(COMMAND);
        cmd.addAll(args);

        ProcessBuilder pb = new ProcessBuilder(cmd).directory(work.dir().toFile());
        // nothing from the caller's environment (tokens, keys) reaches the page
        Map<String, String> env = pb.environment();
        Map<String, String> keep = new java.util.HashMap<>();
        for (String k : List.of("LANG", "LC_ALL", "LC_CTYPE", "DISPLAY", "WAYLAND_DISPLAY", "XAUTHORITY")) {
            if (env.containsKey(k)) keep.put(k, env.get(k));
        }
        env.clear();
        env.putAll(keep);
        env.put("HOME", work.home().toString());
        env.put("TMPDIR", work.tmp().toString());
        env.put("PATH", "/usr/bin:/bin");

        Log.debug("worker", "starting: %s sandbox, %d s limit, %d MB memory limit, %d MB heap",
            limits.sandbox() ? "with" : "without", limits.maxMillis() / 1000, limits.maxMemoryBytes() >> 20, heapMb);
        long t0 = System.nanoTime();
        Process p = pb.start();
        p.getOutputStream().close();
        Thread relayErr = relay(p.getErrorStream(), err);
        Thread relayOut = relay(p.getInputStream(), err);
        try {
            long deadline = t0 + TimeUnit.MILLISECONDS.toNanos(limits.maxMillis());
            long peak = 0;
            while (!p.waitFor(250, TimeUnit.MILLISECONDS)) {
                if (System.nanoTime() > deadline) {
                    kill(p);
                    throw new LimitException(String.format(Locale.ROOT,
                        "conversion took longer than %d s and was stopped (--max-time)", limits.maxMillis() / 1000));
                }
                long rss = residentBytes(p);
                peak = Math.max(peak, rss);
                if (rss > limits.maxMemoryBytes()) {
                    kill(p);
                    throw new LimitException(String.format(Locale.ROOT,
                        "conversion used more than %d MB of memory and was stopped (--max-memory)", limits.maxMemoryBytes() >> 20));
                }
            }
            relayErr.join(2_000);
            relayOut.join(2_000);
            Log.debug("worker", "exited %d after %d ms, peak resident memory %d MB", p.exitValue(),
                (System.nanoTime() - t0) / 1_000_000, peak >> 20);
            return p.exitValue();
        } finally {
            if (p.isAlive()) kill(p);
        }
    }

    /** JVM options to pass on: system properties and module flags, not heap, agents or debugging. */
    private static List<String> jvmArgs() {
        Set<String> own = Set.of("-Duser.home=", "-Djava.io.tmpdir=", "-Djava.net.preferIPv4Stack=", "-Djava.class.path=");
        List<String> out = new ArrayList<>();
        for (String a : ManagementFactory.getRuntimeMXBean().getInputArguments()) {
            if (own.stream().anyMatch(a::startsWith)) continue;
            if (a.startsWith("-D") || a.startsWith("--enable-native-access") || a.startsWith("--add-opens")
                || a.startsWith("--add-exports") || a.startsWith("--add-modules")) out.add(a);
        }
        return out;
    }

    private static void kill(Process p) throws InterruptedException {
        p.descendants().forEach(ProcessHandle::destroyForcibly);
        p.destroyForcibly();
        p.waitFor(5, TimeUnit.SECONDS);
    }

    /** Resident memory of the worker and its descendants, from {@code ps}; 0 if unknown. */
    static long residentBytes(Process p) {
        List<String> pids = new ArrayList<>();
        pids.add(Long.toString(p.pid()));
        p.descendants().forEach(d -> pids.add(Long.toString(d.pid())));
        try {
            Process ps = new ProcessBuilder("ps", "-o", "rss=", "-p", String.join(",", pids)).redirectErrorStream(true).start();
            String text = new String(ps.getInputStream().readAllBytes(), StandardCharsets.US_ASCII);
            ps.waitFor(2, TimeUnit.SECONDS);
            long kb = 0;
            for (String line : text.split("\n")) {
                line = line.trim();
                if (!line.isEmpty() && line.chars().allMatch(Character::isDigit)) kb += Long.parseLong(line);
            }
            return kb * 1024;
        } catch (IOException e) {
            return 0;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return 0;
        }
    }

    /** Copies the worker's output to {@code to}, capped, with terminal control characters removed. */
    private static Thread relay(InputStream from, PrintStream to) {
        return Thread.ofPlatform().daemon().start(() -> {
            char[] buf = new char[8192];
            long total = 0, cap = maxRelayed();
            try (var r = new java.io.InputStreamReader(from, StandardCharsets.UTF_8)) {
                int n;
                while ((n = r.read(buf)) != -1) {
                    if (total >= cap) continue; // keep draining so the worker never blocks
                    int take = (int) Math.min(n, cap - total);
                    total += take;
                    StringBuilder clean = new StringBuilder(take);
                    for (int i = 0; i < take; i++) {
                        char c = buf[i];
                        if (c == '\n' || c == '\t' || (c >= 0x20 && c != 0x7F && (c < 0x80 || c > 0x9F))) clean.append(c);
                    }
                    synchronized (to) { to.print(clean); to.flush(); }
                }
            } catch (IOException ignored) {
                // worker exited or was killed
            }
        });
    }
}
