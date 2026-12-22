package com.betterlagwatch.report;

import com.betterlagwatch.core.Config;
import com.betterlagwatch.profiler.Report;
import com.betterlagwatch.profiler.Row;
import com.betterlagwatch.profiler.Spot;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ExportsTest {
    private static final String OVERWORLD = "minecraft:overworld";
    private static final String WEBHOOK = "https://example.invalid/secret-token";
    private static final Config CONFIG = new Config("Test server", WEBHOOK, 50.0, 5, 300, 300, 10, 60);

    private static final Row GRID = new Row(new Spot(OVERWORLD, 1, 64, 1), "ae2_grid", "ME Network", "ae2", "", "Alex", 1000.0, 200);
    private static final Row NODE = new Row(new Spot(OVERWORLD, 20, 64, 1), "ae2_node", "Pattern Provider", "extendedae", "", "Alex", 600.0, 100);
    private static final Row BLOCK = new Row(new Spot(OVERWORLD, -1, 70, -17), "block", "Hopper", "minecraft", "", null, 500.0, 200);
    private static final Row PART = new Row(new Spot("minecraft:the_nether", 5, 60, 5), "id_part", "Exporter", "integratedtunnels", "north", "Sam", 250.0, 40);

    private static Report report(String scope, List<Row> rows) {
        return new Report(0L, scope, 200, 50.0, 19.5, 1024L * 1024L * 512L, 12L, rows);
    }

    private static Report sample() {
        return report("world", List.of(GRID, NODE, BLOCK, PART));
    }

    private static Path reports(Path root) {
        return root.resolve("data/betterlagwatch/reports");
    }

    @Test
    void modTotalsCountNestedNodesOnce() {
        Breakdown breakdown = Breakdown.of(sample());

        assertEquals(List.of("extendedae", "minecraft", "ae2", "integratedtunnels"),
                breakdown.mods().stream().map(Breakdown.Total::key).toList());
        assertEquals(400.0, breakdown.mods().get(2).micros(), 1e-6);
        assertEquals(1750.0, breakdown.trackedMicros(), 1e-6);
        assertEquals(1750.0, breakdown.mods().stream().mapToDouble(Breakdown.Total::micros).sum(), 1e-6);
    }

    @Test
    void chunkTotalsUseFlooredChunksAndCountNestedNodesOnce() {
        List<Breakdown.Total<Breakdown.Chunk>> chunks = Breakdown.of(sample()).chunks();

        assertEquals(1750.0, chunks.stream().mapToDouble(Breakdown.Total::micros).sum(), 1e-6);
        assertEquals(new Breakdown.Chunk(OVERWORLD, 1, 0), chunks.get(0).key());
        assertEquals(new Breakdown.Chunk(OVERWORLD, -1, -2), chunks.get(1).key());
        assertEquals(1.0, chunks.get(1).percent(50.0), 1e-6);
    }

    @Test
    void nodesWithoutGridCountInFullAndGridNeverGoesNegative() {
        assertEquals(600.0, Breakdown.of(report("player", List.of(NODE))).trackedMicros(), 1e-6);

        Row smallGrid = new Row(GRID.spot(), "ae2_grid", "ME Network", "ae2", "", "Alex", 100.0, 200);
        assertEquals(600.0, Breakdown.of(report("player", List.of(NODE, smallGrid))).trackedMicros(), 1e-6);
    }

    @Test
    void savesJsonWithEveryMetricAndRow(@TempDir Path root) throws IOException {
        Exports.save(root, sample(), CONFIG, (report, config) -> { });

        String text = Files.readString(reports(root).resolve("1970-01-01_00-00-00-000-world.json"));
        JsonObject json = JsonParser.parseString(text).getAsJsonObject();
        assertEquals("Test server", json.get("server").getAsString());
        assertEquals("1970-01-01T00:00:00Z", json.get("time").getAsString());
        assertEquals(200, json.get("ticks").getAsInt());
        assertEquals(50.0, json.get("mspt").getAsDouble());
        assertEquals(19.5, json.get("tps").getAsDouble());
        assertEquals(536870912L, json.get("heap_bytes").getAsLong());
        assertEquals(12L, json.get("gc_ms").getAsLong());
        assertEquals(1750.0, json.get("tracked_us_per_tick").getAsDouble());

        JsonObject kinds = json.getAsJsonObject("rows_by_kind");
        assertEquals(4, kinds.size());
        JsonObject part = kinds.getAsJsonArray("id_part").get(0).getAsJsonObject();
        assertEquals("Sam", part.get("owner").getAsString());
        assertEquals("north", part.get("side").getAsString());
        assertEquals("minecraft:the_nether", part.get("dim").getAsString());
        assertEquals(5, part.get("x").getAsInt());
        assertEquals(60, part.get("y").getAsInt());
        assertEquals(5, part.get("z").getAsInt());
        assertEquals(250.0, part.get("us_per_tick").getAsDouble());
        assertEquals(0.5, part.get("percent").getAsDouble());
        assertEquals("/lagwatch tp minecraft:the_nether 5 60 5", part.get("tp").getAsString());
        assertFalse(kinds.getAsJsonArray("block").get(0).getAsJsonObject().has("owner"));
        assertFalse(text.contains(WEBHOOK));
    }

    @Test
    void savesMarkdownWithEachKind(@TempDir Path root) throws IOException {
        Exports.save(root, sample(), CONFIG, (report, config) -> { });

        String text = Files.readString(reports(root).resolve("1970-01-01_00-00-00-000-world.md"));
        for (String kind : List.of("ae2_grid", "ae2_node", "block", "id_part")) {
            assertTrue(text.contains("## Top " + kind + " (1 of 1)"), kind);
        }
        assertTrue(text.contains("| Hopper | minecraft | - | minecraft:overworld | -1 70 -17 | - | 500.00 | 1.00 | 200 "
                + "| /lagwatch tp minecraft:overworld -1 70 -17 |"));
        assertTrue(text.contains("- Heap: 512 MiB"));
        assertFalse(text.contains(WEBHOOK));
    }

    @Test
    void markdownLimitsListsWhileJsonKeepsAllRows() {
        List<Row> rows = new ArrayList<>();
        IntStream.range(0, 30).forEach(i -> rows.add(
                new Row(new Spot(OVERWORLD, i * 16, 64, 0), "block", "Block" + i, "minecraft", "", "Alex", 100.0 - i, 1)));
        Report report = report("world", rows);
        Breakdown breakdown = Breakdown.of(report);

        String markdown = Exports.markdown(report, breakdown, "Test server");
        assertTrue(markdown.contains("## Top block (20 of 30)"));
        assertTrue(markdown.contains("## Chunks (20 of 30)"));
        assertTrue(markdown.contains("| Block19 |"));
        assertFalse(markdown.contains("| Block20 |"));

        JsonObject json = JsonParser.parseString(Exports.json(report, breakdown, "Test server")).getAsJsonObject();
        assertEquals(30, json.getAsJsonObject("rows_by_kind").getAsJsonArray("block").size());
        assertEquals(30, json.getAsJsonArray("chunks").size());
    }

    @Test
    void markdownEscapesTableBreakingNames() {
        Row odd = new Row(new Spot(OVERWORLD, 0, 64, 0), "entity", "a|b\nc", "minecraft", "", "Alex", 10.0, 1);
        Report report = report("world", List.of(odd));

        assertTrue(Exports.markdown(report, Breakdown.of(report), "Test server").contains("| a\\|b c | minecraft |"));
    }

    @Test
    void emptyReportStillExports(@TempDir Path root) {
        Exports.save(root, new Report(0L, "player", 0, 0.0, 0.0, 0L, 0L, List.of()), CONFIG, (report, config) -> { });

        assertTrue(Files.exists(reports(root).resolve("1970-01-01_00-00-00-000-player.json")));
        assertTrue(Files.exists(reports(root).resolve("1970-01-01_00-00-00-000-player.md")));
    }

    @Test
    void scopeCannotLeaveTheReportsDirectory() {
        assertEquals("1970-01-01_00-00-00-000-___x", Exports.fileName(report("../x", List.of())));
    }

    @Test
    void webhookFiresForAutoOnly(@TempDir Path root) {
        List<String> sent = new ArrayList<>();
        for (String scope : List.of("world", "player", "auto")) {
            Exports.save(root, report(scope, List.of(BLOCK)), CONFIG, (report, config) -> sent.add(report.scope()));
        }

        assertEquals(List.of("auto"), sent);
    }
}
