package org.bunnys.bunnynexus.timers;

import com.mongodb.client.model.Filters;
import net.dv8tion.jda.api.JDA;
import org.bunnys.bunnynexus.accounts.UserData;
import org.bunnys.bunnynexus.timers.buttons.GPAPaginator;
import org.bunnys.bunnynexus.timers.buttons.SessionMenuManager;
import org.bunnys.bunnynexus.timers.services.PendingSessionManager;
import org.bunnys.database.models.timers.TimerData;
import org.bunnys.handler.database.DB;

import java.util.function.Supplier;

/** One person's study menus, in memory and in Discord, closed when they delete their data. */
public final class TimerMenus {
    private TimerMenus() {}

    public static UserData.Local local(Supplier<JDA> jda) {
        return userId -> {
            TimerData timer = DB.findOne(TimerData.class, "TimerData", Filters.eq("account.userID", userId));
            PendingSessionManager.cancelPendingSession(userId);
            GPAPaginator.forget(userId);
            return () -> {
                var session = timer == null ? null : timer.getSessionData();
                JDA discord = jda.get();
                // A running session's card keeps its text, with its buttons off.
                if (session != null && discord != null) SessionMenuManager.closeMenu(discord, userId, session.getChannelID(), session.getMessageID());
            };
        };
    }
}
