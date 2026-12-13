package org.bunnys.bunnynexus.freebies;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** The "not games" warning stays one short line, however many listings a feed has. */
class FreebieSetAsideTest {
    final List<String> logged = new ArrayList<>();
    Consumer<String> before;

    @BeforeEach void capture() {
        FreebieSetAside.forget();
        before = FreebieSetAside.log;
        FreebieSetAside.log = logged::add;
    }

    @AfterEach void restore() {
        FreebieSetAside.log = before;
        FreebieSetAside.forget();
    }

    static List<String> dlc(int from, int to) {
        return IntStream.range(from, to).mapToObj(i -> i + " (DLC)").toList();
    }

    @Test void ninetyListingsAreACountAndTheFirstFiveIds() {
        FreebieSetAside.otherKinds(dlc(1000, 1090));
        assertEquals(List.of("[Freebies] Set aside, no review card: GamerPower 90 listing(s) that are not games: "
                + "1000 (DLC), 1001 (DLC), 1002 (DLC), 1003 (DLC), 1004 (DLC) and 85 more"), logged);
    }

    @Test void eachListingIsLoggedOnceAndOnlyNewOnesLater() {
        FreebieSetAside.otherKinds(dlc(1000, 1090));
        FreebieSetAside.otherKinds(dlc(1000, 1090));
        assertEquals(1, logged.size(), "the same feed again says nothing");
        FreebieSetAside.otherKinds(dlc(1000, 1092));
        assertEquals("[Freebies] Set aside, no review card: GamerPower 2 listing(s) that are not games: 1090 (DLC), 1091 (DLC)", logged.get(1));
    }

    @Test void fiveOrFewerAreAllNamed() {
        FreebieSetAside.otherKinds(dlc(1, 6));
        assertEquals("[Freebies] Set aside, no review card: GamerPower 5 listing(s) that are not games: 1 (DLC), 2 (DLC), 3 (DLC), 4 (DLC), 5 (DLC)", logged.get(0));
    }
}
