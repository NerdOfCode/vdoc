package vdoc.cli;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * The OS sandbox a conversion worker runs in. Only macOS is supported, through {@code sandbox-exec}
 * (deprecated by Apple but still shipped and widely used). The profile starts from {@code allow default}
 * because JavaFX needs many system services, then takes away what matters for an untrusted page:
 * <ul>
 *   <li>network: only the given loopback ports (the page's own server, or the egress proxy), plus
 *       nothing else at all, Unix sockets included;</li>
 *   <li>file contents: nothing under the home folder, {@code /Volumes} or the per-user temp area except
 *       the JDK, the class path, the page's folder, the user's fonts and the worker's own folder (file
 *       names and sizes stay visible, which the JVM needs to resolve paths);</li>
 *   <li>file writes: only the worker's own folder;</li>
 *   <li>programs: only {@code java} itself can be started.</li>
 * </ul>
 */
final class Sandbox {

    static final Path SANDBOX_EXEC = Path.of("/usr/bin/sandbox-exec");

    private Sandbox() {}

    /** Why no sandbox can be used here, or null if one can. */
    static String unavailableReason() {
        String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
        if (!os.contains("mac")) return "no OS sandbox is supported on " + System.getProperty("os.name") + " (only macOS)";
        if (!Files.isExecutable(SANDBOX_EXEC)) return SANDBOX_EXEC + " is missing";
        return null;
    }

    /**
     * @param java the real path of the java launcher, the only program allowed to run
     * @param readable real paths whose contents may be read (directories include everything below)
     * @param work the worker's own folder, the only place it can write
     * @param bindPorts loopback ports the worker may listen on
     * @param connectPorts loopback ports the worker may connect to
     */
    static String macProfile(Path java, List<Path> readable, Path work, List<Integer> bindPorts, List<Integer> connectPorts) {
        Path home = Path.of(System.getProperty("user.home"));
        List<String> r = new ArrayList<>();
        r.add("(version 1)");
        r.add("(allow default)");

        r.add("(deny network*)");
        for (int p : bindPorts) {
            r.add("(allow network-bind (local ip " + str("localhost:" + p) + "))");
            r.add("(allow network-inbound (local ip " + str("localhost:" + p) + "))");
        }
        for (int p : connectPorts) r.add("(allow network-outbound (remote ip " + str("localhost:" + p) + "))");

        r.add("(deny file-write*)");
        r.add("(allow file-write* (subpath " + str(work) + ") (literal \"/dev/null\") (literal \"/dev/dtracehelper\"))");

        r.add("(deny file-read-data (subpath " + str(home) + ") (subpath \"/Volumes\") (subpath \"/private/var/folders\")"
            + " (subpath \"/private/tmp\") (subpath \"/Users\"))");
        StringBuilder allow = new StringBuilder("(allow file-read-data (subpath " + str(work) + ")");
        for (Path p : readable) allow.append(" (subpath ").append(str(p)).append(')');
        allow.append(" (subpath ").append(str(home.resolve("Library/Fonts"))).append("))");
        r.add(allow.toString());

        r.add("(deny process-exec*)");
        r.add("(allow process-exec* (literal " + str(java) + "))");
        return String.join("\n", r) + "\n";
    }

    /** An SBPL string literal. */
    static String str(Object o) {
        String s = o.toString();
        StringBuilder b = new StringBuilder("\"");
        for (char c : s.toCharArray()) {
            if (c == '"' || c == '\\') b.append('\\');
            b.append(c);
        }
        return b.append('"').toString();
    }
}
