package vdoc.html;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URI;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import vdoc.core.Log;

/**
 * A small HTTP proxy on 127.0.0.1 that a sandboxed conversion worker sends all its requests through,
 * because the sandbox lets the worker connect to nothing else. It allows the entry page's own origin and
 * hosts whose every address is public ({@link NetworkGuard#isPublic(InetAddress)}), and it connects to
 * the exact address it checked, so a DNS answer can't change between the check and the connection.
 *
 * <p>{@code CONNECT host:port} (HTTPS) is tunnelled; plain {@code http://} requests are forwarded one per
 * connection with {@code Connection: close}. Anything else gets {@code 403}.
 */
public final class EgressProxy implements AutoCloseable {

    private static final int MAX_HEAD = 64 * 1024;
    private static final int CONNECT_TIMEOUT_MS = 10_000;

    private final String entryHost;
    private final int entryPort;
    private final ServerSocket server;
    private final List<String> blocked = new ArrayList<>();
    private final Thread acceptor;

    /** Starts the proxy for a conversion of {@code entry}. */
    public EgressProxy(URI entry) throws IOException {
        this.entryHost = NetworkGuard.host(entry);
        this.entryPort = NetworkGuard.port(entry);
        this.server = new ServerSocket(0, 50, InetAddress.getLoopbackAddress());
        this.acceptor = Thread.ofPlatform().daemon().name("vdoc-egress").start(this::acceptLoop);
        Log.debug("network", "egress proxy on %s for %s", address(), entry);
    }

    public InetSocketAddress address() {
        return new InetSocketAddress(server.getInetAddress(), server.getLocalPort());
    }

    /** Requests refused, as {@code host:port} or URL, in first-seen order. */
    public synchronized List<String> blocked() { return List.copyOf(blocked); }

    @Override
    public void close() throws IOException {
        server.close();
        acceptor.interrupt();
    }

    private void acceptLoop() {
        while (!server.isClosed()) {
            try {
                Socket client = server.accept();
                Thread.ofVirtual().start(() -> serve(client));
            } catch (IOException e) {
                if (!server.isClosed()) Log.debug("network", "egress accept failed: %s", e.getMessage());
            }
        }
    }

    private void serve(Socket client) {
        try (client) {
            client.setSoTimeout(60_000);
            InputStream in = client.getInputStream();
            OutputStream out = client.getOutputStream();
            byte[] head = readHead(in);
            if (head == null) return;
            String text = new String(head, StandardCharsets.ISO_8859_1);
            int eol = text.indexOf("\r\n");
            String[] line = text.substring(0, eol).split(" ");
            if (line.length != 3) { refuse(out, "malformed request"); return; }
            String method = line[0], target = line[1], version = line[2];

            String host;
            int port;
            String origin;  // request-target to forward, for plain http
            if (method.equals("CONNECT")) {
                int colon = target.lastIndexOf(':');
                if (colon <= 0) { refuse(out, target); return; }
                host = strip(target.substring(0, colon));
                try { port = Integer.parseInt(target.substring(colon + 1)); } catch (NumberFormatException e) { refuse(out, target); return; }
                origin = null;
            } else {
                URI u;
                try { u = URI.create(target); } catch (IllegalArgumentException e) { refuse(out, target); return; }
                if (!"http".equalsIgnoreCase(u.getScheme()) || u.getHost() == null) { refuse(out, target); return; }
                host = NetworkGuard.host(u);
                port = NetworkGuard.port(u);
                String path = u.getRawPath() == null || u.getRawPath().isEmpty() ? "/" : u.getRawPath();
                origin = u.getRawQuery() == null ? path : path + "?" + u.getRawQuery();
            }

            InetAddress addr = resolveAllowed(host, port);
            if (addr == null) {
                record(origin == null ? host + ":" + port : target);
                refuse(out, target);
                return;
            }
            try (Socket upstream = new Socket()) {
                upstream.connect(new InetSocketAddress(addr, port), CONNECT_TIMEOUT_MS);
                upstream.setSoTimeout(60_000);
                if (origin == null) {
                    out.write("HTTP/1.1 200 Connection Established\r\n\r\n".getBytes(StandardCharsets.ISO_8859_1));
                    out.flush();
                } else {
                    upstream.getOutputStream().write(rewrite(text, method, origin, version));
                    upstream.getOutputStream().flush();
                }
                pipe(client, upstream);
            } catch (IOException e) {
                Log.debug("network", "egress %s:%d failed: %s", host, port, e.getMessage());
                if (origin != null || !client.isClosed()) {
                    try { refuse(out, "upstream failed"); } catch (IOException ignored) { }
                }
            }
        } catch (IOException | RuntimeException e) {
            Log.debug("network", "egress connection ended: %s", e.getMessage());
        }
    }

    /** The address to connect to, or null when the destination is not allowed. */
    private InetAddress resolveAllowed(String host, int port) {
        if (host == null || host.isEmpty() || port < 1 || port > 65535) return null;
        InetAddress[] all;
        try {
            all = InetAddress.getAllByName(host);
        } catch (UnknownHostException e) {
            return null;
        }
        if (all.length == 0) return null;
        if (host.equals(entryHost) && port == entryPort) return all[0];
        for (InetAddress a : all) {
            if (!NetworkGuard.isPublic(a)) return null;
        }
        return all[0];
    }

    private synchronized void record(String what) {
        if (!blocked.contains(what)) {
            blocked.add(what);
            Log.debug("network", "egress blocked %s", what);
        }
    }

    private static String strip(String h) {
        h = h.toLowerCase(Locale.ROOT);
        if (h.startsWith("[") && h.endsWith("]")) h = h.substring(1, h.length() - 1);
        if (h.endsWith(".")) h = h.substring(0, h.length() - 1);
        return h;
    }

    /** Request line in origin form, hop-by-hop proxy headers dropped, one request per connection. */
    private static byte[] rewrite(String head, String method, String origin, String version) {
        StringBuilder b = new StringBuilder(method).append(' ').append(origin).append(' ').append(version).append("\r\n");
        String[] lines = head.split("\r\n");
        for (int i = 1; i < lines.length; i++) {
            String l = lines[i];
            if (l.isEmpty()) continue;
            String name = l.substring(0, Math.max(0, l.indexOf(':'))).trim().toLowerCase(Locale.ROOT);
            if (name.equals("connection") || name.equals("proxy-connection") || name.equals("proxy-authorization")
                || name.equals("keep-alive")) continue;
            b.append(l).append("\r\n");
        }
        b.append("Connection: close\r\n\r\n");
        return b.toString().getBytes(StandardCharsets.ISO_8859_1);
    }

    private static void refuse(OutputStream out, String why) throws IOException {
        out.write("HTTP/1.1 403 Forbidden\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".getBytes(StandardCharsets.ISO_8859_1));
        out.flush();
    }

    /** Reads up to and including the blank line that ends the request head; null on EOF or oversize. */
    private static byte[] readHead(InputStream in) throws IOException {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        int state = 0, c;
        while ((c = in.read()) != -1) {
            b.write(c);
            if (b.size() > MAX_HEAD) return null;
            state = switch (state) {
                case 0, 2 -> c == '\r' ? state + 1 : 0;
                case 1, 3 -> c == '\n' ? state + 1 : (c == '\r' ? 1 : 0);
                default -> 0;
            };
            if (state == 4) return b.toByteArray();
        }
        return null;
    }

    /** Copies both ways until either side closes. */
    private static void pipe(Socket a, Socket b) throws IOException {
        Thread up = Thread.ofVirtual().start(() -> copy(a, b));
        copy(b, a);
        try {
            up.join(5_000);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static void copy(Socket from, Socket to) {
        try {
            from.getInputStream().transferTo(to.getOutputStream());
        } catch (IOException ignored) {
            // either side closing ends the copy
        } finally {
            try { to.shutdownOutput(); } catch (IOException ignored) { }
        }
    }
}
