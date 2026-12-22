package com.betterlagwatch.report;

import com.betterlagwatch.profiler.GridStats;
import com.betterlagwatch.profiler.Report;
import com.betterlagwatch.profiler.Row;
import com.betterlagwatch.profiler.Spot;
import com.betterlagwatch.report.Diagnostics.Finding;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DiagnosticsTest {
    private static final String DIM = "minecraft:overworld";
    private static final int TICKS = 200;
    private static final double MSPT = 50.0;

    private static Row row(int x, int z, String kind, String name, String owner, double micros, long calls) {
        return new Row(new Spot(DIM, x, 64, z), kind, name, name.split(":")[0], "", owner, micros, calls);
    }

    private static Row block(int x, int z, String name, double micros) {
        return row(x, z, "block", name, "Alex", micros, TICKS);
    }

    private static Row entity(int x, int z, String name, double micros, long calls) {
        return row(x, z, "entity", name, "Alex", micros, calls);
    }

    private static Row grid(int x, double micros, Map<String, Double> services) {
        return new Row(new Spot(DIM, x, 70, -9), "ae2_grid", "[AE2 Grid]", "ae2", "", "Alex", micros, 400,
                new GridStats(420, 1, 3, services));
    }

    private static Report report(int ticks, List<Row> rows, Report.Point... timeline) {
        return new Report(0L, "world", ticks, MSPT, 20.0, 0L, 0L, rows, List.of(timeline));
    }

    private static List<Finding> findings(Row... rows) {
        return Diagnostics.findings(report(TICKS, List.of(rows)));
    }

    private static Finding only(List<Finding> findings) {
        assertEquals(1, findings.size(), findings.toString());
        return findings.getFirst();
    }

    private static Finding titled(List<Finding> findings, String start) {
        return only(findings.stream().filter(finding -> finding.title().startsWith(start)).toList());
    }

    private static void assertContains(String text, String... parts) {
        for (String part : parts) {
            assertTrue(text.contains(part), () -> "'" + part + "' missing in: " + text);
        }
    }

    @Test
    void healthyOrEmptyReportsGiveNoFindings() {
        assertEquals(List.of(), findings());
        assertEquals(List.of(), findings(block(0, 0, "minecraft:furnace", 499.0), block(0, 0, "create:saw", 499.0)));
    }

    @ParameterizedTest
    @ValueSource(strings = {"sfm:manager", "sfm:tunnelled_manager"})
    void costlySfmManagerIsReportedOnceWithItsMetadata(String name) {
        Finding finding = only(findings(block(4, 5, name, 5000.0)));

        assertEquals("Costly SFM manager", finding.title());
        assertEquals(5000.0, finding.impactUs());
        assertEquals(10.0, finding.percentOfTick(), 1e-9);
        assertEquals("Alex", finding.owner());
        assertEquals("4 64 5 in " + DIM, finding.location());
        assertEquals("/lagwatch tp " + DIM + " 4 64 5", finding.tp());
        assertContains(finding.why(), "5000 µs/t");
        assertContains(finding.fix(), "less often");
        assertFalse(finding.ae2());
    }

    @Test
    void cheapSfmManagerIsIgnored() {
        assertEquals(List.of(), findings(block(4, 5, "sfm:manager", 99.0)));
        assertEquals(1, findings(block(4, 5, "sfm:manager", 100.0)).size());
    }

    @Test
    void severalSfmManagersAlsoGetATotal() {
        List<Finding> findings = findings(block(0, 0, "sfm:manager", 700.0), block(40, 0, "sfm:manager", 300.0));

        assertEquals(List.of(1000.0, 700.0, 300.0), findings.stream().map(Finding::impactUs).toList());
        assertEquals("Mod total: Super Factory Manager, 2 sources", findings.getFirst().title());
        assertContains(findings.getFirst().why(), "do not add them up");
    }

    @Test
    void pipezPipesAreSummedPerChunkWithoutARepeatedTotal() {
        Finding finding = only(findings(block(1, 1, "pipez:item_pipe", 600.0), block(2, 1, "pipez:universal_pipe", 800.0)));

        assertContains(finding.title(), "2 Pipez pipes");
        assertEquals(1400.0, finding.impactUs());
        assertEquals("2 64 1 in " + DIM, finding.location());
        assertContains(finding.fix(), "filters");
        assertEquals(List.of(), findings(block(1, 1, "pipez:item_pipe", 60.0)));
        assertEquals(List.of(), findings(block(15, 1, "pipez:item_pipe", 60.0), block(16, 1, "pipez:item_pipe", 60.0)));
    }

    @Test
    void modTotalCountsEverySourceAndPointsAtTheTopOwnersBusiestChunk() {
        Finding finding = only(findings(
                row(0, 0, "block", "botanypots:botany_pot", "Blair", 900.0, TICKS),
                row(100, 0, "block", "botanypots:botany_pot", "Alex", 500.0, TICKS),
                row(200, 0, "block", "botanypots:botany_pot", "Alex", 400.0, TICKS),
                row(201, 0, "block", "botanypots:botany_pot", "Alex", 450.0, TICKS)));

        assertEquals("Mod total: Botany Pots, 4 sources", finding.title());
        assertEquals(2250.0, finding.impactUs());
        assertEquals("Alex", finding.owner());
        assertEquals("201 64 0 in " + DIM, finding.location());
        assertContains(finding.why(), "4 × botanypots:botany_pot (2250 µs/t)", "Alex (1350 µs/t)", "chunk 12 0 (850 µs/t)");
        assertFalse(finding.why().contains("check that one first"), finding.why());
        assertContains(finding.fix(), "pots");
        assertFalse(finding.ae2());
    }

    @Test
    void aSingleDominantSourceIsCalledOut() {
        assertContains(only(findings(block(0, 0, "botanypots:botany_pot", 9900.0), block(90, 0, "botanypots:botany_pot", 100.0))).why(),
                "A single source takes 9900 µs/t (99% of this total)");
    }

    @Test
    void unknownOwnerStaysEmpty() {
        Finding finding = only(findings(row(0, 0, "block", "create:saw", "", 900.0, TICKS)));

        assertEquals("", finding.owner());
        assertContains(finding.why(), "Top owner: none known");
    }

    @Test
    void nullOwnerCountsAsUnknown() {
        Finding total = only(findings(
                row(0, 0, "block", "create:saw", null, 600.0, TICKS),
                row(1, 0, "block", "create:saw", "", 500.0, TICKS),
                row(2, 0, "block", "create:saw", "Alex", 700.0, TICKS)));
        Finding manager = only(findings(row(0, 0, "block", "sfm:manager", null, 200.0, TICKS)));

        assertContains(total.why(), "Top owner: none known (1100 µs/t)");
        assertEquals("", manager.owner());
    }

    @ParameterizedTest
    @CsvSource({
            "create:mechanical_press, Mod total: Create, clutch",
            "mekanism:ultimate_universal_cable, Mod total: Mekanism, transporter",
            "mysticalagriculture:harvester, Mod total: Mystical Agriculture, growth accelerators",
            "othermod:growth_accelerator, Mod total: othermod, growth accelerators",
            "powah:magmator, Mod total: powah, powah:magmator",
            "minecraft:hopper, Block total: minecraft:hopper, redstone"})
    void totalsGiveSpecificAdvice(String name, String title, String advice) {
        Finding finding = only(findings(block(0, 0, name, 300.0), block(1, 0, name, 250.0)));

        assertEquals(title + ", 2 sources", finding.title());
        assertEquals(550.0, finding.impactUs());
        assertContains(finding.fix(), advice);
    }

    @Test
    void vanillaBlocksAreTotalledPerBlock() {
        List<Finding> findings = findings(block(0, 0, "minecraft:hopper", 600.0), block(1, 0, "minecraft:hopper", 100.0),
                block(2, 0, "minecraft:furnace", 550.0));

        assertEquals(List.of("Block total: minecraft:hopper, 2 sources", "Block total: minecraft:furnace, 1 source"),
                findings.stream().map(Finding::title).toList());
        assertTrue(findings.stream().noneMatch(finding -> finding.why().contains("overlap")));
    }

    @Test
    void ae2TotalCountsNestedDeviceTimeOnce() {
        Row node = row(7, -9, "ae2_node", "ae2:import_bus", "Alex", 1000.0, 40);
        List<Finding> findings = findings(grid(7, 4000.0, Map.of("TickManagerService", 1500.0)), grid(90, 2000.0, Map.of()), node);
        Finding total = titled(findings, "Mod total: Applied Energistics 2");

        assertEquals("Mod total: Applied Energistics 2, 3 sources", total.title());
        assertEquals(6000.0, total.impactUs(), 1e-6);
        assertTrue(total.ae2());
        assertContains(total.why(), "2 × ME Network (5000 µs/t)", "do not add them up");
        assertEquals("7 70 -9 in " + DIM, total.location());
        assertTrue(findings.stream().allMatch(Finding::ae2));
    }

    @Test
    void ae2DetailComesFromAeFindings() {
        Report report = report(TICKS, List.of(grid(7, 400.0, Map.of("CraftingService", 250.0))));

        assertFalse(AeFindings.collect(report).isEmpty());
        assertEquals(AeFindings.collect(report), Diagnostics.findings(report));
    }

    @Test
    void entitiesAreCountedByMergedCallsAgainstTheReportTicks() {
        Finding finding = only(findings(entity(3, 3, "minecraft:cow", 120.0, 60L * TICKS)));

        assertEquals("About 60 entities in one chunk", finding.title());
        assertContains(finding.why(), "120 µs/t", "mostly minecraft:cow");
        assertEquals("3 64 3 in " + DIM, finding.location());
    }

    @Test
    void movingEntityIsNotCountedOncePerPosition() {
        Row[] path = IntStream.range(0, 100)
                .mapToObj(i -> entity(i % 16, i / 16, "minecraft:bat", 2.0, TICKS / 100)).toArray(Row[]::new);

        assertEquals(List.of(), findings(path));
    }

    @Test
    void crowdIsCountedPerChunkAndMustCostSomething() {
        long half = 30L * TICKS;
        assertEquals(List.of(), findings(entity(15, 0, "minecraft:cow", 150.0, half), entity(16, 0, "minecraft:cow", 150.0, half)));
        assertEquals(List.of(), findings(entity(0, 0, "minecraft:cow", 99.0, 60L * TICKS)));
    }

    @Test
    void costlyEntitiesAreReportedWithoutACountWhenTheScanLengthIsUnknown() {
        Finding finding = only(Diagnostics.findings(report(0, List.of(
                entity(0, 0, "minecraft:cow", 300.0, 900), entity(1, 0, "minecraft:pig", 250.0, 100)))));

        assertEquals("Costly entities in one chunk", finding.title());
        assertEquals(550.0, finding.impactUs());
        assertContains(finding.why(), "mostly minecraft:cow");
    }

    @Test
    void playersAreNeverAdvisedAway() {
        assertEquals(List.of(), findings(entity(0, 0, "minecraft:player", 9000.0, 90L * TICKS)));
    }

    @Test
    void serverWidePeaksAreReportedAsUnmeasured() {
        List<Finding> findings = Diagnostics.findings(report(2, List.of(block(0, 0, "create:saw", 900.0)),
                new Report.Point(50.0, 20.0, 2_000, 42_561), new Report.Point(50.0, 20.0, 300, 42_161)));

        assertEquals(List.of("Mod total: Create, 1 source", "2000 loaded entities (cost not measured)",
                "42561 loaded chunks (cost not measured)"), findings.stream().map(Finding::title).toList());
        for (Finding finding : findings.subList(1, 3)) {
            assertEquals(new Finding(finding.title(), 0.0, 0.0, "", "", "", finding.why(), finding.fix(), false), finding);
            assertContains(finding.why(), "impact of this count is unknown");
        }
        assertEquals(List.of(), Diagnostics.findings(report(1, List.of(), new Report.Point(50.0, 20.0, 1_999, 5_000))));
    }

    @Test
    void unknownMsptGivesNoPercentage() {
        Report report = new Report(0L, "world", TICKS, 0.0, 0.0, 0L, 0L, List.of(block(0, 0, "create:saw", 900.0)));

        assertEquals(0.0, only(Diagnostics.findings(report)).percentOfTick());
    }

    @Test
    void findingsAreRankedByMeasuredImpactAcrossRules() {
        List<Finding> findings = findings(
                block(0, 0, "sfm:manager", 200.0),
                block(0, 0, "pipez:item_pipe", 700.0),
                entity(0, 0, "minecraft:cow", 600.0, TICKS),
                block(0, 0, "create:saw", 900.0),
                grid(7, 5000.0, Map.of("StorageService", 800.0)));

        assertEquals(findings.stream().sorted(Comparator.comparingDouble(Finding::impactUs).reversed()).toList(), findings);
        assertEquals(List.of(5000.0, 900.0, 800.0, 700.0, 600.0, 200.0), findings.stream().map(Finding::impactUs).toList());
        assertEquals(2, findings.stream().filter(Finding::ae2).count());
        assertTrue(Stream.of("Costly SFM manager", "1 Pipez pipe", "About 1 entity").allMatch(
                start -> findings.stream().anyMatch(finding -> finding.title().startsWith(start))));
    }
}
