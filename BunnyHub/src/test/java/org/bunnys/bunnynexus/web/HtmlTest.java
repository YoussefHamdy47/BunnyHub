package org.bunnys.bunnynexus.web;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;

import static org.bunnys.bunnynexus.web.Html.*;
import static org.junit.jupiter.api.Assertions.*;

/** Section 8.4 and 13: hostile feed data comes out escaped, hostile URLs are dropped. */
class HtmlTest {
    static final List<String> HOSTILE_TEXT = List.of(
            "<script>alert(1)</script>",
            "\"><img src=x onerror=alert(1)>",
            "'><svg onload=alert(1)>",
            "</title><script>alert(1)</script>",
            "javascript:alert(1)",
            "&lt;already escaped&gt; & raw",
            "Admin‮gnp.exe",
            "zero​width⁠joiner﻿bom",
            "isolate⁦evil⁩",
            "bell\u0007null\u0000",
            "lone \uD800 surrogate");

    static final List<String> HOSTILE_URLS = List.of(
            "javascript:alert(1)", "JaVaScRiPt:alert(1)", " javascript:alert(1)", "java\tscript:alert(1)",
            "data:text/html;base64,PHNjcmlwdD5hbGVydCgxKTwvc2NyaXB0Pg==", "vbscript:msgbox(1)",
            "http://example.com/plain", "//evil.example.com/x", "/\\evil.example.com", "https:evil", "https://", "https:///path",
            "https://user:pass@example.com/", "https://example.com/\"onmouseover=\"alert(1)", "https://example.com/<x>",
            "relative/path", "ftp://example.com/", "https://exa mple.com/", "‮https://example.com", "");

    @Test void hostileTextIsEscaped() {
        for (String hostile : HOSTILE_TEXT) {
            String out = render(el("p").add(text(hostile)));
            String inner = out.substring(3, out.length() - 4);
            assertFalse(inner.contains("<"), hostile + " -> " + out);
            assertFalse(inner.contains(">"), hostile + " -> " + out);
            assertFalse(inner.contains("\""), hostile + " -> " + out);
            assertFalse(inner.contains("'"), hostile + " -> " + out);
            for (char bad : new char[]{'‮', '​', '⁠', '﻿', '⁦', '⁩', '\u0007', '\u0000'})
                assertEquals(-1, inner.indexOf(bad), "invisible or direction character kept in " + hostile);
        }
        assertEquals("&lt;script&gt;alert(1)&lt;/script&gt;", render(text("<script>alert(1)</script>")));
        assertEquals("&amp;lt;already escaped&amp;gt; &amp; raw", render(text("&lt;already escaped&gt; & raw")));
        assertEquals("lone � surrogate", render(text("lone \uD800 surrogate")));
        assertEquals("family 👨‍👩‍👧", render(text("family 👨‍👩‍👧")), "joiners in emoji survive");
    }

    @Test void hostileAttributeValuesStayInsideTheirQuotes() {
        for (String hostile : HOSTILE_TEXT) {
            String out = render(el("img").attr("alt", hostile));
            assertTrue(out.startsWith("<img alt=\""), out);
            assertEquals(2, out.chars().filter(c -> c == '"').count(), "only the attribute's own quotes: " + out);
            assertFalse(out.substring(1).contains("<"), out);
        }
    }

    @Test void dangerousAttributeNamesAreRefused() {
        for (String name : List.of("onclick", "onerror", "onload", "style", "href", "src", "srcset", "action", "formaction", "srcdoc",
                "http-equiv", "xlink:href", "poster", "ping", "Onclick", "on-x", "a b", "x\"y", ""))
            assertThrows(IllegalArgumentException.class, () -> el("a").attr(name, "x"), name);
        assertThrows(IllegalArgumentException.class, () -> el("a").attr("title", url("/x").orElseThrow()), "URLs only in href, src, content");
        assertThrows(IllegalArgumentException.class, () -> el("iframe"));
        assertThrows(IllegalArgumentException.class, () -> el("style"));
        assertThrows(IllegalArgumentException.class, () -> el("form"), "the public host has no forms");
        assertThrows(IllegalStateException.class, () -> render(el("script").text("alert(1)")), "no inline script");
    }

    @Test void hostileUrlsAreDropped() {
        for (String hostile : HOSTILE_URLS) assertTrue(url(hostile).isEmpty(), hostile);
        assertTrue(url((URI) null).isEmpty());
        assertTrue(url(URI.create("javascript:alert(1)")).isEmpty());
        assertTrue(url(URI.create("data:image/png;base64,AAAA")).isEmpty());
        assertTrue(url(URI.create("relative")).isEmpty());
    }

    @Test void httpsAndOwnPathsAreKept() {
        assertEquals("https://store.example.com/app/1?a=1&b=2", url("https://store.example.com/app/1?a=1&b=2").orElseThrow().value());
        assertEquals("<a href=\"https://store.example.com/app/1?a=1&amp;b=2\">x</a>",
                render(el("a").attr("href", url("https://store.example.com/app/1?a=1&b=2").orElseThrow()).text("x")));
        assertEquals("/free-games/steam", url("/free-games/steam").orElseThrow().value());
        assertEquals("https://xn--bcher-kva.example/", url(URI.create("https://xn--bcher-kva.example/")).orElseThrow().value());
        assertEquals("https://example.com/%C3%A9", url(URI.create("https://example.com/%C3%A9")).orElseThrow().value());
    }

    @Test void longTitlesAreEscapedAndCanBeShortened() {
        String huge = "<b>".repeat(3_334);
        String out = render(text(huge));
        assertFalse(out.contains("<"));
        assertEquals(10_002 / 3 * "&lt;b&gt;".length(), out.length());
        String cut = render(text("A".repeat(10_000), 200));
        assertEquals(200, cut.codePointCount(0, cut.length()));
        assertTrue(cut.endsWith("…"));
        assertEquals("😀😀…", Html.shorten("😀😀😀😀", 3), "never splits a surrogate pair");
    }

    @Test void documentsStartWithTheDoctype() {
        assertTrue(document(el("html")).startsWith("<!doctype html><html>"));
    }

    /** Section 8.4: raw markup exists only as constants in Html itself. */
    @Test void rawHasNoCallersOutsideHtml() throws IOException {
        Path root = Path.of("src/main/java");
        assertTrue(Files.isDirectory(root), "run from the project root");
        try (Stream<Path> files = Files.walk(root)) {
            List<Path> offenders = files.filter(p -> p.toString().endsWith(".java"))
                    .filter(p -> !p.getFileName().toString().equals("Html.java"))
                    .filter(p -> {
                        try {
                            String s = Files.readString(p);
                            return s.contains("Html.raw(") || (s.contains("import static org.bunnys.bunnynexus.web.Html.") && s.matches("(?s).*[^A-Za-z_.]raw\\(.*"));
                        } catch (IOException e) {
                            throw new AssertionError(e);
                        }
                    }).toList();
            assertEquals(List.of(), offenders);
        }
    }
}
