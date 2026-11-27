package vdoc.cli;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Minimal parser: positional arguments plus {@code --flag} and {@code --opt value} / {@code -o value}. */
final class Args {
    final List<String> positional = new ArrayList<>();
    private final Map<String, String> options = new HashMap<>();

    static final class UsageException extends RuntimeException {
        UsageException(String msg) { super(msg); }
    }

    Args(List<String> raw, Set<String> flags, Set<String> valued) {
        for (int i = 0; i < raw.size(); i++) {
            String a = raw.get(i);
            if (a.startsWith("-") && a.length() > 1) {
                String key = a.equals("-o") ? "--output" : a;
                if (flags.contains(key)) options.put(key, "true");
                else if (valued.contains(key)) {
                    if (i + 1 >= raw.size()) throw new UsageException("missing value for " + a);
                    options.put(key, raw.get(++i));
                } else throw new UsageException("unknown option: " + a);
            } else {
                positional.add(a);
            }
        }
    }

    boolean flag(String name) { return options.containsKey(name); }

    String get(String name) { return options.get(name); }

    String require(String name) {
        String v = options.get(name);
        if (v == null) throw new UsageException("missing required option " + name);
        return v;
    }

    int intOr(String name, int def) {
        String v = options.get(name);
        if (v == null) return def;
        try {
            int n = Integer.parseInt(v);
            if (n <= 0) throw new NumberFormatException();
            return n;
        } catch (NumberFormatException e) {
            throw new UsageException(name + " expects a positive integer, got " + v);
        }
    }

    double doubleOr(String name, double def) {
        String v = options.get(name);
        if (v == null) return def;
        try {
            return Double.parseDouble(v);
        } catch (NumberFormatException e) {
            throw new UsageException(name + " expects a number, got " + v);
        }
    }

    String positional(int i, String what) {
        if (i >= positional.size()) throw new UsageException("missing " + what);
        return positional.get(i);
    }
}
