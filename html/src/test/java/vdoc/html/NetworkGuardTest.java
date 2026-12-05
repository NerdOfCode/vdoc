package vdoc.html;

import static org.junit.jupiter.api.Assertions.*;

import java.net.InetAddress;
import java.net.Proxy;
import java.net.ProxySelector;
import java.net.URI;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.api.Test;

class NetworkGuardTest {

    @ParameterizedTest
    @ValueSource(strings = {"127.0.0.1", "127.8.9.10", "0.0.0.0", "10.1.2.3", "172.16.0.1", "172.31.255.255",
        "192.168.1.1", "169.254.169.254", "100.64.0.1", "100.127.255.255", "192.0.0.1", "198.18.0.1",
        "224.0.0.1", "255.255.255.255", "::1", "::", "fe80::1", "fc00::1", "fd12:3456::1", "fec0::1",
        "::ffff:127.0.0.1", "::ffff:10.0.0.1", "::127.0.0.1", "64:ff9b::a9fe:a9fe", "2002:c0a8:0101::1"})
    void privateAndLocalAddressesAreNotPublic(String ip) throws Exception {
        assertFalse(NetworkGuard.isPublic(InetAddress.getByName(ip)), ip);
    }

    @ParameterizedTest
    @ValueSource(strings = {"1.1.1.1", "8.8.8.8", "100.128.0.1", "172.32.0.1", "93.184.215.14",
        "2606:4700:4700::1111", "64:ff9b::808:808"})
    void publicAddressesArePublic(String ip) throws Exception {
        assertTrue(NetworkGuard.isPublic(InetAddress.getByName(ip)), ip);
    }

    @Test
    void localhostAndUnresolvableNamesAreNotPublic() {
        assertFalse(NetworkGuard.isPublic("localhost"));
        assertFalse(NetworkGuard.isPublic("no-such-host.invalid"));
    }

    @Test
    void offlineAllowsOnlyTheGivenOrigin() {
        ProxySelector before = ProxySelector.getDefault();
        try (NetworkGuard g = NetworkGuard.offline(URI.create("http://127.0.0.1:4000/index.html"))) {
            assertSame(g, ProxySelector.getDefault());
            assertEquals(Proxy.NO_PROXY, g.select(URI.create("http://127.0.0.1:4000/app.js")).getFirst());
            for (String u : new String[]{"http://127.0.0.1:4001/", "http://localhost:4000/", "http://127.0.0.1/",
                "https://example.com/", "http://[::1]:4000/"}) {
                assertNotEquals(Proxy.NO_PROXY, g.select(URI.create(u)).getFirst(), u);
            }
            assertEquals(5, g.blocked().size());
        }
        assertSame(before, ProxySelector.getDefault());
    }

    @Test
    void publicOnlyAllowsTheEntryOriginButNotOtherPrivateHosts() {
        try (NetworkGuard g = NetworkGuard.publicOnly(URI.create("http://localhost:3000/"), null)) {
            assertNotEquals(Proxy.Type.HTTP, g.select(URI.create("http://LOCALHOST:3000/x")).getFirst().type());
            for (String u : new String[]{"http://localhost:3001/", "http://127.0.0.1:3000/",
                "http://169.254.169.254/latest/meta-data/", "http://10.0.0.5/admin", "http://[fd00::1]/"}) {
                assertEquals(Proxy.Type.HTTP, g.select(URI.create(u)).getFirst().type(), u);
            }
        }
    }
}
