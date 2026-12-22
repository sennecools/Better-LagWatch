package com.betterlagwatch.commands;

import com.betterlagwatch.profiler.GridStats;
import com.betterlagwatch.profiler.Report;
import com.betterlagwatch.profiler.Row;
import com.betterlagwatch.profiler.Spot;
import com.betterlagwatch.report.Diagnostics;
import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.ParseResults;
import com.mojang.brigadier.tree.CommandNode;
import net.minecraft.SharedConstants;
import net.minecraft.commands.CommandSource;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.phys.Vec2;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LagCommandsTest {
    private static final String DIM = "minecraft:overworld";
    private static final Spot MINE = new Spot(DIM, 5, 64, 5);
    private static final Spot THEIRS = new Spot(DIM, 6, 64, 6);
    private static final Predicate<Spot> OWNED = MINE::equals;

    private final CommandDispatcher<CommandSourceStack> dispatcher = new CommandDispatcher<>();

    private static CommandSourceStack source(int permissionLevel) {
        return new CommandSourceStack(CommandSource.NULL, Vec3.ZERO, Vec2.ZERO, null, permissionLevel, "test",
                Component.literal("test"), null, null);
    }

    private static Row row(Spot spot, String kind, String name, double micros) {
        return new Row(spot, kind, name, "mod", "server", "owner", micros, 1);
    }

    private static Row grid(Spot spot, double micros, GridStats stats) {
        return new Row(spot, "ae2_grid", "Grid", "ae2", "", "owner", micros, 1, stats);
    }

    private static Report report(Row... rows) {
        return new Report(1, "world", 160, 10, 20, 0, 0, List.of(rows));
    }

    private static List<String> commands(List<Component> lines) {
        return lines.stream().flatMap(line -> line.toFlatList().stream())
                .map(part -> part.getStyle().getClickEvent()).filter(Objects::nonNull)
                .map(ClickEvent::getValue).toList();
    }

    private static String text(List<Component> lines) {
        return lines.stream().map(Component::getString).collect(Collectors.joining("\n"));
    }

    private boolean runs(String command, int permissionLevel) {
        ParseResults<CommandSourceStack> parsed = dispatcher.parse(command, source(permissionLevel));
        return !parsed.getReader().canRead() && parsed.getExceptions().isEmpty()
                && parsed.getContext().getCommand() != null;
    }

    @BeforeAll
    static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    @BeforeEach
    void register() {
        LagCommands.register(dispatcher);
    }

    @Test
    void registersTheWholeTree() {
        CommandNode<CommandSourceStack> root = dispatcher.getRoot().getChild("lagwatch");

        assertNotNull(root.getCommand());
        assertEquals(Set.of("scan", "world", "top", "ae2", "chunks", "tp", "highlight", "overlay"),
                root.getChildren().stream().map(CommandNode::getName).collect(Collectors.toSet()));
    }

    @Test
    void onlyWorldAndTeleportNeedPermission() {
        for (String command : List.of("lagwatch", "lagwatch scan", "lagwatch top", "lagwatch ae2", "lagwatch chunks",
                "lagwatch overlay", "lagwatch overlay on", "lagwatch overlay off", "lagwatch overlay clear",
                "lagwatch highlight minecraft:overworld 1 2 3")) {
            assertTrue(runs(command, 0), command);
        }
        for (String command : List.of("lagwatch world", "lagwatch world 5", "lagwatch tp minecraft:overworld 1 2 3")) {
            assertFalse(runs(command, 1), command);
            assertTrue(runs(command, 2), command);
        }
    }

    @Test
    void worldSecondsAreBounded() {
        assertFalse(runs("lagwatch world 0", 2));
        assertTrue(runs("lagwatch world 1", 2));
        assertTrue(runs("lagwatch world 120", 2));
        assertFalse(runs("lagwatch world 121", 2));
    }

    @Test
    void adminButtonsUseTheExactCoordinatesAndParse() {
        Row row = row(new Spot("minecraft:the_nether", -17, -3, 40), "block", "Hopper", 50);

        List<String> commands = commands(LagCommands.render(report(row), "top", true, spot -> false));

        assertEquals(List.of("/lagwatch tp minecraft:the_nether -17 -3 40",
                "/lagwatch highlight minecraft:the_nether -17 -3 40"), commands);
        commands.forEach(command -> assertTrue(runs(command.substring(1), 2), command));
    }

    @Test
    void playersSeeOnlyOwnedRowsWithoutTeleport() {
        Report report = report(row(THEIRS, "block", "Secret", 90), row(MINE, "block", "Hopper", 50));

        List<Component> lines = LagCommands.render(report, "top", false, OWNED);

        assertEquals(List.of("/lagwatch highlight minecraft:overworld 5 64 5"), commands(lines));
        assertFalse(text(lines).contains("Secret"));
    }

    @Test
    void playersNeverSeeGridsEvenInTheirOwnClaim() {
        Report report = report(row(MINE, "ae2_grid", "Grid", 90), row(MINE, "ae2_node", "Drive", 50));

        for (String view : List.of("top", "ae2", "chunks")) {
            String text = text(LagCommands.render(report, view, false, OWNED));
            assertFalse(text.contains("Grid"), view);
            assertTrue(text.contains("Drive"), view);
        }
        assertTrue(text(LagCommands.render(report, "ae2", true, OWNED)).contains("Grid"));
    }

    @Test
    void ae2ViewSkipsOtherKinds() {
        Report report = report(row(MINE, "block", "Hopper", 90), row(MINE, "ae2_node", "Drive", 50));

        assertFalse(text(LagCommands.render(report, "ae2", true, OWNED)).contains("Hopper"));
    }

    @Test
    void ae2ViewShowsGridStatsWithServicesHeaviestFirst() {
        GridStats stats = new GridStats(1200, 14, 3, Map.of("CraftingService", 2.5, "TickManagerService", 80.0,
                "PathingService", -1.0));

        List<Component> lines = LagCommands.render(report(grid(MINE, 90, stats), row(MINE, "ae2_node", "Drive", 50)),
                "ae2", true, OWNED);

        assertEquals(5, lines.size());
        assertEquals("  Nodes: 1200, storage buses: 14, active CPUs: 3", lines.get(2).getString());
        assertEquals("  Services: TickManagerService 80.0 µs/t, CraftingService 2.5 µs/t, PathingService unknown",
                lines.get(3).getString());
        assertTrue(lines.get(4).getString().contains("Drive"));
    }

    @Test
    void ae2ViewMarksUnknownCountsAndSkipsMissingStats() {
        String unknown = text(LagCommands.render(report(grid(MINE, 90, new GridStats(-1, -1, -1, Map.of()))),
                "ae2", true, OWNED));

        assertTrue(unknown.contains("Nodes: unknown, storage buses: unknown, active CPUs: unknown"), unknown);
        assertFalse(unknown.contains("Services"), unknown);
        assertEquals(2, LagCommands.render(report(row(MINE, "ae2_grid", "Grid", 90)), "ae2", true, OWNED).size());
    }

    @Test
    void topEndsWithTheHintsForVisibleRowsOnly() {
        Row secretGrid = grid(MINE, 9_000, new GridStats(9_000, 900, 90, Map.of("TickManagerService", 8_000.0)));
        Row secretBlock = row(THEIRS, "block", "Secret", 8_000);
        Row own = row(MINE, "block", "Hopper", 7_000);

        assertHints(List.of(secretGrid, secretBlock, own), LagCommands.render(
                report(secretGrid, secretBlock, own), "top", true, OWNED));
        assertHints(List.of(own), LagCommands.render(report(secretGrid, secretBlock, own), "top", false, OWNED));
    }

    private static void assertHints(List<Row> visible, List<Component> lines) {
        assertEquals(Diagnostics.hints(visible).stream().map(hint -> "Hint: " + hint).toList(),
                lines.stream().skip(1 + visible.size()).map(Component::getString).toList());
    }

    @Test
    void chunkTotalsLeaveOutForeignRowsInTheSameChunk() {
        Report report = report(row(THEIRS, "block", "Secret", 90), row(MINE, "block", "Hopper", 50));

        String text = text(LagCommands.render(report, "chunks", false, OWNED));

        assertTrue(text.contains("50.0 µs " + DIM + " chunk 0 0, 1 source, heaviest Hopper"), text);
        assertFalse(text.contains("Secret"));
    }

    @Test
    void chunksSumWithoutGridsAndSortByTotal() {
        List<LagCommands.ChunkLoad> chunks = LagCommands.chunks(Stream.of(
                row(MINE, "ae2_grid", "Grid", 500),
                row(new Spot(DIM, -1, 0, -1), "block", "Single", 60),
                row(MINE, "block", "First", 50),
                row(THEIRS, "entity", "Second", 40),
                row(new Spot("minecraft:the_nether", 5, 64, 5), "block", "Nether", 10)));

        assertEquals(List.of(90.0, 60.0, 10.0), chunks.stream().map(LagCommands.ChunkLoad::micros).toList());
        assertEquals("First", chunks.get(0).heaviest().name());
        assertEquals(2, chunks.get(0).sources());
        assertEquals(-1, chunks.get(1).x());
        assertEquals(-1, chunks.get(1).z());
    }

    @Test
    void listsAreCapped() {
        Row[] rows = IntStream.range(0, 40).mapToObj(i -> row(new Spot(DIM, i * 16, 64, 0), "block", "Hopper", 40 - i))
                .toArray(Row[]::new);

        assertEquals(LagCommands.MAX_LISTED,
                commands(LagCommands.render(report(rows), "top", false, spot -> true)).size());
        assertEquals(LagCommands.MAX_LISTED + 1, LagCommands.render(report(rows), "chunks", true, OWNED).size());
    }

    @Test
    void emptyAndUnknownViews() {
        assertTrue(text(LagCommands.render(report(), "top", true, OWNED)).contains("Nothing measured"));
        assertThrows(IllegalArgumentException.class, () -> LagCommands.render(report(), "nope", true, OWNED));
    }

    @Test
    void highlightNeedsAReportedAndOwnedSpot() {
        Report report = report(row(THEIRS, "block", "Secret", 90), row(MINE, "ae2_grid", "Grid", 70),
                row(MINE, "ae2_node", "Drive", 50));

        assertEquals("Drive", LagCommands.find(Stream.of(report), MINE, false, OWNED).orElseThrow().name());
        assertTrue(LagCommands.find(Stream.of(report), THEIRS, false, OWNED).isEmpty());
        assertEquals("Secret", LagCommands.find(Stream.of(report), THEIRS, true, OWNED).orElseThrow().name());
        assertTrue(LagCommands.find(Stream.of(report), new Spot(DIM, 1, 1, 1), true, OWNED).isEmpty());
        assertTrue(LagCommands.find(Stream.empty(), MINE, true, OWNED).isEmpty());
    }
}
