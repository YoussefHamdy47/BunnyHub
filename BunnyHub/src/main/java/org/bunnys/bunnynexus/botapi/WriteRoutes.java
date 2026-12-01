package org.bunnys.bunnynexus.botapi;

import org.bunnys.bunnynexus.accounts.UserData;
import org.bunnys.bunnynexus.commands.freebies.FreebieCatchUp;
import org.bunnys.bunnynexus.deals.DealRepository;
import org.bunnys.bunnynexus.deals.DealStore;
import org.bunnys.bunnynexus.freebies.FreebieSection;
import org.bunnys.bunnynexus.freebies.FreebieStore;
import org.bunnys.bunnynexus.freebies.FreebieSubscriptions;
import org.bunnys.bunnynexus.settings.PersonalSettings;
import org.bunnys.bunnynexus.settings.SettingResult;
import org.bunnys.bunnynexus.settings.WebSettings;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.*;
import java.util.function.BiFunction;
import java.util.regex.Pattern;

/**
 * The phase 3c writes (docs/WEBSITE_DESIGN.md sections 4.1, 5.4, 7.5 and 10.2): transport, strict DTOs and rate limits
 * only. Every rule is the shared settings code's ({@link WebSettings}, {@link PersonalSettings}, {@link UserData}).
 *
 * <p>Order for a server write: query and body shape (400, no Mongo or Discord work), the live access check (section
 * 7.3), the {@code guild-write} bucket (and {@code setup-everything}), then the shared service, which checks {@code v}
 * (409 with the fresh settings), applies the Discord rules (422 with their reason) and records the change. Bodies are
 * strict: unknown fields, wrong types, unknown enum values, ids that aren't 17 to 20 digits, reminder hours outside the
 * Discord form's choices and launchers outside the section are all a 400, so a hand-edited request can do nothing the
 * Discord controls can't.
 */
final class WriteRoutes {
    /** One shared-service save and its Mongo reads; a member lookup of up to 10 s for the role picker (section 5.1). */
    static final Duration WRITE_BUDGET = AccountRoutes.SESSION_BUDGET;
    /**
     * Actions that create channels and roles, or send a DM (up to three Discord calls of 10 s): 25 s, the
     * {@code /auth/exchange} budget, under the JDK's 30 s response limit.
     */
    static final Duration LONG_BUDGET = AccountRoutes.EXCHANGE_BUDGET;
    static final Pattern SNOWFLAKE = Pattern.compile("[0-9]{17,20}"), VERSION = Pattern.compile("[0-9a-f]{32}");
    static final String CONFLICT = "These settings changed in Discord since you opened this page. Here they are now.";
    /** {@code postCurrent}: the Discord section form's "Post current games now" choices. */
    static final Map<String, FreebieCatchUp> POST = Map.of("auto", FreebieCatchUp.AUTO, "yes", FreebieCatchUp.ON, "no", FreebieCatchUp.OFF);

    // ---- bodies (unknown fields are a 400 in Json) ----

    record SectionBody(String v, String channelId, String roleId, List<String> launchers, Integer reminderHours, Boolean reminderPing,
                       Boolean keepLauncherPings, String postCurrent) {}
    record VersionBody(String v) {}
    record PickerBody(String v, String channelId) {}
    record PingBody(String v, String launcher, String roleId) {}
    record DealsBody(String v, String channelId, String style, String roleId, List<String> pingStores, Integer pingEveryHours) {}
    record SetupBody(String v, Boolean reuseExisting) {}
    record AlertsBody(List<String> sections) {}
    record StatsRow(String hour, String path, Long views, Map<String, Long> refs, Long clicks) {}
    record StatsBody(List<StatsRow> rows) {}

    // ---- responses (exact key sets are tested) ----

    record WriteDto(String message, AccountRoutes.GuildDto guild) {}
    record ConflictDto(String error, String message, AccountRoutes.GuildDto guild) {}
    record AlertsWriteDto(String message, AccountRoutes.AlertsDto alerts) {}
    record MessageDto(String message) {}
    record DataDto(AccountRoutes.UserDto user, AccountRoutes.AlertsDto dmAlerts, boolean studyTimer, long pastSemesters, boolean promoPrefs,
                   long sessions, String kept) {}
    record DeletedDto(boolean dmAlerts, boolean studyTimer, long pastSemesters, boolean promoPrefs, long sessions) {}

    /** A body that broke a rule of its shape; {@code message} names the field. */
    static final class Invalid extends Exception {
        Invalid(String message) { super(message, null, false, false); }
    }

    private final WebSettings settings;
    private final PersonalSettings personal;
    private final UserData data;
    private final WebStats stats;
    private final DiscordView discord;
    private final GuildAccess access;
    private final RateLimiter limiter;
    private final Clock clock;

    WriteRoutes(WebSettings settings, PersonalSettings personal, UserData data, WebStats stats, DiscordView discord, GuildAccess access,
                RateLimiter limiter, Clock clock) {
        this.settings = settings; this.personal = personal; this.data = data; this.stats = stats; this.discord = discord;
        this.access = access; this.limiter = limiter; this.clock = clock;
    }

    static final Map<String, FreebieSection> SECTIONS = new LinkedHashMap<>();
    static { for (FreebieSection s : FreebieSection.values()) SECTIONS.put(PublicReads.section(s), s); }

    void register(Router router) {
        router.param("guildId", id -> SNOWFLAKE.matcher(id).matches());
        router.param("section", SECTIONS::containsKey);
        String guild = "/internal/v1/guilds/{guildId}";
        var write = RateLimiter.Limit.USER_WRITE;
        router.change("PUT", guild + "/free-games/{section}", write, WRITE_BUDGET, this::saveSection);
        router.change("DELETE", guild + "/free-games/{section}", write, WRITE_BUDGET, this::turnOffSection);
        router.change("PUT", guild + "/role-picker", write, WRITE_BUDGET, this::postRolePicker);
        router.change("PUT", guild + "/channel-pings", write, WRITE_BUDGET, this::launcherPing);
        router.change("PUT", guild + "/deals-board", write, WRITE_BUDGET, this::saveDealsBoard);
        router.change("DELETE", guild + "/deals-board", write, WRITE_BUDGET, this::turnOffDealsBoard);
        router.change("POST", guild + "/deals-board/auto-setup", write, LONG_BUDGET, this::dealsAutoSetup);
        router.change("POST", guild + "/setup-everything", write, LONG_BUDGET, this::setUpEverything);
        router.change("PUT", "/internal/v1/me/alerts", write, LONG_BUDGET, this::setAlerts);
        router.change("POST", "/internal/v1/me/alerts/test", write, LONG_BUDGET, this::testDm);
        router.session("GET", "/internal/v1/me/data", Router.Kind.SESSION, RateLimiter.Limit.USER_READ, WRITE_BUDGET, this::myData);
        router.change("DELETE", "/internal/v1/me/data", write, WRITE_BUDGET, this::deleteMyData);
        router.add("POST", "/internal/v1/stats", Router.Kind.WRITE, RateLimiter.Limit.STATS, false, null, this::stats);
    }

    // ---- shape helpers ----

    private static ApiResponse ok(Object dto) { return ApiResponse.json(200, Json.bytes(dto)); }

    static <T> T body(ApiRequest request, Class<T> type) throws Invalid {
        if (request.unexpectedQuery(Set.of()).isPresent()) throw new Invalid("Unknown query parameter: " + request.unexpectedQuery(Set.of()).get());
        try {
            T body = Json.read(request.body(), type);
            if (body == null) throw new Invalid("The body must be a JSON object.");
            return body;
        } catch (Json.BadJson e) {
            throw new Invalid(e.field.isEmpty() ? "The body is not valid JSON." : "Bad value: " + e.field);
        }
    }

    static <T> T required(String field, T value) throws Invalid {
        if (value == null) throw new Invalid("Missing field: " + field);
        return value;
    }

    static String version(String v) throws Invalid {
        if (!VERSION.matcher(required("v", v)).matches()) throw new Invalid("Bad value: v");
        return v;
    }

    static String snowflake(String field, String value) throws Invalid {
        if (!SNOWFLAKE.matcher(required(field, value)).matches()) throw new Invalid("Bad value: " + field + " must be a Discord id");
        return value;
    }

    static Optional<String> optionalSnowflake(String field, String value) throws Invalid {
        return value == null ? Optional.empty() : Optional.of(snowflake(field, value));
    }

    /** Distinct known values of a list; {@code max} at most. */
    static <E> Set<E> distinct(String field, List<String> values, java.util.function.Function<String, Optional<E>> known, int max) throws Invalid {
        Set<E> out = new LinkedHashSet<>();
        for (String value : required(field, values)) {
            E e = value == null ? null : known.apply(value).orElse(null);
            if (e == null) throw new Invalid("Bad value: " + field + " has an unknown value");
            if (!out.add(e)) throw new Invalid("Bad value: " + field + " lists a value twice");
        }
        if (out.size() > max) throw new Invalid("Bad value: " + field + " has too many values");
        return out;
    }

    static WebSettings.SectionChange section(FreebieSection section, SectionBody b) throws Invalid {
        String channel = snowflake("channelId", b.channelId());
        Optional<String> role = optionalSnowflake("roleId", b.roleId());
        Set<FreebieStore> launchers = distinct("launchers", b.launchers(), FreebieStore::byId, section.stores().size());
        if (launchers.isEmpty()) throw new Invalid("Bad value: launchers needs at least one launcher; DELETE turns the section off");
        for (FreebieStore store : launchers)
            if (store.section() != section) throw new Invalid("Bad value: launchers: " + store.id() + " is not a " + section.label() + " launcher");
        int hours = required("reminderHours", b.reminderHours());
        if (!FreebieSubscriptions.REMINDER_CHOICES.contains(hours)) throw new Invalid("Bad value: reminderHours must be one of " + FreebieSubscriptions.REMINDER_CHOICES);
        boolean ping = required("reminderPing", b.reminderPing());
        if (ping && hours == 0) throw new Invalid("Bad value: reminderPing needs a reminder");
        boolean keep = required("keepLauncherPings", b.keepLauncherPings());
        if (keep && role.isPresent()) throw new Invalid("Bad value: keepLauncherPings needs no roleId");
        FreebieCatchUp post = POST.get(required("postCurrent", b.postCurrent()));
        if (post == null) throw new Invalid("Bad value: postCurrent must be auto, yes or no");
        return new WebSettings.SectionChange(section, channel, role, launchers, keep, hours, ping, post);
    }

    static WebSettings.DealsChange deals(DealsBody b) throws Invalid {
        String channel = snowflake("channelId", b.channelId());
        String style = required("style", b.style());
        if (Arrays.stream(DealRepository.Style.values()).noneMatch(s -> s.id.equals(style))) throw new Invalid("Bad value: style must be posts or board");
        Optional<String> role = optionalSnowflake("roleId", b.roleId());
        Set<DealStore> stores = distinct("pingStores", b.pingStores(), DealStore::byChoice, DealStore.values().length);
        for (String choice : b.pingStores())
            if (!DealStore.byChoice(choice).map(s -> s.choice.equals(choice)).orElse(false)) throw new Invalid("Bad value: pingStores has an unknown value");
        int hours = required("pingEveryHours", b.pingEveryHours());
        if (!DealRepository.Ping.CHOICES.contains(hours)) throw new Invalid("Bad value: pingEveryHours must be one of " + DealRepository.Ping.CHOICES);
        return new WebSettings.DealsChange(channel, DealRepository.Style.byId(style), role, stores, hours);
    }

    /** A launcher that has a ping of its own (one of a section's launchers). */
    static Optional<FreebieStore> launcher(String id) {
        return FreebieStore.byId(id).filter(s -> s.section() != null && s.section().stores().contains(s));
    }

    // ---- server writes ----

    @FunctionalInterface interface Parse<T> { T parse() throws Invalid; }

    /** Parses first (no Mongo or Discord work for a malformed body), then runs {@code write} through {@link #guarded}. */
    private <T> ApiResponse server(ApiRequest request, Parse<T> parse, RateLimiter.Limit extra, BiFunction<T, WebSettings.Actor, WebSettings.Outcome> write) {
        T parsed;
        try {
            parsed = parse.parse();
        } catch (Invalid e) {
            return ApiErrors.badRequest(e.getMessage());
        }
        return guarded(request, extra, actor -> write.apply(parsed, actor));
    }

    ApiResponse guarded(ApiRequest request, RateLimiter.Limit extra, java.util.function.Function<WebSettings.Actor, WebSettings.Outcome> write) {
        var user = request.sessionUser();
        String guildId = request.param("guildId").orElseThrow();
        var checked = access.check(user, guildId);
        if (checked instanceof GuildAccess.Denied(ApiResponse refused)) return refused;
        var info = ((GuildAccess.Allowed) checked).guild();
        RateLimiter.Decision guildWrite = limiter.take(RateLimiter.Limit.GUILD_WRITE, guildId);
        if (!guildWrite.allowed()) {
            Pipeline.strike(limiter, user.userId());
            return ApiErrors.limited(guildWrite.retryAfter());
        }
        if (extra != null) {
            RateLimiter.Decision once = limiter.take(extra, guildId);
            if (!once.allowed()) {
                Pipeline.strike(limiter, user.userId());
                return ApiErrors.limited(once.retryAfter());
            }
        }
        var outcome = write.apply(new WebSettings.Actor(user.userId(), user.name()));
        // Nothing ran: "Set Up Everything" may be tried again at once (for example after fixing a permission).
        if (extra != null && !(outcome instanceof WebSettings.Done)) limiter.refund(extra, guildId);
        return switch (outcome) {
            case WebSettings.Done done -> ok(new WriteDto(done.summary(), guild(info, done.after(), guildId)));
            case WebSettings.Refused refused -> ApiErrors.refused(refused.reason());
            case WebSettings.Conflict conflict ->
                    ApiResponse.json(409, Json.bytes(new ConflictDto("conflict", CONFLICT, guild(info, conflict.current(), guildId))));
            case WebSettings.Unavailable unavailable -> ApiErrors.busy(unavailable.message());
        };
    }

    private AccountRoutes.GuildDto guild(DiscordView.GuildInfo info, org.bunnys.bunnynexus.settings.GuildSettingsView.Snapshot snapshot, String guildId) {
        return AccountRoutes.guild(info, snapshot, settings.recent(guildId));
    }

    private FreebieSection sectionOf(ApiRequest request) { return SECTIONS.get(request.param("section").orElseThrow()); }

    ApiResponse saveSection(ApiRequest request) {
        FreebieSection section = sectionOf(request);
        return server(request, () -> {
            SectionBody b = body(request, SectionBody.class);
            return Map.entry(version(b.v()), section(section, b));
        }, null, (p, actor) -> settings.saveSection(request.param("guildId").orElseThrow(), p.getKey(), actor, p.getValue()));
    }

    ApiResponse turnOffSection(ApiRequest request) {
        FreebieSection section = sectionOf(request);
        return server(request, () -> version(body(request, VersionBody.class).v()), null,
                (v, actor) -> settings.turnOffSection(request.param("guildId").orElseThrow(), v, actor, section));
    }

    ApiResponse postRolePicker(ApiRequest request) {
        return server(request, () -> {
            PickerBody b = body(request, PickerBody.class);
            return Map.entry(version(b.v()), snowflake("channelId", b.channelId()));
        }, null, (p, actor) -> settings.postRolePicker(request.param("guildId").orElseThrow(), p.getKey(), actor, p.getValue()));
    }

    ApiResponse launcherPing(ApiRequest request) {
        record Ping(String v, FreebieStore launcher, Optional<String> role) {}
        return server(request, () -> {
            PingBody b = body(request, PingBody.class);
            String v = version(b.v());
            FreebieStore store = launcher(required("launcher", b.launcher())).orElseThrow(() -> new Invalid("Bad value: launcher is unknown"));
            return new Ping(v, store, optionalSnowflake("roleId", b.roleId()));
        }, null, (p, actor) -> settings.launcherPing(request.param("guildId").orElseThrow(), p.v(), actor, p.launcher(), p.role()));
    }

    ApiResponse saveDealsBoard(ApiRequest request) {
        return server(request, () -> {
            DealsBody b = body(request, DealsBody.class);
            return Map.entry(version(b.v()), deals(b));
        }, null, (p, actor) -> settings.saveDealsBoard(request.param("guildId").orElseThrow(), p.getKey(), actor, p.getValue()));
    }

    ApiResponse turnOffDealsBoard(ApiRequest request) {
        return server(request, () -> version(body(request, VersionBody.class).v()), null,
                (v, actor) -> settings.turnOffDealsBoard(request.param("guildId").orElseThrow(), v, actor));
    }

    ApiResponse dealsAutoSetup(ApiRequest request) {
        return server(request, () -> version(body(request, VersionBody.class).v()), null,
                (v, actor) -> settings.dealsAutoSetup(request.param("guildId").orElseThrow(), v, actor));
    }

    ApiResponse setUpEverything(ApiRequest request) {
        String guildId = request.param("guildId").orElseThrow();
        return server(request, () -> {
            SetupBody b = body(request, SetupBody.class);
            return Map.entry(version(b.v()), required("reuseExisting", b.reuseExisting()));
        }, RateLimiter.Limit.SETUP_EVERYTHING, (p, actor) -> settings.setUpEverything(guildId, p.getKey(), actor, p.getValue()));
    }

    // ---- your own things ----

    ApiResponse setAlerts(ApiRequest request) {
        Set<FreebieSection> sections;
        try {
            sections = distinct("sections", body(request, AlertsBody.class).sections(), id -> Optional.ofNullable(SECTIONS.get(id)), SECTIONS.size());
        } catch (Invalid e) {
            return ApiErrors.badRequest(e.getMessage());
        }
        String userId = request.sessionUser().userId();
        var result = personal.setAlerts(userId, sections);
        if (result.isEmpty()) return ApiErrors.busy("Free-game alerts are starting. Try again in a few seconds.");
        if (result.get() instanceof SettingResult.Refused refused) return ApiErrors.refused(plain(refused.reason()));
        var status = personal.status(userId);
        return ok(new AlertsWriteDto(plain(result.get().text()), alerts(status.orElse(null))));
    }

    ApiResponse testDm(ApiRequest request) {
        if (request.body().length > 0) return ApiErrors.badRequest("This request takes no body.");
        var bad = request.unexpectedQuery(Set.of());
        if (bad.isPresent()) return ApiErrors.badRequest("Unknown query parameter: " + bad.get());
        String userId = request.sessionUser().userId();
        RateLimiter.Decision allowed = limiter.take(RateLimiter.Limit.TEST_DM, userId);
        if (!allowed.allowed()) {
            Pipeline.strike(limiter, userId);
            return ApiErrors.limited(allowed.retryAfter());
        }
        var result = personal.testDm(userId);
        if (result.isEmpty()) return ApiErrors.busy("Free-game alerts are starting. Try again in a few seconds.");
        if (result.get() instanceof SettingResult.Refused refused) return ApiErrors.refused(refused.reason());
        return ok(new MessageDto(result.get().text()));
    }

    ApiResponse myData(ApiRequest request) {
        var bad = request.unexpectedQuery(Set.of());
        if (bad.isPresent()) return ApiErrors.badRequest("Unknown query parameter: " + bad.get());
        var user = request.sessionUser();
        var view = data.view(user.userId());
        if (view.isEmpty()) return ApiErrors.busy("Free-game alerts are starting. Try again in a few seconds.");
        var v = view.get();
        var status = personal.status(user.userId());
        return ok(new DataDto(AccountRoutes.user(user), alerts(status.map(s -> new org.bunnys.bunnynexus.settings.DmSettings.Status(s.enabled(), v.dmAlerts()))
                .orElse(null)), v.timerAccount(), v.pastSemesters(), v.promoPrefs(), v.sessions(), UserData.KEPT));
    }

    ApiResponse deleteMyData(ApiRequest request) {
        if (request.body().length > 0) return ApiErrors.badRequest("This request takes no body.");
        var bad = request.unexpectedQuery(Set.of());
        if (bad.isPresent()) return ApiErrors.badRequest("Unknown query parameter: " + bad.get());
        var deleted = data.delete(request.sessionUser().userId());
        if (deleted.isEmpty()) return ApiErrors.busy("Free-game alerts are starting. Try again in a few seconds.");
        var d = deleted.get();
        return ok(new DeletedDto(d.dmAlerts(), d.timerAccount(), d.pastSemesters(), d.promoPrefs(), d.sessions()));
    }

    static AccountRoutes.AlertsDto alerts(org.bunnys.bunnynexus.settings.DmSettings.Status status) {
        if (status == null) return new AccountRoutes.AlertsDto(false, false, List.of());
        var sections = status.sections();
        return new AccountRoutes.AlertsDto(status.enabled(), sections.isPresent(),
                sections.map(set -> Arrays.stream(FreebieSection.values()).filter(set::contains).map(PublicReads::section).toList()).orElse(List.of()));
    }

    /** The DM replies' Discord markup removed (bold, and command links as plain {@code /free-games dms}). */
    static String plain(String text) {
        return text.replace("**", "").replaceAll("</([a-z -]{1,40}):[0-9]{1,20}>", "/$1");
    }

    // ---- page counts ----

    ApiResponse stats(ApiRequest request) {
        StatsBody b;
        Instant now = clock.instant();
        try {
            b = body(request, StatsBody.class);
            List<StatsRow> rows = required("rows", b.rows());
            if (rows.isEmpty() || rows.size() > WebStats.MAX_KEYS) throw new Invalid("Bad value: rows must hold 1 to " + WebStats.MAX_KEYS + " rows");
            for (int i = 0; i < rows.size(); i++) {
                StatsRow r = rows.get(i);
                String at = "rows[" + i + "].";
                if (r == null) throw new Invalid("Missing field: rows[" + i + "]");
                Instant hour;
                try {
                    hour = Instant.parse(required(at + "hour", r.hour()));
                } catch (DateTimeParseException e) {
                    throw new Invalid("Bad value: " + at + "hour");
                }
                if (hour.isAfter(now.plus(Signatures.MAX_SKEW)) || hour.isBefore(now.minus(WebStats.MAX_AGE)))
                    throw new Invalid("Bad value: " + at + "hour is too old or in the future");
                long views = required(at + "views", r.views()), clicks = required(at + "clicks", r.clicks());
                Map<String, Long> refs = required(at + "refs", r.refs());
                if (views < 0 || clicks < 0 || refs.values().stream().anyMatch(n -> n == null || n < 0))
                    throw new Invalid("Bad value: " + at + " counts can't be negative");
                if (!WebStats.PATH.matcher(required(at + "path", r.path())).matches()) throw new Invalid("Bad value: " + at + "path");
            }
        } catch (Invalid e) {
            return ApiErrors.badRequest(e.getMessage());
        }
        for (StatsRow r : b.rows()) stats.add(Instant.parse(r.hour()), r.path(), r.views(), r.refs(), r.clicks());
        return ApiResponse.empty(204);
    }
}
