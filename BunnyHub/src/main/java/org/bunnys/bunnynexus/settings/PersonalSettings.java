package org.bunnys.bunnynexus.settings;

import net.dv8tion.jda.api.JDA;
import net.dv8tion.jda.api.utils.messages.MessageCreateData;
import org.bunnys.bunnynexus.freebies.FreebieDmDelivery;
import org.bunnys.bunnynexus.freebies.FreebieDmGate;
import org.bunnys.bunnynexus.freebies.FreebieDmService;
import org.bunnys.bunnynexus.freebies.FreebieSection;
import org.bunnys.bunnynexus.freebies.FreebieSystem;
import org.bunnys.handler.cards.Card;

import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;

/**
 * A user's own free-game DM alerts from the website (docs/WEBSITE_DESIGN.md section 4.1, rows 15 and 16): the same
 * {@link DmSettings} rules and wording as {@code /free-games dms}, plus "Send me a test DM". Only ever the caller's
 * own subscription. Each answer is empty while free-game alerts are starting.
 */
public interface PersonalSettings {
    Optional<FreebieDmService.Status> status(String userId);

    /** Subscribes or changes the sections, if the DMs are still what {@code version} says. */
    Optional<DmSettings.Answer> setAlerts(String userId, String version, Set<FreebieSection> sections);

    /** As above, with the extra alerts ({@code null} keeps the ones already chosen). */
    default Optional<DmSettings.Answer> setAlerts(String userId, String version, Set<FreebieSection> sections,
                                                  Set<org.bunnys.bunnynexus.freebies.FreebieDmNews.Extra> extras) {
        return setAlerts(userId, version, sections);
    }

    /** Turns DMs off. Needs no turn of the person's: it waits for nothing else of theirs. */
    Optional<DmSettings.TurnedOff> turnOff(String userId);

    /** What a test DM asked for now belongs to ({@link FreebieDmGate#round}); taken when the request arrives. */
    String round(String userId);

    /** Sends a test DM; {@link DmSettings.Outcome#DONE} only when Discord took it. */
    Optional<DmSettings.Answer> testDm(String userId, String round);

    static MessageCreateData testMessage() {
        return Card.builder().text("**This is a test DM from the BunnyNexus website.**")
                .text("Free-game DMs can reach you. You can turn them on or off on the website or with `/free-games dms`.").build().message();
    }

    static PersonalSettings live(Supplier<JDA> jda) { return live(jda, FreebieDmGate.PROCESS, () -> FreebieSystem.current().map(FreebieSystem::dms)); }

    static PersonalSettings live(Supplier<JDA> jda, FreebieDmGate gate, Supplier<Optional<FreebieDmService>> dms) {
        return new PersonalSettings() {
            @Override public Optional<FreebieDmService.Status> status(String userId) { return dms.get().map(d -> d.status(userId)); }

            @Override public Optional<DmSettings.Answer> setAlerts(String userId, String version, Set<FreebieSection> sections) {
                return setAlerts(userId, version, sections, null);
            }

            @Override public Optional<DmSettings.Answer> setAlerts(String userId, String version, Set<FreebieSection> sections,
                                                                   Set<org.bunnys.bunnynexus.freebies.FreebieDmNews.Extra> extras) {
                JDA j = jda.get();
                if (j == null) return Optional.empty();
                return dms.get().map(d -> DmSettings.subscribe(d, userId, version, sections, extras,
                        (data, ticket) -> FreebieDmDelivery.send(j, userId, data, ticket)));
            }

            @Override public Optional<DmSettings.TurnedOff> turnOff(String userId) { return dms.get().map(d -> DmSettings.unsubscribe(d, userId)); }

            @Override public String round(String userId) { return gate.round(userId); }

            @Override public Optional<DmSettings.Answer> testDm(String userId, String round) {
                JDA j = jda.get();
                var service = dms.get();
                if (j == null || service.isEmpty()) return Optional.empty();
                if (!service.get().enabled()) return Optional.of(DmSettings.answer(FreebieDmService.Subscribed.DISABLED, Set.of()));
                try (var ticket = gate.test(userId, round, service.get()::enabled)) {
                    return Optional.of(DmSettings.tested(ticket.ended() ? FreebieDmDelivery.Delivery.STOPPED
                            : FreebieDmDelivery.send(j, userId, testMessage(), ticket)));
                }
            }
        };
    }
}
