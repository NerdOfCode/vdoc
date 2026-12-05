package vdoc.html;

import java.io.IOException;
import java.net.Inet4Address;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Proxy;
import java.net.ProxySelector;
import java.net.SocketAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import vdoc.core.Log;

/**
 * Limits where a page being converted can connect. Installed as the default {@link ProxySelector}:
 * allowed requests go through, and everything else is sent to a closed local port so it fails at once.
 * WebKit's legacy network loader (selected with {@code com.sun.webkit.useHTTP2Loader=false}) consults
 * it for every request, including scripts' {@code fetch}.
 *
 * <ul>
 *   <li>{@link #offline}: only the one origin given (the {@link LocalServer}) is reachable. Other
 *       loopback ports are blocked too, so a page can't reach services running on the machine.</li>
 *   <li>{@link #publicOnly}: the origin given (the page the user asked for, which may be a local dev
 *       server) and hosts that resolve only to public addresses are reachable. Loopback, private,
 *       link-local (cloud metadata), carrier-grade NAT, unique-local and multicast addresses are blocked,
 *       including after a redirect. With an upstream {@link EgressProxy}, every http(s) request goes to
 *       it instead and the proxy decides, connecting to the very address it checked.</li>
 * </ul>
 *
 * <p>This is a filter inside the JVM, not an OS-level sandbox. Hosts are resolved here and again by the
 * loader; both use the JVM's address cache, so a DNS answer that changes between the two is unlikely
 * but not impossible.
 */
final class NetworkGuard extends ProxySelector implements AutoCloseable {

    private static final Proxy DEAD_END = new Proxy(Proxy.Type.HTTP, new InetSocketAddress("127.0.0.1", 9));

    private final ProxySelector previous;
    private final String allowedHost;
    private final int allowedPort;
    private final boolean publicInternet;
    private final Proxy upstream;
    private final List<String> blocked = new ArrayList<>();

    private NetworkGuard(URI allowed, boolean publicInternet, InetSocketAddress upstream) {
        this.previous = ProxySelector.getDefault();
        this.allowedHost = host(allowed);
        this.allowedPort = port(allowed);
        this.publicInternet = publicInternet;
        this.upstream = upstream == null ? null : new Proxy(Proxy.Type.HTTP, upstream);
    }

    /** Allows only {@code origin} (scheme, host and port); everything else is blocked. */
    static NetworkGuard offline(URI origin) {
        return install(new NetworkGuard(origin, false, null));
    }

    /**
     * Allows {@code entry}'s own origin and any host on the public internet.
     * @param upstream an {@link EgressProxy} that makes that decision instead; null to decide here
     */
    static NetworkGuard publicOnly(URI entry, InetSocketAddress upstream) {
        return install(new NetworkGuard(entry, true, upstream));
    }

    private static NetworkGuard install(NetworkGuard g) {
        ProxySelector.setDefault(g);
        return g;
    }

    @Override
    public synchronized List<Proxy> select(URI uri) {
        String host = host(uri);
        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
        if (upstream != null && (scheme.equals("http") || scheme.equals("https"))) return List.of(upstream);
        if (host != null && host.equals(allowedHost) && port(uri) == allowedPort) {
            return List.of(Proxy.NO_PROXY);
        }
        if (publicInternet && host != null && isPublic(host)) {
            // keep any system proxy the user has for ordinary traffic
            return previous != null ? previous.select(uri) : List.of(Proxy.NO_PROXY);
        }
        String u = uri.toString();
        if (!blocked.contains(u)) {
            blocked.add(u);
            Log.debug("network", "blocked %s", u);
        }
        return List.of(DEAD_END);
    }

    @Override
    public void connectFailed(URI uri, SocketAddress sa, IOException ioe) { }

    /** URLs the page tried to load and was not allowed to, in first-seen order. */
    synchronized List<String> blocked() { return List.copyOf(blocked); }

    @Override
    public void close() { ProxySelector.setDefault(previous); }

    // ---------------------------------------------------------------- addresses

    /** True if every address {@code host} resolves to is publicly routable. Unresolvable hosts are not. */
    static boolean isPublic(String host) {
        InetAddress[] all;
        try {
            all = InetAddress.getAllByName(host);
        } catch (UnknownHostException | SecurityException e) {
            return false;
        }
        for (InetAddress a : all) {
            if (!isPublic(a)) return false;
        }
        return all.length > 0;
    }

    static boolean isPublic(InetAddress a) {
        if (a.isAnyLocalAddress() || a.isLoopbackAddress() || a.isLinkLocalAddress() || a.isSiteLocalAddress()
            || a.isMulticastAddress()) return false;
        byte[] b = a.getAddress();
        if (a instanceof Inet4Address) {
            int b0 = b[0] & 0xFF, b1 = b[1] & 0xFF;
            if (b0 == 0) return false;                               // 0.0.0.0/8 "this network"
            if (b0 == 100 && (b1 & 0xC0) == 64) return false;        // 100.64.0.0/10 carrier-grade NAT
            if (b0 == 192 && b1 == 0 && (b[2] & 0xFF) == 0) return false; // 192.0.0.0/24 protocol assignments
            if (b0 == 198 && (b1 & 0xFE) == 18) return false;        // 198.18.0.0/15 benchmarking
            if (b0 >= 240) return false;                             // reserved and broadcast
            return true;
        }
        if (a instanceof Inet6Address) {
            int b0 = b[0] & 0xFF;
            if ((b0 & 0xFE) == 0xFC) return false;                   // fc00::/7 unique local
            if (b0 == 0xFE && (b[1] & 0xC0) == 0xC0) return false;   // fec0::/10 old site-local
            // IPv4-compatible / NAT64 / 6to4 forms that embed a private IPv4 address
            boolean v4compat = true;
            for (int i = 0; i < 12; i++) if (b[i] != 0) { v4compat = false; break; }
            boolean nat64 = b0 == 0x00 && (b[1] & 0xFF) == 0x64 && (b[2] & 0xFF) == 0xFF && (b[3] & 0xFF) == 0x9B;
            if (v4compat || nat64) return isPublic(v4(b, 12));
            if (b0 == 0x20 && (b[1] & 0xFF) == 0x02) return isPublic(v4(b, 2)); // 2002::/16 6to4
            return true;
        }
        return false;
    }

    private static InetAddress v4(byte[] b, int at) {
        try {
            return InetAddress.getByAddress(new byte[]{b[at], b[at + 1], b[at + 2], b[at + 3]});
        } catch (UnknownHostException e) {
            throw new AssertionError(e); // four bytes is always a valid address
        }
    }

    static String host(URI uri) {
        String h = uri.getHost();
        if (h == null) return null;
        h = h.toLowerCase(Locale.ROOT);
        if (h.startsWith("[") && h.endsWith("]")) h = h.substring(1, h.length() - 1);
        if (h.endsWith(".")) h = h.substring(0, h.length() - 1);
        return h;
    }

    static int port(URI uri) {
        if (uri.getPort() != -1) return uri.getPort();
        String s = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
        return switch (s) {
            case "https", "wss" -> 443;
            default -> 80;
        };
    }
}
