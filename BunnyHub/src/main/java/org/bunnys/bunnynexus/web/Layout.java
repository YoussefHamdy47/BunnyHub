package org.bunnys.bunnynexus.web;

import java.util.List;
import java.util.Optional;

import static org.bunnys.bunnynexus.web.Html.*;

/**
 * The frame around every public page: head with OpenGraph tags (section 7.8), header navigation and footer links.
 * Links are built only from {@code PUBLIC_URL}, never from the request's {@code Host} (section 8.1).
 */
public final class Layout {
    public static final String SITE_NAME = "BunnyNexus";
    static final String THEME_COLOR = "#1d1f23";

    /**
     * @param path        our own path for the canonical link and {@code og:url}
     * @param image       {@code og:image}; the site's default card when empty
     * @param nav         the header item to mark as current ("/free-games", "/deals", ...), or ""
     */
    public record Meta(String title, String description, String path, Optional<SafeUrl> image, String nav) {}

    private record NavItem(String path, String label) {}

    private static final List<NavItem> NAV = List.of(new NavItem("/free-games", "Free games"), new NavItem("/deals", "Deals"),
            new NavItem("/commands", "Commands"));

    private final WebConfig config;
    private final Assets assets;

    public Layout(WebConfig config, Assets assets) { this.config = config; this.assets = assets; }

    public String page(Meta meta, Node... main) {
        String fullTitle = meta.title().equals(SITE_NAME) ? SITE_NAME : meta.title() + " · " + SITE_NAME;
        SafeUrl canonical = Html.own(config, meta.path());
        SafeUrl image = meta.image().orElseGet(() -> Html.own(config, assets.path("og.png")));
        var head = el("head").add(
                el("meta").attr("charset", "utf-8"),
                el("meta").attr("name", "viewport").attr("content", "width=device-width, initial-scale=1"),
                el("title").text(fullTitle),
                el("meta").attr("name", "description").attr("content", meta.description()),
                el("link").attr("rel", "canonical").attr("href", canonical),
                el("meta").attr("property", "og:type").attr("content", "website"),
                el("meta").attr("property", "og:site_name").attr("content", SITE_NAME),
                el("meta").attr("property", "og:title").attr("content", fullTitle),
                el("meta").attr("property", "og:description").attr("content", meta.description()),
                el("meta").attr("property", "og:url").attr("content", canonical),
                el("meta").attr("property", "og:image").attr("content", image),
                el("meta").attr("name", "twitter:card").attr("content", "summary_large_image"),
                el("meta").attr("name", "theme-color").attr("content", THEME_COLOR),
                el("link").attr("rel", "icon").attr("href", url("/favicon.ico").orElseThrow()),
                el("link").attr("rel", "stylesheet").attr("href", url(assets.path("site.css")).orElseThrow()),
                el("script").attr("src", url(assets.path("site.js")).orElseThrow()).flag("defer"));
        var body = el("body").add(header(meta.nav()), el("main").add(el("div").cls("wrap").add(main)), footer());
        return document(el("html").attr("lang", "en").add(head, body));
    }

    private Element header(String current) {
        var items = el("ul").cls("nav");
        for (NavItem item : NAV) {
            var link = el("a").attr("href", url(item.path()).orElseThrow()).text(item.label());
            if (item.path().equals(current)) link.attr("aria-current", "page");
            items.add(el("li").add(link));
        }
        items.add(el("li").add(el("a").attr("href", url("/invite").orElseThrow()).text("Add to Discord")));
        return el("header").cls("site-header").add(el("div").cls("wrap").add(
                el("a").cls("brand").attr("href", url("/").orElseThrow()).text(SITE_NAME),
                el("nav").attr("aria-label", "Main").add(items)));
    }

    private Element footer() {
        return el("footer").cls("site-footer").add(el("div").cls("wrap").add(el("p").add(
                link("/privacy", "Privacy"), DOT, link("/terms", "Terms"), DOT, link("/support", "Support server"), DOT,
                link("/vote", "Vote on top.gg"), DOT, link("/api/v1/free", "API")),
                el("p").cls("small").text("Prices and availability come from the stores and can change. Always check the store page.")));
    }

    static Element link(String path, String label) {
        return el("a").attr("href", url(path).orElseThrow()).text(label);
    }
}
