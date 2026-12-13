package org.bunnys.bunnynexus.freebies;

import org.bunnys.bunnynexus.freebies.FreebieDmDelivery.Delivery;
import net.dv8tion.jda.api.utils.messages.MessageCreateData;
import java.util.*;
import java.util.function.Predicate;

/** Short ways to set up DM subscribers and jobs. */
final class DmTests {
    private DmTests() {}

    static FreebieDmSubscribers.Follower follower(String user) { return new FreebieDmSubscribers.Follower(user, "since:"); }
    static List<FreebieDmSubscribers.Follower> followers(String... users) { return Arrays.stream(users).map(DmTests::follower).toList(); }
    static List<FreebieDmSubscribers.Follower> followers(List<String> users) { return users.stream().map(DmTests::follower).toList(); }

    /** Subscribes or edits from what is there now; {@code consent} true: Discord took the DM, false: DMs closed. */
    static FreebieDmService.Subscribed subscribe(FreebieDmService dms, String user, Set<FreebieSection> sections, Predicate<MessageCreateData> consent) {
        return dms.subscribe(user, dms.version(user), sections, (m, ticket) -> consent.test(m) ? Delivery.SENT : Delivery.CLOSED);
    }

    static FreebieDmSubscribers.Row row(String user, FreebieSection... sections) {
        return new FreebieDmSubscribers.Row(user, true, new HashSet<>(List.of(sections)), "sub-" + user, "rev", null, null, null, null, null);
    }

    static FreebieDmJobs.Job job(String offer, String user, int attempts, boolean verifyFirst, boolean counted) {
        return new FreebieDmJobs.Job(FreebieDm.jobId(offer, user), offer, user, attempts, verifyFirst, counted, null, "token", "sub-" + user, null);
    }
}
