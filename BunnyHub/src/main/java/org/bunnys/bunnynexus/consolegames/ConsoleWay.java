package org.bunnys.bunnynexus.consolegames;

import org.bson.Document;

import java.time.Instant;
import java.time.LocalDate;
import java.util.*;

/**
 * One current way to play a console game, as its page lists it. Facts only, each with its own date:
 * <ul>
 *   <li>{@code free}: free to keep with the service (PS Plus Essential's monthly games), {@code day} the last day to claim;</li>
 *   <li>{@code subscription}: playable with the service (PS Plus Extra or Premium, Game Pass), {@code day} the day it
 *       leaves when known;</li>
 *   <li>{@code coming}: arriving in the service on {@code day};</li>
 *   <li>{@code trial}: free to try until {@code until} (Free Play Days), with the plan it needs when it needs one;</li>
 *   <li>{@code deal}: on sale, {@code saleCents} instead of {@code normalCents}, until {@code until} when the store says.</li>
 * </ul>
 */
public record ConsoleWay(Kind kind, Optional<Service> service, Optional<LocalDate> day, Optional<Instant> until,
                         long saleCents, long normalCents, int percentOff) {
    public ConsoleWay {
        Objects.requireNonNull(kind); Objects.requireNonNull(service); Objects.requireNonNull(day); Objects.requireNonNull(until);
    }

    public enum Kind {
        FREE("free"), SUBSCRIPTION("subscription"), COMING("coming"), TRIAL("trial"), DEAL("deal");
        public final String id;
        Kind(String id) { this.id = id; }
        static Optional<Kind> byId(String id) { return Arrays.stream(values()).filter(k -> k.id.equals(id)).findFirst(); }
    }

    /** {@code id}: {@code ps-plus-essential}, {@code ps-plus-extra}, {@code ps-plus-premium}, {@code game-pass}, {@code game-pass-ultimate}… */
    public record Service(String id, String label) {}

    public static final Service GAME_PASS = new Service("game-pass", "Game Pass");

    public static ConsoleWay free(Service service, Optional<LocalDate> until) {
        return new ConsoleWay(Kind.FREE, Optional.of(service), until, Optional.empty(), 0, 0, 0);
    }
    public static ConsoleWay subscription(Service service, Optional<LocalDate> leaving) {
        return new ConsoleWay(Kind.SUBSCRIPTION, Optional.of(service), leaving, Optional.empty(), 0, 0, 0);
    }
    public static ConsoleWay coming(Service service, Optional<LocalDate> on) {
        return new ConsoleWay(Kind.COMING, Optional.of(service), on, Optional.empty(), 0, 0, 0);
    }
    public static ConsoleWay trial(Optional<Service> plan, Instant until) {
        return new ConsoleWay(Kind.TRIAL, plan, Optional.empty(), Optional.of(until), 0, 0, 0);
    }
    public static ConsoleWay deal(long saleCents, long normalCents, int percentOff, Optional<Instant> until) {
        return new ConsoleWay(Kind.DEAL, Optional.empty(), Optional.empty(), until, saleCents, normalCents, percentOff);
    }

    /** The order a page lists them in: free first, then included, trial, coming, and the price last. */
    static final Comparator<ConsoleWay> ORDER = Comparator.comparing(ConsoleWay::kind, Comparator.comparingInt(k -> switch (k) {
        case FREE -> 0; case SUBSCRIPTION -> 1; case TRIAL -> 2; case COMING -> 3; case DEAL -> 4;
    })).thenComparing(w -> w.service().map(Service::id).orElse(""));

    Document write() {
        var d = new Document("kind", kind.id);
        service.ifPresent(s -> d.append("serviceId", s.id()).append("serviceLabel", s.label()));
        day.ifPresent(x -> d.append("day", x.toString()));
        until.ifPresent(x -> d.append("until", Date.from(x)));
        if (kind == Kind.DEAL) d.append("saleCents", saleCents).append("normalCents", normalCents).append("percentOff", percentOff);
        return d;
    }

    static Optional<ConsoleWay> read(Document d) {
        var kind = Kind.byId(d.getString("kind"));
        if (kind.isEmpty()) return Optional.empty();
        Optional<Service> service = d.getString("serviceId") == null ? Optional.empty()
                : Optional.of(new Service(d.getString("serviceId"), Objects.requireNonNullElse(d.getString("serviceLabel"), d.getString("serviceId"))));
        Optional<LocalDate> day;
        try { day = Optional.ofNullable(d.getString("day")).map(LocalDate::parse); }
        catch (RuntimeException bad) { day = Optional.empty(); }
        return Optional.of(new ConsoleWay(kind.get(), service, day, Optional.ofNullable(d.getDate("until")).map(Date::toInstant),
                number(d, "saleCents"), number(d, "normalCents"), (int) number(d, "percentOff")));
    }

    private static long number(Document d, String key) { return d.get(key) instanceof Number n ? n.longValue() : 0; }
}
