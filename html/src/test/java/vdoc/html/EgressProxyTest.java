package vdoc.html;

import static org.junit.jupiter.api.Assertions.*;

import com.sun.net.httpserver.HttpServer;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class EgressProxyTest {

    HttpServer entry, other;
    final AtomicInteger otherHits = new AtomicInteger();

    @BeforeEach
    void start() throws Exception {
        entry = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        entry.createContext("/", ex -> {
            byte[] b = ("hello " + ex.getRequestURI() + " " + ex.getRequestHeaders().getFirst("Connection"))
                .getBytes(StandardCharsets.UTF_8);
            ex.sendResponseHeaders(200, b.length);
            try (var o = ex.getResponseBody()) { o.write(b); }
        });
        entry.start();
        other = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        other.createContext("/", ex -> { otherHits.incrementAndGet(); ex.sendResponseHeaders(204, -1); ex.close(); });
        other.start();
    }

    @AfterEach
    void stop() {
        entry.stop(0);
        other.stop(0);
    }

    private static String exchange(EgressProxy proxy, String request) throws Exception {
        try (Socket s = new Socket()) {
            s.connect(proxy.address(), 5_000);
            s.setSoTimeout(10_000);
            s.getOutputStream().write(request.getBytes(StandardCharsets.ISO_8859_1));
            s.getOutputStream().flush();
            InputStream in = s.getInputStream();
            if (request.startsWith("CONNECT")) {
                byte[] buf = new byte[256];
                int n = in.read(buf);
                return n < 0 ? "" : new String(buf, 0, n, StandardCharsets.ISO_8859_1);
            }
            return new String(in.readAllBytes(), StandardCharsets.ISO_8859_1);
        }
    }

    @Test
    void forwardsTheEntryOriginEvenOnLoopback() throws Exception {
        int port = entry.getAddress().getPort();
        try (var proxy = new EgressProxy(URI.create("http://127.0.0.1:" + port + "/"))) {
            String r = exchange(proxy, "GET http://127.0.0.1:" + port + "/a?b=1 HTTP/1.1\r\nHost: 127.0.0.1:" + port
                + "\r\nProxy-Connection: keep-alive\r\n\r\n");
            assertTrue(r.startsWith("HTTP/1.1 200"), r);
            assertTrue(r.endsWith("hello /a?b=1 close"), "origin-form target, one request per connection: " + r);
            assertTrue(exchange(proxy, "CONNECT 127.0.0.1:" + port + " HTTP/1.1\r\n\r\n").startsWith("HTTP/1.1 200"));
            assertTrue(proxy.blocked().isEmpty());
        }
    }

    @Test
    void refusesOtherLoopbackPortsAndPrivateAddresses() throws Exception {
        int port = other.getAddress().getPort();
        try (var proxy = new EgressProxy(URI.create("http://127.0.0.1:" + entry.getAddress().getPort() + "/"))) {
            assertTrue(exchange(proxy, "GET http://127.0.0.1:" + port + "/ HTTP/1.1\r\n\r\n").startsWith("HTTP/1.1 403"));
            assertTrue(exchange(proxy, "GET http://localhost:" + port + "/ HTTP/1.1\r\n\r\n").startsWith("HTTP/1.1 403"));
            assertTrue(exchange(proxy, "CONNECT 127.0.0.1:" + port + " HTTP/1.1\r\n\r\n").startsWith("HTTP/1.1 403"));
            assertTrue(exchange(proxy, "CONNECT 169.254.169.254:80 HTTP/1.1\r\n\r\n").startsWith("HTTP/1.1 403"));
            assertTrue(exchange(proxy, "CONNECT [::1]:443 HTTP/1.1\r\n\r\n").startsWith("HTTP/1.1 403"));
            assertTrue(exchange(proxy, "GET ftp://example.com/ HTTP/1.1\r\n\r\n").startsWith("HTTP/1.1 403"));
            assertTrue(exchange(proxy, "nonsense\r\n\r\n").startsWith("HTTP/1.1 403"));
            assertEquals(0, otherHits.get());
            assertTrue(proxy.blocked().contains("127.0.0.1:" + port), proxy.blocked().toString());
            assertTrue(proxy.blocked().contains("169.254.169.254:80"), proxy.blocked().toString());
        }
    }
}
