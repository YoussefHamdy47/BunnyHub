package org.bunnys.bunnynexus.botapi;

import org.bunnys.bunnynexus.accounts.UserData;
import org.bunnys.bunnynexus.accounts.WebSessions;
import org.bunnys.bunnynexus.commands.freebies.FreebieCatchUp;
import org.bunnys.bunnynexus.deals.DealRepository;
import org.bunnys.bunnynexus.deals.DealStore;
import org.bunnys.bunnynexus.freebies.FreebieDmService;
import org.bunnys.bunnynexus.freebies.FreebieSection;
import org.bunnys.bunnynexus.freebies.FreebieStore;
import org.bunnys.bunnynexus.freebies.FreebieSubscriptions;
import org.bunnys.bunnynexus.settings.PersonalSettings;
import org.bunnys.bunnynexus.settings.DmSettings;
import org.bunnys.bunnynexus.settings.SettingsForms;
import org.bunnys.bunnynexus.settings.WebSettings;
import org.bunnys.utils.BunnyLog;
import org.bunnys.utils.FailureDiagnostics;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.*;
import java.util.function.BiFunction;
import java.util.function.Function;
import java.util.function.Supplier;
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
    /** One shared-service save and its Mongo reads: a 2 s lock wait and a 3 s member lookup fit well inside (section 5.1). */
    static final Duration WRITE_BUDGET = AccountRoutes.SESSION_BUDGET;
    /**
     * Actions that create channels and roles, or send a DM (several Discord calls): 25 s, the
     * {@code /auth/exchange} budget, under the JDK's 30 s response limit.
     */
    static final Duration LONG_BUDGET = AccountRoutes.EXCHANGE_BUDGET;
    static final Pattern SNOWFLAKE = Pattern.compile("[0-9]{17,20}"), VERSION = Pattern.compile("[0-9a-f]{32}");
    static final String CONFLICT = "These settings changed in Discord since you opened this page. Here they are now.";
    /** Audit finding 5: Set Up Everything and deleting your data need a Discord login this recent. */
    static final Duration FRESH_LOGIN = Duration.ofMinutes(10);

    // ---- bodies (unknown fields are a 400 in Json) ----

    record SectionBody(String v, String channelId, String roleId, List<String> launchers, Integer reminderHours, Boolean reminderPing,
                       Boolean keepLauncherPings, String postCurrent) {}
    record VersionBody(String v) {}
    record PickerBody(String v, String channelId) {}
    record PingBody(String v, String launcher, String roleId) {}
    /** {@code consoleRoles} (contract v9): playstation, xbox, nintendo, each a role ID or null; absent means {@code roleId} for all. */
    record DealsBody(String v, String channelId, String style, String roleId, List<String> pingStores, Integer pingEveryHours,
                     Map<String, String> consoleRoles) {}
    record SetupBody(String v, Boolean reuseExisting) {}
    /** {@code extras} (contract v9): psplus-monthly, gamepass-leaving; absent keeps the ones already chosen. */
    record AlertsBody(String v, List<String> sections, List<String> extras) {}
    record StatsRow(String hour, String path, Long views, Map<String, Long> refs, Long clicks) {}
    record StatsBody(List<StatsRow> rows) {}

    // ---- responses (exact key sets are tested) ----

    record WriteDto(String message, AccountRoutes.GuildDto guild) {}
    record ConflictDto(String error, String message, AccountRoutes.GuildDto guild) {}
    /** Discord failed partway (audit finding 4): what was made, and the settings now. */
    record PartialDto(String error, String message, AccountRoutes.GuildDto guild) {}
    record AlertsWriteDto(String message, AccountRoutes.AlertsDto alerts) {}
    record MessageDto(String message) {}
    record AlertsConflictDto(String error, String message, AccountRoutes.AlertsDto alerts) {}
    /**
     * @param alerts       null when they couldn't be read back
     * @param stillSending messages that had already left for Discord and may still arrive; DMs are off either way
     */
    record AlertsOffDto(String message, AccountRoutes.AlertsDto alerts, int stillSending) {}
    record LoginDto(String loggedInAt, String lastSeen, boolean current) {}
    /** @param dmAlerts null while free-game alerts are starting */
    record DataDto(AccountRoutes.UserDto user, AccountRoutes.AlertsDto dmAlerts, boolean studyTimer, long pastSemesters, boolean promoPrefs,
                   long sessions, List<LoginDto> logins, String kept) {}
    /**
     * @param renamed      records of servers that now say "Deleted user"
     * @param stillSending DMs that had already left for Discord and may still arrive
     */
    record DeletedDto(boolean dmAlerts, boolean studyTimer, long pastSemesters, boolean promoPrefs, long sessions, long dmMessages, long renamed,
                      int stillSending) {}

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
    private final UserLane lane;
    private final Function<String, Optional<WebSessions.Session>> sessions;
    private final Clock clock;

    WriteRoutes(WebSettings settings, PersonalSettings personal, UserData data, WebStats stats, DiscordView discord, GuildAccess access,
                RateLimiter limiter, UserLane lane, Function<String, Optional<WebSessions.Session>> sessions, Clock clock) {
        this.settings = settings; this.personal = personal; this.data = data; this.stats = stats; this.discord = discord;
        this.access = access; this.limiter = limiter; this.lane = lane; this.sessions = sessions; this.clock = clock;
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
        router.change("PUT", guild + "/role-picker", write, LONG_BUDGET, this::postRolePicker);
        router.change("PUT", guild + "/channel-pings", write, WRITE_BUDGET, this::launcherPing);
        router.change("PUT", guild + "/deals-board", write, WRITE_BUDGET, this::saveDealsBoard);
        router.change("DELETE", guild + "/deals-board", write, WRITE_BUDGET, this::turnOffDealsBoard);
        router.change("POST", guild + "/deals-board/auto-setup", write, LONG_BUDGET, this::dealsAutoSetup);
        router.change("POST", guild + "/setup-everything", write, LONG_BUDGET, this::setUpEverything);
        router.change("PUT", "/internal/v1/me/alerts", write, LONG_BUDGET, this::setAlerts);
        // Off works during maintenance, and neither saves nor test DMs can use up its allowance.
        router.alwaysChange("DELETE", "/internal/v1/me/alerts", RateLimiter.Limit.TURN_OFF, WRITE_BUDGET, this::turnOffAlerts);
        router.change("POST", "/internal/v1/me/alerts/test", write, LONG_BUDGET, this::testDm);
        router.session("GET", "/internal/v1/me/data", Router.Kind.SESSION, RateLimiter.Limit.USER_READ, WRITE_BUDGET, this::myData);
        router.session("GET", "/internal/v1/me/export", Router.Kind.SESSION, RateLimiter.Limit.USER_READ, LONG_BUDGET, this::export);
        // Deleting your own data works during maintenance too (the kill switch pauses settings changes only).
        router.unpausableChange("DELETE", "/internal/v1/me/data", write, LONG_BUDGET, this::deleteMyData);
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
        Set<FreebieStore> launchers = distinct("launchers", b.launchers(), FreebieStore::byId, FreebieStore.values().length);
        int hours = required("reminderHours", b.reminderHours());
        boolean ping = required("reminderPing", b.reminderPing());
        boolean keep = required("keepLauncherPings", b.keepLauncherPings());
        FreebieCatchUp post = SettingsForms.POST_CURRENT.get(required("postCurrent", b.postCurrent()));
        if (post == null) throw new Invalid("Bad value: postCurrent must be auto, yes or no");
        // The form's own rules are the shared settings code's.
        var problem = SettingsForms.sectionProblem(section, launchers, role, hours, ping, keep);
        if (problem.isPresent()) throw new Invalid("Bad value: " + problem.get());
        return new WebSettings.SectionChange(section, channel, role, launchers, keep, hours, ping, post);
    }

    static WebSettings.DealsChange deals(DealsBody b) throws Invalid {
        String channel = snowflake("channelId", b.channelId());
        var style = SettingsForms.dealsStyle(required("style", b.style())).orElseThrow(() -> new Invalid("Bad value: style must be posts or board"));
        Optional<String> role = optionalSnowflake("roleId", b.roleId());
        Set<DealStore> stores = distinct("pingStores", b.pingStores(), DealStore::byChoice, DealStore.values().length);
        for (String choice : b.pingStores())
            if (!DealStore.byChoice(choice).map(s -> s.choice.equals(choice)).orElse(false)) throw new Invalid("Bad value: pingStores has an unknown value");
        int hours = required("pingEveryHours", b.pingEveryHours());
        var problem = SettingsForms.dealsPingProblem(hours);
        if (problem.isPresent()) throw new Invalid("Bad value: " + problem.get());
        if (b.consoleRoles() == null) return new WebSettings.DealsChange(channel, style, role, stores, hours);
        Map<DealStore, Optional<String>> consoles = new EnumMap<>(DealStore.class);
        for (var entry : b.consoleRoles().entrySet()) {
            var console = DealStore.byChoice(entry.getKey()).filter(s -> s.console() && s.choice.equals(entry.getKey()))
                    .orElseThrow(() -> new Invalid("Bad value: consoleRoles has an unknown console"));
            consoles.put(console, optionalSnowflake("consoleRoles." + console.choice, entry.getValue()));
        }
        return new WebSettings.DealsChange(channel, style, role, stores, hours, consoles);
    }

    /** A launcher that has a ping of its own (one of a section's launchers). */
    static Optional<FreebieStore> launcher(String id) {
        return FreebieStore.byId(id).filter(s -> s.section() != null && s.section().allStores().contains(s));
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
        // Set Up Everything creates channels and roles: it wants a recent Discord login (audit finding 5).
        if (extra == RateLimiter.Limit.SETUP_EVERYTHING && !freshLogin(request)) return ApiErrors.reauth();
        // Shared per-server buckets: a refusal here is no strike against this user (audit finding 8), since another
        // admin may have used them up.
        RateLimiter.Decision guildWrite = limiter.take(RateLimiter.Limit.GUILD_WRITE, guildId);
        if (!guildWrite.allowed()) return ApiErrors.limited(guildWrite.retryAfter());
        if (extra != null) {
            RateLimiter.Decision once = limiter.take(extra, guildId);
            if (!once.allowed()) return ApiErrors.limited(once.retryAfter());
        }
        WebSettings.Outcome outcome;
        try {
            outcome = own(request, () -> write.apply(new WebSettings.Actor(user.userId(), user.name())));
        } catch (UserLane.Busy busy) {
            if (extra != null) limiter.refund(extra, guildId);
            return ApiErrors.busy(OWN_BUSY);
        } catch (LoggedOut gone) {
            if (extra != null) limiter.refund(extra, guildId);
            return ApiErrors.noSession();
        }
        // Not done: "Set Up Everything" may be tried again at once (after fixing a permission, or after Discord failed partway).
        if (extra != null && !(outcome instanceof WebSettings.Done)) limiter.refund(extra, guildId);
        return switch (outcome) {
            case WebSettings.Done done -> ok(new WriteDto(done.summary(), guild(info, done.after(), guildId)));
            case WebSettings.Refused refused -> ApiErrors.refused(refused.reason());
            case WebSettings.Conflict conflict ->
                    ApiResponse.json(409, Json.bytes(new ConflictDto("conflict", CONFLICT, guild(info, conflict.current(), guildId))));
            case WebSettings.Unavailable unavailable -> ApiErrors.busy(unavailable.message());
            case WebSettings.DiscordFailed failed -> ApiResponse.json(503, Json.bytes(new PartialDto("discord_unavailable", failed.message(),
                    failed.current().map(c -> guild(info, c, guildId)).orElse(null))))
                    .header("Retry-After", String.valueOf(ApiErrors.BUSY_RETRY_SECONDS));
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

    /** Audit finding 5: the session's Discord login was in the last 10 minutes (the website runs login again first). */
    private boolean freshLogin(ApiRequest request) { return request.sessionUser().freshLogin(clock.instant(), FRESH_LOGIN); }

    // ---- your own things ----

    ApiResponse setAlerts(ApiRequest request) {
        String v;
        Set<FreebieSection> sections;
        Set<org.bunnys.bunnynexus.freebies.FreebieDmNews.Extra> extras;
        try {
            AlertsBody b = body(request, AlertsBody.class);
            v = version(b.v());
            sections = distinct("sections", b.sections(), id -> Optional.ofNullable(SECTIONS.get(id)), SECTIONS.size());
            extras = b.extras() == null ? null : distinct("extras", b.extras(), org.bunnys.bunnynexus.freebies.FreebieDmNews.Extra::byId,
                    org.bunnys.bunnynexus.freebies.FreebieDmNews.Extra.values().length);
            // Nothing chosen never means off: that is DELETE, and only DELETE.
            if (sections.isEmpty() && (extras == null || extras.isEmpty())) throw new Invalid("Bad value: sections needs at least one value");
        } catch (Invalid e) {
            return ApiErrors.badRequest(e.getMessage());
        }
        String userId = request.sessionUser().userId();
        Optional<DmSettings.Answer> result;
        try {
            result = own(request, () -> extras == null ? personal.setAlerts(userId, v, sections) : personal.setAlerts(userId, v, sections, extras));
        } catch (UserLane.Busy busy) {
            return ApiErrors.busy(OWN_BUSY);
        } catch (LoggedOut gone) {
            return ApiErrors.noSession();
        }
        if (result.isEmpty()) return starting();
        if (result.get().outcome() != DmSettings.Outcome.DONE) return notDone(userId, result.get(), ALERTS_CONFLICT);
        var status = personal.status(userId);
        // Saved, and what it is now couldn't be read: the page reads it again.
        if (status.isEmpty()) return ApiErrors.stillSaving();
        return ok(new AlertsWriteDto(plain(result.get().text()), AccountRoutes.alerts(status.get())));
    }

    static final String ALERTS_CONFLICT = "Your DMs changed since you opened this page. Here they are now.";

    private static ApiResponse starting() { return ApiErrors.busy("Free-game alerts are starting. Try again in a few seconds."); }

    private ApiResponse notDone(String userId, DmSettings.Answer answer, String conflict) {
        if (answer.outcome() != DmSettings.Outcome.CONFLICT) return ApiErrors.refused(answer.outcome().reason(), plain(answer.text()));
        var status = personal.status(userId);
        return status.isEmpty() ? starting() : ApiResponse.json(409, Json.bytes(new AlertsConflictDto("conflict", conflict, AccountRoutes.alerts(status.get()))));
    }

    /** Not in the person's lane: it must not wait behind a save or a test DM it is there to stop. It writes no id anywhere. */
    ApiResponse turnOffAlerts(ApiRequest request) {
        if (request.body().length > 0) return ApiErrors.badRequest("This request takes no body.");
        var bad = request.unexpectedQuery(Set.of());
        if (bad.isPresent()) return ApiErrors.badRequest("Unknown query parameter: " + bad.get());
        String userId = request.sessionUser().userId();
        // A Turn Off that turns something off is never refused for speed; only repeats while already off are limited.
        Optional<FreebieDmService.Status> before;
        try { before = personal.status(userId); }
        catch (RuntimeException unread) { before = Optional.empty(); } // Can't tell: turning off goes ahead.
        if (before.isPresent() && before.get().state() == FreebieDmService.State.OFF) {
            RateLimiter.Decision allowed = limiter.take(RateLimiter.Limit.TURN_OFF, userId);
            if (!allowed.allowed()) return ApiErrors.limited(allowed.retryAfter());
        }
        var off = personal.turnOff(userId);
        if (off.isEmpty()) return starting();
        // Off is saved; not being able to read it back doesn't make it a failure.
        AccountRoutes.AlertsDto now = null;
        try { now = personal.status(userId).map(AccountRoutes::alerts).orElse(null); }
        catch (RuntimeException unread) { BunnyLog.warning("[BotApi] DMs turned off; not read back | " + FailureDiagnostics.describe(unread)); }
        return ok(new AlertsOffDto(plain(off.get().text()), now, off.get().stillSending()));
    }

    ApiResponse testDm(ApiRequest request) {
        if (request.body().length > 0) return ApiErrors.badRequest("This request takes no body.");
        var bad = request.unexpectedQuery(Set.of());
        if (bad.isPresent()) return ApiErrors.badRequest("Unknown query parameter: " + bad.get());
        String userId = request.sessionUser().userId();
        // Before the wait for their turn: a Turn Off meanwhile stops it.
        String round = personal.round(userId);
        RateLimiter.Decision allowed = limiter.take(RateLimiter.Limit.TEST_DM, userId);
        if (!allowed.allowed()) {
            Pipeline.strike(limiter, userId);
            return ApiErrors.limited(allowed.retryAfter());
        }
        Optional<DmSettings.Answer> result;
        try {
            result = own(request, () -> personal.testDm(userId, round));
        } catch (UserLane.Busy busy) {
            return ApiErrors.busy(OWN_BUSY);
        } catch (LoggedOut gone) {
            return ApiErrors.noSession();
        }
        if (result.isEmpty()) return starting();
        if (result.get().outcome() != DmSettings.Outcome.DONE) return notDone(userId, result.get(), result.get().text());
        return ok(new MessageDto(result.get().text()));
    }

    ApiResponse myData(ApiRequest request) {
        var bad = request.unexpectedQuery(Set.of());
        if (bad.isPresent()) return ApiErrors.badRequest("Unknown query parameter: " + bad.get());
        var user = request.sessionUser();
        var v = data.view(user.userId(), user.hash());
        var status = personal.status(user.userId());
        return ok(new DataDto(AccountRoutes.user(user), status.map(AccountRoutes::alerts).orElse(null), v.timerAccount(), v.pastSemesters(),
                v.promoPrefs(), v.sessions(), v.logins().stream().map(l -> new LoginDto(AccountRoutes.time(l.loggedInAt()),
                        AccountRoutes.time(l.lastSeen()), l.current())).toList(), UserData.KEPT));
    }

    ApiResponse deleteMyData(ApiRequest request) {
        if (request.body().length > 0) return ApiErrors.badRequest("This request takes no body.");
        var bad = request.unexpectedQuery(Set.of());
        if (bad.isPresent()) return ApiErrors.badRequest("Unknown query parameter: " + bad.get());
        if (!freshLogin(request)) return ApiErrors.reauth();
        String userId = request.sessionUser().userId();
        try {
            var d = lane.last(userId, () -> data.delete(userId));
            return ok(new DeletedDto(d.dmAlerts(), d.timerAccount(), d.pastSemesters(), d.promoPrefs(), d.sessions(), d.dmMessages(), d.renamed(), d.stillSending()));
        } catch (UserData.Incomplete | UserLane.Busy notDone) {
            BunnyLog.warning("[BotApi] Deleting someone's data did not finish | " + FailureDiagnostics.describe(notDone));
            return ApiErrors.busy(NOT_ALL_DELETED);
        }
    }

    static final String NOT_ALL_DELETED = "Not everything could be deleted. What was deleted stays deleted. Try again in a few seconds.";
    static final String OWN_BUSY = "Another change of yours is still running. Try again in a few seconds.";

    /** The session ended while the change waited for its turn. */
    private static final class LoggedOut extends RuntimeException {
        LoggedOut() { super(null, null, false, false); }
    }

    /**
     * A change in the person's lane. The session is looked up again once it is their turn: a deletion of their data that
     * ran since the request came in has ended it, and the change must not write their id again.
     */
    private <T> T own(ApiRequest request, Supplier<T> change) {
        return lane.call(request.sessionUser().userId(), () -> {
            if (request.session().flatMap(sessions).isEmpty()) throw new LoggedOut();
            return change.get();
        });
    }

    ApiResponse export(ApiRequest request) {
        var bad = request.unexpectedQuery(Set.of());
        if (bad.isPresent()) return ApiErrors.badRequest("Unknown query parameter: " + bad.get());
        var user = request.sessionUser();
        return ok(data.export(user.userId(), user.name()));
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
                if (hour.isAfter(now.plus(Signatures.MAX_SKEW))) throw new Invalid("Bad value: " + at + "hour is in the future");
                long views = required(at + "views", r.views()), clicks = required(at + "clicks", r.clicks());
                Map<String, Long> refs = required(at + "refs", r.refs());
                if (views < 0 || clicks < 0 || refs.values().stream().anyMatch(n -> n == null || n < 0))
                    throw new Invalid("Bad value: " + at + " counts can't be negative");
                if (!WebStats.PATH.matcher(required(at + "path", r.path())).matches()) throw new Invalid("Bad value: " + at + "path");
            }
        } catch (Invalid e) {
            return ApiErrors.badRequest(e.getMessage());
        }
        // Audit finding 11: rows older than 2 hours are dropped and the rest kept (a late batch after an outage).
        // Counts are capped at WebStats.MAX_COUNT each (finding 10).
        for (StatsRow r : b.rows()) {
            Instant hour = Instant.parse(r.hour());
            if (!hour.isBefore(now.minus(WebStats.MAX_AGE))) stats.add(hour, r.path(), r.views(), r.refs(), r.clicks());
        }
        return ApiResponse.empty(204);
    }
}
