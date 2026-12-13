package org.bunnys.bunnynexus.botapi;

import org.bunnys.bunnynexus.accounts.Logins;
import org.bunnys.bunnynexus.accounts.WebSessions;
import org.bunnys.bunnynexus.deals.DealStore;
import org.bunnys.bunnynexus.freebies.FreebieDm;
import org.bunnys.bunnynexus.freebies.FreebieDmService;
import org.bunnys.bunnynexus.freebies.FreebieSection;
import org.bunnys.bunnynexus.settings.GuildSettingsView;
import org.bunnys.bunnynexus.settings.WebAudit;

import java.time.Duration;
import java.time.Instant;
import java.util.*;
import java.util.function.Function;

/**
 * Login, sessions and the read-only account and server endpoints (docs/WEBSITE_DESIGN.md sections 5.4 and 7): transport
 * and DTOs only. The login lives in {@link Logins}, sessions in {@link WebSessions}, the access rule in
 * {@link GuildAccess}, and every setting comes from the shared settings code through {@link DiscordView#settings}.
 */
final class AccountRoutes {
    /** Three Discord calls of up to 10 s each must fit, under the JDK's 30 s response limit. */
    static final Duration EXCHANGE_BUDGET = Duration.ofSeconds(25);
    /** One live member lookup of up to 10 s (section 7.3). */
    static final Duration SESSION_BUDGET = Duration.ofSeconds(12);
    static final String CDN = "https://cdn.discordapp.com";

    // ---- DTOs (exact key sets are tested) ----

    record ExchangeBody(String code, String codeVerifier, String redirectUri) {
        @Override public String toString() { return "ExchangeBody[redacted]"; }
    }
    record UserDto(String id, String name, String avatar) {}
    record ExchangeDto(String sessionToken, String expiresAt, UserDto user) {
        @Override public String toString() { return "ExchangeDto[" + user + "]"; }
    }
    record SessionDto(UserDto user, String expiresAt) {}
    record GuildItemDto(String id, String name, String icon, boolean owner, boolean botPresent, String permission) {}
    record GuildListDto(List<GuildItemDto> guilds) {}
    record LauncherDto(String id, String name, boolean on, String channelId, String roleId) {}
    record SectionDto(String id, String name, boolean on, String channelId, String roleId, int reminderHours, boolean reminderPing,
                      List<LauncherDto> launchers) {}
    record PickerDto(String channelId) {}
    /** {@code roleId}: the PC launchers' ping role; {@code consoleRoles} (v9): playstation, xbox, nintendo, each a role ID or null. */
    record DealsBoardDto(boolean on, String channelId, String style, String roleId, List<String> pingStores, int pingEveryHours,
                         Map<String, String> consoleRoles) {}

    static Map<String, String> consoleRoles(Map<DealStore, String> roles) {
        Map<String, String> out = new LinkedHashMap<>();
        for (DealStore s : DealStore.values()) if (s.console()) out.put(s.choice, roles.get(s));
        return out;
    }
    record ChannelDto(String id, String name, boolean announcement, boolean canPost, String reason) {}
    record RoleDto(String id, String name, int color, boolean pickable, boolean canPing, String reason) {}
    record GuildDto(String id, String name, String icon, String v, List<SectionDto> sections, PickerDto rolePicker, DealsBoardDto dealsBoard,
                    List<ChannelDto> channels, List<RoleDto> roles, List<ChangeDto> changes) {}
    /** One of the last 10 website changes (sections 5.4 and 7.6). */
    record ChangeDto(String at, String userId, String name, String action, String summary) {}
    /**
     * Your own DM alerts. {@code v} changes with every change. {@code full} is advice: the bot decides when you save.
     * {@code sentToday} is null when off or unreadable; {@code pendingUntil} only while a setup is unfinished.
     */
    record AlertsDto(String v, boolean enabled, String state, List<String> sections, boolean full, int perDay, Integer sentToday, String pendingUntil,
                     List<String> extras) {}

    static AlertsDto alerts(FreebieDmService.Status s) {
        return new AlertsDto(s.version(), s.enabled(), s.state().name().toLowerCase(Locale.ROOT),
                Arrays.stream(FreebieSection.values()).filter(s.sections()::contains).map(PublicReads::section).toList(), s.full(),
                FreebieDm.DAILY_CAP, s.sentToday().isPresent() ? s.sentToday().getAsInt() : null,
                s.pendingUntil().map(AccountRoutes::time).orElse(null),
                Arrays.stream(org.bunnys.bunnynexus.freebies.FreebieDmNews.Extra.values()).filter(s.extras()::contains).map(e -> e.id).toList());
    }

    private final Logins logins;
    private final WebSessions sessions;
    private final DiscordView discord;
    private final GuildAccess access;
    private final Function<String, Optional<FreebieDmService.Status>> alerts;
    private final Function<String, List<WebAudit.Change>> changes;

    AccountRoutes(Logins logins, WebSessions sessions, DiscordView discord, GuildAccess access, Function<String, Optional<FreebieDmService.Status>> alerts,
                  Function<String, List<WebAudit.Change>> changes) {
        this.logins = logins; this.sessions = sessions; this.discord = discord; this.access = access; this.alerts = alerts; this.changes = changes;
    }

    void register(Router router) {
        router.param("guildId", id -> id.matches("[0-9]{17,20}"));
        router.add("POST", "/internal/v1/auth/exchange", Router.Kind.WRITE, RateLimiter.Limit.EXCHANGE, false, EXCHANGE_BUDGET, this::exchange);
        router.session("GET", "/internal/v1/session", Router.Kind.SESSION, RateLimiter.Limit.USER_READ, SESSION_BUDGET, this::session);
        router.session("DELETE", "/internal/v1/session", Router.Kind.WRITE, RateLimiter.Limit.USER_WRITE, SESSION_BUDGET, this::logout);
        router.session("DELETE", "/internal/v1/sessions", Router.Kind.WRITE, RateLimiter.Limit.USER_WRITE, SESSION_BUDGET, this::logoutEverywhere);
        router.session("GET", "/internal/v1/me/alerts", Router.Kind.SESSION, RateLimiter.Limit.USER_READ, SESSION_BUDGET, this::alerts);
        router.session("GET", "/internal/v1/guilds", Router.Kind.SESSION, RateLimiter.Limit.USER_READ, SESSION_BUDGET, this::guilds);
        router.session("GET", "/internal/v1/guilds/{guildId}", Router.Kind.SESSION, RateLimiter.Limit.USER_READ, SESSION_BUDGET, this::guild);
    }

    private static ApiResponse ok(Object dto) { return ApiResponse.json(200, Json.bytes(dto)); }

    private static Optional<ApiResponse> noQuery(ApiRequest request) {
        return request.unexpectedQuery(Set.of()).map(name -> ApiErrors.badRequest("Unknown query parameter: " + name));
    }

    ApiResponse exchange(ApiRequest request) {
        var bad = noQuery(request);
        if (bad.isPresent()) return bad.get();
        ExchangeBody body;
        try {
            body = Json.read(request.body(), ExchangeBody.class);
        } catch (Json.BadJson e) {
            return ApiErrors.badRequest(e.field.isEmpty() ? "The body is not valid JSON." : "Bad value: " + e.field);
        }
        if (body == null) return ApiErrors.badRequest("The body must be a JSON object.");
        return switch (logins.exchange(body.code(), body.codeVerifier(), body.redirectUri())) {
            case Logins.LoggedIn(var created) -> ok(new ExchangeDto(created.token(), time(created.session().expiresAt()), user(created.session())));
            case Logins.Refused r -> {
                ApiResponse response = ApiErrors.of(r.status(), r.code(), r.message());
                yield r.retryAfter() > 0 ? response.header("Retry-After", String.valueOf(r.retryAfter())) : response;
            }
        };
    }

    ApiResponse session(ApiRequest request) {
        var bad = noQuery(request);
        if (bad.isPresent()) return bad.get();
        var s = request.sessionUser();
        return ok(new SessionDto(user(s), time(s.expiresAt())));
    }

    ApiResponse logout(ApiRequest request) {
        var bad = noQuery(request);
        if (bad.isPresent()) return bad.get();
        sessions.delete(request.session().orElseThrow());
        return ApiResponse.empty(204);
    }

    ApiResponse logoutEverywhere(ApiRequest request) {
        var bad = noQuery(request);
        if (bad.isPresent()) return bad.get();
        sessions.deleteAll(request.sessionUser().userId());
        return ApiResponse.empty(204);
    }

    ApiResponse alerts(ApiRequest request) {
        var bad = noQuery(request);
        if (bad.isPresent()) return bad.get();
        var status = alerts.apply(request.sessionUser().userId());
        if (status.isEmpty()) return ApiErrors.busy("Free-game alerts are starting. Try again in a few seconds.");
        return ok(alerts(status.get()));
    }

    ApiResponse guilds(ApiRequest request) {
        var bad = noQuery(request);
        if (bad.isPresent()) return bad.get();
        List<GuildItemDto> out = new ArrayList<>();
        for (var g : request.sessionUser().guilds())
            out.add(new GuildItemDto(g.id(), g.name(), icon(g.id(), g.icon()), g.owner(), discord.guild(g.id()).isPresent(), g.permission().id()));
        return ok(new GuildListDto(out));
    }

    ApiResponse guild(ApiRequest request) {
        var bad = noQuery(request);
        if (bad.isPresent()) return bad.get();
        String guildId = request.param("guildId").orElseThrow();
        var checked = access.check(request.sessionUser(), guildId);
        if (checked instanceof GuildAccess.Denied(ApiResponse refused)) return refused;
        var info = ((GuildAccess.Allowed) checked).guild();
        var settings = discord.settings(guildId, request.sessionUser().userId());
        if (settings.isEmpty()) return ApiErrors.busy("Free-game alerts are starting. Try again in a few seconds.");
        return ok(guild(info, settings.get(), changes.apply(guildId)));
    }

    static GuildDto guild(DiscordView.GuildInfo info, GuildSettingsView.Snapshot s, List<WebAudit.Change> recent) {
        List<SectionDto> sections = new ArrayList<>();
        for (var section : s.sections()) {
            List<LauncherDto> launchers = section.launchers().stream().map(l -> new LauncherDto(l.store().id(), l.store().label(), l.on(),
                    l.channelId().orElse(null), l.roleId().orElse(null))).toList();
            sections.add(new SectionDto(PublicReads.section(section.section()), section.section().label(), section.on(),
                    section.channelId().orElse(null), section.roleId().orElse(null), section.reminderHours(), section.reminderPing(), launchers));
        }
        DealsBoardDto deals = s.deals().map(d -> new DealsBoardDto(true, d.channelId(), d.style().id, d.roleId().orElse(null),
                        Arrays.stream(DealStore.values()).filter(d.pingStores()::contains).map(st -> st.choice).toList(), d.pingEveryHours(),
                        consoleRoles(d.consoleRoles())))
                .orElse(new DealsBoardDto(false, null, null, null, List.of(), 0, consoleRoles(Map.of())));
        return new GuildDto(info.id(), info.name(), icon(info.id(), info.icon()), s.version(), sections,
                s.picker().map(p -> new PickerDto(p.channelId())).orElse(null), deals,
                s.channels().stream().map(c -> new ChannelDto(c.id(), c.name(), c.announcement(), c.problem().isEmpty(), c.problem().orElse(null))).toList(),
                s.roles().stream().map(r -> new RoleDto(r.id(), r.name(), r.color(), r.pickable(), r.problem().isEmpty(), r.problem().orElse(null))).toList(),
                recent.stream().map(c -> new ChangeDto(time(c.at()), c.userId(), c.name(), c.action(), c.summary())).toList());
    }

    static UserDto user(WebSessions.Session s) {
        return new UserDto(s.userId(), s.name(), s.avatar().filter(a -> a.matches("(a_)?[0-9a-f]{32}"))
                .map(a -> CDN + "/avatars/" + s.userId() + "/" + a + ".png").orElse(null));
    }

    static String icon(String guildId, Optional<String> hash) {
        return hash.filter(h -> h.matches("(a_)?[0-9a-f]{32}")).map(h -> CDN + "/icons/" + guildId + "/" + h + ".png").orElse(null);
    }

    /** An instant as the public DTOs write it: ISO-8601 UTC, whole seconds. */
    static String time(Instant at) { return at.truncatedTo(java.time.temporal.ChronoUnit.SECONDS).toString(); }
}
