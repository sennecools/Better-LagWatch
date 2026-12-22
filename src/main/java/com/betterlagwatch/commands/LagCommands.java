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
import net.minecraft.network.chat.Style;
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
    static final int MAX_FINDINGS = 5;
    static final double MIN_LISTED_MICROS = 10.0;
    static final int ADMIN_LEVEL = 2;
    private static final int DEFAULT_SECONDS = 8;
    private static final int MAX_SECONDS = 120;
    static final String GRID = "ae2_grid";
    private static final String GRID_LABEL = "[AE2 Grid]";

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
                .then(literal("testalert")
                        .requires(LagCommands::admin)
                        .executes(context -> testAlert(context.getSource())))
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
        lines.add(Component.literal(String.format(Locale.ROOT, "Lag %s (%s, %d ticks): %.2f ms/tick, %.2f TPS",
                view, report.scope(), report.ticks(), report.mspt(), report.tps())).withStyle(ChatFormatting.GOLD));
        List<Row> rows = visible(report.rows(), admin, owned).toList();
        switch (view) {
            case "top" -> {
                List<Diagnostics.Finding> findings = findings(report, rows, admin);
                List<Diagnostics.Finding> server = findings.stream().filter(finding -> !measured(finding)).toList();
                lines.addAll(ranked(findings.stream(), server, rows, admin));
                server.forEach(finding -> {
                    lines.add(Component.literal("Server: ").withStyle(ChatFormatting.GOLD).append(title(finding)));
                    lines.addAll(fix(finding));
                });
                lines.addAll(sources("Most expensive sources:", rows, report, admin, false));
            }
            case "ae2" -> {
                lines.addAll(ranked(findings(report, rows, admin).stream().filter(Diagnostics.Finding::ae2), List.of(), rows, admin));
                lines.addAll(sources("Most expensive AE2 sources:", rows.stream().filter(LagCommands::ae2).toList(),
                        report, admin, true));
            }
            case "chunks" -> chunks(rows.stream()).stream().limit(MAX_LISTED)
                    .forEach(chunk -> lines.add(line(chunk, admin)));
            default -> throw new IllegalArgumentException("Unknown view: " + view);
        }
        if (lines.size() == 1) {
            lines.add(gray((view.equals("ae2") ? "No AE2 sources measured " : "Nothing measured ")
                    + (admin ? "here." : "in your claims. /lagwatch scan only covers land claimed by you or your team.")));
        }
        if (view.equals("ae2") && !admin) {
            lines.add(gray("Whole ME networks are only shown to admins, because a network can span several claims."));
        }
        return lines;
    }

    // Blocks such as quantum rings tick outside the grid, but the AE2 findings do count them.
    private static boolean ae2(Row row) {
        return row.kind().startsWith("ae2_") || row.mod().equals("ae2");
    }

    // Report rows are sorted, so the listed ones are a prefix and the first one left out is the most expensive.
    private static List<Component> sources(String title, List<Row> rows, Report report, boolean admin, boolean gridDetails) {
        List<Row> listed = rows.stream().limit(MAX_LISTED).takeWhile(row -> row.micros() >= MIN_LISTED_MICROS).toList();
        List<Component> lines = new ArrayList<>();
        if (!listed.isEmpty()) {
            lines.add(heading(title));
        }
        listed.forEach(row -> {
            lines.add(line(row, report, admin));
            if (gridDetails && row.grid() != null) {
                lines.addAll(details(row.grid()));
            }
        });
        int hidden = rows.size() - listed.size();
        if (hidden > 0) {
            lines.add(gray("Not shown: " + hidden + (hidden == 1 ? " smaller source, " : " smaller sources, at most ")
                    + cost(rows.get(listed.size()).micros()) + (hidden == 1 ? "." : " each.")));
        }
        return lines;
    }

    // Findings aggregate rows and the server-wide timeline, so players get them computed from their own rows only.
    private static List<Diagnostics.Finding> findings(Report report, List<Row> visible, boolean admin) {
        return Diagnostics.findings(admin ? report : withoutServerData(report, visible));
    }

    /** A player's own report without the server-wide timeline, which only admins may see. */
    public static Report shareable(Report report) {
        return withoutServerData(report, report.rows());
    }

    private static Report withoutServerData(Report report, List<Row> rows) {
        return new Report(report.timestamp(), report.scope(), report.ticks(),
                report.mspt(), report.tps(), report.heapBytes(), report.gcMillis(), rows);
    }

    public static Component link(String label, String url) {
        return Component.literal(label + url).withStyle(style -> style
                .withColor(ChatFormatting.AQUA)
                .withUnderlined(true)
                .withClickEvent(new ClickEvent(ClickEvent.Action.OPEN_URL, url)));
    }

    private static boolean measured(Diagnostics.Finding finding) {
        return finding.impactUs() > 0;
    }

    private static List<Component> ranked(Stream<Diagnostics.Finding> findings, List<Diagnostics.Finding> server,
            List<Row> visible, boolean admin) {
        List<Diagnostics.Finding> top = findings.filter(LagCommands::measured).limit(MAX_FINDINGS).toList();
        List<Component> lines = new ArrayList<>();
        if (Stream.concat(top.stream(), server.stream()).anyMatch(finding -> finding.fix().startsWith(Diagnostics.WARM_RESCAN))) {
            lines.add(Component.literal(Diagnostics.WARM_RESCAN).withStyle(ChatFormatting.YELLOW));
        }
        if (!top.isEmpty()) {
            lines.add(heading("Likely problems (hover for the reason; they can overlap, so do not add them up):"));
        }
        Map<String, Integer> fixes = new LinkedHashMap<>();
        for (int i = 0; i < top.size(); i++) {
            int rank = i + 1;
            lines.add(line(rank, top.get(i), visible, admin));
            Integer same = fixes.putIfAbsent(advice(top.get(i)), rank);
            lines.addAll(same == null || advice(top.get(i)).isEmpty() ? fix(top.get(i)) : List.of(gray("  Fix: same as #" + same)));
        }
        return lines;
    }

    private static List<Component> fix(Diagnostics.Finding finding) {
        return advice(finding).isEmpty() ? List.of() : List.of(gray("  Fix: " + advice(finding)));
    }

    private static String advice(Diagnostics.Finding finding) {
        return Diagnostics.withoutRescan(finding.fix());
    }

    // AE2 device findings name the block they face in both the title and the location.
    private static String location(Diagnostics.Finding finding) {
        int arrow = finding.title().indexOf(" -> ");
        String target = arrow < 0 ? "" : finding.title().substring(arrow);
        return finding.location().endsWith(target)
                ? finding.location().substring(0, finding.location().length() - target.length()) : finding.location();
    }

    private static Component title(Diagnostics.Finding finding) {
        String details = Stream.of(finding.why(), labelled("Owner: ", finding.owner()))
                .filter(part -> !part.isEmpty()).collect(Collectors.joining("\n"));
        String place = location(finding);
        int dimension = place.indexOf(" in ");
        String suffix = dimension > 0 && finding.title().endsWith(" at " + place.substring(0, dimension))
                ? place.substring(dimension) : labelled(" @ ", place);
        return Component.literal(finding.title() + suffix).withStyle(style -> {
            Style white = style.withColor(ChatFormatting.WHITE);
            return details.isEmpty() ? white
                    : white.withHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT, Component.literal(details)));
        });
    }

    private static Component line(int rank, Diagnostics.Finding finding, List<Row> visible, boolean admin) {
        MutableComponent text = Component.literal(String.format(Locale.ROOT, "#%d %s (%s) ",
                rank, cost(finding.impactUs()), percent(finding.percentOfTick()))).withStyle(ChatFormatting.RED);
        text.append(title(finding));
        if (finding.tp().isEmpty()) {
            return text;
        }
        if (admin) {
            text.append(button(" [TP]", finding.tp(), ChatFormatting.AQUA));
            text.append(button(" [Copy TP]", finding.tp(), ChatFormatting.AQUA, ClickEvent.Action.COPY_TO_CLIPBOARD));
        }
        visible.stream().filter(row -> row.tp().equals(finding.tp())).findFirst()
                .ifPresent(row -> text.append(highlightButton(row.spot())));
        return text;
    }

    private static String labelled(String label, String value) {
        return value.isEmpty() ? "" : label + value;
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

    private static Component line(Row row, Report report, boolean admin) {
        String owner = Objects.requireNonNullElse(row.owner(), "");
        String details = row.kind() + " from " + row.mod() + (row.side().isEmpty() ? "" : "\nSide: " + row.side())
                + "\nCalls: " + row.calls() + " in " + report.ticks() + (report.ticks() == 1 ? " tick" : " ticks")
                + "\nOwner: " + (owner.isEmpty() ? "none known" : owner);
        MutableComponent text = Component.literal(cost(row.micros()) + " (" + percent(row.percent(report.mspt())) + ") ")
                .withStyle(ChatFormatting.YELLOW);
        text.append(Component.literal(row.displayName() + " @ " + place(row.spot())).withStyle(style -> style
                .withColor(ChatFormatting.WHITE)
                .withHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT, Component.literal(details)))));
        if (row.kind().equals(GRID)) {
            String pivot = row.name().replace(GRID_LABEL, "").strip();
            text.append(gray(" pivot " + (pivot.isEmpty() ? "cable" : pivot)));
        }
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
                    .map(service -> service.getKey() + " " + (service.getValue() < 0 ? "unknown" : cost(service.getValue())))
                    .collect(Collectors.joining(", ", "  Services: ", ""))));
        }
        return lines;
    }

    private static String known(int count) {
        return count < 0 ? "unknown" : Integer.toString(count);
    }

    private static String cost(double micros) {
        // Decided on the rounded value, so 999.96 does not become "1000.0 µs/t".
        return micros < 999.95 ? String.format(Locale.ROOT, "%.1f µs/t", micros)
                : String.format(Locale.ROOT, "%.1f ms/t", micros / 1000.0);
    }

    private static String percent(double percent) {
        return percent > 0 && percent < 0.05 ? "<0.1%" : String.format(Locale.ROOT, "%.1f%%", percent);
    }

    private static Component heading(String text) {
        return Component.literal(text).withStyle(ChatFormatting.GOLD);
    }

    private static Component gray(String text) {
        return Component.literal(text).withStyle(ChatFormatting.GRAY);
    }

    private static Component line(ChunkLoad chunk, boolean admin) {
        MutableComponent text = Component.literal(cost(chunk.micros()) + " ")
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
        return text.append(highlightButton(row.spot()));
    }

    private static Component highlightButton(Spot spot) {
        return button(" [Highlight]", "/lagwatch highlight " + place(spot), ChatFormatting.GREEN);
    }

    private static Component button(String label, String command, ChatFormatting color) {
        return button(label, command, color, ClickEvent.Action.RUN_COMMAND);
    }

    private static Component button(String label, String command, ChatFormatting color, ClickEvent.Action action) {
        return Component.literal(label).withStyle(style -> style.withColor(color)
                .withClickEvent(new ClickEvent(action, command))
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

    private static int testAlert(CommandSourceStack source) {
        return reply(source, BetterLagWatch.testAlert(sent -> {
            if (sent) {
                source.sendSuccess(() -> Component.literal("Test alert sent to Discord.").withStyle(ChatFormatting.GREEN), false);
            } else {
                source.sendFailure(Component.literal("Could not send the test alert to Discord. See the server log for the reason."));
            }
        }));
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
        source.sendSuccess(() -> Component.literal("Highlighted " + row.get().displayName() + " @ " + place(spot)), false);
        return 1;
    }
}
