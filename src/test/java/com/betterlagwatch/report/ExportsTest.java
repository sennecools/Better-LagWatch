package com.betterlagwatch.report;

import com.betterlagwatch.core.Config;
import com.betterlagwatch.profiler.GridStats;
import com.betterlagwatch.profiler.Report;
import com.betterlagwatch.profiler.Row;
import com.betterlagwatch.profiler.Spot;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ExportsTest {
    private static final String OVERWORLD = "minecraft:overworld";
    private static final String WEBHOOK = "https://example.invalid/secret-token";
    private static final Config CONFIG = new Config("Test server", WEBHOOK, 50.0, 5, 300, 300, 10, 60);

    private static final String PIVOT = "ME Network ae2:controller";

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

    private static Report detailed() {
        Map<String, Double> services = new LinkedHashMap<>();
        services.put("CraftingService", 300.0);
        services.put("StorageService", 120.456);
        GridStats stats = new GridStats(42, 7, GridStats.UNKNOWN, services);
        Row grid = new Row(GRID.spot(), "ae2_grid", PIVOT, "ae2", "", "Alex", 1000.0, 200, stats);
        Row bus = new Row(new Spot(OVERWORLD, 2, 64, 1), "ae2_node", "Storage Bus", "ae2", "down -> minecraft:chest", "Alex", 200.0, 100);
        return new Report(0L, "world", 200, 50.0, 19.5, 0L, 12L, List.of(grid, bus, PART),
                List.of(new Report.Point(48.126, 20.0, 300, 900), new Report.Point(61.5, 16.25, 310, 905)));
    }

    private static JsonObject json(Report report) {
        return JsonParser.parseString(Exports.json(report, Breakdown.of(report), "Test server")).getAsJsonObject();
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
        assertTrue(text.contains("| Hopper | minecraft | - | minecraft:overworld | -1 70 -17 | - | - | 500.00 | 1.00 | 200 "
                + "| /lagwatch tp minecraft:overworld -1 70 -17 |"));
        assertTrue(text.contains("- Heap: 512 MiB"));
        assertFalse(text.contains(WEBHOOK));
    }

    @Test
    void jsonSeparatesTargetFromSide() {
        JsonObject kinds = json(detailed()).getAsJsonObject("rows_by_kind");

        JsonObject bus = kinds.getAsJsonArray("ae2_node").get(0).getAsJsonObject();
        assertEquals("down", bus.get("side").getAsString());
        assertEquals("minecraft:chest", bus.get("target").getAsString());
        JsonObject part = kinds.getAsJsonArray("id_part").get(0).getAsJsonObject();
        assertEquals("north", part.get("side").getAsString());
        assertFalse(part.has("target"));
        assertFalse(part.has("grid"));
    }

    @Test
    void jsonHasGridTimelineAndDiagnostics() {
        Report report = detailed();
        JsonObject json = json(report);

        assertEquals(JsonParser.parseString("""
                {"nodes":42,"storageBuses":7,"activeCpus":-1,"services":{"CraftingService":300.0,"StorageService":120.46}}"""),
                json.getAsJsonObject("rows_by_kind").getAsJsonArray("ae2_grid").get(0).getAsJsonObject().get("grid"));
        assertEquals(JsonParser.parseString("""
                [{"mspt":48.13,"tps":20.0,"entities":300,"chunks":900},{"mspt":61.5,"tps":16.25,"entities":310,"chunks":905}]"""),
                json.get("timeline"));
    }

    @Test
    void jsonDiagnosticsMatchTheRankedFindings() {
        Report report = detailed();
        List<Diagnostics.Finding> findings = Diagnostics.findings(report);
        JsonArray diagnostics = json(report).getAsJsonArray("diagnostics");

        assertFalse(findings.isEmpty());
        assertEquals(findings.size(), diagnostics.size());
        for (int i = 0; i < findings.size(); i++) {
            Diagnostics.Finding finding = findings.get(i);
            JsonObject entry = diagnostics.get(i).getAsJsonObject();
            assertEquals(List.of("title", "impactUs", "percentOfTick", "owner", "location", "tp", "why", "fix", "ae2"),
                    List.copyOf(entry.keySet()));
            assertEquals(finding.title(), entry.get("title").getAsString());
            assertEquals(finding.impactUs(), entry.get("impactUs").getAsDouble(), 0.005001);
            assertEquals(finding.percentOfTick(), entry.get("percentOfTick").getAsDouble(), 0.005001);
            assertEquals(finding.owner(), entry.get("owner").getAsString());
            assertEquals(finding.location(), entry.get("location").getAsString());
            assertEquals(finding.tp(), entry.get("tp").getAsString());
            assertEquals(finding.why(), entry.get("why").getAsString());
            assertEquals(finding.fix(), entry.get("fix").getAsString());
            assertEquals(finding.ae2(), entry.get("ae2").getAsBoolean());
        }
    }

    @Test
    void gridsAreNamedAsNetworksAndKeepTheirPivot() {
        JsonObject json = json(detailed());
        JsonObject kinds = json.getAsJsonObject("rows_by_kind");
        JsonObject grid = kinds.getAsJsonArray("ae2_grid").get(0).getAsJsonObject();
        assertEquals("ME Network (42 nodes)", grid.get("name").getAsString());
        assertEquals(PIVOT, grid.get("pivot").getAsString());
        assertFalse(kinds.getAsJsonArray("ae2_node").get(0).getAsJsonObject().has("pivot"));
        assertEquals("ME Network (42 nodes)", json.getAsJsonArray("mods").get(0).getAsJsonObject().get("hottest").getAsString());
        assertEquals("ME Network (42 nodes)", json.getAsJsonArray("chunks").get(0).getAsJsonObject().get("hottest").getAsString());

        Row unknown = new Row(GRID.spot(), "ae2_grid", PIVOT, "ae2", "", "Alex", 100.0, 200);
        Report report = report("world", List.of(unknown));
        JsonObject row = json(report).getAsJsonObject("rows_by_kind").getAsJsonArray("ae2_grid").get(0).getAsJsonObject();
        assertEquals("ME Network", row.get("name").getAsString());
        assertEquals(PIVOT, row.get("pivot").getAsString());
        assertTrue(Exports.markdown(report, Breakdown.of(report), "Test server").contains("| ME Network, pivot: " + PIVOT + " | ae2 |"));
    }

    @Test
    void jsonKeepsWebSummaryFieldsBeforeDetails() {
        List<String> keys = List.copyOf(json(detailed()).keySet());

        for (String summary : List.of("time", "scope", "mspt", "tps")) {
            for (String detail : List.of("diagnostics", "timeline", "mods", "chunks", "rows_by_kind")) {
                assertTrue(keys.contains(summary) && keys.indexOf(summary) < keys.indexOf(detail), summary + " before " + detail);
            }
        }
    }

    @Test
    void markdownShowsDiagnosticsTimelineGridAndTargets() {
        Report report = detailed();
        String markdown = Exports.markdown(report, Breakdown.of(report), "Test server");

        List<Diagnostics.Finding> findings = Diagnostics.findings(report);
        assertFalse(findings.isEmpty());
        assertTrue(markdown.contains("## Diagnostics\n\n### 1. " + findings.get(0).title() + "\n\n- Impact: "));
        int previous = -1;
        for (int i = 0; i < findings.size(); i++) {
            Diagnostics.Finding finding = findings.get(i);
            int start = markdown.indexOf("### " + (i + 1) + ". " + finding.title() + "\n");
            assertTrue(start > previous, finding.title());
            assertTrue(markdown.indexOf("- Why: " + finding.why() + "\n- Fix: " + finding.fix() + "\n", start) > start, finding.title());
            assertFalse(finding.tp().isEmpty());
            assertTrue(markdown.indexOf("- TP: `" + finding.tp() + "`\n", start) > start, finding.tp());
            previous = start;
        }
        assertTrue(markdown.contains("| 2-2 | 61.50 | 61.50 | 16.25 | 310 | 905 |"));
        assertTrue(markdown.contains("| ME Network (42 nodes), pivot: " + PIVOT + " | Alex | minecraft:overworld | 1 64 1 | 1000.00 | 42 | 7 | unknown "
                + "| CraftingService: 300.00, StorageService: 120.46 |"));
        assertTrue(markdown.contains("| 2 64 1 | down | minecraft:chest | 200.00 |"));
    }

    @Test
    void markdownGroupsLongTimelinesWhileJsonKeepsEveryTick() {
        List<Report.Point> points = IntStream.rangeClosed(1, 41).mapToObj(i -> new Report.Point(i, 20.0 - i * 0.1, i, 100 - i)).toList();
        Report report = new Report(0L, "world", 41, 21.0, 18.0, 0L, 0L, List.of(), points);
        String markdown = Exports.markdown(report, Breakdown.of(report), "Test server");

        assertTrue(markdown.contains("| 1-3 | 2.00 | 3.00 | 19.70 | 3 | 99 |"));
        assertTrue(markdown.contains("| 40-41 | 40.50 | 41.00 | 15.90 | 41 | 60 |"));
        assertEquals(41, json(report).getAsJsonArray("timeline").size());
    }

    @Test
    void markdownWithoutDetailsHasNoEmptySections() {
        Report report = report("world", List.of());
        String markdown = Exports.markdown(report, Breakdown.of(report), "Test server");

        assertTrue(markdown.contains("## Diagnostics\n\nNone\n"));
        assertFalse(markdown.contains("## Timeline"));
        assertFalse(markdown.contains("## Grid stats"));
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
