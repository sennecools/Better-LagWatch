package com.betterlagwatch.commands;

import com.betterlagwatch.BetterLagWatch;
import com.betterlagwatch.integration.Claims;
import com.betterlagwatch.overlay.HeatmapPayload;
import com.betterlagwatch.profiler.Report;
import com.betterlagwatch.profiler.Row;
import com.betterlagwatch.profiler.Spot;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.OptionalInt;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;

import static net.minecraft.commands.Commands.literal;

public final class Overlay {
    static final double RADIUS = 64;
    static final double REFRESH_DISTANCE = 24;

    private static final Set<UUID> OFF = new HashSet<>();
    private static final Map<UUID, Shown> SHOWN = new HashMap<>();

    private Overlay() {
    }

    /** Where a player stood when their overlay was sent. */
    record Center(String dim, double x, double y, double z) {
        static Center of(ServerPlayer player) {
            return new Center(player.level().dimension().location().toString(),
                    player.getX(), player.getY(), player.getZ());
        }

        boolean covers(Spot spot) {
            return within(new Center(spot.dim(), spot.x() + 0.5, spot.y() + 0.5, spot.z() + 0.5), RADIUS);
        }

        boolean needsRefresh(Center now) {
            return !within(now, REFRESH_DISTANCE);
        }

        private boolean within(Center other, double distance) {
            double dx = other.x - x;
            double dy = other.y - y;
            double dz = other.z - z;
            return dim.equals(other.dim) && dx * dx + dy * dy + dz * dz <= distance * distance;
        }
    }

    private record Shown(Report report, boolean world, Center center) {
    }

    static LiteralArgumentBuilder<CommandSourceStack> command() {
        return literal("overlay")
                .executes(context -> on(context.getSource()))
                .then(literal("on").executes(context -> on(context.getSource())))
                .then(literal("off").executes(context -> off(context.getSource())))
                .then(literal("clear").executes(context -> clear(context.getSource())));
    }

    /** Shows a finished scan unless the player turned the overlay off or may not see a world report. */
    public static void finished(ServerPlayer player, Report report, boolean world) {
        if (!world || player.hasPermissions(LagCommands.ADMIN_LEVEL)) {
            refreshIfEnabled(player, () -> send(player, report, world));
        }
    }

    /** Follows moving players, and hides a world report as soon as its viewer loses permission. */
    public static void tick(MinecraftServer server) {
        if (SHOWN.isEmpty()) {
            return;
        }
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            Shown shown = SHOWN.get(player.getUUID());
            if (shown == null) {
                continue;
            }
            if (shown.world() && !player.hasPermissions(LagCommands.ADMIN_LEVEL)) {
                hide(player);
            } else if (shown.center().needsRefresh(Center.of(player))) {
                send(player, shown.report(), shown.world());
            }
        }
    }

    /** Shows the newest report around the new position; false, when off or unsupported, asks for a vanilla highlight. */
    public static boolean afterTeleport(ServerPlayer player) {
        return refreshIfEnabled(player, () -> showNewest(player, player.hasPermissions(LagCommands.ADMIN_LEVEL)));
    }

    public static void logout(ServerPlayer player) {
        OFF.remove(player.getUUID());
        SHOWN.remove(player.getUUID());
    }

    public static void reset() {
        OFF.clear();
        SHOWN.clear();
    }

    private static boolean refreshIfEnabled(ServerPlayer player, Runnable refresh) {
        return refreshIfEnabled(HeatmapPayload.supported(player), OFF.contains(player.getUUID()), refresh);
    }

    // The result depends only on the client and its setting, never on whether the refresh had anything to show.
    static boolean refreshIfEnabled(boolean supported, boolean off, Runnable refresh) {
        if (!supported || off) {
            return false;
        }
        refresh.run();
        return true;
    }

    static List<HeatmapPayload.Entry> entries(Report report, boolean world, Center center, Predicate<Spot> owned) {
        // Distance first, because every claim lookup goes through reflection.
        List<Row> nearby = report.rows().stream().filter(row -> center.covers(row.spot())).toList();
        Map<Spot, HeatmapPayload.Entry> blocks = new LinkedHashMap<>();
        // Grid time already contains its nodes; rows arrive heaviest first, so the first one names the block.
        LagCommands.visible(nearby, world, owned).filter(row -> !row.kind().equals(LagCommands.GRID))
                .forEach(row -> blocks.merge(row.spot(), entry(row), (first, next) -> new HeatmapPayload.Entry(
                        first.dim(), first.x(), first.y(), first.z(),
                        first.microsPerTick() + next.microsPerTick(), first.label())));
        return blocks.values().stream()
                .sorted(Comparator.comparingDouble(HeatmapPayload.Entry::microsPerTick).reversed())
                .limit(HeatmapPayload.MAX_ENTRIES).toList();
    }

    private static HeatmapPayload.Entry entry(Row row) {
        Spot spot = row.spot();
        return new HeatmapPayload.Entry(spot.dim(), spot.x(), spot.y(), spot.z(), row.micros(), row.name());
    }

    // An empty result is sent too, so an older overlay never outlives a lost claim.
    private static int send(ServerPlayer player, Report report, boolean world) {
        Center center = Center.of(player);
        Set<UUID> identities = Claims.identities(player);
        List<HeatmapPayload.Entry> entries = entries(report, world, center, spot -> {
            UUID owner = Claims.ownerId(spot);
            return owner != null && identities.contains(owner);
        });
        HeatmapPayload.send(player, entries);
        SHOWN.put(player.getUUID(), new Shown(report, world, center));
        return entries.size();
    }

    private static void hide(ServerPlayer player) {
        SHOWN.remove(player.getUUID());
        HeatmapPayload.send(player, List.of());
    }

    // Returns the number of sources sent, or empty when the player has no report to show.
    private static OptionalInt showNewest(ServerPlayer player, boolean admin) {
        Report own = BetterLagWatch.latest(player, false);
        Report global = admin ? BetterLagWatch.latest(player, true) : null;
        boolean world = global != null && (own == null || global.timestamp() > own.timestamp());
        Report report = world ? global : own;
        if (report == null) {
            hide(player);
            return OptionalInt.empty();
        }
        return OptionalInt.of(send(player, report, world));
    }

    private static int on(CommandSourceStack source) throws CommandSyntaxException {
        ServerPlayer player = source.getPlayerOrException();
        if (!HeatmapPayload.supported(player)) {
            source.sendFailure(Component.literal("The overlay needs Better-LagWatch on your client."));
            return 0;
        }
        OFF.remove(player.getUUID());
        OptionalInt shown = showNewest(player, LagCommands.admin(source));
        if (shown.isEmpty()) {
            return reply(source, "Overlay on. It appears when your next scan finishes.");
        }
        int count = shown.getAsInt();
        return reply(source, count == 0 ? "Overlay on, but the latest report has nothing near you."
                : "Overlay on, showing " + count + (count == 1 ? " source" : " sources") + " near you.");
    }

    private static int off(CommandSourceStack source) throws CommandSyntaxException {
        ServerPlayer player = source.getPlayerOrException();
        OFF.add(player.getUUID());
        hide(player);
        return reply(source, "Overlay off. Use /lagwatch overlay on to show it again.");
    }

    private static int clear(CommandSourceStack source) throws CommandSyntaxException {
        hide(source.getPlayerOrException());
        return reply(source, "Overlay cleared.");
    }

    private static int reply(CommandSourceStack source, String status) {
        source.sendSuccess(() -> Component.literal(status), false);
        return 1;
    }
}
