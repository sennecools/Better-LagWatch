package com.betterlagwatch.commands;

import com.betterlagwatch.overlay.HeatmapPayload;
import com.betterlagwatch.profiler.Report;
import com.betterlagwatch.profiler.Row;
import com.betterlagwatch.profiler.Spot;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class OverlayTest {
    private static final String DIM = "minecraft:overworld";
    private static final Spot MINE = new Spot(DIM, 5, 64, -5);
    private static final Spot THEIRS = new Spot(DIM, 6, 64, 6);
    private static final Overlay.Center HERE = new Overlay.Center(DIM, 0.5, 64.5, 0.5);

    private static Row row(Spot spot, String kind, String name, double micros) {
        return new Row(spot, kind, name, "mod", "", "owner", micros, 1);
    }

    private static Report report(List<Row> rows) {
        return new Report(1, "player", 160, 10, 20, 0, 0, rows);
    }

    @Test
    void playerEntriesAreRecheckedAgainstClaims() {
        Report report = report(List.of(row(THEIRS, "block", "Secret", 90), row(MINE, "block", "Hopper", 50)));

        assertEquals(List.of(new HeatmapPayload.Entry(DIM, 5, 64, -5, 50, "Hopper")),
                Overlay.entries(report, false, HERE, MINE::equals));
        assertTrue(Overlay.entries(report, false, HERE, spot -> false).isEmpty());
    }

    @Test
    void worldEntriesIgnoreClaims() {
        Report report = report(List.of(row(THEIRS, "block", "Furnace", 90), row(MINE, "block", "Hopper", 50)));

        assertEquals(List.of("Furnace", "Hopper"), Overlay.entries(report, true, HERE, spot -> false).stream()
                .map(HeatmapPayload.Entry::label).toList());
    }

    @Test
    void rowsOnOneBlockMergeWithoutGridsAndSortByTotal() {
        Report report = report(List.of(row(MINE, "ae2_grid", "Grid", 500), row(THEIRS, "block", "Furnace", 60),
                row(MINE, "ae2_node", "Drive", 50), row(MINE, "id_part", "Reader", 40)));

        assertEquals(List.of(new HeatmapPayload.Entry(DIM, 5, 64, -5, 90, "Drive"),
                new HeatmapPayload.Entry(DIM, 6, 64, 6, 60, "Furnace")),
                Overlay.entries(report, true, HERE, spot -> false));
    }

    @Test
    void onlyTheHeaviestEntriesFit() {
        List<Row> rows = IntStream.range(0, 1100)
                .mapToObj(i -> row(new Spot(DIM, i % 40, 64, i / 40), "block", "Hopper", 1100 - i)).toList();

        List<HeatmapPayload.Entry> entries = Overlay.entries(report(rows), true, HERE, spot -> false);

        assertEquals(1024, entries.size());
        assertEquals(1100, entries.getFirst().microsPerTick());
        assertEquals(77, entries.getLast().microsPerTick());
    }

    @Test
    void onlyBlocksWithinTheRadiusInTheSameDimensionAreShown() {
        Report report = report(List.of(row(new Spot(DIM, 65, 64, 0), "block", "Too far", 90),
                row(new Spot("minecraft:the_nether", 0, 64, 0), "block", "Other dimension", 80),
                row(new Spot(DIM, 46, 64, 46), "block", "Corner", 70),
                row(new Spot(DIM, 0, 129, 0), "block", "Too high", 60),
                row(new Spot(DIM, -64, 64, 0), "block", "Edge", 50),
                row(new Spot(DIM, 0, 0, 0), "block", "Below", 40)));

        assertEquals(List.of("Edge", "Below"), Overlay.entries(report, true, HERE, spot -> false).stream()
                .map(HeatmapPayload.Entry::label).toList());
    }

    @Test
    void farSourcesNeverReachTheClaimCheck() {
        Report report = report(List.of(row(new Spot(DIM, 500, 64, 0), "block", "Far", 90),
                row(MINE, "block", "Hopper", 50)));
        List<Spot> checked = new ArrayList<>();

        Overlay.entries(report, false, HERE, checked::add);

        assertEquals(List.of(MINE), checked);
    }

    @Test
    void refreshesOnlyAfterMovingFurtherThanTheRefreshDistance() {
        assertFalse(HERE.needsRefresh(HERE));
        assertFalse(HERE.needsRefresh(new Overlay.Center(DIM, 24.5, 64.5, 0.5)));
        assertTrue(HERE.needsRefresh(new Overlay.Center(DIM, 24.6, 64.5, 0.5)));
        assertTrue(HERE.needsRefresh(new Overlay.Center(DIM, 0.5, 40.4, 0.5)));
        assertTrue(HERE.needsRefresh(new Overlay.Center(DIM, 18.5, 64.5, 18.5)));
    }

    @Test
    void enabledOverlayRefreshesOnceAndReplacesTheVanillaHighlight() {
        AtomicInteger refreshes = new AtomicInteger();

        assertTrue(Overlay.refreshIfEnabled(true, false, refreshes::incrementAndGet));
        assertEquals(1, refreshes.get());
    }

    @Test
    void enabledOverlayReplacesTheVanillaHighlightEvenWithoutAReport() {
        assertTrue(Overlay.refreshIfEnabled(true, false, () -> { }));
    }

    @Test
    void offOrUnsupportedKeepsTheVanillaHighlightWithoutRefreshing() {
        AtomicInteger refreshes = new AtomicInteger();

        assertFalse(Overlay.refreshIfEnabled(true, true, refreshes::incrementAndGet));
        assertFalse(Overlay.refreshIfEnabled(false, false, refreshes::incrementAndGet));
        assertFalse(Overlay.refreshIfEnabled(false, true, refreshes::incrementAndGet));
        assertEquals(0, refreshes.get());
    }

    @Test
    void refreshesOnADimensionChangeWithoutMovement() {
        assertTrue(HERE.needsRefresh(new Overlay.Center("minecraft:the_nether", 0.5, 64.5, 0.5)));
    }
}
