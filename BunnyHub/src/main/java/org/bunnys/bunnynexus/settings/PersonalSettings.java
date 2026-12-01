package org.bunnys.bunnynexus.settings;

import net.dv8tion.jda.api.JDA;
import net.dv8tion.jda.api.entities.User;
import net.dv8tion.jda.api.utils.messages.MessageCreateData;
import org.bunnys.bunnynexus.freebies.FreebieSection;
import org.bunnys.bunnynexus.freebies.FreebieSystem;
import org.bunnys.handler.cards.Card;
import org.bunnys.utils.BunnyLog;
import org.bunnys.utils.FailureDiagnostics;

import java.time.Duration;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

/**
 * A user's own free-game DM alerts from the website (docs/WEBSITE_DESIGN.md section 4.1, rows 15 and 16): the same
 * {@link DmSettings} rules and wording as {@code /free-games dms}, plus "Send me a test DM". Only ever the caller's
 * own subscription. Each answer is empty while free-game alerts are starting.
 */
public interface PersonalSettings {
    Optional<DmSettings.Status> status(String userId);

    /** Subscribes, changes the sections, or (no sections) turns DMs off. A new subscription needs the consent DM to arrive. */
    Optional<SettingResult> setAlerts(String userId, Set<FreebieSection> sections);

    /** Sends a test DM; {@link SettingResult.Saved} when Discord took it. */
    Optional<SettingResult> testDm(String userId);

    String TEST_SENT = "Test DM sent. Check your DMs from BunnyNexus.";
    String TEST_REFUSED = "I couldn't DM you. Allow direct messages from server members (Privacy Settings for a server we share), "
            + "or join the support server or any server with BunnyNexus, then try again.";

    /** How long one Discord call of a DM may take (two of them, under the route's 25 s budget). */
    Duration DM_TIMEOUT = Duration.ofSeconds(10);

    static MessageCreateData testMessage() {
        return Card.builder().text("**This is a test DM from the BunnyNexus website.**")
                .text("Free-game DMs can reach you. You can turn them on or off on the website or with `/free-games dms`.").build().message();
    }

    static PersonalSettings live(Supplier<JDA> jda) {
        return new PersonalSettings() {
            boolean send(String userId, MessageCreateData data) {
                JDA j = jda.get();
                if (j == null) return false;
                try {
                    User user = j.retrieveUserById(userId).timeout(DM_TIMEOUT.toSeconds(), TimeUnit.SECONDS).complete();
                    user.openPrivateChannel().timeout(DM_TIMEOUT.toSeconds(), TimeUnit.SECONDS).complete()
                            .sendMessage(data).timeout(DM_TIMEOUT.toSeconds(), TimeUnit.SECONDS).complete();
                    return true;
                } catch (RuntimeException refused) {
                    BunnyLog.warning("[BotApi] DM not delivered | " + FailureDiagnostics.describe(refused));
                    return false;
                }
            }

            @Override public Optional<DmSettings.Status> status(String userId) {
                return FreebieSystem.current().map(f -> DmSettings.status(f.dms(), userId));
            }

            @Override public Optional<SettingResult> setAlerts(String userId, Set<FreebieSection> sections) {
                return FreebieSystem.current().map(f -> sections.isEmpty() ? DmSettings.unsubscribe(f.dms(), userId)
                        : DmSettings.subscribe(f.dms(), userId, sections, data -> send(userId, data)));
            }

            @Override public Optional<SettingResult> testDm(String userId) {
                return Optional.of(send(userId, testMessage()) ? new SettingResult.Saved(TEST_SENT, false) : new SettingResult.Refused(TEST_REFUSED));
            }
        };
    }
}
