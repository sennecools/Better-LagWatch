package com.betterlagwatch.commands;

import com.betterlagwatch.overlay.HeatmapPayload;
import com.betterlagwatch.profiler.Report;
import com.betterlagwatch.profiler.Row;
import com.betterlagwatch.profiler.Spot;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class OverlayTest {
    private static final String DIM = "minecraft:overworld";
    private static final Spot MINE = new Spot(DIM, 5, 64, -5);
    private static final Spot THEIRS = new Spot(DIM, 6, 64, 6);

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
                Overlay.entries(report, false, MINE::equals));
        assertTrue(Overlay.entries(report, false, spot -> false).isEmpty());
    }

    @Test
    void worldEntriesIgnoreClaims() {
        Report report = report(List.of(row(THEIRS, "block", "Furnace", 90), row(MINE, "block", "Hopper", 50)));

        assertEquals(List.of("Furnace", "Hopper"), Overlay.entries(report, true, spot -> false).stream()
                .map(HeatmapPayload.Entry::label).toList());
    }

    @Test
    void rowsOnOneBlockMergeWithoutGridsAndSortByTotal() {
        Report report = report(List.of(row(MINE, "ae2_grid", "Grid", 500), row(THEIRS, "block", "Furnace", 60),
                row(MINE, "ae2_node", "Drive", 50), row(MINE, "id_part", "Reader", 40)));

        assertEquals(List.of(new HeatmapPayload.Entry(DIM, 5, 64, -5, 90, "Drive"),
                new HeatmapPayload.Entry(DIM, 6, 64, 6, 60, "Furnace")), Overlay.entries(report, true, spot -> false));
    }

    @Test
    void onlyTheHeaviestEntriesFit() {
        List<Row> rows = IntStream.range(0, 300)
                .mapToObj(i -> row(new Spot(DIM, i, 64, 0), "block", "Hopper", 300 - i)).toList();

        List<HeatmapPayload.Entry> entries = Overlay.entries(report(rows), true, spot -> false);

        assertEquals(HeatmapPayload.MAX_ENTRIES, entries.size());
        assertEquals(300, entries.getFirst().microsPerTick());
        assertEquals(45, entries.getLast().microsPerTick());
    }
}
