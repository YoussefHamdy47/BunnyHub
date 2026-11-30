package org.bunnys.bunnynexus.details;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Turns store text into what the website may render as plain text (section 6.6). Steam sends BBCode
 * ({@code [b]}, {@code [h2]}, {@code [list][*]}, {@code [p]}, {@code [img …]}); other stores may send HTML. Both become
 * plain paragraphs: block tags become line breaks, list items become lines, and every tag, attribute, link, image,
 * iframe and script is dropped (scripts, styles and iframes with their content). Entities are decoded exactly once,
 * after the tags are gone, so {@code &lt;script&gt;} ends up as the visible text "<script>", never as markup. Control,
 * zero-width and direction-changing characters are removed from everything.
 */
public final class DetailsText {
    private DetailsText() {}

    /** Input read per text; the output limits are far smaller, so nothing shown is lost (section 6.6). */
    public static final int MAX_INPUT = 64 * 1024;
    /** Elements dropped with everything inside them: opening marker, closing marker. */
    private static final String[][] DROPPED = {
            {"<script", "</script"}, {"<style", "</style"}, {"<iframe", "</iframe"}, {"<object", "</object"}, {"<embed", "</embed"},
            {"<noscript", "</noscript"}, {"<template", "</template"}, {"[img", "[/img]"}, {"[video", "[/video]"},
            {"[previewyoutube", "[/previewyoutube]"}, {"<!--", "-->"}};
    private static final Pattern BLOCK = Pattern.compile(
            "(?i)\\[/?(p|h[1-6]|list|olist|quote|table|tr|hr|code)\\b[^\\]]{0,500}\\]|</?(p|div|h[1-6]|ul|ol|br|tr|table|blockquote|section|article|hr)\\b[^>]{0,2000}>");
    private static final Pattern ITEM = Pattern.compile("(?i)\\[\\*\\]|<li\\b[^>]{0,2000}>");
    private static final Pattern ANY_TAG = Pattern.compile("<[^<>]{0,2000}>|\\[/?[A-Za-z*][^\\[\\]]{0,500}\\]");
    private static final Pattern ENTITY = Pattern.compile("&(#[0-9]{1,7}|#[xX][0-9A-Fa-f]{1,6}|[A-Za-z]{2,8});");
    private static final Map<String, String> NAMED = Map.ofEntries(Map.entry("amp", "&"), Map.entry("lt", "<"), Map.entry("gt", ">"),
            Map.entry("quot", "\""), Map.entry("apos", "'"), Map.entry("nbsp", " "), Map.entry("mdash", "—"), Map.entry("ndash", "–"),
            Map.entry("hellip", "…"), Map.entry("trade", "™"), Map.entry("reg", "®"), Map.entry("copy", "©"), Map.entry("rsquo", "’"),
            Map.entry("lsquo", "‘"), Map.entry("rdquo", "”"), Map.entry("ldquo", "“"), Map.entry("bull", "•"));

    /** One line of plain text from text that may carry tags or entities, cut at {@code max} on a word boundary. */
    public static String line(String raw, int max) {
        if (raw == null) return "";
        String text = decode(ANY_TAG.matcher(dropBlocks(bounded(raw), " ")).replaceAll(""));
        return cut(clean(text).replace('\n', ' ').replaceAll(" {2,}", " ").strip(), max);
    }

    /** Plain names (genres, companies, languages): no tags, one line, within {@code max}. */
    public static List<String> names(List<String> raw, int count, int max) {
        List<String> out = new ArrayList<>();
        for (String s : raw) {
            String name = line(s, max);
            if (!name.isEmpty() && !out.contains(name)) out.add(name);
            if (out.size() == count) break;
        }
        return out;
    }

    /** Plain-text paragraphs from BBCode or HTML, at most {@code totalMax} characters in total. */
    public static List<String> paragraphs(String raw, int totalMax) {
        List<String> out = new ArrayList<>();
        if (raw == null) return out;
        String text = dropBlocks(bounded(raw), "\n");
        text = ITEM.matcher(text).replaceAll("\n• ");
        text = BLOCK.matcher(text).replaceAll("\n");
        text = ANY_TAG.matcher(text).replaceAll("");
        text = clean(decode(text));
        int used = 0;
        for (String l : text.split("\n")) {
            String p = l.replaceAll(" {2,}", " ").strip();
            if (p.isEmpty() || p.equals("•")) continue;
            int room = totalMax - used;
            if (room < 20) break;
            String kept = cut(p, room);
            out.add(kept);
            used += kept.length();
            if (kept.length() < p.length()) break;
        }
        return out;
    }

    private static String bounded(String raw) {
        if (raw.length() <= MAX_INPUT) return raw;
        int end = MAX_INPUT;
        if (Character.isLowSurrogate(raw.charAt(end))) end--;
        return raw.substring(0, end);
    }

    /**
     * Removes scripts, styles, frames and Steam's [img]/[video] blocks with their content, in one linear pass: an
     * element that never closes takes the rest of the text with it (which is never shown either way).
     */
    static String dropBlocks(String text, String replacement) {
        String lower = text.toLowerCase(java.util.Locale.ROOT);
        StringBuilder out = new StringBuilder(text.length());
        int[] next = new int[DROPPED.length];
        java.util.Arrays.fill(next, -2); // -2: not searched yet; -1: none left
        int at = 0;
        while (at < text.length()) {
            int start = -1;
            String[] which = null;
            for (int k = 0; k < DROPPED.length; k++) {
                // Each marker's next position is searched again only once the scan has passed it: linear overall.
                if (next[k] == -2 || (next[k] >= 0 && next[k] < at)) next[k] = lower.indexOf(DROPPED[k][0], at);
                if (next[k] >= 0 && (start < 0 || next[k] < start)) { start = next[k]; which = DROPPED[k]; }
            }
            if (start < 0) { out.append(text, at, text.length()); break; }
            out.append(text, at, start).append(replacement);
            int close = lower.indexOf(which[1], start + which[0].length());
            if (close < 0) break;
            int end = which[1].endsWith("]") ? close + which[1].length() : lower.indexOf('>', close);
            at = end < 0 ? text.length() : which[1].endsWith("]") ? end : end + 1;
        }
        return out.toString();
    }

    /** Entities decoded once; unknown names stay as written. */
    static String decode(String text) {
        Matcher m = ENTITY.matcher(text);
        StringBuilder out = new StringBuilder();
        while (m.find()) {
            String e = m.group(1), value;
            if (e.startsWith("#")) {
                int cp;
                try {
                    cp = e.startsWith("#x") || e.startsWith("#X") ? Integer.parseInt(e.substring(2), 16) : Integer.parseInt(e.substring(1));
                } catch (NumberFormatException bad) { cp = -1; }
                value = Character.isValidCodePoint(cp) && !(cp >= 0xD800 && cp <= 0xDFFF) ? new String(Character.toChars(cp)) : "";
            } else value = NAMED.getOrDefault(e, m.group());
            m.appendReplacement(out, Matcher.quoteReplacement(value));
        }
        m.appendTail(out);
        return out.toString();
    }

    /**
     * Removes control characters (line breaks become \n), format characters (zero-width, bidirectional overrides and
     * isolates, BOM), private-use and unpaired surrogates; tabs and other spaces become one space.
     */
    static String clean(String text) {
        StringBuilder out = new StringBuilder(text.length());
        for (int i = 0; i < text.length(); ) {
            int cp = text.codePointAt(i);
            i += Character.charCount(cp);
            int type = Character.getType(cp);
            if (cp == '\n' || cp == '\r' || cp == 0x2028 || cp == 0x2029) out.append('\n');
            else if (cp == '\t' || Character.isSpaceChar(cp)) out.append(' ');
            else if (type == Character.CONTROL || type == Character.FORMAT || type == Character.PRIVATE_USE || type == Character.SURROGATE
                    || type == Character.UNASSIGNED) { /* dropped */ }
            else out.appendCodePoint(cp);
        }
        return out.toString().replaceAll(" *\n *", "\n").replaceAll("\n{3,}", "\n\n");
    }

    /** At most {@code max} characters, cut at the last space when there is one in the last fifth, with "…". */
    static String cut(String text, int max) {
        if (text.length() <= max) return text;
        if (max <= 1) return "";
        int end = max - 1;
        if (Character.isLowSurrogate(text.charAt(end))) end--;
        int space = text.lastIndexOf(' ', end);
        if (space > max * 4 / 5) end = space;
        return text.substring(0, end).stripTrailing() + "…";
    }
}
