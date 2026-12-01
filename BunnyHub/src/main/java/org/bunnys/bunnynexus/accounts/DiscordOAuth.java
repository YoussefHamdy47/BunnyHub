package org.bunnys.bunnynexus.accounts;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import okhttp3.*;
import org.bunnys.bunnynexus.freebies.FreebieHttp;
import org.bunnys.bunnynexus.freebies.GamerPowerFeed;

import java.io.IOException;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * The bot's only client for Discord's OAuth2 and user endpoints (docs/WEBSITE_DESIGN.md section 7.1): {@code discord.com}
 * only, public addresses only, no proxy, no redirects, 10 s timeout, 64 KB response cap, and Discord's 429 answered with
 * its {@code Retry-After}. Tokens are passed in and out, never logged, and no exception message carries one.
 */
public class DiscordOAuth {
    public static final String HOST = "discord.com";
    static final String API = "https://" + HOST + "/api/v10";
    public static final Duration TIMEOUT = Duration.ofSeconds(10);
    public static final int MAX_BYTES = 64 * 1024;
    /** Section 7.1: {@code GET /users/@me/guilds} returns at most 200, so no paging. */
    static final int GUILD_LIMIT = 200;
    private static final MediaType FORM = MediaType.get("application/x-www-form-urlencoded");
    private static final ObjectMapper JSON = new ObjectMapper();

    /** What went wrong, without any token or code. {@code retryAfter} only for Discord's 429. */
    public static final class Failure extends Exception {
        public final int status;
        public final Optional<Duration> retryAfter;
        public final String discordError;
        Failure(int status, Optional<Duration> retryAfter, String discordError) {
            super("Discord answered " + status + (discordError.isEmpty() ? "" : " (" + discordError + ")"));
            this.status = status; this.retryAfter = retryAfter; this.discordError = discordError;
        }
    }

    public record Token(String accessToken, List<String> scopes) {
        @Override public String toString() { return "Token[scopes=" + scopes + "]"; }
    }
    public record User(String id, String name, Optional<String> avatar) {}
    /** One of the user's servers, as Discord lists it; {@code permissions} is the unsigned 64-bit string. */
    public record GuildEntry(String id, String name, Optional<String> icon, boolean owner, String permissions) {}

    private final OkHttpClient client;
    private final java.time.Clock clock;

    public DiscordOAuth() { this(FreebieHttp.client(DiscordOAuth::publicDiscord, TIMEOUT), java.time.Clock.systemUTC()); }

    /** With another client (tests use an interceptor; nothing goes on the network). */
    public DiscordOAuth(OkHttpClient client, java.time.Clock clock) { this.client = client; this.clock = clock; }

    static List<InetAddress> publicDiscord(String host) throws UnknownHostException {
        if (!HOST.equals(host)) throw new UnknownHostException("Only discord.com is allowed.");
        var addresses = Dns.SYSTEM.lookup(host).stream().filter(GamerPowerFeed::isPublic).toList();
        if (addresses.isEmpty()) throw new UnknownHostException("discord.com resolved only to non-public addresses.");
        return addresses;
    }

    /** {@code POST /oauth2/token}, form-encoded, with PKCE. */
    public Token exchange(String clientId, String clientSecret, String code, String codeVerifier, String redirectUri) throws Failure, IOException {
        RequestBody form = new FormBody.Builder().add("grant_type", "authorization_code").add("code", code)
                .add("redirect_uri", redirectUri).add("code_verifier", codeVerifier)
                .add("client_id", clientId).add("client_secret", clientSecret).build();
        JsonNode body = call(new Request.Builder().url(API + "/oauth2/token").post(form).build());
        String access = text(body, "access_token");
        if (access.isEmpty()) throw new Failure(502, Optional.empty(), "no access token");
        List<String> scopes = List.of(text(body, "scope").split(" "));
        return new Token(access, scopes);
    }

    public User user(Token token) throws Failure, IOException {
        JsonNode me = call(bearer(token, API + "/users/@me").get().build());
        String id = text(me, "id");
        if (!id.matches("[0-9]{17,20}")) throw new Failure(502, Optional.empty(), "bad user");
        String name = text(me, "global_name");
        if (name.isEmpty()) name = text(me, "username");
        String avatar = text(me, "avatar");
        return new User(id, name, avatar.isEmpty() ? Optional.empty() : Optional.of(avatar));
    }

    public List<GuildEntry> guilds(Token token) throws Failure, IOException {
        JsonNode list = call(bearer(token, API + "/users/@me/guilds?limit=" + GUILD_LIMIT).get().build());
        if (!list.isArray()) throw new Failure(502, Optional.empty(), "bad guild list");
        List<GuildEntry> out = new ArrayList<>();
        for (JsonNode g : list) {
            String id = text(g, "id");
            if (!id.matches("[0-9]{17,20}")) continue;
            String icon = text(g, "icon");
            out.add(new GuildEntry(id, text(g, "name"), icon.isEmpty() ? Optional.empty() : Optional.of(icon),
                    g.path("owner").asBoolean(false), text(g, "permissions")));
        }
        return out;
    }

    /** {@code POST /oauth2/token/revoke}, form-encoded, fire-and-forget: a failure is ignored, the token dies in days anyway. */
    public void revoke(String clientId, String clientSecret, Token token) {
        RequestBody form = new FormBody.Builder().add("token", token.accessToken()).add("token_type_hint", "access_token")
                .add("client_id", clientId).add("client_secret", clientSecret).build();
        client.newCall(new Request.Builder().url(API + "/oauth2/token/revoke").post(form).build()).enqueue(new Callback() {
            @Override public void onFailure(Call call, IOException e) {}
            @Override public void onResponse(Call call, Response response) { response.close(); }
        });
    }

    private static Request.Builder bearer(Token token, String url) {
        return new Request.Builder().url(url).header("Authorization", "Bearer " + token.accessToken());
    }

    private JsonNode call(Request request) throws Failure, IOException {
        Request withAgent = request.newBuilder().header("User-Agent", "DiscordBot (https://bunnynexus-app.distiledu.com, 1.0)")
                .header("Accept", "application/json").build();
        try (Response response = client.newCall(withAgent).execute()) {
            byte[] bytes = response.body() == null ? new byte[0] : response.body().byteStream().readNBytes(MAX_BYTES + 1);
            if (bytes.length > MAX_BYTES) throw new Failure(502, Optional.empty(), "response too large");
            if (response.code() == 429)
                throw new Failure(429, GamerPowerFeed.retryAfter(response.header("Retry-After"), clock.instant())
                        .or(() -> Optional.of(Duration.ofSeconds(5))), "rate limited");
            JsonNode body;
            try {
                body = bytes.length == 0 ? JSON.createObjectNode() : JSON.readTree(bytes);
            } catch (IOException notJson) {
                throw new Failure(response.code() == 200 ? 502 : response.code(), Optional.empty(), "not JSON");
            }
            if (!response.isSuccessful()) {
                String error = text(body, "error");
                // Only Discord's short error code, never its description (it could echo input).
                throw new Failure(response.code(), Optional.empty(), error.matches("[a-z_]{1,40}") ? error : "");
            }
            return body;
        }
    }

    private static String text(JsonNode node, String field) {
        JsonNode v = node.path(field);
        return v.isTextual() ? v.asText() : "";
    }

    Instant now() { return clock.instant(); }
}
