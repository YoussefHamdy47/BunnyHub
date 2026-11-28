package org.bunnys.bunnynexus.ratings;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import okhttp3.Dns;
import okhttp3.FormBody;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import org.bunnys.bunnynexus.freebies.FreebieHttp;

import java.io.IOException;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;

/**
 * Critics' scores from IGDB (Twitch's game database), for games that have no Steam page to rate them: most Nintendo
 * Switch exclusives. Needs a Twitch application ({@code IGDB_CLIENT_ID}, {@code IGDB_CLIENT_SECRET}); its app token is
 * fetched on first use, kept in memory until a minute before it expires, and fetched again once if IGDB refuses it.
 *
 * <p>A game counts as the eShop's only when, as for {@link SteamRatings}, the titles match exactly (ignoring case,
 * marks and punctuation), it is listed for a Nintendo Switch, and, when the eShop names a publisher, IGDB lists that
 * company as its publisher or developer. Anything less certain is "no match". Blocking: call from a background thread.
 */
public final class IgdbRatings implements AutoCloseable {
    static final String TOKEN_HOST = "id.twitch.tv", API_HOST = "api.igdb.com";
    static final Set<String> HOSTS = Set.of(TOKEN_HOST, API_HOST);
    static final int MAX_BYTES = 512 * 1024, MAX_TITLE = 100;
    static final Duration TIMEOUT = Duration.ofSeconds(15);
    private static final MediaType TEXT = MediaType.get("text/plain; charset=utf-8");
    private static final ObjectMapper JSON = new ObjectMapper();

    public sealed interface Lookup permits Found, NoMatch, Failed {}
    /** {@code score}: the critics' average out of 100, rounded; {@code critics}: how many scores it averages. */
    public record Found(int score, int critics) implements Lookup {}
    public record NoMatch(String why) implements Lookup {}
    public record Failed(String why) implements Lookup {}

    private final String clientId, clientSecret, userAgent;
    private final OkHttpClient client;
    private final FreebieHttp.Calls calls = new FreebieHttp.Calls();
    private final Clock clock;
    private String token;
    private Instant tokenUntil = Instant.EPOCH;

    public IgdbRatings(String clientId, String clientSecret, String userAgent) {
        this(clientId, clientSecret, userAgent, Clock.systemUTC(), FreebieHttp.client(IgdbRatings::lookup, TIMEOUT));
    }

    /** With another clock and HTTP client (tests). */
    IgdbRatings(String clientId, String clientSecret, String userAgent, Clock clock, OkHttpClient client) {
        this.clientId = clientId; this.clientSecret = clientSecret; this.userAgent = userAgent; this.clock = clock; this.client = client;
    }

    /** Both settings present, or empty: without them Nintendo games off Steam stay unrated, as before. */
    public static Optional<IgdbRatings> fromEnvironment(java.util.function.Function<String, String> env, String userAgent) {
        String id = env.apply("IGDB_CLIENT_ID"), secret = env.apply("IGDB_CLIENT_SECRET");
        if (id == null || id.isBlank() || secret == null || secret.isBlank()) return Optional.empty();
        return Optional.of(new IgdbRatings(id.strip(), secret.strip(), userAgent));
    }

    static List<InetAddress> lookup(String host) throws UnknownHostException {
        if (!HOSTS.contains(host)) throw new UnknownHostException("Unapproved ratings host");
        var addresses = Dns.SYSTEM.lookup(host).stream().filter(org.bunnys.bunnynexus.freebies.GamerPowerFeed::isPublic).toList();
        if (addresses.isEmpty()) throw new UnknownHostException("No public ratings address");
        return addresses;
    }

    /** The critics' score of the Switch game with this title (and this publisher, when known). */
    public synchronized Lookup forTitle(String title, Optional<String> publisher) {
        String term = searchTerm(title);
        if (term.isEmpty()) return new NoMatch("no title");
        try {
            var answer = games(query(term), false);
            if (answer.status() == 401) answer = games(query(term), true); // The token was revoked or expired early.
            if (answer.status() == 429) return new Failed("rate limited");
            if (answer.status() != 200) return new Failed("HTTP " + answer.status());
            return pick(answer.body(), title, publisher);
        } catch (IOException failure) { return new Failed("network: " + failure.getClass().getSimpleName()); }
    }

    private record Answer(int status, byte[] body) {}

    private Answer games(String query, boolean freshToken) throws IOException {
        if (freshToken) token = null;
        String bearer = token();
        var request = new Request.Builder().url("https://" + API_HOST + "/v4/games").header("Client-ID", clientId)
                .header("Authorization", "Bearer " + bearer).header("Accept", "application/json").header("User-Agent", userAgent)
                .post(RequestBody.create(query, TEXT)).build();
        return calls.execute(client, request, response -> new Answer(response.code(), response.code() == 200 ? read(response) : new byte[0]));
    }

    /** The app token, fetched when missing or within a minute of expiring. */
    private String token() throws IOException {
        if (token != null && clock.instant().isBefore(tokenUntil)) return token;
        var form = new FormBody.Builder().add("client_id", clientId).add("client_secret", clientSecret).add("grant_type", "client_credentials").build();
        var request = new Request.Builder().url("https://" + TOKEN_HOST + "/oauth2/token").header("Accept", "application/json")
                .header("User-Agent", userAgent).post(form).build();
        byte[] body = calls.execute(client, request, response -> {
            if (response.code() != 200) throw new IOException("token HTTP " + response.code());
            return read(response);
        });
        try {
            JsonNode node = JSON.readTree(body);
            String value = node.path("access_token").asText("");
            long seconds = node.path("expires_in").asLong(0);
            if (value.isEmpty() || seconds <= 0) throw new IOException("token response unreadable");
            token = value;
            tokenUntil = clock.instant().plusSeconds(Math.max(0, seconds - 60));
            return token;
        } catch (com.fasterxml.jackson.core.JacksonException unreadable) { throw new IOException("token response unreadable"); }
    }

    private static byte[] read(okhttp3.Response response) throws IOException {
        byte[] body = response.body().byteStream().readNBytes(MAX_BYTES + 1);
        if (body.length > MAX_BYTES) throw new IOException("response too large");
        return body;
    }

    // ------------------------------------------------------------------ pure parts

    /** The title as an IGDB search string: no quotes, backslashes or control characters, at most 100 characters. */
    static String searchTerm(String title) {
        if (title == null) return "";
        String clean = title.replaceAll("[™®©]", "").replaceAll("[\"\\\\\\p{Cntrl}]", " ").replaceAll("\\s+", " ").strip();
        return clean.length() > MAX_TITLE ? clean.substring(0, MAX_TITLE).strip() : clean;
    }

    static String query(String term) {
        return "search \"" + term + "\"; fields name,aggregated_rating,aggregated_rating_count,platforms.name,"
                + "involved_companies.company.name,involved_companies.publisher,involved_companies.developer; limit 20;";
    }

    record Game(String name, List<String> platforms, List<String> companies, Optional<Double> score, int critics) {}

    static List<Game> parse(byte[] body) {
        List<Game> games = new ArrayList<>();
        try {
            JsonNode list = JSON.readTree(body);
            if (list == null || !list.isArray()) return List.of();
            for (JsonNode g : list) {
                List<String> platforms = new ArrayList<>(), companies = new ArrayList<>();
                for (JsonNode p : g.path("platforms")) if (p.path("name").isTextual()) platforms.add(p.path("name").asText());
                for (JsonNode c : g.path("involved_companies"))
                    if ((c.path("publisher").asBoolean(false) || c.path("developer").asBoolean(false)) && c.path("company").path("name").isTextual())
                        companies.add(c.path("company").path("name").asText());
                var score = g.path("aggregated_rating").isNumber() ? Optional.of(g.path("aggregated_rating").asDouble()) : Optional.<Double>empty();
                games.add(new Game(g.path("name").asText(""), platforms, companies, score, g.path("aggregated_rating_count").asInt(0)));
            }
        } catch (IOException | RuntimeException unreadable) { return List.of(); }
        return games;
    }

    static Lookup pick(byte[] body, String title, Optional<String> publisher) {
        String wanted = SteamRatings.normalize(title);
        var games = parse(body).stream().filter(g -> wanted.equals(SteamRatings.normalize(g.name())))
                .filter(g -> g.platforms().stream().anyMatch(p -> p.toLowerCase(Locale.ROOT).contains("nintendo switch"))).toList();
        if (publisher.isPresent())
            games = games.stream().filter(g -> g.companies().stream().anyMatch(c -> SteamRatings.sameCompany(c, publisher.get()))).toList();
        if (games.isEmpty()) return new NoMatch(publisher.isPresent() ? "no Switch game by that publisher" : "no Switch game with that title");
        if (games.size() > 1) return new NoMatch("several Switch games share that title");
        var game = games.getFirst();
        if (game.score().isEmpty() || game.critics() <= 0) return new NoMatch("no critic reviews");
        int score = (int) Math.round(game.score().get());
        return score < 0 || score > 100 ? new NoMatch("score out of range") : new Found(score, game.critics());
    }

    @Override public void close() { calls.close(); }
}
