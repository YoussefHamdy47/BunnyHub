package org.bunnys.bunnynexus.freebies;

import net.dv8tion.jda.api.JDA;
import net.dv8tion.jda.api.exceptions.ErrorResponseException;
import net.dv8tion.jda.api.requests.ErrorResponse;
import net.dv8tion.jda.api.utils.messages.MessageCreateData;
import org.bunnys.utils.BunnyLog;
import org.bunnys.utils.FailureDiagnostics;
import java.time.Duration;
import java.util.concurrent.TimeUnit;

/** One DM sent while somebody waits for the answer: the consent DM and the test DM. */
public final class FreebieDmDelivery {
    private FreebieDmDelivery() {}

    /**
     * What Discord said. {@code UNKNOWN}: no clear answer, so it may have arrived; never sent again on its own.
     * {@code STOPPED}: never sent, DMs were turned off first. {@code DISABLED}: never sent, DMs are off for everyone.
     */
    public enum Delivery { SENT, CLOSED, NO_SHARED_SERVER, UNKNOWN, STOPPED, DISABLED }

    /** How a consent DM is sent. */
    @FunctionalInterface public interface Consent { Delivery send(MessageCreateData data, FreebieDmGate.Ticket ticket); }

    /** How long one Discord call may take (two of them, under the route's 25 s budget). */
    static final Duration TIMEOUT = Duration.ofSeconds(10);

    /** Blocking. The caller opened {@code ticket} and closes it. */
    public static Delivery send(JDA jda, String userId, MessageCreateData data, FreebieDmGate.Ticket ticket) {
        try {
            var channel = jda.openPrivateChannelById(userId).timeout(TIMEOUT.toSeconds(), TimeUnit.SECONDS).complete();
            // One nonce for the whole send: Discord drops the copy when JDA retries a server error that had gone through.
            channel.sendMessage(data).setNonce(FreebieDmGate.random().substring(0, 24)).setCheck(ticket::pass).timeout(TIMEOUT.toSeconds(), TimeUnit.SECONDS).complete();
            return Delivery.SENT;
        } catch (RuntimeException failure) {
            if (failure instanceof java.util.concurrent.CancellationException && ticket.ended()) {
                ticket.unanswered(); // An attempt before the one that was stopped, if there was one.
                return Delivery.STOPPED;
            }
            if (failure instanceof java.util.concurrent.CancellationException && ticket.disabled()) {
                // An attempt before this one may have arrived.
                ticket.unanswered();
                return ticket.left() ? Delivery.UNKNOWN : Delivery.DISABLED;
            }
            BunnyLog.warning("[Freebies] DM not confirmed | " + FailureDiagnostics.describe(failure));
            if (!answered(failure)) ticket.unanswered();
            return refusal(failure);
        }
    }

    /** Discord itself said no (4xx); anything else may have been accepted. */
    static boolean answered(Throwable failure) {
        Throwable cause = failure;
        while (!(cause instanceof ErrorResponseException) && cause.getCause() != null && cause.getCause() != cause) cause = cause.getCause();
        return cause instanceof ErrorResponseException r && !r.isServerError() && r.getErrorCode() != 0;
    }

    static Delivery refusal(Throwable failure) {
        Throwable cause = failure;
        while (!(cause instanceof ErrorResponseException) && cause.getCause() != null && cause.getCause() != cause) cause = cause.getCause();
        if (cause instanceof ErrorResponseException r) {
            if (r.getErrorResponse() == ErrorResponse.CANNOT_SEND_TO_USER) return Delivery.CLOSED;
            if (r.getErrorResponse() == ErrorResponse.NO_MUTUAL_GUILDS) return Delivery.NO_SHARED_SERVER;
        }
        return Delivery.UNKNOWN;
    }
}
