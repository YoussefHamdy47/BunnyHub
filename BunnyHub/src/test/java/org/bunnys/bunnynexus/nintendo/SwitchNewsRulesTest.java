package org.bunnys.bunnynexus.nintendo;

import org.bunnys.bunnynexus.nintendo.SwitchNewsRules.Type;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;

/** Our titles from facts only: types, names, dates, blanks, and never "free" where it isn't. Headlines here are made up. */
class SwitchNewsRulesTest {
    static final Instant NOW = Instant.parse("2026-12-05T12:00:00Z");
    static final String DESCRIPTION = "Our writer thinks this is a wonderful surprise for everyone this weekend.";

    SwitchNewsRules.Match match(String headline, String description) {
        return SwitchNewsRules.match(headline, description, "/news/2026/12/x", NOW.minusSeconds(3600), NOW).orElseThrow();
    }

    @Test void switchOnlineAdditionsNameTheGames() {
        var m = match("Kirby's Dream Land And Wario Land Join Switch Online's Game Boy Library", DESCRIPTION);
        assertEquals(Type.NSO, m.type());
        assertEquals(List.of("Kirby's Dream Land", "Wario Land"), m.games());
        assertEquals("Switch Online adds Kirby's Dream Land and Wario Land", m.title());
        assertEquals("With Switch Online", m.label());
        assertTrue(m.complete());
        assertEquals(NOW.minusSeconds(3600).plus(Type.NSO.keep), m.expiresAt());
    }

    @Test void aCountIsNotANameSoTheOwnerFillsTheBlank() {
        var m = match("Nintendo Switch Online Adds Three Game Boy Classics", DESCRIPTION);
        assertEquals(Type.NSO, m.type());
        assertEquals(List.of(), m.games());
        assertEquals("Switch Online adds {games}", m.title());
        assertFalse(m.complete());
    }

    @Test void aTrialSaysUntilWhenAndIsNeverFree() {
        var m = match("Mario Strikers Is The Next Switch Online Game Trial", "Play it for free until 12th December.");
        assertEquals(Type.TRIAL, m.type());
        assertEquals(Optional.of(LocalDate.parse("2026-12-12")), m.until());
        assertEquals("Mario Strikers: try it with Switch Online until Sat 12 Dec", m.title());
        assertEquals("Try until Sat 12 Dec", m.label());
        assertEquals(Instant.parse("2026-12-13T00:00:00Z"), m.expiresAt());
        assertFalse(m.title().toLowerCase().contains("free"), "the article said free; we never do for a trial");
    }

    @Test void freeToPlayAndDemos() {
        var f2p = match("Starfall Arena Shadow Drops On Switch As A Free-To-Play Game", DESCRIPTION);
        assertEquals(Type.F2P, f2p.type());
        assertEquals("Starfall Arena: free to play", f2p.title());
        var demo = match("Hollow Peaks Demo Is Out Now On Switch", DESCRIPTION);
        assertEquals(Type.DEMO, demo.type());
        assertEquals("Hollow Peaks: free demo out now", demo.title());
        assertEquals("Free demo", demo.label());
    }

    @Test void aSaleUsesItsNameAndEndDate() {
        var m = match("Nintendo Kicks Off 'Winter Wonders' eShop Sale, Ends 20th December", DESCRIPTION);
        assertEquals(Type.SALE, m.type());
        assertEquals("Winter Wonders: eShop sale until Sun 20 Dec", m.title());
        assertEquals("eShop sale until Sun 20 Dec", m.label());
    }

    @Test void otherNewsIsIgnored() {
        assertTrue(SwitchNewsRules.match("Review: Starfall Arena", DESCRIPTION, "/reviews/x", NOW, NOW).isEmpty());
        assertTrue(SwitchNewsRules.match("Switch 2 Sales Pass 20 Million", DESCRIPTION, "/news/x", NOW, NOW).isEmpty());
    }

    @Test void nothingFromTheirTextEndsUpInOurs() {
        for (String headline : List.of("Kirby's Dream Land And Wario Land Join Switch Online's Game Boy Library",
                "Mario Strikers Is The Next Switch Online Game Trial", "Hollow Peaks Demo Is Out Now On Switch")) {
            var m = match(headline, DESCRIPTION + " Ends 19th December.");
            assertFalse(m.title().contains("wonderful") || m.label().contains("wonderful"));
            assertNotEquals(headline, m.title());
        }
    }

    @Test void theOwnersTextIsChecked() {
        assertEquals(Optional.of("Don't call this free: it needs Switch Online."),
                SwitchNewsRules.problem(Type.NSO, "Free classics with Switch Online", "With Switch Online", Optional.empty()));
        assertTrue(SwitchNewsRules.problem(Type.TRIAL, "Mario Strikers: try it", "Free until Sat", Optional.of(LocalDate.parse("2026-12-12"))).isPresent());
        assertTrue(SwitchNewsRules.problem(Type.SALE, "Winter: free games sale", "eShop sale", Optional.empty()).isPresent());
        assertEquals(Optional.of("Give the date the trial ends."),
                SwitchNewsRules.problem(Type.TRIAL, "Mario Strikers: try it with Switch Online", "Try it now", Optional.empty()));
        assertTrue(SwitchNewsRules.problem(Type.NSO, "Switch Online adds {games}", "With Switch Online", Optional.empty()).isPresent());
        assertTrue(SwitchNewsRules.problem(Type.DEMO, "A demo", "x".repeat(41), Optional.empty()).isPresent());
        assertEquals(Optional.empty(), SwitchNewsRules.problem(Type.F2P, "Starfall Arena: free to play", "Free to play", Optional.empty()));
    }

    @Test void onlyFixedPatternTypesCouldEverPostThemselves() {
        assertFalse(Type.NSO.reviewOnly());
        for (Type t : List.of(Type.TRIAL, Type.SALE, Type.F2P, Type.DEMO)) assertTrue(t.reviewOnly(), t.id);
        assertTrue(Type.NSO.neverFree() && Type.TRIAL.neverFree() && Type.SALE.neverFree());
    }

    @Test void offByDefault() {
        assertFalse(SwitchNewsSystem.enabled(k -> null));
        assertFalse(SwitchNewsSystem.enabled(k -> ""));
        assertFalse(SwitchNewsSystem.enabled(k -> "yes"));
        assertFalse(SwitchNewsSystem.enabled(k -> "1"));
        assertTrue(SwitchNewsSystem.enabled(k -> SwitchNewsSystem.ENABLED_KEY.equals(k) ? "true" : null));
        assertFalse(SwitchNewsSystem.running());
        assertEquals(List.of(), SwitchNewsSystem.current(NOW));
        assertEquals(SwitchNewsSystem.off(), SwitchNewsSystem.setAuto("nso", true));
    }
}
