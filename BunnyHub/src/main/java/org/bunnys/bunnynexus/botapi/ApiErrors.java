package org.bunnys.bunnynexus.botapi;

/**
 * Every error the Bot API sends (docs/WEBSITE_DESIGN.md section 5.3): one shape, {@code {"error":"<code>","message":"<text>"}},
 * plus {@code retryAfter} on a 429. Signature failures are the exception: a bare 401 with no body.
 */
public final class ApiErrors {
    private ApiErrors() {}

    /** The error body. */
    public record Error(String error, String message) {}
    /** The 429 body. */
    public record Limited(String error, String message, long retryAfter) {}

    /** Section 5.3: how long a busy caller should wait before trying again. */
    public static final int BUSY_RETRY_SECONDS = 5;

    public static ApiResponse of(int status, String code, String message) {
        return ApiResponse.json(status, Json.bytes(new Error(code, message)));
    }

    /** Bad input; {@code message} names the field. */
    public static ApiResponse badRequest(String message) { return of(400, "bad_request", message); }

    /** A signature problem: nothing about why (it is logged instead). */
    public static ApiResponse unsigned() { return ApiResponse.empty(401); }

    public static ApiResponse notFound() { return of(404, "not_found", "There is nothing at this address."); }

    /** Section 5.3: session missing, malformed, expired or logged out. */
    public static ApiResponse noSession() { return of(401, "no_session", "Log in again."); }

    public static ApiResponse forbidden(String message) { return of(403, "forbidden", message); }

    /** Discord could not be asked right now (section 5.3). */
    public static ApiResponse discordUnavailable(String message, long retryAfter) {
        return of(503, "discord_unavailable", message).header("Retry-After", String.valueOf(Math.max(1, retryAfter)));
    }

    public static ApiResponse methodNotAllowed(String allow) {
        return of(405, "method_not_allowed", "That method is not allowed here.").header("Allow", allow);
    }

    public static ApiResponse limited(long retryAfter) {
        return ApiResponse.json(429, Json.bytes(new Limited("rate_limited", "Too many requests. Try again in " + retryAfter + " s.", retryAfter)))
                .header("Retry-After", String.valueOf(retryAfter));
    }

    public static ApiResponse busy(String message) {
        return of(503, "busy", message).header("Retry-After", String.valueOf(BUSY_RETRY_SECONDS));
    }

    /** Section 11.2: {@code BOT_API_WRITES=false}. */
    public static ApiResponse writesOff() {
        return of(503, "writes_off", "Changes are paused for maintenance. Your settings are safe; try again later.");
    }

    /** Section 5.3: the database didn't answer in time (audit finding 2); sessions and writes wait, public reads don't. */
    public static ApiResponse unavailable() {
        return of(503, "unavailable", "We can't reach our database right now. Try again in a few seconds.")
                .header("Retry-After", String.valueOf(BUSY_RETRY_SECONDS));
    }

    /**
     * Audit finding 3: a write ran past its budget. It is never interrupted, so it still finishes (and is audited); the
     * website re-reads the page instead of sending it again.
     */
    public static ApiResponse stillSaving() {
        return of(503, "still_saving", "This change is still being saved. Reload in a few seconds to see the result; don't send it again.")
                .header("Retry-After", String.valueOf(BUSY_RETRY_SECONDS));
    }

    /** The bot is restarting: no new changes are taken while running ones finish. */
    public static ApiResponse restarting() {
        return of(503, "busy", "The bot is restarting. Try again in a few seconds.").header("Retry-After", String.valueOf(BUSY_RETRY_SECONDS));
    }

    /** Audit finding 5: a sensitive action needs a login from the last 10 minutes. */
    public static ApiResponse reauth() {
        return of(403, "reauth", "For this, log in again first (it's been more than 10 minutes since you did).");
    }

    /** Section 5.3: a Discord rule said no; {@code reason} is the shared settings service's text. */
    public static ApiResponse refused(String reason) { return of(422, "refused", reason); }

    /** The caller's own DM alerts: which rule said no, so the page can show the matching fix. */
    public record RefusedWhy(String error, String reason, String message) {}

    public static ApiResponse refused(String reason, String text) { return ApiResponse.json(422, Json.bytes(new RefusedWhy("refused", reason, text))); }

    public static ApiResponse serverError() { return of(500, "server_error", "Something went wrong on our side."); }
}
