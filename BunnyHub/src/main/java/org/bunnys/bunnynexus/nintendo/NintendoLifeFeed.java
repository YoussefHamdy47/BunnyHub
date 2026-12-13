package org.bunnys.bunnynexus.nintendo;

import okhttp3.Dns;
import okhttp3.OkHttpClient;
import org.bunnys.bunnynexus.freebies.ConditionalFetch;
import org.bunnys.bunnynexus.freebies.FreebieHttp;
import org.bunnys.bunnynexus.freebies.GamerPowerFeed;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.URI;
import java.net.UnknownHostException;
import java.time.Duration;
import java.time.Instant;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Nintendo Life's latest-news RSS feed, read as tips only. Its headline and description are handed to
 * {@link SwitchNewsRules} in memory and never stored or posted: a {@link Tip} lives for one check. Only
 * {@code www.nintendolife.com}, public addresses, no redirects, at most 2 MB, "only if changed".
 */
final class NintendoLifeFeed implements AutoCloseable {
    static final String HOST = "www.nintendolife.com";
    static final URI FEED = URI.create("https://" + HOST + "/feeds/latest");
    static final int MAX_BYTES = 2 * 1024 * 1024;

    /** One feed item, held only while it is matched: {@code headline} and {@code description} are theirs. */
    record Tip(String guid, URI link, String headline, String description, Instant published) {}

    interface Http {
        Optional<byte[]> ifChanged(URI url) throws IOException;
        void commit();
        void rollback();
    }

    private final Http http;
    private final AutoCloseable closer;

    NintendoLifeFeed(Http http, AutoCloseable closer) { this.http = http; this.closer = closer; }

    static NintendoLifeFeed create(String agent) {
        OkHttpClient client = FreebieHttp.client(host -> {
            if (!HOST.equals(host)) throw new UnknownHostException("Unapproved Switch news host");
            var addresses = Dns.SYSTEM.lookup(host).stream().filter(GamerPowerFeed::isPublic).toList();
            if (addresses.isEmpty()) throw new UnknownHostException("No public Switch news address");
            return addresses;
        }, Duration.ofSeconds(20));
        var calls = new FreebieHttp.Calls();
        var fetch = new ConditionalFetch(client, calls, agent, MAX_BYTES);
        return new NintendoLifeFeed(new Http() {
            @Override public Optional<byte[]> ifChanged(URI url) throws IOException { return fetch.ifChanged(url); }
            @Override public void commit() { fetch.commit(); }
            @Override public void rollback() { fetch.rollback(); }
        }, calls);
    }

    /** The feed's items, or empty when it hasn't changed since the last committed read. */
    Optional<List<Tip>> read() throws IOException { return http.ifChanged(FEED).map(NintendoLifeFeed::parse); }

    void commit() { http.commit(); }
    void rollback() { http.rollback(); }

    /** Items whose link is an https page on Nintendo Life itself; anything unreadable is skipped. */
    static List<Tip> parse(byte[] rss) {
        List<Tip> found = new ArrayList<>();
        org.w3c.dom.Document xml;
        try {
            var factory = DocumentBuilderFactory.newInstance();
            factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
            factory.setExpandEntityReferences(false);
            xml = factory.newDocumentBuilder().parse(new ByteArrayInputStream(rss));
        } catch (Exception unreadable) { return List.of(); }
        NodeList items = xml.getElementsByTagName("item");
        for (int i = 0; i < items.getLength() && i < 100; i++) {
            try {
                var item = (Element) items.item(i);
                String headline = text(item, "title").replaceAll("[\\p{Z}\\s]+", " ").strip();
                if (headline.isEmpty() || headline.length() > 300) continue;
                var link = URI.create(text(item, "link").strip());
                if (!"https".equals(link.getScheme()) || !HOST.equals(link.getHost())) continue;
                String guid = text(item, "guid").strip();
                if (guid.isEmpty() || guid.length() > 300) guid = link.toString();
                var published = ZonedDateTime.parse(text(item, "pubDate").strip(), DateTimeFormatter.RFC_1123_DATE_TIME).toInstant();
                String description = text(item, "description");
                found.add(new Tip(guid, link, headline, description.length() > 4000 ? description.substring(0, 4000) : description, published));
            } catch (RuntimeException unreadable) { /* skip this item */ }
        }
        return found;
    }

    private static String text(Element item, String tag) {
        NodeList nodes = item.getElementsByTagName(tag);
        return nodes.getLength() == 0 ? "" : nodes.item(0).getTextContent();
    }

    @Override public void close() {
        try { closer.close(); } catch (Exception ignored) { /* shutting down */ }
    }
}
