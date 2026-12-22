package com.betterlagwatch.commands;

import com.betterlagwatch.profiler.GridStats;
import com.betterlagwatch.profiler.Report;
import com.betterlagwatch.profiler.Row;
import com.betterlagwatch.profiler.Spot;
import com.betterlagwatch.report.Diagnostics;
import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.ParseResults;
import com.mojang.brigadier.tree.CommandNode;
import net.minecraft.ChatFormatting;
import net.minecraft.SharedConstants;
import net.minecraft.commands.CommandSource;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.TextColor;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.phys.Vec2;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Locale;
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
    private static final Row PIPE = pipe(MINE, 7_000);
    private static final Row BUSY_GRID = grid(new Spot(DIM, 40, 64, 40), 9_000,
            new GridStats(9_000, 900, 90, Map.of("TickManagerService", 8_000.0)));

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

    private static Row pipe(Spot spot, double micros) {
        return new Row(spot, "block", "pipez:item_pipe", "pipez", "", "owner", micros, 1);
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
        assertEquals(Set.of("scan", "world", "top", "ae2", "chunks", "tp", "highlight", "overlay", "testalert"),
                root.getChildren().stream().map(CommandNode::getName).collect(Collectors.toSet()));
    }

    @Test
    void onlyWorldTeleportAndTestAlertNeedPermission() {
        for (String command : List.of("lagwatch", "lagwatch scan", "lagwatch top", "lagwatch ae2", "lagwatch chunks",
                "lagwatch overlay", "lagwatch overlay on", "lagwatch overlay off", "lagwatch overlay clear",
                "lagwatch highlight minecraft:overworld 1 2 3")) {
            assertTrue(runs(command, 0), command);
        }
        for (String command : List.of("lagwatch world", "lagwatch world 5", "lagwatch testalert",
                "lagwatch tp minecraft:overworld 1 2 3")) {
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

        assertEquals(6, lines.size());
        assertEquals("Most expensive AE2 sources:", lines.get(1).getString());
        assertEquals("  Nodes: 1200, storage buses: 14, active CPUs: 3", lines.get(3).getString());
        assertEquals("  Services: TickManagerService 80.0 µs/t, CraftingService 2.5 µs/t, PathingService unknown",
                lines.get(4).getString());
        assertTrue(lines.get(5).getString().contains("Drive"));
    }

    @Test
    void ae2ViewMarksUnknownCountsAndSkipsMissingStats() {
        String unknown = text(LagCommands.render(report(grid(MINE, 90, new GridStats(-1, -1, -1, Map.of()))),
                "ae2", true, OWNED));

        assertTrue(unknown.contains("Nodes: unknown, storage buses: unknown, active CPUs: unknown"), unknown);
        assertFalse(unknown.contains("Services"), unknown);
        assertEquals(3, LagCommands.render(report(row(MINE, "ae2_grid", "Grid", 90)), "ae2", true, OWNED).size());
    }

    @Test
    void gridsShowTheNetworkNameWithThePivotSecondary() {
        Row grid = grid(MINE, 90, new GridStats(1200, 14, 3, Map.of()));

        for (String view : List.of("top", "ae2")) {
            Component line = LagCommands.render(report(grid), view, true, OWNED).get(2);
            assertTrue(line.getString().contains(grid.displayName() + " @ " + DIM + " 5 64 5"), line.getString());
            Component pivot = line.toFlatList().stream().filter(part -> part.getString().equals(" pivot Grid"))
                    .findFirst().orElseThrow();
            assertEquals(TextColor.fromLegacyFormat(ChatFormatting.GRAY), pivot.getStyle().getColor());
        }
    }

    @Test
    void pivotsLeaveOutTheInternalGridLabel() {
        String device = text(LagCommands.render(report(row(MINE, "ae2_grid", "[AE2 Grid] ae2:controller", 90)), "ae2", true, OWNED));
        String cable = text(LagCommands.render(report(row(MINE, "ae2_grid", "[AE2 Grid]", 90)), "ae2", true, OWNED));

        assertTrue(device.contains(" pivot ae2:controller [TP]"), device);
        assertTrue(cable.contains(" pivot cable [TP]"), cable);
    }

    @Test
    void ae2ViewListsAe2BlocksThatTickOutsideTheGrid() {
        Row ring = new Row(MINE, "block", "ae2:quantum_ring", "ae2", "", "owner", 2_631.5, 2);

        String text = text(LagCommands.render(report(ring), "ae2", false, OWNED));

        assertTrue(text.contains("Most expensive AE2 sources:\n2.6 ms/t (26.3%) ae2:quantum_ring @ " + DIM + " 5 64 5"), text);
    }

    @Test
    void playersLearnWhyWholeNetworksAreMissing() {
        Report report = report(row(MINE, "ae2_node", "Drive", 50));
        String note = "Whole ME networks are only shown to admins";

        assertTrue(text(LagCommands.render(report, "ae2", false, OWNED)).contains(note));
        assertFalse(text(LagCommands.render(report, "ae2", true, OWNED)).contains(note));
        assertFalse(text(LagCommands.render(report, "top", false, OWNED)).contains(note));
    }

    @Test
    void costsSwitchToMillisecondsAndTinySharesAreNotZero() {
        String text = text(LagCommands.render(report(
                row(MINE, "block", "Huge", 779_897.6), row(MINE, "block", "Edge", 999.96),
                row(MINE, "block", "Below", 999.94), row(MINE, "block", "Tiny", 11)), "top", true, OWNED));

        assertTrue(text.contains("779.9 ms/t (7799.0%) Huge"), text);
        assertTrue(text.contains("1.0 ms/t (10.0%) Edge"), text);
        assertTrue(text.contains("999.9 µs/t (10.0%) Below"), text);
        assertTrue(text.contains("11.0 µs/t (0.1%) Tiny"), text);
        assertTrue(text(LagCommands.render(new Report(1, "world", 160, 50, 20, 0, 0, List.of(row(MINE, "block", "Tiny", 11))),
                "top", true, OWNED)).contains("11.0 µs/t (<0.1%) Tiny"));
    }

    @Test
    void negligibleSourcesAreSummarisedInsteadOfListed() {
        Report report = report(row(MINE, "ae2_node", "Drive", 50), row(MINE, "ae2_node", "Idle", 0.5),
                row(MINE, "ae2_node", "Idle", 0.4), row(THEIRS, "ae2_node", "Secret", 0.3));

        String text = text(LagCommands.render(report, "ae2", false, OWNED));

        assertFalse(text.contains("Idle"), text);
        assertTrue(text.contains("\nNot shown: 2 smaller sources, at most 0.5 µs/t each.\n"), text);
        assertTrue(text(LagCommands.render(report(row(MINE, "block", "Idle", 0.5)), "top", true, OWNED))
                .endsWith("TPS\nNot shown: 1 smaller source, 0.5 µs/t."));
    }

    @Test
    void rowHoversLeaveOutBlankFields() {
        Row unclaimed = new Row(MINE, "block", "Hopper", "mod", "", "", 50, 2);
        Row bus = new Row(MINE, "ae2_node", "Bus", "ae2", "west -> minecraft:chest", "Alex", 50, 1);

        assertEquals("block from mod\nCalls: 2 in 160 ticks\nOwner: none known", rowHover(unclaimed));
        assertEquals("ae2_node from ae2\nSide: west -> minecraft:chest\nCalls: 1 in 160 ticks\nOwner: Alex", rowHover(bus));
    }

    private static String rowHover(Row row) {
        return LagCommands.render(report(row), "top", true, OWNED).get(2).toFlatList().get(1).getStyle().getHoverEvent()
                .getValue(HoverEvent.Action.SHOW_TEXT).getString();
    }

    @Test
    void repeatedFixesPointToTheFirstOne() {
        Report report = report(pipe(MINE, 5_000), pipe(new Spot(DIM, 160, 64, 0), 4_000));
        List<Diagnostics.Finding> findings = Diagnostics.findings(report);
        assertTrue(findings.stream().map(Diagnostics.Finding::fix).distinct().count() < findings.size());

        assertFindings(findings, LagCommands.render(report, "top", true, OWNED));
    }

    @Test
    void shortScansAskForTheRescanOnce() {
        Report report = shortReport(pipe(MINE, 5_000), pipe(new Spot(DIM, 160, 64, 0), 4_000));
        List<Diagnostics.Finding> findings = Diagnostics.findings(report);
        assertTrue(findings.stream().filter(finding -> finding.fix().startsWith(Diagnostics.WARM_RESCAN)).count() > 1);

        List<Component> lines = LagCommands.render(report, "top", true, OWNED);

        assertEquals(Diagnostics.WARM_RESCAN, lines.get(1).getString());
        assertFindings(findings, lines);
    }

    @Test
    void aFixThatIsOnlyTheRescanGetsNoFixLine() {
        Report report = shortReport(grid(MINE, 9_000, new GridStats(9_000, 900, 90, Map.of("PathingService", 8_000.0))));
        List<Diagnostics.Finding> network = Diagnostics.findings(report).stream()
                .filter(finding -> finding.fix().equals(Diagnostics.WARM_RESCAN)).toList();
        assertEquals(1, network.size());

        List<String> texts = LagCommands.render(report, "ae2", true, OWNED).stream().map(Component::getString).toList();

        int line = IntStream.range(0, texts.size()).filter(i -> texts.get(i).contains(network.getFirst().title())).findFirst().orElseThrow();
        assertFalse(texts.get(line + 1).startsWith("  Fix: "), texts.toString());
        assertEquals(Diagnostics.WARM_RESCAN, texts.get(1));
    }

    @Test
    void ae2FindingsNameTheFacedBlockOnce() {
        Row bus = new Row(MINE, "ae2_node", "ae2:storage_bus", "ae2", "west -> minecraft:chest", "", 5_000, 1);

        String line = LagCommands.render(report(bus), "ae2", true, OWNED).stream().map(Component::getString)
                .filter(text -> text.startsWith("#") && text.contains("Storage bus")).findFirst().orElseThrow();

        assertTrue(line.contains("Storage bus -> minecraft:chest @ 5 64 5 in " + DIM + ", facing west [TP]"), line);
    }

    private static Report shortReport(Row... rows) {
        return new Report(1, "auto", 2, 10, 20, 0, 0, List.of(rows));
    }

    @Test
    void topAndAe2StartWithTheRankedFindings() {
        Report report = report(BUSY_GRID, PIPE);
        List<Diagnostics.Finding> all = Diagnostics.findings(report);
        List<Diagnostics.Finding> ae2 = all.stream().filter(Diagnostics.Finding::ae2).toList();

        assertFalse(ae2.isEmpty());
        assertTrue(ae2.size() < all.size());
        assertFindings(all, LagCommands.render(report, "top", true, OWNED));
        assertFindings(ae2, LagCommands.render(report, "ae2", true, OWNED));
        assertFindings(List.of(), LagCommands.render(report, "chunks", true, OWNED));
    }

    @Test
    void findingsCoverVisibleRowsOnly() {
        Report report = report(BUSY_GRID, pipe(THEIRS, 8_000), PIPE);
        List<Diagnostics.Finding> own = Diagnostics.findings(report(PIPE));

        assertFalse(own.isEmpty());
        assertFindings(own, LagCommands.render(report, "top", false, OWNED));
        assertFindings(List.of(), LagCommands.render(report, "ae2", false, OWNED));
    }

    @Test
    void findingsOfferACopyableTeleportToAdminsOnly() {
        List<ClickEvent> admin = findingClicks(true);
        List<ClickEvent> player = findingClicks(false);
        ClickEvent highlight = new ClickEvent(ClickEvent.Action.RUN_COMMAND, "/lagwatch highlight " + DIM + " 5 64 5");

        assertEquals(List.of(new ClickEvent(ClickEvent.Action.RUN_COMMAND, PIPE.tp()),
                new ClickEvent(ClickEvent.Action.COPY_TO_CLIPBOARD, PIPE.tp()), highlight), admin);
        assertEquals(List.of(highlight), player);
    }

    private static List<ClickEvent> findingClicks(boolean admin) {
        return LagCommands.render(report(PIPE), "top", admin, OWNED).get(2).toFlatList().stream()
                .map(part -> part.getStyle().getClickEvent()).filter(Objects::nonNull).toList();
    }

    @Test
    void findingsAreCapped() {
        Row[] pipes = IntStream.range(0, 40).mapToObj(i -> pipe(new Spot(DIM, i * 16, 64, 0), 5_000 - i))
                .toArray(Row[]::new);
        List<Diagnostics.Finding> all = Diagnostics.findings(report(pipes));

        assertFindings(all.subList(0, Math.min(all.size(), LagCommands.MAX_FINDINGS)),
                LagCommands.render(report(pipes), "top", true, OWNED));
    }

    @Test
    void unmeasuredServerWarningsFollowTheTopFindingsForAdminsInTopOnly() {
        Row[] pipes = IntStream.range(0, 7).mapToObj(i -> pipe(new Spot(DIM, i * 16, 64, 0), 5_000 - i))
                .toArray(Row[]::new);
        Report measured = report(pipes);
        Report report = new Report(1, "world", 160, 10, 20, 0, 0, List.of(pipes),
                List.of(new Report.Point(10, 20, 2_345, 42_561)));

        List<Component> lines = LagCommands.render(report, "top", true, OWNED);
        List<String> texts = lines.stream().map(Component::getString).toList();
        List<String> warnings = texts.stream().filter(text -> text.startsWith("Server: ")).toList();

        assertEquals(List.of("Server: 2345 loaded entities (cost not measured)",
                "Server: 42561 loaded chunks (cost not measured)"), warnings);
        int first = texts.indexOf(warnings.getFirst());
        assertEquals(LagCommands.MAX_FINDINGS, texts.subList(0, first).stream().filter(text -> text.startsWith("#")).count());
        assertTrue(texts.stream().skip(first).noneMatch(text -> text.startsWith("#")), texts.toString());
        assertTrue(texts.get(first + 1).startsWith("  Fix: "), texts.get(first + 1));
        assertTrue(warnings.stream().noneMatch(text -> text.contains("µs") || text.contains("%")), warnings.toString());
        assertNotNull(lines.get(first).getSiblings().getFirst().getStyle().getHoverEvent());

        assertEquals(text(LagCommands.render(measured, "ae2", true, OWNED)), text(LagCommands.render(report, "ae2", true, OWNED)));
        assertEquals(text(LagCommands.render(measured, "top", false, spot -> true)),
                text(LagCommands.render(report, "top", false, spot -> true)));
    }

    private static void assertFindings(List<Diagnostics.Finding> expected, List<Component> lines) {
        List<String> texts = lines.stream().map(Component::getString).toList();
        List<String> ranked = texts.stream().filter(text -> text.startsWith("#")).toList();
        assertEquals(expected.size(), ranked.size(), ranked.toString());
        for (int i = 0; i < expected.size(); i++) {
            Diagnostics.Finding finding = expected.get(i);
            boolean millis = finding.impactUs() >= 1_000;
            assertTrue(ranked.get(i).startsWith(String.format(Locale.ROOT, "#%d %.1f %s (%.1f%%) %s", i + 1,
                    millis ? finding.impactUs() / 1000.0 : finding.impactUs(), millis ? "ms/t" : "µs/t",
                    finding.percentOfTick(), finding.title())), ranked.get(i));
            assertTrue(ranked.get(i).contains(" @ " + finding.location()), ranked.get(i));
        }
        List<String> fixes = expected.stream().map(finding -> Diagnostics.withoutRescan(finding.fix())).toList();
        assertEquals(IntStream.range(0, fixes.size()).filter(i -> !fixes.get(i).isEmpty()).mapToObj(i -> "  Fix: "
                + (fixes.indexOf(fixes.get(i)) < i ? "same as #" + (fixes.indexOf(fixes.get(i)) + 1) : fixes.get(i)))
                .toList(), texts.stream().filter(text -> text.startsWith("  Fix: ")).toList());
        assertEquals(expected.stream().anyMatch(finding -> finding.fix().startsWith(Diagnostics.WARM_RESCAN)) ? 1 : 0,
                texts.stream().filter(text -> text.contains(Diagnostics.WARM_RESCAN)).count(), texts.toString());
    }

    @Test
    void chunkTotalsLeaveOutForeignRowsInTheSameChunk() {
        Report report = report(row(THEIRS, "block", "Secret", 90), row(MINE, "block", "Hopper", 50));

        String text = text(LagCommands.render(report, "chunks", false, OWNED));

        assertTrue(text.contains("50.0 µs/t " + DIM + " chunk 0 0, 1 source, heaviest Hopper"), text);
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

        List<Component> top = LagCommands.render(report(rows), "top", false, spot -> true);
        assertFindings(Diagnostics.findings(report(rows)), top);
        assertEquals(IntStream.range(0, LagCommands.MAX_LISTED)
                        .mapToObj(i -> "/lagwatch highlight " + DIM + " " + i * 16 + " 64 0").toList(),
                commands(top.stream().filter(line -> !line.getString().startsWith("#")).toList()));
        assertEquals(LagCommands.MAX_LISTED + 1, LagCommands.render(report(rows), "chunks", true, OWNED).size());
    }

    @Test
    void emptyAndUnknownViews() {
        assertTrue(text(LagCommands.render(report(), "top", true, OWNED)).endsWith("\nNothing measured here."));
        assertTrue(text(LagCommands.render(report(), "top", false, OWNED)).contains("\nNothing measured in your claims. /lagwatch scan"));
        assertTrue(text(LagCommands.render(report(), "ae2", false, OWNED)).contains("\nNo AE2 sources measured in your claims."));
        assertThrows(IllegalArgumentException.class, () -> LagCommands.render(report(), "nope", true, OWNED));
    }

    @Test
    void sharedPlayerReportsLeaveOutServerWideData() {
        Report report = new Report(1, "player", 160, 10, 20, 3, 4, List.of(PIPE),
                List.of(new Report.Point(10, 20, 2_345, 42_561)),
                List.of(new Report.ForcedTeam("Secret", 9, DIM, 0, 64, 0)));

        assertEquals(new Report(1, "player", 160, 10, 20, 3, 4, List.of(PIPE)), LagCommands.shareable(report));
    }

    @Test
    void linksOpenTheirUrl() {
        String url = "https://view.example.com/r/1";

        Component link = LagCommands.link("Open report: ", url);

        assertEquals("Open report: " + url, link.getString());
        assertEquals(new ClickEvent(ClickEvent.Action.OPEN_URL, url), link.getStyle().getClickEvent());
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
