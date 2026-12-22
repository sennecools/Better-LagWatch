package com.betterlagwatch.report;

import com.betterlagwatch.profiler.GridStats;
import com.betterlagwatch.profiler.Report;
import com.betterlagwatch.profiler.Row;
import com.betterlagwatch.profiler.Spot;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AeFindingsTest {
    private static final String DIM = "minecraft:overworld";
    private static final String PIVOT = "[AE2 Grid] ae2:crafting_accelerator";

    private static Row row(String kind, String name, String side, double micros, GridStats stats) {
        return new Row(new Spot(DIM, -470, 45, 949), kind, name, name.split(":")[0], side, "Alex", micros, 1, stats);
    }

    private static Row grid(double micros, GridStats stats) {
        return row("ae2_grid", PIVOT, "", micros, stats);
    }

    private static Row node(String name, String side, double micros) {
        return row("ae2_node", name, side, micros, null);
    }

    private static List<Diagnostics.Finding> collect(double mspt, Row... rows) {
        return AeFindings.collect(new Report(0, "all", 200, mspt, 20, 0, 0, List.of(rows)));
    }

    private static Diagnostics.Finding only(Row... rows) {
        List<Diagnostics.Finding> findings = collect(50, rows);
        assertEquals(1, findings.size(), findings.toString());
        return findings.getFirst();
    }

    private static void assertContains(String text, String... parts) {
        for (String part : parts) {
            assertTrue(text.contains(part), () -> "'" + part + "' missing in: " + text);
        }
    }

    @Test
    void networkFindingNamesTheDominantServiceAndKeepsThePivotSecondary() {
        Diagnostics.Finding finding = only(grid(9764, new GridStats(869, 0, 0,
                Map.of("StorageService", 1432.0, "PathingService", 7397.0, "CraftingService", 622.0, "EnergyService", 17.0))));

        assertEquals("ME Network (869 nodes): network reboots", finding.title());
        assertEquals(7397.0, finding.impactUs());
        assertEquals(14.794, finding.percentOfTick(), 1e-9);
        assertEquals("Alex", finding.owner());
        assertEquals("-470 45 949 in " + DIM, finding.location());
        assertEquals("/lagwatch tp " + DIM + " -470 45 949", finding.tp());
        assertTrue(finding.ae2());
        assertContains(finding.why(), "PathingService takes 7397 µs/t of this network's 9764 µs/t", "rebooted",
                "Also costly: StorageService 1432 µs/t, CraftingService 622 µs/t.", "Pivot: " + PIVOT + ".");
        assertFalse(finding.why().contains("EnergyService"), finding.why());
        assertContains(finding.fix(), "force-load", "toggle buses", "power");
    }

    @ParameterizedTest
    @CsvSource({
            "StorageService, large external inventories, (3 storage buses), Functional Storage",
            "CraftingService, heavy autocrafting, (2 busy CPUs), co-processors",
            "TickManagerService, many ticking devices, (411 nodes), idle import"})
    void everyServiceHasItsOwnDiagnosis(String service, String problem, String count, String fix) {
        Diagnostics.Finding finding = only(grid(900, new GridStats(411, 3, 2, Map.of(service, 100.0))));

        assertEquals("ME Network (411 nodes): " + problem, finding.title());
        assertContains(finding.why(), count);
        assertContains(finding.fix(), fix);
    }

    @Test
    void storageWithoutStorageBusesIsNotBlamedOnExternalInventories() {
        Diagnostics.Finding finding = only(grid(1500, new GridStats(869, 0, 0, Map.of("StorageService", 1432.0))));

        assertContains(finding.title(), "stored item types");
        assertFalse((finding.why() + finding.fix()).contains("external"), finding.toString());
    }

    @ParameterizedTest
    @ValueSource(strings = {"PathingService", "StorageService", "CraftingService", "TickManagerService"})
    void unknownCountsAreLeftOut(String service) {
        Diagnostics.Finding finding = only(grid(900, new GridStats(-1, -1, -1, Map.of(service, 500.0))));

        assertContains(finding.title(), "ME Network: ");
        assertFalse(finding.why().contains("-1"), finding.why());
        assertFalse(finding.why().contains("("), finding.why());
    }

    @Test
    void cheapUnexplainedAndForeignRowsGiveNoFinding() {
        assertEquals(List.of(), collect(50,
                grid(5000, null),
                grid(5000, new GridStats(2, 0, 0, Map.of("PathingService", 99.0, "EnergyDistributeService", 900.0))),
                node("ae2:storage_bus", "up -> minecraft:chest", 99),
                row("block", "ae2:storage_bus", "", 5000, null)));
    }

    @ParameterizedTest
    @CsvSource({
            "ae2:storage_bus, functionalstorage:storage_controller, Storage bus, very large inventory",
            "extendedae:tag_storage_bus, sophisticatedstorage:controller, Storage bus, very large inventory",
            "ae2:storage_bus, minecraft:chest, Storage bus, every slot of minecraft:chest.",
            "extendedae:ex_pattern_provider_part, ironfurnaces:unobtainium_furnace, Pattern provider, push into ironfurnaces:unobtainium_furnace",
            "ae2:import_bus, minecraft:chest, ae2:import_bus, expensive"})
    void deviceFindingNamesItsExactFacingAndTarget(String device, String target, String title, String why) {
        Diagnostics.Finding finding = only(node(device, "down -> " + target, 100));

        assertEquals(title + " -> " + target, finding.title());
        assertEquals("-470 45 949 in " + DIM + ", facing down -> " + target, finding.location());
        assertEquals("/lagwatch tp " + DIM + " -470 45 949", finding.tp());
        assertEquals(0.2, finding.percentOfTick(), 1e-9);
        assertContains(finding.why(), why);
        assertTrue(finding.ae2());
    }

    @Test
    void deviceWithoutAKnownTargetNamesOnlyWhatIsKnown() {
        Diagnostics.Finding unloaded = only(node("ae2:storage_bus", "east", 300));
        assertEquals("Storage bus", unloaded.title());
        assertEquals("-470 45 949 in " + DIM + ", facing east", unloaded.location());

        Diagnostics.Finding block = only(node("ae2:pattern_provider", "", 300));
        assertEquals("Pattern provider", block.title());
        assertEquals("-470 45 949 in " + DIM, block.location());
        assertContains(block.why(), "its machines");
    }

    @Test
    void findingsAreRankedByImpactAcrossNetworksAndDevices() {
        List<Diagnostics.Finding> findings = collect(0,
                grid(9000, new GridStats(9, 1, 1, Map.of("CraftingService", 400.0))),
                node("ae2:storage_bus", "up -> minecraft:chest", 741),
                grid(800, new GridStats(9, 1, 1, Map.of("TickManagerService", 790.0))));

        assertEquals(List.of(790.0, 741.0, 400.0), findings.stream().map(Diagnostics.Finding::impactUs).toList());
        assertEquals(List.of(0.0, 0.0, 0.0), findings.stream().map(Diagnostics.Finding::percentOfTick).toList());
    }
}
