package vdoc.html;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Proxy;
import java.net.ProxySelector;
import java.net.SocketAddress;
import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import vdoc.core.Log;

/**
 * Keeps a conversion offline. Installed as the default {@link ProxySelector}: loopback requests go
 * direct, and everything else is sent to a closed local port so it fails at once. WebKit's legacy
 * network loader (selected with {@code com.sun.webkit.useHTTP2Loader=false}) consults it for every
 * request, including scripts' {@code fetch}.
 */
final class NetworkGuard extends ProxySelector implements AutoCloseable {

    private static final Proxy DEAD_END = new Proxy(Proxy.Type.HTTP, new InetSocketAddress("127.0.0.1", 9));

    private final ProxySelector previous;
    private final List<String> blocked = new ArrayList<>();

    private NetworkGuard() {
        this.previous = ProxySelector.getDefault();
    }

    static NetworkGuard install() {
        NetworkGuard g = new NetworkGuard();
        ProxySelector.setDefault(g);
        return g;
    }

    @Override
    public synchronized List<Proxy> select(URI uri) {
        String host = uri.getHost();
        if (host != null && (host.equals("127.0.0.1") || host.equals("localhost") || host.equals("[::1]"))) {
            return List.of(Proxy.NO_PROXY);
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

    /** Remote URLs the page tried to load, in first-seen order. */
    synchronized List<String> blocked() { return List.copyOf(blocked); }

    @Override
    public void close() { ProxySelector.setDefault(previous); }
}
