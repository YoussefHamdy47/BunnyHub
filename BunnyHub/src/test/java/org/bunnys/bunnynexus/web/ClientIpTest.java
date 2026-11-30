package org.bunnys.bunnynexus.web;

import org.junit.jupiter.api.Test;

import java.net.InetAddress;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** Section 9.1. */
class ClientIpTest {
    private static final InetAddress SOCKET = InetAddress.getLoopbackAddress();
    private static final ClientIp RAILWAY = new ClientIp(false, ranges());
    private static final ClientIp CLOUDFLARE = new ClientIp(true, ranges());

    private static List<ClientIp.Cidr> ranges() {
        try {
            return WebSite.cloudflareRanges();
        } catch (Exception e) {
            throw new AssertionError(e);
        }
    }

    private static ClientIp.Client resolve(ClientIp ip, Map<String, String> headers) { return ip.resolve(headers::get, SOCKET); }

    @Test void railwaysRealIpHeaderIsTheClient() {
        var client = resolve(RAILWAY, Map.of("x-real-ip", "203.0.113.7"));
        assertEquals("203.0.113.7", client.key());
        assertEquals("203.0.113.0/24", client.logged());
    }

    @Test void withoutTheHeaderTheSocketAddressIsUsed() {
        assertEquals("127.0.0.1", resolve(RAILWAY, Map.of()).key());
        assertEquals("127.0.0.1", resolve(RAILWAY, Map.of("x-real-ip", "evil.example.com")).key(), "a name is never looked up");
        assertEquals("127.0.0.1", resolve(RAILWAY, Map.of("x-real-ip", "1.2.3.4, 5.6.7.8")).key());
        assertEquals("127.0.0.1", resolve(RAILWAY, Map.of("x-real-ip", "01.2.3.4")).key(), "ambiguous octal-looking forms are refused");
        assertEquals("127.0.0.1", resolve(RAILWAY, Map.of("x-real-ip", "999.1.1.1")).key());
    }

    @Test void cloudflareHeaderOnlyCountsFromCloudflare() {
        var viaCloudflare = Map.of("x-real-ip", "173.245.48.10", "cf-connecting-ip", "198.51.100.9");
        assertEquals("198.51.100.9", resolve(CLOUDFLARE, viaCloudflare).key());
        var forged = Map.of("x-real-ip", "203.0.113.7", "cf-connecting-ip", "198.51.100.9");
        assertEquals("203.0.113.7", resolve(CLOUDFLARE, forged).key(), "a request that bypasses Cloudflare is limited by its real address");
        assertEquals("173.245.48.10", resolve(RAILWAY, viaCloudflare).key(), "Cloudflare mode off: the header is ignored");
        assertEquals("2400:cb00:1:2::/64", resolve(CLOUDFLARE, Map.of("x-real-ip", "2400:cb00:1:2::5", "cf-connecting-ip", "not-an-ip")).key(),
                "a broken Cloudflare header falls back to the edge address");
    }

    @Test void ipv6IsGroupedBySlash64() {
        var a = resolve(RAILWAY, Map.of("x-real-ip", "2001:db8:aa:bb:1::1"));
        var b = resolve(RAILWAY, Map.of("x-real-ip", "2001:db8:aa:bb:ffff::9"));
        var other = resolve(RAILWAY, Map.of("x-real-ip", "2001:db8:aa:bc::1"));
        assertEquals("2001:db8:aa:bb::/64", a.key());
        assertEquals(a.key(), b.key());
        assertNotEquals(a.key(), other.key());
        assertEquals("2001:db8:aa::/48", a.logged());
        assertEquals("9.9.9.9", resolve(RAILWAY, Map.of("x-real-ip", "::ffff:9.9.9.9")).key(), "mapped IPv4 counts as IPv4");
    }

    @Test void cidrRanges() {
        var range = ClientIp.Cidr.parse("162.158.0.0/15");
        assertTrue(range.contains(ClientIp.parse("162.159.255.1").orElseThrow()));
        assertFalse(range.contains(ClientIp.parse("162.160.0.1").orElseThrow()));
        assertFalse(range.contains(ClientIp.parse("2606:4700::1").orElseThrow()), "families never mix");
        assertTrue(ranges().size() >= 20);
    }
}
