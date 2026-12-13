package org.bunnys.bunnynexus.deals;

import org.junit.jupiter.api.Test;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

/** Each console's deals ping its own role; the PC launchers share one. */
class DealPingRolesTest {
    static final String PC = "500000000000000001", PS = "500000000000000002", XBOX = "500000000000000003";
    final DealRepository.Ping ping = new DealRepository.Ping(Optional.of(PC), Set.of(), 24, Map.of(DealStore.PLAYSTATION, PS, DealStore.XBOX, XBOX));

    @Test void eachNewDealPingsItsLaunchersRoleOnce() {
        assertEquals(List.of(PS), ping.roles(List.of(DealFixtures.deal("1", DealStore.PLAYSTATION, 999, 1999))));
        assertEquals(List.of(PC, PS), ping.roles(List.of(DealFixtures.deal("1", DealStore.STEAM, 999, 1999),
                DealFixtures.deal("2", DealStore.GOG, 999, 1999), DealFixtures.deal("3", DealStore.PLAYSTATION, 999, 1999))));
        assertEquals(List.of(), ping.roles(List.of(DealFixtures.deal("1", DealStore.NINTENDO, 999, 1999))), "no Nintendo role: no ping");
    }

    @Test void launchersLeftOutNeverPing() {
        var some = new DealRepository.Ping(Optional.of(PC), Set.of(DealStore.STEAM), 24, Map.of(DealStore.PLAYSTATION, PS));
        assertEquals(List.of(), some.roles(List.of(DealFixtures.deal("1", DealStore.PLAYSTATION, 999, 1999))));
    }

    @Test void theOldOneRoleSetupStillPingsEverything() {
        var old = new DealRepository.Ping(Optional.of(PC), Set.of(), 24);
        assertEquals(List.of(PC), old.roles(List.of(DealFixtures.deal("1", DealStore.XBOX, 999, 1999), DealFixtures.deal("2", DealStore.STEAM, 999, 1999))));
    }

    @Test void theButtonGivesThePcRoleElseAConsoleOne() {
        assertEquals(Optional.of(PC), ping.buttonRole());
        assertEquals(Optional.of(PS), new DealRepository.Ping(Optional.empty(), Set.of(), 24, Map.of(DealStore.PLAYSTATION, PS)).buttonRole());
        assertEquals(Optional.empty(), DealRepository.Ping.NONE.buttonRole());
    }
}
