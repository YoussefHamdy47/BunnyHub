package org.bunnys.bunnynexus.accounts;

import org.bunnys.utils.BunnyLog;

import java.io.IOException;
import java.net.URI;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Supplier;
import java.util.regex.Pattern;

/**
 * The bot's half of the website login (docs/WEBSITE_DESIGN.md section 7.1, {@code /auth/exchange}), in this order: check
 * the input and the redirect, exchange the code form-encoded with PKCE, require the {@code identify} and {@code guilds}
 * scopes, read the user and their servers, revoke the token at once (nothing from Discord's token response is kept),
 * keep the servers the user owns or has Administrator or Manage Server in, and create a session. The code, the
 * verifier and every token stay out of the logs.
 */
public class Logins {
    /** Discord's codes are short alphanumerics; anything else is refused before Discord is asked. */
    static final Pattern CODE = Pattern.compile("[A-Za-z0-9_-]{10,128}");
    /** RFC 7636: 43 to 128 characters of {@code [A-Za-z0-9-._~]}. */
    static final Pattern VERIFIER = Pattern.compile("[A-Za-z0-9._~-]{43,128}");
    static final long ADMINISTRATOR = 1L << 3, MANAGE_GUILD = 1L << 5;
    public static final String CALLBACK = "/auth/callback";

    public sealed interface Result permits LoggedIn, Refused {}
    public record LoggedIn(WebSessions.Created created) implements Result {
        @Override public String toString() { return "LoggedIn[" + created.session() + "]"; }
    }
    /** {@code status} and {@code code} as the Bot API answers (section 5.3); {@code retryAfter} for 429 and 503. */
    public record Refused(int status, String code, String message, long retryAfter) implements Result {}

    private final DiscordOAuth discord;
    private final WebSessions sessions;
    private final Supplier<Optional<String>> clientId;
    private final Optional<String> clientSecret;
    private final Optional<URI> dashboardUrl;

    public Logins(DiscordOAuth discord, WebSessions sessions, Supplier<Optional<String>> clientId, Optional<String> clientSecret,
                  Optional<URI> dashboardUrl) {
        this.discord = discord; this.sessions = sessions; this.clientId = clientId; this.clientSecret = clientSecret; this.dashboardUrl = dashboardUrl;
    }

    public Result exchange(String code, String codeVerifier, String redirectUri) {
        if (clientSecret.isEmpty() || dashboardUrl.isEmpty() || clientId.get().isEmpty())
            return new Refused(503, "busy", "Logging in isn't set up on this bot.", 0);
        if (code == null || !CODE.matcher(code).matches()) return new Refused(400, "bad_request", "code is not valid.", 0);
        if (codeVerifier == null || !VERIFIER.matcher(codeVerifier).matches())
            return new Refused(400, "bad_request", "codeVerifier is not valid.", 0);
        if (!(dashboardUrl.get() + CALLBACK).equals(redirectUri)) return new Refused(400, "bad_request", "redirectUri is not this website's.", 0);
        String id = clientId.get().get(), secret = clientSecret.get();

        DiscordOAuth.Token token;
        try {
            token = discord.exchange(id, secret, code, codeVerifier, redirectUri);
        } catch (DiscordOAuth.Failure f) {
            if (f.status == 429) return busy(f);
            // invalid_grant: a code that was already used, expired, or belongs to another redirect or verifier.
            return new Refused(400, "bad_request", "This login code is no longer valid. Log in again.", 0);
        } catch (IOException e) {
            return unavailable(e);
        }
        try {
            if (!token.scopes().contains("identify") || !token.scopes().contains("guilds"))
                return new Refused(400, "bad_request", "The login must allow reading your account and your servers.", 0);
            DiscordOAuth.User user = discord.user(token);
            List<DiscordOAuth.GuildEntry> guilds = discord.guilds(token);
            return new LoggedIn(sessions.create(user.id(), user.name(), user.avatar(), manageable(guilds)));
        } catch (DiscordOAuth.Failure f) {
            return f.status == 429 ? busy(f) : new Refused(503, "discord_unavailable", "Discord didn't answer as expected. Try again.", 5);
        } catch (IOException e) {
            return unavailable(e);
        } finally {
            discord.revoke(id, secret, token);
        }
    }

    /** Section 7.1, rule 5: owner, Administrator or Manage Server, the permissions parsed as an unsigned 64-bit number. */
    static List<WebSessions.GuildRef> manageable(List<DiscordOAuth.GuildEntry> guilds) {
        List<WebSessions.GuildRef> out = new ArrayList<>();
        for (var g : guilds) {
            long permissions;
            try {
                permissions = g.permissions().isEmpty() ? 0 : Long.parseUnsignedLong(g.permissions());
            } catch (NumberFormatException e) {
                permissions = 0;
            }
            if (g.owner() || (permissions & (ADMINISTRATOR | MANAGE_GUILD)) != 0)
                out.add(new WebSessions.GuildRef(g.id(), g.name(), g.icon(), g.owner(), g.owner() ? WebSessions.Permission.OWNER
                        : (permissions & ADMINISTRATOR) != 0 ? WebSessions.Permission.ADMINISTRATOR : WebSessions.Permission.MANAGE_SERVER));
        }
        return out;
    }

    private static Refused busy(DiscordOAuth.Failure f) {
        long wait = f.retryAfter.map(d -> Math.max(1, d.toSeconds())).orElse(5L);
        return new Refused(503, "discord_unavailable", "Discord is busy, try again in a few seconds.", wait);
    }

    private static Refused unavailable(IOException e) {
        BunnyLog.warning("[BotApi] Discord login call failed: " + e.getClass().getSimpleName());
        return new Refused(503, "discord_unavailable", "Discord didn't answer. Try again in a few seconds.", 5);
    }

}
