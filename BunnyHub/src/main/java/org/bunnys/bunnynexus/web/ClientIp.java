package org.bunnys.bunnynexus.web;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.Inet4Address;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Function;
import java.util.regex.Pattern;

/**
 * Who the client is, for rate limiting only (section 9.1). Railway's edge sets {@code X-Real-IP} and is the only way
 * in, so that header is trusted; behind Cloudflare ({@code WEB_TRUST_CLOUDFLARE}) {@code CF-Connecting-IP} is used,
 * but only when the connecting address is in Cloudflare's published ranges. IPv6 clients are grouped by /64.
 *
 * <p>Addresses are parsed as literals only: a header value never reaches a DNS lookup.
 */
public final class ClientIp {
    /** @param key the rate-limit key (IPv4 address or IPv6 /64); @param logged the /24 or /48 printed in logs */
    public record Client(String key, String logged) {}

    private static final Pattern V4 = Pattern.compile("(25[0-5]|2[0-4]\\d|1\\d\\d|[1-9]?\\d)(\\.(25[0-5]|2[0-4]\\d|1\\d\\d|[1-9]?\\d)){3}");
    private static final Pattern V6 = Pattern.compile("[0-9A-Fa-f:.]{2,45}");

    private final boolean trustCloudflare;
    private final List<Cidr> cloudflare;

    public ClientIp(boolean trustCloudflare, List<Cidr> cloudflare) {
        this.trustCloudflare = trustCloudflare;
        this.cloudflare = List.copyOf(cloudflare);
    }

    public Client resolve(Function<String, String> header, InetAddress socket) {
        Optional<InetAddress> real = parse(header.apply("x-real-ip"));
        InetAddress chosen = real.orElse(socket);
        if (trustCloudflare && real.isPresent() && cloudflare.stream().anyMatch(c -> c.contains(real.get())))
            chosen = parse(header.apply("cf-connecting-ip")).orElse(chosen);
        return describe(chosen);
    }

    static Client describe(InetAddress address) {
        byte[] b = address.getAddress();
        if (address instanceof Inet4Address) {
            String full = address.getHostAddress();
            return new Client(full, (b[0] & 255) + "." + (b[1] & 255) + "." + (b[2] & 255) + ".0/24");
        }
        return new Client(prefix(b, 4) + "::/64", prefix(b, 3) + "::/48");
    }

    private static String prefix(byte[] b, int groups) {
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < groups; i++) {
            if (i > 0) out.append(':');
            out.append(Integer.toHexString(((b[2 * i] & 255) << 8) | (b[2 * i + 1] & 255)));
        }
        return out.toString();
    }

    /** A literal IPv4 or IPv6 address; anything else (names, ports, lists) is empty. */
    static Optional<InetAddress> parse(String value) {
        if (value == null) return Optional.empty();
        String v = value.strip();
        if (v.startsWith("[") && v.endsWith("]")) v = v.substring(1, v.length() - 1);
        boolean v4 = V4.matcher(v).matches();
        if (!v4 && !(v.indexOf(':') >= 0 && V6.matcher(v).matches())) return Optional.empty();
        try {
            // A literal (digits and dots, or containing ':') is only parsed, never looked up.
            InetAddress address = InetAddress.getByName(v);
            return address instanceof Inet4Address || address instanceof Inet6Address ? Optional.of(address) : Optional.empty();
        } catch (UnknownHostException | SecurityException e) {
            return Optional.empty();
        }
    }

    /** An address range such as {@code 173.245.48.0/20}. */
    public record Cidr(byte[] network, int bits) {
        public static Cidr parse(String text) {
            int slash = text.indexOf('/');
            if (slash < 0) throw new IllegalArgumentException("Not a CIDR range");
            InetAddress address = ClientIp.parse(text.substring(0, slash)).orElseThrow(() -> new IllegalArgumentException("Not an address"));
            int bits = Integer.parseInt(text.substring(slash + 1).strip());
            if (bits < 0 || bits > address.getAddress().length * 8) throw new IllegalArgumentException("Bad prefix");
            return new Cidr(address.getAddress(), bits);
        }

        public boolean contains(InetAddress address) {
            byte[] a = address.getAddress();
            if (a.length != network.length) return false;
            int full = bits / 8, rest = bits % 8;
            for (int i = 0; i < full; i++) if (a[i] != network[i]) return false;
            if (rest == 0) return true;
            int mask = (0xFF << (8 - rest)) & 0xFF;
            return (a[full] & mask) == (network[full] & mask);
        }
    }

    /** Cloudflare's published ranges, one per line ({@code #} comments allowed), from {@code web/cloudflare-ips.txt}. */
    public static List<Cidr> ranges(InputStream in) throws IOException {
        List<Cidr> out = new ArrayList<>();
        try (var reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                line = line.strip();
                if (!line.isEmpty() && !line.startsWith("#")) out.add(Cidr.parse(line));
            }
        }
        return out;
    }
}
