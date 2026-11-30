package org.bunnys.bunnynexus.web;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.*;
import java.util.regex.Pattern;

/**
 * Safe-by-construction HTML (section 8.4). The easy path is the only path:
 * <ul>
 *   <li>{@link #text} escapes {@code & < > " '} and strips bidirectional overrides and invisible characters;</li>
 *   <li>{@link Element#attr} escapes quoted values and refuses event handlers, {@code style} and every URL-bearing
 *       name, which go through {@link #url} and {@link Element#attr(String, SafeUrl)};</li>
 *   <li>{@link #url} accepts only {@code https} URLs with a host, or our own paths starting with a single {@code /};</li>
 *   <li>tag names come from a fixed list, and raw markup exists only as the constants declared in this class.</li>
 * </ul>
 * Pages are trees of {@link Node}s rendered by {@link #render}.
 */
public final class Html {
    private Html() {}

    /** Anything that renders as HTML. Only this class creates nodes, so no page can smuggle in raw markup. */
    public sealed interface Node permits Text, Element, Fragment, Constant {
        void write(StringBuilder out);
    }

    public static final class Text implements Node {
        private final String escaped;
        private Text(String escaped) { this.escaped = escaped; }
        @Override public void write(StringBuilder out) { out.append(escaped); }
    }

    public static final class Fragment implements Node {
        private final List<Node> children;
        private Fragment(List<Node> children) { this.children = List.copyOf(children); }
        @Override public void write(StringBuilder out) { for (Node n : children) n.write(out); }
    }

    /**
     * Markup written in this source file. The constructor is private and {@link #raw} is private, so every raw
     * string on the site is a literal in this class (a test checks no other class calls {@code raw}).
     */
    public static final class Constant implements Node {
        private final String html;
        private Constant(String html) { this.html = html; }
        @Override public void write(StringBuilder out) { out.append(html); }
    }

    private static Constant raw(String literal) { return new Constant(literal); }

    static final Constant DOCTYPE = raw("<!doctype html>");
    /** The separator in link rows. */
    public static final Constant DOT = raw(" &middot; ");

    // ---- text ----

    /** Untrusted text, escaped, with invisible and direction-changing characters removed. */
    public static Text text(String untrusted) { return new Text(escape(clean(untrusted == null ? "" : untrusted))); }

    /** As {@link #text(String)}, cut to at most {@code max} characters (with an ellipsis) at a code point boundary. */
    public static Text text(String untrusted, int max) { return text(shorten(clean(untrusted == null ? "" : untrusted), max)); }

    static String shorten(String s, int max) {
        if (s.codePointCount(0, s.length()) <= max) return s;
        int end = s.offsetByCodePoints(0, Math.max(0, max - 1));
        return s.substring(0, end).stripTrailing() + "…";
    }

    /**
     * Removes what can disguise text: bidirectional embeddings, overrides and isolates (U+202A–U+202E, U+2066–U+2069),
     * zero-width spaces and joiners used for spoofing (U+200B, U+2060, U+FEFF), other control characters, and lone
     * surrogates. Zero-width (non-)joiners stay: emoji and several scripts need them.
     */
    static String clean(String s) {
        StringBuilder out = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); ) {
            int cp = s.codePointAt(i);
            int len = Character.charCount(cp);
            boolean lone = len == 1 && Character.isSurrogate(s.charAt(i));
            boolean drop = (cp >= 0x202A && cp <= 0x202E) || (cp >= 0x2066 && cp <= 0x2069) || cp == 0x200B || cp == 0x2060
                    || cp == 0xFEFF || cp == 0x200E || cp == 0x200F || cp == 0x061C
                    || (Character.getType(cp) == Character.CONTROL && cp != '\n' && cp != '\t');
            if (lone) out.append('�');
            else if (!drop) out.appendCodePoint(cp);
            i += len;
        }
        return out.toString();
    }

    static String escape(String s) {
        StringBuilder out = new StringBuilder(s.length() + 16);
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '&' -> out.append("&amp;");
                case '<' -> out.append("&lt;");
                case '>' -> out.append("&gt;");
                case '"' -> out.append("&quot;");
                case '\'' -> out.append("&#39;");
                default -> out.append(c);
            }
        }
        return out.toString();
    }

    // ---- URLs ----

    /** A URL that passed {@link #url}: safe for {@code href}, {@code src} and OpenGraph {@code content}. */
    public static final class SafeUrl {
        private final String value;
        private SafeUrl(String value) { this.value = value; }
        public String value() { return value; }
        @Override public String toString() { return value; }
    }

    private static final Pattern LOCAL_PATH = Pattern.compile("/(?![/\\\\])[A-Za-z0-9._~!$&'()*+,;=:@%/?#-]*");

    /** Our own path ({@code /free-games}) or an absolute {@code https} URL with a host; anything else is empty. */
    public static Optional<SafeUrl> url(String candidate) {
        if (candidate == null || candidate.isEmpty() || candidate.length() > 2048) return Optional.empty();
        for (int i = 0; i < candidate.length(); i++) {
            char c = candidate.charAt(i);
            if (c <= 0x20 || c >= 0x7F || c == '\\' || c == '"' || c == '<' || c == '>' || c == '`') return Optional.empty();
        }
        if (candidate.startsWith("/")) return LOCAL_PATH.matcher(candidate).matches() ? Optional.of(new SafeUrl(candidate)) : Optional.empty();
        try {
            return url(new URI(candidate));
        } catch (URISyntaxException e) {
            return Optional.empty();
        }
    }

    /**
     * An absolute link on our own site: the configured {@code PUBLIC_URL} (already validated by {@link WebConfig}: https,
     * or http only on localhost) plus one of our paths. Used for canonical and OpenGraph links, never for outside data.
     */
    static SafeUrl own(WebConfig config, String path) {
        if (!LOCAL_PATH.matcher(path).matches()) throw new IllegalArgumentException("Not a site path");
        return new SafeUrl(config.link(path));
    }

    public static Optional<SafeUrl> url(URI uri) {
        if (uri == null) return Optional.empty();
        if (!uri.isAbsolute()) return uri.toString().startsWith("/") ? url(uri.toString()) : Optional.empty();
        if (!"https".equalsIgnoreCase(uri.getScheme()) || uri.getHost() == null || uri.getHost().isEmpty() || uri.getRawUserInfo() != null)
            return Optional.empty();
        String s = uri.toASCIIString();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c <= 0x20 || c >= 0x7F || c == '\\' || c == '"' || c == '<' || c == '>' || c == '`') return Optional.empty();
        }
        return Optional.of(new SafeUrl(s));
    }

    // ---- elements ----

    private static final Set<String> TAGS = Set.of("html", "head", "body", "title", "meta", "link", "script", "header", "nav", "main",
            "footer", "section", "article", "aside", "div", "span", "p", "a", "h1", "h2", "h3", "h4", "ul", "ol", "li", "img", "time",
            "strong", "em", "small", "s", "del", "br", "dl", "dt", "dd", "table", "thead", "tbody", "tr", "th", "td", "code", "bdi", "button",
            "details", "summary", "noscript", "figure", "figcaption");
    private static final Set<String> VOID = Set.of("meta", "link", "img", "br");
    private static final Set<String> URL_NAMES = Set.of("href", "src", "srcset", "action", "formaction", "poster", "data", "xlink:href",
            "background", "cite", "manifest", "ping", "codebase", "longdesc", "usemap", "icon", "lowsrc", "dynsrc");
    private static final Pattern NAME = Pattern.compile("[a-z][a-z0-9-]*(:[a-z]+)?");

    public static Element el(String tag) {
        if (!TAGS.contains(tag)) throw new IllegalArgumentException("Tag not allowed: " + tag);
        return new Element(tag);
    }

    public static Fragment of(Node... nodes) { return new Fragment(Arrays.asList(nodes)); }
    public static Fragment of(List<? extends Node> nodes) { return new Fragment(new ArrayList<>(nodes)); }

    public static final class Element implements Node {
        private final String tag;
        private final StringBuilder attrs = new StringBuilder();
        private final List<Node> children = new ArrayList<>();

        private Element(String tag) { this.tag = tag; }

        /**
         * A quoted, escaped attribute. Refuses {@code on*} handlers, {@code style}, and URL-bearing names (they take a
         * {@link SafeUrl}); {@code http-equiv} and {@code srcdoc} too, which could change how the page behaves.
         */
        public Element attr(String name, String value) {
            String n = checkedName(name);
            if (n.startsWith("on") || n.equals("style") || n.equals("srcdoc") || n.equals("http-equiv") || URL_NAMES.contains(n))
                throw new IllegalArgumentException("Attribute needs Html.url or is not allowed: " + name);
            attrs.append(' ').append(n).append("=\"").append(escape(clean(value == null ? "" : value))).append('"');
            return this;
        }

        /** {@code href}, {@code src} or {@code content} with a URL that passed {@link #url}. */
        public Element attr(String name, SafeUrl url) {
            String n = checkedName(name);
            if (!n.equals("href") && !n.equals("src") && !n.equals("content"))
                throw new IllegalArgumentException("URL attribute not allowed: " + name);
            attrs.append(' ').append(n).append("=\"").append(escape(url.value())).append('"');
            return this;
        }

        /** A boolean attribute such as {@code defer}. */
        public Element flag(String name) {
            String n = checkedName(name);
            if (n.startsWith("on") || URL_NAMES.contains(n)) throw new IllegalArgumentException("Attribute not allowed: " + name);
            attrs.append(' ').append(n);
            return this;
        }

        public Element cls(String classes) { return attr("class", classes); }

        public Element add(Node... nodes) {
            if (VOID.contains(tag)) throw new IllegalStateException(tag + " has no children");
            children.addAll(Arrays.asList(nodes));
            return this;
        }

        public Element add(List<? extends Node> nodes) {
            if (VOID.contains(tag)) throw new IllegalStateException(tag + " has no children");
            children.addAll(nodes);
            return this;
        }

        /** Untrusted text as the only content. */
        public Element text(String untrusted) { return add(Html.text(untrusted)); }

        @Override public void write(StringBuilder out) {
            if (tag.equals("script") && !children.isEmpty()) throw new IllegalStateException("No inline script");
            out.append('<').append(tag).append(attrs).append('>');
            if (VOID.contains(tag)) return;
            for (Node n : children) n.write(out);
            out.append("</").append(tag).append('>');
        }

        private static String checkedName(String name) {
            if (name == null || !NAME.matcher(name).matches()) throw new IllegalArgumentException("Bad attribute name");
            return name;
        }
    }

    /** A complete page: {@code <!doctype html>} then the tree. */
    public static String document(Node html) {
        StringBuilder out = new StringBuilder(8192);
        DOCTYPE.write(out);
        html.write(out);
        return out.toString();
    }

    public static String render(Node node) {
        StringBuilder out = new StringBuilder();
        node.write(out);
        return out.toString();
    }
}
