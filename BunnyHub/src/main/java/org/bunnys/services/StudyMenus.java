package org.bunnys.services;

import org.bunnys.bunnynexus.timers.buttons.GPAPaginator;
import org.bunnys.bunnynexus.timers.services.PendingSessionManager;
import org.bunnys.bunnynexus.timers.buttons.SessionMenuManager;
import org.bunnys.bunnynexus.timers.services.TimerSessionService;
import org.bunnys.handler.BunnyHub;
import org.bunnys.handler.BunnyService;
import org.bunnys.handler.database.DB;
import org.bunnys.utils.BunnyLog;
import org.bunnys.utils.FailureDiagnostics;
import org.bson.Document;
import com.mongodb.client.model.Filters;
import com.mongodb.client.model.Projections;

import java.util.ArrayList;
import java.util.Collection;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.BiConsumer;

/** In-memory study menus (pending sessions and GPA pages) whose timers must stop with the bot. */
@SuppressWarnings("unused") // Discovered reflectively by BunnyServices.
public final class StudyMenus implements BunnyService {
    /** Long enough for the bot to have its servers, so the menus can be closed. */
    static final long RETIRE_AFTER_SECONDS = 120;
    private ScheduledExecutorService executor;

    @Override public String name() { return "study menus"; }

    /** Study timers are no longer public: sessions other people left running are ended and their time saved. */
    @Override public void start(BunnyHub client) {
        var mongo = client.getMongoManager();
        if (mongo == null || !mongo.isConnected()) return;
        executor = Executors.newSingleThreadScheduledExecutor(Thread.ofPlatform().name("StudyMenus").daemon().factory());
        executor.schedule(() -> {
            try {
                int ended = endOthers(client.getCommandRegistry().getDeveloperIds(), (userId, menu) -> {
                    if (client.getJDA() != null) SessionMenuManager.closeMenu(client.getJDA(), userId, menu[0], menu[1]);
                });
                if (ended > 0) BunnyLog.info("[Timers] Ended and saved " + ended + " running session(s); study timers are no longer public.");
            } catch (RuntimeException failure) {
                BunnyLog.warning("[Timers] Could not end the sessions left running | " + FailureDiagnostics.describe(failure));
            } finally {
                executor.shutdown();
            }
        }, RETIRE_AFTER_SECONDS, TimeUnit.SECONDS);
    }

    /** Everyone's running session but the developers'. Without developer ids nothing is touched. Returns how many ended. */
    static int endOthers(Collection<String> developers, BiConsumer<String, String[]> closeMenu) {
        if (developers.isEmpty()) return 0;
        int ended = 0;
        var running = DB.getCollection(Document.class, "TimerData").find(Filters.and(Filters.ne("sessionData.sessionStartTime", null),
                Filters.nin("account.userID", developers))).projection(Projections.include("account.userID")).into(new ArrayList<>());
        for (Document timer : running) {
            String userId = timer.get("account", Document.class).getString("userID");
            try {
                var menu = TimerSessionService.endUnattended(userId);
                if (menu.isEmpty()) continue;
                closeMenu.accept(userId, menu.get());
                ended++;
            } catch (RuntimeException failure) {
                // Left as it is; the next start tries again.
                BunnyLog.warning("[Timers] A running session could not be ended | " + FailureDiagnostics.describe(failure));
            }
        }
        return ended;
    }

    @Override public void shutdown() {
        if (executor != null) executor.shutdownNow();
        PendingSessionManager.shutdown();
        GPAPaginator.shutdown();
    }
}
