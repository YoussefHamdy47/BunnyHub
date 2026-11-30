package org.bunnys.bunnynexus.details;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** Section 6.6 cleaning, against hostile input. */
class DetailsTextTest {
    private static String all(List<String> paragraphs) { return String.join("\n", paragraphs); }

    @Test void steamBbcodeBecomesPlainParagraphs() {
        var p = DetailsText.paragraphs("[img src=\"{STEAM_APP_IMAGE}/x.png\"][/img]\r\n[b]Hades[/b] is a [i]god-like[/i] crawler.\r\n\r\n"
                + "[h2]BATTLE OUT OF HELL[/h2]\r\n[list][*]Fast action[/*][*]Rich story[/*][/list][p]Last &amp; best[/p]", 4000);
        assertEquals(List.of("Hades is a god-like crawler.", "BATTLE OUT OF HELL", "• Fast action", "• Rich story", "Last & best"), p);
    }

    @Test void scriptsIframesStylesAndTheirContentAreGone() {
        String html = "<p>Before</p><script>alert('x')</script><SCRIPT type=x>steal()</SCRIPT ><iframe src=\"https://evil\">inside</iframe>"
                + "<style>body{display:none}</style><object data=x>obj</object><!-- <b>hidden</b> --><p onclick=\"evil()\">After</p>";
        String text = all(DetailsText.paragraphs(html, 4000));
        assertEquals("Before\nAfter", text);
        for (String bad : List.of("alert", "steal", "inside", "display", "obj", "hidden", "onclick", "evil", "<", ">"))
            assertFalse(text.contains(bad), bad + " in " + text);
    }

    @Test void linksAndAttributesAreDroppedButTheirTextStays() {
        String text = all(DetailsText.paragraphs("Play <a href=\"javascript:alert(1)\" title=\"x\">now</a> or [url=javascript:alert(1)]here[/url].", 4000));
        assertEquals("Play now or here.", text);
        assertFalse(text.contains("javascript"));
    }

    @Test void entitiesAreDecodedOnceAfterTagsSoTheyNeverBecomeMarkup() {
        String text = all(DetailsText.paragraphs("&lt;script&gt;alert(1)&lt;/script&gt; &amp;lt;b&amp;gt; &#60;img&#62; &#x3C;i&#x3E; &#0; &#xD800; &bogus;", 4000));
        assertEquals("<script>alert(1)</script> &lt;b&gt; <img> <i> &bogus;", text, "visible text, decoded exactly once");
    }

    @Test void invisibleAndDirectionCharactersAreRemoved() {
        String text = DetailsText.line("Ga​me‮ evil⁦ \u0000\u0007name﻿ done", 300);
        assertEquals("Game evil name done", text);
    }

    @Test void limitsCutOnAWordBoundary() {
        String longLine = "word ".repeat(200);
        String cut = DetailsText.line(longLine, GameDetails.MAX_SHORT);
        assertTrue(cut.length() <= GameDetails.MAX_SHORT, String.valueOf(cut.length()));
        assertTrue(cut.endsWith("word…"), cut);
        var paragraphs = DetailsText.paragraphs(("para " + "x".repeat(300) + "\n").repeat(40), GameDetails.MAX_ABOUT);
        assertTrue(paragraphs.stream().mapToInt(String::length).sum() <= GameDetails.MAX_ABOUT);
    }

    @Test void aOneMegabyteHostileDescriptionIsFastAndBounded() {
        String hostile = "<script>".repeat(70_000) + "[img ".repeat(30_000) + "<a ".repeat(50_000) + "&amp;".repeat(50_000);
        assertTrue(hostile.length() > 1_000_000);
        long t0 = System.nanoTime();
        var p = DetailsText.paragraphs(hostile, GameDetails.MAX_ABOUT);
        String line = DetailsText.line(hostile, GameDetails.MAX_SHORT);
        long ms = (System.nanoTime() - t0) / 1_000_000;
        assertTrue(ms < 2_000, "took " + ms + " ms");
        assertTrue(p.stream().mapToInt(String::length).sum() <= GameDetails.MAX_ABOUT);
        assertTrue(line.length() <= GameDetails.MAX_SHORT);
        String big = ("Long paragraph text. ".repeat(60) + "\n").repeat(1_000);
        assertTrue(big.length() > 1_000_000);
        t0 = System.nanoTime();
        assertTrue(DetailsText.paragraphs(big, GameDetails.MAX_ABOUT).stream().mapToInt(String::length).sum() <= GameDetails.MAX_ABOUT);
        assertTrue((System.nanoTime() - t0) / 1_000_000 < 2_000);
    }

    @Test void anUnclosedScriptTakesTheRestWithIt() {
        assertEquals(List.of("Visible"), DetailsText.paragraphs("Visible<script>never closed... secret()", 4000));
    }
}
