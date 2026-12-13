package org.bunnys.bunnynexus.botapi;

import org.bunnys.bunnynexus.freebies.FreebieStore;

import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.EnumMap;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;

/**
 * Builds every outgoing store link (contract v6), for the website now and the bot's own links later. Each store can have
 * an affiliate link, off unless its setting is there: {@code STORE_AFFILIATE_<STORE>} (for example
 * {@code STORE_AFFILIATE_EPIC}), an https address with {@code {url}} where the store's own link goes, URL-encoded. A
 * setting that is not https, or that has no {@code {url}}, is ignored, so the plain store link is used. Changing a
 * setting needs a restart, not a code change.
 */
public final class StoreLinks {
    /** A link to open, and whether it is an affiliate link (marked {@code sponsored} with a note on the website). */
    public record Link(URI url, boolean sponsored) {}

    static final String PREFIX = "STORE_AFFILIATE_";
    private static final StoreLinks OFF = new StoreLinks(Map.of());
    private static volatile StoreLinks shared;

    private final Map<FreebieStore, String> templates;

    private StoreLinks(Map<FreebieStore, String> templates) { this.templates = Map.copyOf(templates); }

    /** From the process's settings, read once. */
    public static StoreLinks shared() {
        StoreLinks links = shared;
        if (links == null) shared = links = of(System::getenv);
        return links;
    }

    /** Every store's plain link. */
    public static StoreLinks off() { return OFF; }

    static StoreLinks of(Function<String, String> settings) {
        Map<FreebieStore, String> found = new EnumMap<>(FreebieStore.class);
        for (FreebieStore store : FreebieStore.values()) {
            String template = settings.apply(setting(store));
            if (template == null || template.isBlank() || !template.contains("{url}")) continue;
            String probe = template.strip().replace("{url}", "x");
            try {
                if (PublicMapping.https(new URI(probe)).isPresent()) found.put(store, template.strip());
            } catch (java.net.URISyntaxException ignored) {
                // Not a link: this store keeps its plain link.
            }
        }
        return new StoreLinks(found);
    }

    /** {@code STORE_AFFILIATE_EPIC}, {@code STORE_AFFILIATE_DRM_FREE}. */
    public static String setting(FreebieStore store) { return PREFIX + store.id().toUpperCase(Locale.ROOT).replace('-', '_'); }

    /** The link to give for {@code target} on {@code store}: the affiliate one when it is set and valid, else the plain one. */
    public Link claim(FreebieStore store, URI target) {
        String template = templates.get(store);
        if (template == null) return new Link(target, false);
        String built = template.replace("{url}", URLEncoder.encode(target.toString(), StandardCharsets.UTF_8));
        try {
            Optional<URI> url = PublicMapping.https(new URI(built));
            return url.map(u -> new Link(u, true)).orElseGet(() -> new Link(target, false));
        } catch (java.net.URISyntaxException e) {
            return new Link(target, false);
        }
    }
}
