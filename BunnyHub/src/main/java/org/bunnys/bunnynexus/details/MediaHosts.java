package org.bunnys.bunnynexus.details;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;

/**
 * The media host allowlist (section 6.6): game art, screenshots and trailers are kept only when they are https on one
 * of these hosts. {@code contract/media-hosts.json} holds the same list for the website's {@code images.remotePatterns};
 * a test keeps the two equal.
 */
public final class MediaHosts {
    private MediaHosts() {}

    public static final Set<String> HOSTS = Set.copyOf(new TreeSet<>(Set.of(
            // Steam
            "shared.akamai.steamstatic.com", "shared.fastly.steamstatic.com", "shared.cloudflare.steamstatic.com",
            "cdn.akamai.steamstatic.com", "cdn.fastly.steamstatic.com", "cdn.cloudflare.steamstatic.com",
            "video.akamai.steamstatic.com", "video.fastly.steamstatic.com", "video.cloudflare.steamstatic.com",
            // Epic
            "cdn1.epicgames.com", "cdn2.unrealengine.com",
            // GOG, Fanatical, GamerPower
            "images.gog-statics.com", "fanatical.imgix.net", "www.gamerpower.com",
            // Console stores
            "image.api.playstation.com", "store-images.s-microsoft.com", "cms-assets.xboxservices.com", "assets.nintendo.com",
            // Console store trailers: Microsoft Store (HLS) and PlayStation Store (MP4)
            "cdn-dynmedia-1.microsoft.com", "vulcan.dl.playstation.net",
            // PS Plus monthly games (the PlayStation Blog's own pictures)
            "blog.playstation.com")));

    /** The URL as a string when it is https, on the allowlist, with no user info or odd port; otherwise empty. */
    public static Optional<String> allowed(String url) {
        if (url == null || url.isEmpty() || url.length() > 2_048) return Optional.empty();
        for (int i = 0; i < url.length(); i++) {
            char c = url.charAt(i);
            if (c <= 0x20 || c >= 0x7F || c == '\\' || c == '"' || c == '<' || c == '>' || c == '`') return Optional.empty();
        }
        try {
            URI uri = new URI(url);
            String host = uri.getHost() == null ? "" : uri.getHost().toLowerCase(Locale.ROOT);
            if (!"https".equalsIgnoreCase(uri.getScheme()) || uri.getRawUserInfo() != null || (uri.getPort() != -1 && uri.getPort() != 443)
                    || !HOSTS.contains(host)) return Optional.empty();
            return Optional.of(url);
        } catch (URISyntaxException e) {
            return Optional.empty();
        }
    }
}
