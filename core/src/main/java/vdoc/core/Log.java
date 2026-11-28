package vdoc.core;

import java.io.PrintStream;
import java.util.Locale;

/**
 * Debug output for {@code --verbose}. Off by default; when on, each line goes to the sink as
 * {@code [  +123ms] area     message}, with the time since logging was enabled.
 */
public final class Log {
    private static volatile PrintStream sink;
    private static volatile long start;

    private Log() {}

    public static void enable(PrintStream out) {
        start = System.nanoTime();
        sink = out;
    }

    public static void disable() { sink = null; }

    public static boolean on() { return sink != null; }

    /** Logs {@code String.format(fmt, args)} under {@code area}; formatting is skipped when off. */
    public static void debug(String area, String fmt, Object... args) {
        PrintStream out = sink;
        if (out == null) return;
        String msg = args.length == 0 ? fmt : String.format(Locale.ROOT, fmt, args);
        long ms = (System.nanoTime() - start) / 1_000_000;
        synchronized (out) {
            out.printf(Locale.ROOT, "[%+7dms] %-9s %s%n", ms, area, msg);
        }
    }

    /** Starts a timer; {@link Timer#close()} logs how long the step took. Use with try-with-resources. */
    public static Timer time(String area, String step) {
        return new Timer(area, step);
    }

    public static final class Timer implements AutoCloseable {
        private final String area, step;
        private final long t0 = System.nanoTime();

        private Timer(String area, String step) {
            this.area = area;
            this.step = step;
        }

        @Override
        public void close() {
            debug(area, "%s: %d ms", step, (System.nanoTime() - t0) / 1_000_000);
        }
    }

    /** Shortens long text for log lines. */
    public static String clip(String s, int max) {
        if (s == null) return "null";
        String one = s.replace("\n", "\\n");
        return one.length() <= max ? one : one.substring(0, max - 1) + "…";
    }
}
