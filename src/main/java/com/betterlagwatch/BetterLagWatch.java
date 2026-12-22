package com.betterlagwatch;

import com.betterlagwatch.commands.Highlights;
import com.betterlagwatch.commands.LagCommands;
import com.betterlagwatch.commands.Overlay;
import com.betterlagwatch.core.Config;
import com.betterlagwatch.core.Cooldowns;
import com.betterlagwatch.core.Session;
import com.betterlagwatch.core.Watchdog;
import com.betterlagwatch.integration.Claims;
import com.betterlagwatch.profiler.EntityCounter;
import com.betterlagwatch.profiler.HotspotInspector;
import com.betterlagwatch.profiler.Report;
import com.betterlagwatch.profiler.Row;
import com.betterlagwatch.profiler.Sampler;
import com.betterlagwatch.report.DiscordAlerts;
import com.betterlagwatch.report.Exports;
import com.betterlagwatch.report.ReportUploader;
import com.betterlagwatch.web.WebServer;
import com.mojang.logging.LogUtils;
import java.io.IOException;
import java.lang.management.GarbageCollectorMXBean;
import java.lang.management.ManagementFactory;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.storage.LevelResource;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStartedEvent;
import net.neoforged.neoforge.event.server.ServerStartingEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import org.slf4j.Logger;

@Mod(BetterLagWatch.MOD_ID)
public final class BetterLagWatch {
    public static final String MOD_ID = "betterlagwatch";

    private static final Logger LOGGER = LogUtils.getLogger();
    private static final int ADMIN_PERMISSION = 2;
    private static final int EXPORT_STOP_SECONDS = 5;
    private static final String NOT_READY = "The server is not ready for a scan yet.";

    // Holds all per-server state, so dropping it on stop leaves nothing behind for the next world.
    private static Engine engine;

    public BetterLagWatch() {
        IEventBus events = NeoForge.EVENT_BUS;
        events.addListener((RegisterCommandsEvent event) -> LagCommands.register(event.getDispatcher()));
        events.addListener((ServerStartingEvent event) -> engine = new Engine(event.getServer(), Config.load()));
        events.addListener(BetterLagWatch::started);
        events.addListener(EventPriority.HIGHEST, BetterLagWatch::beforeTick);
        events.addListener(EventPriority.LOWEST, BetterLagWatch::afterTick);
        events.addListener(BetterLagWatch::loggedOut);
        events.addListener((ServerStoppingEvent event) -> stop());
        // A crash skips the stopping event.
        events.addListener((ServerStoppedEvent event) -> stop());
    }

    /** Starts a scan of the player's own and team claims, and returns the status to show in chat. */
    public static String scan(ServerPlayer player) {
        return engine == null ? NOT_READY : engine.scan(player);
    }

    /** Starts a scan of every loaded dimension, and returns the status to show in chat. */
    public static String world(MinecraftServer server, int seconds) {
        return engine == null ? NOT_READY : engine.world(seconds);
    }

    /** Sends a Discord test alert in the background, and returns the status to show in chat; the result arrives on the server thread. */
    public static String testAlert(Consumer<Boolean> onServerThread) {
        return engine == null ? "The server is not ready to send alerts yet." : engine.testAlert(onServerThread);
    }

    /** The latest world or auto report for an admin, else the player's own latest report; null when there is none. */
    public static Report latest(ServerPlayer player, boolean admin) {
        if (engine == null) {
            return null;
        }
        return admin ? engine.latestWorld : engine.latestByPlayer.get(player.getUUID());
    }

    private static void started(ServerStartedEvent event) {
        if (engine != null) {
            engine.started();
        }
    }

    private static void beforeTick(ServerTickEvent.Pre event) {
        if (engine != null) {
            engine.beforeTick();
        }
    }

    private static void afterTick(ServerTickEvent.Post event) {
        if (engine != null) {
            engine.afterTick();
        }
    }

    private static void loggedOut(PlayerEvent.PlayerLoggedOutEvent event) {
        if (engine != null && event.getEntity() instanceof ServerPlayer player) {
            engine.forget(player);
        }
    }

    private static void stop() {
        if (engine != null) {
            Engine stopping = engine;
            engine = null;
            stopping.close();
        }
    }

    private static final class Engine {
        private final MinecraftServer server;
        private final Config config;
        private final Watchdog watchdog;
        private final Cooldowns cooldowns = new Cooldowns();
        private final Map<UUID, Report> latestByPlayer = new HashMap<>();
        private final ExecutorService exports = Executors.newSingleThreadExecutor(
                Thread.ofPlatform().name("BetterLagWatch export").daemon().factory());

        private final ReportUploader uploader;
        private final DiscordAlerts alerts;

        private WebServer web;
        private Report latestWorld;
        private Session session;
        private boolean autoPending;
        private long tickStartNanos;

        private Engine(MinecraftServer server, Config config) {
            this.server = server;
            this.config = config;
            this.watchdog = new Watchdog(config);
            this.uploader = config.webUi().uploads() ? new ReportUploader(config) : null;
            this.alerts = new DiscordAlerts(config, uploader);
        }

        private void started() {
            startWeb();
            watchdog.start(System.nanoTime());
        }

        private void startWeb() {
            if (!config.webUi().enabled()) {
                return;
            }
            try {
                web = WebServer.start(server.getWorldPath(LevelResource.ROOT), config.webUi());
                LOGGER.info("Lag report dashboard is available at {}", web.url());
            } catch (IOException | RuntimeException e) {
                LOGGER.error("Could not start the lag report dashboard, continuing without it", e);
            }
        }

        private String scan(ServerPlayer player) {
            if (session != null) {
                return busy();
            }
            long now = System.nanoTime();
            Set<UUID> identities = Claims.identities(player);
            long remaining = identities.stream().mapToLong(id -> cooldowns.remainingSeconds(id, now)).max().orElse(0);
            if (remaining > 0) {
                return "You or your team scanned recently, try again in " + remaining + " s.";
            }
            identities.forEach(id -> cooldowns.mark(id, now, config.scanCooldownSeconds()));
            session = Session.player(player.getUUID(), identities, config.scanSeconds());
            return "Scanning your claims for " + config.scanSeconds() + " s...";
        }

        private String world(int seconds) {
            if (session != null) {
                return busy();
            }
            session = Session.world(seconds);
            return "Scanning all dimensions for " + seconds + " s...";
        }

        private String testAlert(Consumer<Boolean> onServerThread) {
            if (config.webhookUrl().isBlank()) {
                return "No valid Discord webhook is configured, so there is nothing to test.";
            }
            CompletableFuture.supplyAsync(() -> alert(alerts::sendTest), exports)
                    .thenAccept(sent -> server.executeIfPossible(() -> {
                        if (engine == this) {
                            onServerThread.accept(sent);
                        }
                    }));
            return "Sending a test alert to Discord...";
        }

        private static boolean alert(BooleanSupplier sending) {
            try {
                return sending.getAsBoolean();
            } catch (RuntimeException e) {
                // Only the type: exception messages can carry the secret webhook URL.
                LOGGER.error("Could not send the Discord alert: {}", e.getClass().getSimpleName());
                return false;
            }
        }

        private String busy() {
            return "Another scan is already running, try again in a moment.";
        }

        // Sessions begin here rather than in the command, so that every measured tick is a whole tick.
        private void beforeTick() {
            tickStartNanos = System.nanoTime();
            if (session == null && autoPending) {
                autoPending = false;
                session = Session.auto(config.autoSeconds());
            }
            if (session != null && !session.started()) {
                Session starting = session;
                Sampler.start(starting.player() == null ? spot -> true : spot -> starting.allows(Claims.ownerId(spot)));
                starting.start(tickStartNanos, gcMillis());
            }
        }

        private void afterTick() {
            long now = System.nanoTime();
            if (watchdog.tick(now, now - tickStartNanos)) {
                autoPending = true;
            }
            if (session != null && session.started() && sample(now) && hasEnoughTicks()) {
                finish();
            }
            Highlights.tick(server);
            Overlay.tick(server);
        }

        // Runs after the tick's end time is taken, so counting never inflates the measured MSPT.
        private boolean sample(long tickEndNanos) {
            int entities = 0;
            int chunks = 0;
            for (ServerLevel level : server.getAllLevels()) {
                entities += ((EntityCounter) level).betterlagwatch$entityCount();
                chunks += level.getChunkSource().getLoadedChunksCount();
            }
            return session.tick(tickStartNanos, tickEndNanos, entities, chunks);
        }

        // Severe lag can fill the time limit with a handful of ticks, so an auto scan keeps running until it has enough.
        private boolean hasEnoughTicks() {
            return !session.scope().equals("auto") || watchdog.hasEnoughTicks(session.ticks());
        }

        private void finish() {
            Session done = session;
            session = null;
            List<Row> rows = HotspotInspector.enrich(server, Sampler.finish(done.ticks(), Claims::owner));
            long heapBytes = ManagementFactory.getMemoryMXBean().getHeapMemoryUsage().getUsed();
            if (done.player() == null) {
                latestWorld = done.report(System.currentTimeMillis(), heapBytes, gcMillis(), rows);
                export(latestWorld);
                notifyAdmins(latestWorld);
                return;
            }
            // Looked up again because a respawn replaces the player object.
            ServerPlayer player = server.getPlayerList().getPlayer(done.player());
            if (player == null) {
                return;
            }
            List<Row> visible = done.visible(rows, Claims.identities(player), Claims::ownerId);
            Report report = done.report(System.currentTimeMillis(), heapBytes, gcMillis(), visible);
            latestByPlayer.put(player.getUUID(), report);
            export(report);
            player.sendSystemMessage(Component.literal("Claim scan finished.").withStyle(ChatFormatting.GREEN));
            LagCommands.show(player, report, "top", false);
            sharePlayer(player, report);
            Overlay.finished(player, report, false);
        }

        private void notifyAdmins(Report report) {
            String text = String.format(Locale.ROOT, "%s finished: %.2f MSPT, %.2f TPS, %d sources over %d ticks. Use /lagwatch top for details.",
                    report.scope().equals("auto") ? "Automatic lag scan" : "World scan",
                    report.mspt(), report.tps(), report.rows().size(), report.ticks());
            LOGGER.info(text);
            boolean uploading = uploader != null && report.scope().equals("world");
            Component message = Component.literal(text).withStyle(ChatFormatting.GOLD);
            for (ServerPlayer player : server.getPlayerList().getPlayers()) {
                if (player.hasPermissions(ADMIN_PERMISSION)) {
                    player.sendSystemMessage(message);
                    if (!uploading) {
                        sendDashboardLink(player);
                    }
                    Overlay.finished(player, report, true);
                }
            }
            if (uploading) {
                upload(report, this::sendWorldLink);
            }
        }

        private void sharePlayer(ServerPlayer player, Report report) {
            boolean admin = player.hasPermissions(ADMIN_PERMISSION);
            if (uploader == null) {
                if (admin) {
                    sendDashboardLink(player);
                }
                return;
            }
            UUID id = player.getUUID();
            upload(admin ? report : LagCommands.shareable(report), link -> {
                ServerPlayer current = server.getPlayerList().getPlayer(id);
                // An admin's upload holds server-wide data, so it is not for a player who lost that permission meanwhile.
                if (current != null && (!admin || current.hasPermissions(ADMIN_PERMISSION))) {
                    sendReportLink(current, link);
                }
            });
        }

        private void sendWorldLink(Optional<String> link) {
            link.ifPresent(url -> LOGGER.info("World scan report is available at {}", url));
            for (ServerPlayer player : server.getPlayerList().getPlayers()) {
                if (player.hasPermissions(ADMIN_PERMISSION)) {
                    sendReportLink(player, link);
                }
            }
        }

        private void upload(Report report, Consumer<Optional<String>> onServerThread) {
            uploader.upload(report).thenAccept(link -> server.executeIfPossible(() -> {
                if (engine == this) {
                    onServerThread.accept(link);
                }
            }));
        }

        private void sendReportLink(ServerPlayer player, Optional<String> link) {
            if (link.isPresent()) {
                player.sendSystemMessage(LagCommands.link("Open report: ", link.get()));
                return;
            }
            player.sendSystemMessage(Component.literal("Could not share the report online. Use /lagwatch top for details.")
                    .withStyle(ChatFormatting.YELLOW));
            if (player.hasPermissions(ADMIN_PERMISSION)) {
                sendDashboardLink(player);
            }
        }

        private void sendDashboardLink(ServerPlayer admin) {
            if (web != null) {
                admin.sendSystemMessage(LagCommands.link("Open dashboard: ", web.url()));
            }
        }

        private void export(Report report) {
            Path worldRoot = server.getWorldPath(LevelResource.ROOT);
            exports.execute(() -> {
                try {
                    Exports.save(worldRoot, report, config);
                } catch (RuntimeException e) {
                    LOGGER.error("Could not export the {} report", report.scope(), e);
                }
                alert(() -> alerts.send(report, System.nanoTime()));
            });
        }

        // Cooldowns stay, otherwise reconnecting would reset them.
        private void forget(ServerPlayer player) {
            if (session != null && player.getUUID().equals(session.player())) {
                session = null;
                Sampler.cancel();
            }
            latestByPlayer.remove(player.getUUID());
            Highlights.clear(player);
            Overlay.logout(player);
        }

        private void close() {
            session = null;
            Sampler.cancel();
            Highlights.reset();
            Overlay.reset();
            if (web != null) {
                web.close();
                web = null;
            }
            if (uploader != null) {
                uploader.close();
            }
            exports.shutdown();
            try {
                if (!exports.awaitTermination(EXPORT_STOP_SECONDS, TimeUnit.SECONDS)) {
                    LOGGER.warn("Dropping unfinished lag report exports");
                    exports.shutdownNow();
                }
            } catch (InterruptedException e) {
                exports.shutdownNow();
                Thread.currentThread().interrupt();
            }
        }

        // ZGC and Shenandoah "Cycles" beans count concurrent work that does not pause the server.
        private static long gcMillis() {
            return ManagementFactory.getGarbageCollectorMXBeans().stream()
                    .filter(bean -> !bean.getName().endsWith("Cycles"))
                    .mapToLong(GarbageCollectorMXBean::getCollectionTime)
                    .filter(millis -> millis > 0)
                    .sum();
        }
    }
}
