package org.bunnys.bunnynexus.details;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class GameTitlesTest {
    @Test void dropsTrademarkAndRegisteredMarks() {
        assertEquals("Battlefield 6", GameTitles.plain("Battlefield™ 6"));
        assertEquals("MySims Kingdom", GameTitles.plain("MySims™ Kingdom"));
        assertEquals("A Game About Digging A Hole", GameTitles.plain("A Game About Digging A Hole™"));
        assertEquals("Train Sim World 7: Standard Edition", GameTitles.plain("Train Sim World® 7: Standard Edition"));
        assertEquals("Tom Clancy's The Division", GameTitles.plain("Tom Clancy's® The Division®"));
        assertEquals("Grabbed by the Ghoulies", GameTitles.plain("Grabbed by the Ghoulies (TM)"));
    }

    @Test void leavesEverythingElse() {
        assertEquals("Symphonia 𝄞", GameTitles.plain("Symphonia 𝄞"));
        assertEquals("Observer (System Redux)", GameTitles.plain("Observer (System Redux)"));
        assertEquals("R.B.I. Baseball (R)evolution", GameTitles.plain("R.B.I. Baseball (R)evolution"));
        assertNull(GameTitles.plain(null));
        assertEquals("™", GameTitles.plain("™"), "never empties a title");
    }
}
