package com.betterlagwatch.report;

import com.betterlagwatch.profiler.GridStats;
import com.betterlagwatch.profiler.Row;
import com.betterlagwatch.profiler.Spot;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DiagnosticsTest {
    private static final String DIM = "minecraft:overworld";
    private static final int TICKS = 200;

    private static Row row(int x, int z, String kind, String name, String side, double micros, long calls) {
        return new Row(new Spot(DIM, x, 64, z), kind, name, name.split(":")[0], side, "Alex", micros, calls);
    }

    private static Row bus(int x, String target, double micros) {
        return row(x, 0, "ae2_node", "ae2:storage_bus", target, micros, 40);
    }

    private static Row grid(GridStats stats) {
        return new Row(new Spot(DIM, 7, 70, -9), "ae2_grid", "[AE2 Grid]", "ae2", "", "Alex", 5000.0, 400, stats);
    }

    private static List<String> hints(Row... rows) {
        return Diagnostics.hints(List.of(rows), TICKS);
    }

    private static String only(Row... rows) {
        return only(hints(rows));
    }

    private static String only(List<String> hints) {
        assertEquals(1, hints.size(), hints.toString());
        return hints.getFirst();
    }

    private static void assertContains(String hint, String... parts) {
        for (String part : parts) {
            assertTrue(hint.contains(part), () -> "'" + part + "' missing in: " + hint);
        }
    }

    @Test
    void healthyOrEmptyReportsGiveNoHints() {
        assertEquals(List.of(), hints());
        assertEquals(List.of(), hints(row(0, 0, "block", "minecraft:furnace", "", 900.0, TICKS)));
    }

    @ParameterizedTest
    @ValueSource(strings = {"sophisticatedstorage:barrel", "sophisticatedstorage:netherite_chest", "minecraft:chest",
            "minecraft:trapped_chest", "ironchest:diamond_chest"})
    void storageBusOnLargeInventoryIsNamedWithTargetAndPosition(String target) {
        assertContains(only(bus(-3, "down -> " + target, 150.0)),
                "1 AE2 storage bus on", "150 µs/t", "located at -3 64 0 in " + DIM, "facing " + target, "ME drives");
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "down", "down -> minecraft:barrel", "down -> ae2:chest", "down -> minecraft:chest_like"})
    void storageBusOnOtherOrUnknownTargetGivesNoHint(String side) {
        assertEquals(List.of(), hints(bus(0, side, 900.0)));
    }

    @Test
    void onlyStorageBusesTriggerTheStorageBusRule() {
        assertEquals(List.of(), hints(
                row(0, 0, "ae2_node", "ae2:import_bus", "down -> minecraft:chest", 900.0, 40)));
        assertContains(only(row(0, 0, "ae2_node", "extendedae:tag_storage_bus", "up -> minecraft:chest", 900.0, 40)), "storage bus");
    }

    @Test
    void storageBusesInOneChunkShareOneHintAtTheHottest() {
        assertContains(only(bus(1, "up -> minecraft:chest", 60.0), bus(2, "up -> sophisticatedstorage:barrel", 70.0)),
                "2 AE2 storage buses", "130 µs/t", "most expensive at 2 64 0", "facing sophisticatedstorage:barrel");
        assertEquals(List.of(), hints(
                bus(15, "up -> minecraft:chest", 60.0), bus(16, "up -> minecraft:chest", 70.0)));
    }

    @ParameterizedTest
    @ValueSource(strings = {"sfm:manager", "sfm:tunnelled_manager"})
    void costlySfmManagerIsReported(String name) {
        assertContains(only(row(4, 5, "block", name, "", 100.0, TICKS)), "SFM manager at 4 64 5 in " + DIM, "100 µs/t", "less often");
    }

    @Test
    void cheapSfmManagerIsIgnored() {
        assertEquals(List.of(), hints(row(4, 5, "block", "sfm:manager", "", 99.0, TICKS)));
    }

    @Test
    void pipezPipesAreSummedPerChunk() {
        assertContains(only(
                row(1, 1, "block", "pipez:item_pipe", "", 60.0, TICKS), row(2, 1, "block", "pipez:universal_pipe", "", 80.0, TICKS)),
                "2 Pipez pipes", "140 µs/t", "most expensive at 2 64 1", "filters");
        assertEquals(List.of(), hints(row(1, 1, "block", "pipez:item_pipe", "", 60.0, TICKS)));
    }

    @ParameterizedTest
    @CsvSource({
            "CraftingService, AE2 autocrafting (3 active CPUs), crafting jobs",
            "StorageService, AE2 storage (1 storage bus), level emitters",
            "TickManagerService, AE2 device ticking (420 nodes), ae2_node"})
    void costlyGridServiceIsReportedWithItsCount(String service, String subject, String advice) {
        assertContains(only(grid(new GridStats(420, 1, 3, Map.of(service, 250.0)))),
                subject, "at 7 70 -9 in " + DIM, "250 µs/t", advice);
    }

    @ParameterizedTest
    @ValueSource(strings = {"CraftingService", "StorageService", "TickManagerService"})
    void unknownGridCountsAreLeftOut(String service) {
        String hint = only(grid(new GridStats(-1, -1, -1, Map.of(service, 250.0))));

        assertFalse(hint.contains("-1"), hint);
        assertFalse(hint.contains("("), hint);
    }

    @Test
    void cheapUnknownAndOtherServicesGiveNoHint() {
        assertEquals(List.of(), hints(
                grid(new GridStats(9, 9, 9, Map.of("CraftingService", 99.0, "StorageService", -1.0, "PathingService", 900.0))),
                grid(null)));
    }

    @Test
    void entityOnlyScanCountsMergedCallsAgainstTheReportTicks() {
        assertContains(only(row(3, 3, "entity", "minecraft:cow", "", 120.0, 60L * TICKS)),
                "About 60 entities", "120 µs/t", "mostly minecraft:cow", "at 3 64 3 in " + DIM);
    }

    @Test
    void blockCallsDoNotChangeTheEntityCount() {
        assertContains(only(
                row(500, 0, "block", "minecraft:hopper", "", 1.0, 10), row(3, 3, "entity", "minecraft:cow", "", 600.0, 4L * TICKS)),
                "About 4 entities");
    }

    @Test
    void movingEntityIsNotCountedOncePerPosition() {
        Row[] path = IntStream.range(0, 100)
                .mapToObj(i -> row(i % 16, i / 16, "entity", "minecraft:bat", "", 2.0, TICKS / 100))
                .toArray(Row[]::new);

        assertEquals(List.of(), hints(path));
    }

    @Test
    void crowdIsCountedPerChunkAndMustCostSomething() {
        long half = 30L * TICKS;
        assertEquals(List.of(), hints(
                row(15, 0, "entity", "minecraft:cow", "", 150.0, half), row(16, 0, "entity", "minecraft:cow", "", 150.0, half)));
        assertEquals(List.of(), hints(row(0, 0, "entity", "minecraft:cow", "", 99.0, 60L * TICKS)));
    }

    @Test
    void costlyEntitiesAreReportedWithoutACountWhenTheScanLengthIsUnknown() {
        assertContains(only(Diagnostics.hints(List.of(
                row(0, 0, "entity", "minecraft:cow", "", 300.0, 900), row(1, 0, "entity", "minecraft:pig", "", 250.0, 100)))),
                "Costly entities in one chunk", "550 µs/t", "mostly minecraft:cow", "at 0 64 0");
        assertEquals(List.of(), Diagnostics.hints(List.of(row(0, 0, "entity", "minecraft:cow", "", 499.0, 90_000))));
    }

    @Test
    void playersAreNeverAdvisedAway() {
        assertEquals(List.of(), hints(row(0, 0, "entity", "minecraft:player", "", 9000.0, 90L * TICKS)));
    }

    @Test
    void hintsAreRankedByCostAcrossRulesAndBounded() {
        List<String> hints = Diagnostics.hints(List.of(
                row(0, 0, "block", "sfm:manager", "", 200.0, TICKS),
                row(0, 0, "block", "pipez:item_pipe", "", 700.0, TICKS),
                row(0, 0, "entity", "minecraft:cow", "", 600.0, TICKS),
                bus(0, "up -> minecraft:chest", 500.0),
                grid(new GridStats(1, 1, 1, Map.of("CraftingService", 400.0, "StorageService", 800.0)))), TICKS);

        assertEquals(Diagnostics.MAX_HINTS, hints.size());
        List<String> order = List.of("AE2 storage (", "Pipez", "entity", "AE2 storage bus on", "autocrafting");
        IntStream.range(0, order.size()).forEach(i -> assertContains(hints.get(i), order.get(i)));
    }
}
