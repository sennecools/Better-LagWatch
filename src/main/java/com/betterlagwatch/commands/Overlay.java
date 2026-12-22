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
import net.minecraft.server.level.ServerPlayer;

import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;

import static net.minecraft.commands.Commands.literal;

public final class Overlay {
    private static final Set<UUID> OFF = new HashSet<>();

    private Overlay() {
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
        if (OFF.contains(player.getUUID()) || world && !player.hasPermissions(LagCommands.ADMIN_LEVEL)
                || !HeatmapPayload.supported(player)) {
            return;
        }
        send(player, report, world);
    }

    public static void logout(ServerPlayer player) {
        OFF.remove(player.getUUID());
    }

    public static void reset() {
        OFF.clear();
    }

    static List<HeatmapPayload.Entry> entries(Report report, boolean world, Predicate<Spot> owned) {
        Map<Spot, HeatmapPayload.Entry> blocks = new LinkedHashMap<>();
        // Grid time already contains its nodes; rows arrive heaviest first, so the first one names the block.
        LagCommands.visible(report.rows(), world, owned).filter(row -> !row.kind().equals(LagCommands.GRID))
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
        Set<UUID> identities = Claims.identities(player);
        List<HeatmapPayload.Entry> entries = entries(report, world, spot -> {
            UUID owner = Claims.ownerId(spot);
            return owner != null && identities.contains(owner);
        });
        HeatmapPayload.send(player, entries);
        return entries.size();
    }

    private static int on(CommandSourceStack source) throws CommandSyntaxException {
        ServerPlayer player = source.getPlayerOrException();
        if (!HeatmapPayload.supported(player)) {
            source.sendFailure(Component.literal("The overlay needs Better-LagWatch on your client."));
            return 0;
        }
        OFF.remove(player.getUUID());
        Report own = BetterLagWatch.latest(player, false);
        Report global = LagCommands.admin(source) ? BetterLagWatch.latest(player, true) : null;
        boolean world = global != null && (own == null || global.timestamp() > own.timestamp());
        Report report = world ? global : own;
        if (report == null) {
            HeatmapPayload.send(player, List.of());
            return reply(source, "Overlay on. It appears when your next scan finishes.");
        }
        int shown = send(player, report, world);
        return reply(source, shown == 0 ? "Overlay on, but the latest report has nothing to show."
                : "Overlay on, showing " + shown + (shown == 1 ? " source." : " sources."));
    }

    private static int off(CommandSourceStack source) throws CommandSyntaxException {
        ServerPlayer player = source.getPlayerOrException();
        OFF.add(player.getUUID());
        HeatmapPayload.send(player, List.of());
        return reply(source, "Overlay off. Use /lagwatch overlay on to show it again.");
    }

    private static int clear(CommandSourceStack source) throws CommandSyntaxException {
        HeatmapPayload.send(source.getPlayerOrException(), List.of());
        return reply(source, "Overlay cleared.");
    }

    private static int reply(CommandSourceStack source, String status) {
        source.sendSuccess(() -> Component.literal(status), false);
        return 1;
    }
}
