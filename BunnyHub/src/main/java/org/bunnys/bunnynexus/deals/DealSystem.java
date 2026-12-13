package org.bunnys.bunnynexus.deals;

import net.dv8tion.jda.api.JDA;
import net.dv8tion.jda.api.Permission;
import net.dv8tion.jda.api.entities.channel.middleman.StandardGuildMessageChannel;
import net.dv8tion.jda.api.exceptions.ErrorResponseException;
import net.dv8tion.jda.api.requests.ErrorResponse;
import net.dv8tion.jda.api.utils.messages.MessageCreateData;
import net.dv8tion.jda.api.utils.messages.MessageEditData;
import org.bunnys.handler.BunnyHub;
import org.bunnys.handler.database.DB;
import org.bunnys.utils.BunnyLog;
import org.bunnys.utils.FailureDiagnostics;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.*;
import java.util.function.Supplier;

/**
 * The deals area (docs/deals): refreshes good deals from Steam, GOG, PlayStation, Xbox and Nintendo every 3 hours and keeps each server's deals board
 * current, all on one daemon thread. Commands and menus only read {@link #snapshot()}, which never blocks. Runs
 * whether or not the free-games system is on.
 */
public final class DealSystem {
    static final Duration AFTER_ERROR = Duration.ofMinutes(30);
    /** The least time between two posts of a posts-style board, for setup's description. */
    public static final long POST_GAP_HOURS = DealBoard.POST_GAP.toHours();
    /** The bot needs these in a channel to keep a board there. */
    public static final Permission[] BOARD_PERMISSIONS = {Permission.VIEW_CHANNEL, Permission.MESSAGE_SEND, Permission.MESSAGE_EMBED_LINKS};
    private static volatile DealSystem instance;

    private final DealConfig config;
    private final DealRepository repository;
    private final ScheduledExecutorService executor;
    private final DealFeed feed;
    /** Steam ratings for Nintendo deals (the eShop has none of its own). */
    private final org.bunnys.bunnynexus.ratings.SteamRatings steamRatings;
    /** Critics' scores for Nintendo games Steam does not have; empty without IGDB_CLIENT_ID and IGDB_CLIENT_SECRET. */
    private final Optional<org.bunnys.bunnynexus.ratings.IgdbRatings> criticRatings;
    private final Clock clock;
    private final DealBoard boards;
    private final DiscordBoards discord;
    private volatile DealSnapshot snapshot;

    private DealSystem(DealConfig config, DealRepository repository, Supplier<JDA> jda, Clock clock) {
        this.config = config;
        this.repository = repository;
        this.clock = clock;
        executor = Executors.newSingleThreadScheduledExecutor(Thread.ofPlatform().name("BunnyDeals").daemon().factory());
        feed = new DealFeed(clock, config.userAgent());
        steamRatings = new org.bunnys.bunnynexus.ratings.SteamRatings(config.userAgent());
        criticRatings = org.bunnys.bunnynexus.ratings.IgdbRatings.fromEnvironment(org.bunnys.handler.utils.TokenLoader::getEnvQuietly, config.userAgent());
        if (criticRatings.isEmpty()) BunnyLog.info("[Deals] IGDB not set up: Nintendo games that are not on Steam stay unrated.");
        discord = new DiscordBoards(jda);
        boards = new DealBoard(repository, discord, clock, Duration.ofSeconds(1));
        var saved = repository.loadSnapshot();
        prices = repository.prices();
        snapshot = saved.map(s -> s.withLowest(lowest(() -> DealPrices.current(prices, s.deals(), clock.instant())))).orElse(DealSnapshot.EMPTY);
        var refresh = new DealRefresh(new DealRefresh.Source() {
            @Override public DealFeed.Fetch steamSearch(String order) { return feed.steamSearch(order); }
            @Override public DealFeed.Fetch steamItems(List<Long> appIds) { return feed.steamItems(appIds); }
            @Override public DealFeed.Fetch gog() { return feed.gog(); }
            @Override public DealFeed.Fetch xbox(Optional<String> next) { return feed.xbox(next); }
            @Override public DealFeed.Fetch playstation() { return feed.playstation(); }
            @Override public DealFeed.Fetch playstationGame(String productId) { return feed.playstationGame(productId); }
            @Override public DealFeed.Fetch nintendo() { return feed.nintendo(); }
            @Override public boolean consoles() { return config.consoles(); }
            @Override public Optional<DealRefresh.SteamScore> steamRating(String title, Optional<String> publisher) {
                return switch (steamRatings.forTitle(title, publisher)) {
                    case org.bunnys.bunnynexus.ratings.SteamRatings.Found found ->
                            Optional.of(new DealRefresh.SteamScore(found.rating().percent(), (int) Math.min(Integer.MAX_VALUE, found.rating().reviews())));
                    default -> Optional.empty();
                };
            }
            @Override public Optional<DealRefresh.CriticScore> criticRating(String title, Optional<String> publisher) {
                return criticRatings.flatMap(igdb -> switch (igdb.forTitle(title, publisher)) {
                    case org.bunnys.bunnynexus.ratings.IgdbRatings.Found found -> Optional.of(new DealRefresh.CriticScore(found.score(), found.critics()));
                    case org.bunnys.bunnynexus.ratings.IgdbRatings.Failed failed -> {
                        BunnyLog.warning("[Deals] IGDB lookup failed: " + failed.why());
                        yield Optional.empty();
                    }
                    default -> Optional.empty();
                });
            }
        }, repository, clock, this::snapshot, published -> {
            // Each refresh records its prices; deals at the lowest price tracked for at least two weeks get a badge.
            var marked = published.withLowest(lowest(() -> DealPrices.update(prices, published.deals(), clock.instant())));
            snapshot = marked;
            // The refresh itself worked: a board problem must not fail it (and bring the next one 30 min early).
            try { boards.updateAll(marked); }
            catch (RuntimeException failure) { BunnyLog.warning("[Deals] Boards not updated | " + FailureDiagnostics.describe(failure)); }
        });
        refresh.withHealth(new org.bunnys.bunnynexus.health.SourceHealth(DealRefresh.sources(),
                new org.bunnys.bunnynexus.health.SourceHealth.Mongo(org.bunnys.handler.database.DB.getDatabase()),
                org.bunnys.bunnynexus.health.SourceHealth.discord(jda, org.bunnys.Deployment.testInstance())));
        repeat(refresh::run, DealRefresh.firstDelay(saved, clock.instant()));
    }

    public static Optional<DealSystem> current() { return Optional.ofNullable(instance); }

    /** The PlayStation and Xbox deal stores' health sources, for the Console page's status line. */
    public static List<org.bunnys.bunnynexus.health.SourceHealth.Source> consoleSources() {
        var ids = Set.of(DealRefresh.sourceId(DealStore.PLAYSTATION), DealRefresh.sourceId(DealStore.XBOX));
        return DealRefresh.sources().stream().filter(s -> ids.contains(s.id())).toList();
    }

    private final DealPrices.Store prices;

    /** Price history is a nice-to-have: if the database refuses it, deals still show, without badges. */
    private static Set<String> lowest(java.util.function.Supplier<Set<String>> read) {
        try { return read.get(); }
        catch (RuntimeException failure) {
            BunnyLog.warning("[Deals] Price history skipped | " + org.bunnys.utils.FailureDiagnostics.describe(failure));
            return Set.of();
        }
    }

    /** Off, with a logged reason, when DEALS_ENABLED=false or there is no database. */
    public static synchronized void start(BunnyHub client) {
        if (instance != null) return;
        List<String> warnings = new ArrayList<>();
        var config = DealConfig.fromEnvironment(warnings);
        warnings.forEach(w -> BunnyLog.warning("[Deals] " + w));
        if (!config.enabled()) { BunnyLog.info("[Deals] Off (DEALS_ENABLED=false)."); return; }
        if (client.getMongoManager() == null || !client.getMongoManager().isConnected()) { BunnyLog.warning("[Deals] Off: no database."); return; }
        try {
            var repository = new DealRepository(DB.getDatabase());
            repository.installIndexes();
            instance = new DealSystem(config, repository, client::getJDA, Clock.systemUTC());
            BunnyLog.success("[Deals] Started. Refresh every 3 h; boards edit in place, repost new deals at most once a day.");
        } catch (RuntimeException failure) {
            BunnyLog.warning("[Deals] Not started | " + FailureDiagnostics.describe(failure));
        }
    }

    public static synchronized void shutdown() {
        var system = instance;
        instance = null;
        if (system == null) return;
        system.executor.shutdownNow();
        system.feed.close();
        system.steamRatings.close();
        system.criticRatings.ifPresent(org.bunnys.bunnynexus.ratings.IgdbRatings::close);
    }

    /** The last good refresh; {@link DealSnapshot#EMPTY} before the first. */
    public DealSnapshot snapshot() { return snapshot; }
    public DealRepository repository() { return repository; }
    public DealConfig config() { return config; }
    public Instant now() { return clock.instant(); }

    /**
     * After setup turned a board on or changed it: post or edit it now (on the deals thread). A board message it
     * replaces is deleted only once the new one is out.
     */
    public void boardChanged(String guildId) {
        background(() -> boards.changed(guildId, snapshot));
    }

    /** After setup turned a board off: remove its messages (best effort). */
    public void removeBoardMessage(String guildId, String channelId, String messageId) {
        background(() -> discord.delete(guildId, channelId, messageId));
    }

    private void background(Runnable work) {
        try {
            executor.execute(() -> {
                try { work.run(); }
                catch (RuntimeException failure) { BunnyLog.warning("[Deals] Board update failed | " + FailureDiagnostics.describe(failure)); }
            });
        } catch (RejectedExecutionException stopped) { /* shutting down */ }
    }

    /** Runs {@code task} after {@code delay}, then again after whatever delay it returns. The thread never dies. */
    private void repeat(Callable<Duration> task, Duration delay) {
        try {
            executor.schedule(() -> {
                Duration next;
                try { next = task.call(); }
                catch (Exception failure) {
                    BunnyLog.warning("[Deals] Refresh failed; next try in 30 min | " + FailureDiagnostics.describe(failure));
                    next = AFTER_ERROR;
                }
                if (!executor.isShutdown()) repeat(task, next);
            }, Math.max(0, delay.toMillis()), TimeUnit.MILLISECONDS);
        } catch (RejectedExecutionException stopped) { /* shutting down */ }
    }

    /** Posts, edits and deletes board messages, with the same checks as free-game delivery. Blocking. */
    private record DiscordBoards(Supplier<JDA> jda) implements DealBoard.Discord {
        @Override public boolean ready() {
            JDA current = jda.get();
            return current != null && current.getStatus() == JDA.Status.CONNECTED;
        }

        @Override public DealBoard.Result post(String guildId, String channelId, MessageCreateData message) {
            var problem = channel(guildId, channelId);
            if (problem.failure != null) return DealBoard.Result.failed(problem.failure);
            try {
                var sent = problem.channel.sendMessage(message).setAllowedMentions(List.of()).submit().get(30, TimeUnit.SECONDS);
                return DealBoard.Result.ok(sent.getId());
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                return DealBoard.Result.failed("Discord refused the post");
            } catch (ExecutionException | TimeoutException | RuntimeException failure) {
                BunnyLog.warning("[Deals] Board post in " + guildId + " failed | " + FailureDiagnostics.describe(failure));
                return DealBoard.Result.failed("Discord refused the post");
            }
        }

        @Override public DealBoard.Result edit(String guildId, String channelId, String messageId, MessageEditData message) {
            var problem = channel(guildId, channelId);
            if (problem.failure != null) return DealBoard.Result.failed(problem.failure);
            try {
                problem.channel.editMessageById(messageId, message).submit().get(30, TimeUnit.SECONDS);
                return DealBoard.Result.edited();
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                return DealBoard.Result.failed("Discord refused the edit");
            } catch (ExecutionException failure) {
                if (failure.getCause() instanceof ErrorResponseException error && error.getErrorResponse() == ErrorResponse.UNKNOWN_MESSAGE)
                    return DealBoard.Result.missing();
                BunnyLog.warning("[Deals] Board edit in " + guildId + " failed | " + FailureDiagnostics.describe(failure));
                return DealBoard.Result.failed("Discord refused the edit");
            } catch (TimeoutException | RuntimeException failure) {
                return DealBoard.Result.failed("Discord refused the edit");
            }
        }

        @Override public void delete(String guildId, String channelId, String messageId) {
            var problem = channel(guildId, channelId);
            if (problem.channel == null) return;
            try { problem.channel.deleteMessageById(messageId).submit().get(30, TimeUnit.SECONDS); }
            catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); }
            catch (ExecutionException | TimeoutException | RuntimeException gone) { /* already deleted, or no access: nothing to clean */ }
        }

        private record Channel(StandardGuildMessageChannel channel, String failure) {}

        private Channel channel(String guildId, String channelId) {
            var guild = jda.get().getGuildById(guildId);
            if (guild == null) return new Channel(null, "I'm no longer in this server");
            var channel = guild.getChannelById(StandardGuildMessageChannel.class, channelId);
            if (channel == null) return new Channel(null, "the channel was deleted");
            if (!guild.getSelfMember().hasPermission(channel, BOARD_PERMISSIONS)) return new Channel(channel, "I can't post in that channel");
            return new Channel(channel, null);
        }
    }
}
