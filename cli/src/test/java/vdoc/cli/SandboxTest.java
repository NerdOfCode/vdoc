package vdoc.cli;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.net.InetAddress;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Runs a probe program under the generated profile and checks the OS enforces each rule. */
class SandboxTest {

    static final String PROBE = """
        import java.net.Socket;
        import java.nio.file.*;
        import java.util.concurrent.Callable;
        public class Probe {
            public static void main(String[] a) {
                check("read-secret", () -> Files.readString(Path.of(a[0])));
                check("read-allowed", () -> Files.readString(Path.of(a[1])));
                check("write-outside", () -> Files.writeString(Path.of(a[2]), "x"));
                check("write-inside", () -> Files.writeString(Path.of(a[3]), "x"));
                check("connect-other-port", () -> { new Socket("127.0.0.1", Integer.parseInt(a[4])).close(); return null; });
                check("connect-allowed-port", () -> { new Socket("127.0.0.1", Integer.parseInt(a[5])).close(); return null; });
                check("connect-remote", () -> { new Socket("1.1.1.1", 80).close(); return null; });
                check("exec", () -> new ProcessBuilder("/bin/echo", "hi").start().waitFor());
            }
            static void check(String name, Callable<?> c) {
                String r;
                try { c.call(); r = "ok"; } catch (Throwable t) { r = "denied"; }
                System.out.println(name + " " + r);
            }
        }
        """;

    @TempDir Path tmp;

    @Test
    void profileIsEnforcedByTheOs() throws Exception {
        assumeTrue(Sandbox.unavailableReason() == null, "no sandbox on this OS");
        Path secret = Files.createDirectories(tmp.resolve("secret")).resolve("secret.txt");
        Files.writeString(secret, "do not read");
        Path allowed = Files.createDirectories(tmp.resolve("allowed"));
        Files.writeString(allowed.resolve("ok.txt"), "fine");
        Files.writeString(allowed.resolve("Probe.java"), PROBE);
        Path work = Files.createDirectories(tmp.resolve("work")).toRealPath();
        Path java = Path.of(ProcessHandle.current().info().command().orElseThrow()).toRealPath();
        Path jdk = Path.of(System.getProperty("java.home")).toRealPath();

        try (ServerSocket other = new ServerSocket(0, 5, InetAddress.getLoopbackAddress());
             ServerSocket mine = new ServerSocket(0, 5, InetAddress.getLoopbackAddress())) {
            String profile = Sandbox.macProfile(java, List.of(jdk, allowed.toRealPath()), work,
                List.of(), List.of(mine.getLocalPort()));
            Process p = new ProcessBuilder(Sandbox.SANDBOX_EXEC.toString(), "-p", profile, java.toString(),
                "-Djava.net.preferIPv4Stack=true", "-Duser.home=" + work, "-Djava.io.tmpdir=" + work,
                allowed.resolve("Probe.java").toRealPath().toString(),
                secret.toRealPath().toString(), allowed.resolve("ok.txt").toRealPath().toString(),
                tmp.toRealPath().resolve("outside.txt").toString(), work.resolve("inside.txt").toString(),
                Integer.toString(other.getLocalPort()), Integer.toString(mine.getLocalPort()))
                .directory(work.toFile()).redirectErrorStream(true).start();
            String output = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            assertEquals(0, p.waitFor(), output);

            Map<String, String> got = new TreeMap<>();
            for (String line : output.strip().split("\n")) {
                String[] f = line.split(" ");
                if (f.length == 2) got.put(f[0], f[1]);
            }
            assertEquals(new TreeMap<>(Map.of(
                "read-secret", "denied", "read-allowed", "ok",
                "write-outside", "denied", "write-inside", "ok",
                "connect-other-port", "denied", "connect-allowed-port", "ok",
                "connect-remote", "denied", "exec", "denied")), got, output);
            assertFalse(Files.exists(tmp.resolve("outside.txt")));
        }
    }

    @Test
    void stringsAreEscaped() {
        assertEquals("\"a\\\"b\\\\c\"", Sandbox.str("a\"b\\c"));
    }
}
