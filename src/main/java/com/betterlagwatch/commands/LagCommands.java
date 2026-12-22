package com.betterlagwatch.commands;

import com.betterlagwatch.BetterLagWatch;
import com.betterlagwatch.integration.Claims;
import com.betterlagwatch.profiler.GridStats;
import com.betterlagwatch.profiler.Report;
import com.betterlagwatch.profiler.Row;
import com.betterlagwatch.profiler.Spot;
import com.betterlagwatch.report.Diagnostics;
import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.arguments.DimensionArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static net.minecraft.commands.Commands.argument;
import static net.minecraft.commands.Commands.literal;

public final class LagCommands {
    static final int MAX_LISTED = 10;
    static final int ADMIN_LEVEL = 2;
    private static final int DEFAULT_SECONDS = 8;
    private static final int MAX_SECONDS = 120;
    static final String GRID = "ae2_grid";

    private LagCommands() {
    }

    record ChunkLoad(String dim, int x, int z, double micros, int sources, Row heaviest) {
        ChunkLoad add(Row row) {
            return new ChunkLoad(dim, x, z, micros + row.micros(), sources + 1,
                    row.micros() > heaviest.micros() ? row : heaviest);
        }
    }

    private record ChunkKey(String dim, int x, int z) {
    }

    @FunctionalInterface
    private interface SpotAction {
        int run(CommandSourceStack source, ServerLevel level, Spot spot) throws CommandSyntaxException;
    }

    public static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
        dispatcher.register(literal("lagwatch")
                .executes(context -> scan(context.getSource()))
                .then(literal("scan").executes(context -> scan(context.getSource())))
                .then(literal("world")
                        .requires(LagCommands::admin)
                        .executes(context -> world(context.getSource(), DEFAULT_SECONDS))
                        .then(argument("seconds", IntegerArgumentType.integer(1, MAX_SECONDS))
                                .executes(context -> world(context.getSource(),
                                        IntegerArgumentType.getInteger(context, "seconds")))))
                .then(literal("top").executes(context -> view(context.getSource(), "top")))
                .then(literal("ae2").executes(context -> view(context.getSource(), "ae2")))
                .then(literal("chunks").executes(context -> view(context.getSource(), "chunks")))
                .then(Overlay.command())
                .then(atSpot("tp", LagCommands::teleport).requires(LagCommands::admin))
                .then(atSpot("highlight", LagCommands::highlight)));
    }

    public static void show(ServerPlayer player, Report report, String view, boolean admin) {
        render(report, view, admin, spot -> Claims.owns(player, spot)).forEach(player::sendSystemMessage);
    }

    static List<Component> render(Report report, String view, boolean admin, Predicate<Spot> owned) {
        List<Component> lines = new ArrayList<>();
        lines.add(Component.literal(String.format(Locale.ROOT, "Lag %s (%s, %d ticks): %.2f ms/tick, %.1f TPS",
                view, report.scope(), report.ticks(), report.mspt(), report.tps())).withStyle(ChatFormatting.GOLD));
        List<Row> rows = visible(report.rows(), admin, owned).toList();
        switch (view) {
            case "top" -> {
                rows.stream().limit(MAX_LISTED).forEach(row -> lines.add(line(row, report.mspt(), admin)));
                Diagnostics.hints(rows, report.ticks()).forEach(hint -> lines.add(gray("Hint: " + hint)));
            }
            case "ae2" -> rows.stream().filter(row -> row.kind().startsWith("ae2_")).limit(MAX_LISTED).forEach(row -> {
                lines.add(line(row, report.mspt(), admin));
                if (row.grid() != null) {
                    lines.addAll(details(row.grid()));
                }
            });
            case "chunks" -> chunks(rows.stream()).stream().limit(MAX_LISTED)
                    .forEach(chunk -> lines.add(line(chunk, admin)));
            default -> throw new IllegalArgumentException("Unknown view: " + view);
        }
        if (lines.size() == 1) {
            lines.add(gray("Nothing measured here."));
        }
        return lines;
    }

    // A grid can span several claims, so its total would reveal other players' load.
    static Stream<Row> visible(List<Row> rows, boolean admin, Predicate<Spot> owned) {
        return rows.stream().filter(row -> admin || !row.kind().equals(GRID) && owned.test(row.spot()));
    }

    // Grid time already contains its nodes, so counting both would double it.
    static List<ChunkLoad> chunks(Stream<Row> rows) {
        Map<ChunkKey, ChunkLoad> chunks = new LinkedHashMap<>();
        rows.filter(row -> !row.kind().equals(GRID)).forEach(row -> {
            ChunkKey key = new ChunkKey(row.spot().dim(), row.spot().x() >> 4, row.spot().z() >> 4);
            chunks.compute(key, (k, load) -> load == null
                    ? new ChunkLoad(k.dim(), k.x(), k.z(), row.micros(), 1, row) : load.add(row));
        });
        return chunks.values().stream().sorted(Comparator.comparingDouble(ChunkLoad::micros).reversed()).toList();
    }

    static Optional<Row> find(Stream<Report> reports, Spot spot, boolean admin, Predicate<Spot> owned) {
        return reports.flatMap(report -> visible(report.rows(), admin, at -> at.equals(spot) && owned.test(at)))
                .filter(row -> row.spot().equals(spot))
                .findFirst();
    }

    private static Component line(Row row, double mspt, boolean admin) {
        String details = row.kind() + " from " + row.mod() + "\nSide: " + row.side() + "\nCalls: " + row.calls()
                + "\nOwner: " + Objects.requireNonNullElse(row.owner(), "none");
        MutableComponent text = Component.literal(String.format(Locale.ROOT, "%.1f µs (%.1f%%) ",
                row.micros(), row.percent(mspt))).withStyle(ChatFormatting.YELLOW);
        text.append(Component.literal(row.name() + " @ " + place(row.spot())).withStyle(style -> style
                .withColor(ChatFormatting.WHITE)
                .withHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT, Component.literal(details)))));
        return buttons(text, row, admin);
    }

    private static List<Component> details(GridStats grid) {
        List<Component> lines = new ArrayList<>();
        lines.add(gray("  Nodes: " + known(grid.nodes()) + ", storage buses: " + known(grid.storageBuses())
                + ", active CPUs: " + known(grid.activeCpus())));
        if (!grid.services().isEmpty()) {
            lines.add(gray(grid.services().entrySet().stream()
                    .sorted(Map.Entry.<String, Double>comparingByValue().reversed()
                            .thenComparing(Map.Entry.comparingByKey()))
                    .map(service -> service.getKey() + " " + (service.getValue() < 0 ? "unknown"
                            : String.format(Locale.ROOT, "%.1f µs/t", service.getValue())))
                    .collect(Collectors.joining(", ", "  Services: ", ""))));
        }
        return lines;
    }

    private static String known(int count) {
        return count < 0 ? "unknown" : Integer.toString(count);
    }

    private static Component gray(String text) {
        return Component.literal(text).withStyle(ChatFormatting.GRAY);
    }

    private static Component line(ChunkLoad chunk, boolean admin) {
        MutableComponent text = Component.literal(String.format(Locale.ROOT, "%.1f µs ", chunk.micros()))
                .withStyle(ChatFormatting.YELLOW);
        text.append(Component.literal(chunk.dim() + " chunk " + chunk.x() + " " + chunk.z() + ", " + chunk.sources()
                + (chunk.sources() == 1 ? " source" : " sources") + ", heaviest " + chunk.heaviest().name())
                .withStyle(ChatFormatting.WHITE));
        return buttons(text, chunk.heaviest(), admin);
    }

    private static Component buttons(MutableComponent text, Row row, boolean admin) {
        if (admin) {
            text.append(button(" [TP]", row.tp(), ChatFormatting.AQUA));
        }
        return text.append(button(" [Highlight]", "/lagwatch highlight " + place(row.spot()), ChatFormatting.GREEN));
    }

    private static Component button(String label, String command, ChatFormatting color) {
        return Component.literal(label).withStyle(style -> style.withColor(color)
                .withClickEvent(new ClickEvent(ClickEvent.Action.RUN_COMMAND, command))
                .withHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT, Component.literal(command))));
    }

    private static String place(Spot spot) {
        return spot.dim() + " " + spot.x() + " " + spot.y() + " " + spot.z();
    }

    static boolean admin(CommandSourceStack source) {
        // An elevated /execute as source can deliver output to an unprivileged player.
        return source.hasPermission(ADMIN_LEVEL)
                && (!(source.getEntity() instanceof ServerPlayer player) || player.hasPermissions(ADMIN_LEVEL));
    }

    private static int scan(CommandSourceStack source) throws CommandSyntaxException {
        return reply(source, BetterLagWatch.scan(source.getPlayerOrException()));
    }

    private static int world(CommandSourceStack source, int seconds) {
        return reply(source, BetterLagWatch.world(source.getServer(), seconds));
    }

    private static int reply(CommandSourceStack source, String status) {
        source.sendSuccess(() -> Component.literal(status), false);
        return 1;
    }

    private static int view(CommandSourceStack source, String view) throws CommandSyntaxException {
        ServerPlayer player = source.getPlayerOrException();
        boolean admin = admin(source);
        Optional<Report> report = reports(player, admin).findFirst();
        if (report.isEmpty()) {
            source.sendFailure(Component.literal("No report yet. Run /lagwatch scan first."));
            return 0;
        }
        show(player, report.get(), view, admin);
        return 1;
    }

    // Admins have both a server-wide report and their own scan, newest first.
    private static Stream<Report> reports(ServerPlayer player, boolean admin) {
        Stream<Report> own = Stream.ofNullable(BetterLagWatch.latest(player, false));
        return admin ? Stream.concat(own, Stream.ofNullable(BetterLagWatch.latest(player, true)))
                .sorted(Comparator.comparingLong(Report::timestamp).reversed()) : own;
    }

    private static LiteralArgumentBuilder<CommandSourceStack> atSpot(String name, SpotAction action) {
        return literal(name)
                .then(argument("dim", DimensionArgument.dimension())
                        .then(argument("x", IntegerArgumentType.integer())
                                .then(argument("y", IntegerArgumentType.integer())
                                        .then(argument("z", IntegerArgumentType.integer())
                                                .executes(context -> atSpot(context, action))))));
    }

    private static int atSpot(CommandContext<CommandSourceStack> context, SpotAction action)
            throws CommandSyntaxException {
        ServerLevel level = DimensionArgument.getDimension(context, "dim");
        Spot spot = new Spot(level.dimension().location().toString(), IntegerArgumentType.getInteger(context, "x"),
                IntegerArgumentType.getInteger(context, "y"), IntegerArgumentType.getInteger(context, "z"));
        return action.run(context.getSource(), level, spot);
    }

    private static int teleport(CommandSourceStack source, ServerLevel level, Spot spot)
            throws CommandSyntaxException {
        ServerPlayer player = source.getPlayerOrException();
        if (!Level.isInSpawnableBounds(new BlockPos(spot.x(), spot.y(), spot.z()))) {
            source.sendFailure(Component.translatable("commands.teleport.invalidPosition"));
            return 0;
        }
        // One block up so the player lands on top of the source instead of inside it.
        player.teleportTo(level, spot.x() + 0.5, spot.y() + 1.0, spot.z() + 0.5, Set.of(),
                player.getYRot(), player.getXRot());
        if (!Overlay.afterTeleport(player)) {
            Highlights.show(player, spot,
                    find(reports(player, true), spot, true, owned -> true).map(Row::micros).orElse(0.0));
        }
        source.sendSuccess(() -> Component.literal("Teleported to " + place(spot)), true);
        return 1;
    }

    private static int highlight(CommandSourceStack source, ServerLevel level, Spot spot)
            throws CommandSyntaxException {
        ServerPlayer player = source.getPlayerOrException();
        boolean admin = admin(source);
        Optional<Row> row = find(reports(player, admin), spot, admin, owned -> Claims.owns(player, owned));
        if (row.isEmpty()) {
            source.sendFailure(Component.literal("That spot is not in your latest report."));
            return 0;
        }
        Highlights.show(player, spot, row.get().micros());
        source.sendSuccess(() -> Component.literal("Highlighted " + row.get().name() + " @ " + place(spot)), false);
        return 1;
    }
}
