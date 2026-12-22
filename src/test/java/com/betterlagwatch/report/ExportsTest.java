package com.betterlagwatch.report;

import com.betterlagwatch.core.Config;
import com.betterlagwatch.profiler.GridStats;
import com.betterlagwatch.profiler.Report;
import com.betterlagwatch.profiler.Row;
import com.betterlagwatch.profiler.Spot;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;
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

    private static Report forced(String scope, List<Report.ForcedTeam> teams) {
        return new Report(0L, scope, 200, 50.0, 20.0, 0L, 0L, List.of(BLOCK),
                List.of(new Report.Point(50.0, 20.0, 0, 9_000)), teams);
    }

    @ParameterizedTest
    @ValueSource(strings = {"world", "auto"})
    void adminReportsListForceLoadedTeams(String scope) {
        Report report = forced(scope, List.of(new Report.ForcedTeam("Small", 3, OVERWORLD, 8, 64, 8),
                new Report.ForcedTeam("Big|Team", 120, "minecraft:the_nether", -24, 70, 40)));

        assertEquals(JsonParser.parseString("""
                [{"team":"Small","count":3,"dim":"minecraft:overworld","x":8,"y":64,"z":8},
                {"team":"Big|Team","count":120,"dim":"minecraft:the_nether","x":-24,"y":70,"z":40}]"""),
                json(report).get("force_loaded_teams"));
        String markdown = Exports.markdown(report, Breakdown.of(report), "Test server");
        int section = markdown.indexOf("### 9000 loaded chunks");
        int table = markdown.indexOf("#### Force-loaded chunks by team (2 of 2)");
        assertTrue(section >= 0 && section < table && table < markdown.indexOf("## How to read this report"));
        assertTrue(markdown.contains("""
                | Big\\|Team | 120 | minecraft:the_nether | -24 70 40 | /lagwatch tp minecraft:the_nether -24 70 40 |
                | Small | 3 | minecraft:overworld | 8 64 8 | /lagwatch tp minecraft:overworld 8 64 8 |
                """));
    }

    @ParameterizedTest
    @ValueSource(strings = {"player", "unknown"})
    void otherReportsNeverExposeForceLoadedTeams(String scope, @TempDir Path root) throws IOException {
        Exports.save(root, forced(scope, List.of(new Report.ForcedTeam("Secret team", 120, OVERWORLD, 98_760, 64, 43_210))),
                CONFIG, (report, config) -> { });

        for (String extension : List.of(".json", ".md")) {
            String saved = Files.readString(reports(root).resolve("1970-01-01_00-00-00-000-" + scope + extension));
            assertTrue(saved.contains("9000 loaded chunks"));
            for (String hidden : List.of("force_loaded_teams", "Force-loaded chunks by team", "Secret team", "98760", "43210")) {
                assertFalse(saved.contains(hidden), hidden);
            }
        }
    }

    @Test
    void forceLoadedTeamsAreLeftOutWhenThereAreNone() {
        Report report = forced("world", List.of());

        assertFalse(json(report).has("force_loaded_teams"));
        assertFalse(Exports.markdown(report, Breakdown.of(report), "Test server").contains("Force-loaded chunks by team"));
    }

    @Test
    void forceLoadedTeamWithoutGroundHasNoHeightOrTeleport() {
        Report report = forced("world", List.of(new Report.ForcedTeam("Void", 7, "minecraft:the_end", -24, null, 40)));

        assertEquals(JsonParser.parseString("""
                [{"team":"Void","count":7,"dim":"minecraft:the_end","x":-24,"z":40}]"""), json(report).get("force_loaded_teams"));
        assertTrue(Exports.markdown(report, Breakdown.of(report), "Test server")
                .contains("| Void | 7 | minecraft:the_end | -24 ? 40 | - |\n"));
    }

    @Test
    void markdownLimitsForceLoadedTeamsToTheLargest() {
        Report report = forced("world", IntStream.rangeClosed(1, 25)
                .mapToObj(i -> new Report.ForcedTeam("Team" + i, i, OVERWORLD, i * 16, 64, 0)).toList());
        String markdown = Exports.markdown(report, Breakdown.of(report), "Test server");

        assertTrue(markdown.contains("#### Force-loaded chunks by team (20 of 25)"));
        assertTrue(markdown.contains("| Team6 | 6 |"));
        assertFalse(markdown.contains("| Team5 | 5 |"));
        assertEquals(25, json(report).getAsJsonArray("force_loaded_teams").size());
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
            assertEquals(List.of("title", "simpleName", "impactUs", "percentOfTick", "owner", "location", "tp", "why", "fix",
                            "detailWhy", "detailFix", "ae2", "rowIndices"),
                    List.copyOf(entry.keySet()));
            assertEquals(finding.title(), entry.get("title").getAsString());
            assertEquals(finding.impactUs(), entry.get("impactUs").getAsDouble(), 0.005001);
            assertEquals(finding.percentOfTick(), entry.get("percentOfTick").getAsDouble(), 0.005001);
            assertEquals(finding.owner(), entry.get("owner").getAsString());
            assertEquals(finding.location(), entry.get("location").getAsString());
            assertEquals(finding.tp(), entry.get("tp").getAsString());
            assertEquals(finding.simpleName(), entry.get("simpleName").getAsString());
            assertEquals(finding.simpleWhy(), entry.get("why").getAsString());
            assertEquals(finding.simpleFix(), entry.get("fix").getAsString());
            assertEquals(finding.why(), entry.get("detailWhy").getAsString());
            assertEquals(finding.fix(), entry.get("detailFix").getAsString());
            assertEquals(finding.ae2(), entry.get("ae2").getAsBoolean());
            assertEquals(finding.rows(), indices(entry).stream().map(report.rows()::get).toList());
        }
    }

    private static Report everyFinding(int ticks) {
        List<Row> rows = new ArrayList<>(List.of(
                at(0, "block", "sfm:manager", 44_379.0, "Manager"), at(1, "block", "sfm:tunnelled_manager", 300.0, null),
                at(2, "block", "pipez:item_pipe", 900.0, "Pipe"), at(3, "block", "pipez:fluid_pipe", 800.0, null),
                at(4, "block", "minecraft:hopper", 700.0, null), at(5, "block", "minecraft:furnace", 700.0, null),
                at(6, "block", "botanypots:botany_pot", 777_700.0, "Pot"), at(7, "block", "create:mechanical_saw", 700.0, null),
                at(8, "block", "mekanism:logistical_sorter", 700.0, null),
                at(9, "block", "mysticalagriculture:awakened_supremium_growth_accelerator", 700.0, null),
                at(10, "block", "modern_industrialization:electric_blast_furnace_controller", 700.0, null),
                at(11, "ae2_node", "ae2:import_bus", 700.0, "Bus"),
                new Row(new Spot(OVERWORLD, 40, 64, 0), "entity", "minecraft:cow", "minecraft", "", "Alex", 900.0, 60L * ticks)));
        for (String service : List.of("StorageService", "CraftingService", "TickManagerService", "PathingService", "EnergyService", "OtherService")) {
            rows.add(new Row(new Spot(OVERWORLD, 80 + rows.size(), 64, 0), "ae2_grid", PIVOT, "ae2", "", "Alex", 900.0, 200,
                    new GridStats(42, 7, 2, Map.of(service, 800.0))));
        }
        IntStream.range(0, 100).forEach(i -> rows.add(tinyGrid(i, "Alex", OVERWORLD, 2, 10.0)));
        return new Report(0L, "world", ticks, 2000.0, 0.5, 0L, 0L, rows, List.of(new Report.Point(2000.0, 0.5, 3_000, 9_000)));
    }

    @ParameterizedTest
    @ValueSource(ints = {2, 200})
    void everyDiagnosticHasShortCopyOfAtMostTenWords(int ticks) {
        JsonObject json = json(everyFinding(ticks));
        for (String title : List.of("SFM manager at ", "2 Pipez pipes", "About 60 entities", "Block total: minecraft:hopper",
                "Block total: minecraft:furnace", "Mod total: Applied Energistics 2", "Mod total: Botany Pots", "Mod total: Create",
                "Mod total: Mekanism", "Mod total: Mystical Agriculture", "Mod total: modern_industrialization", "ae2:import_bus",
                "ME Network", "100 tiny ME networks", "3000 loaded entities", "9000 loaded chunks")) {
            diagnostic(json, title);
        }

        for (JsonElement element : json.getAsJsonArray("diagnostics")) {
            JsonObject entry = element.getAsJsonObject();
            for (String key : List.of("simpleName", "why", "fix")) {
                String text = entry.get(key).getAsString();
                String message = key + " of '" + entry.get("title").getAsString() + "': " + text;
                assertFalse(text.isBlank(), message);
                assertTrue(text.strip().split("\\s+").length <= 10, message);
            }
        }
    }

    @Test
    void shortCopyKeepsTheTechnicalDetailsInJsonAndMarkdown() {
        Report report = report("world", List.of(at(7, "block", "sfm:manager", 400.0, "Manager")));
        JsonObject entry = diagnostic(json(report), "SFM manager at ");

        assertEquals("SFM manager at 7 64 0", entry.get("title").getAsString());
        assertEquals(400.0, entry.get("impactUs").getAsDouble());
        assertEquals(0.8, entry.get("percentOfTick").getAsDouble());
        assertEquals("Alex", entry.get("owner").getAsString());
        assertEquals("7 64 0 in " + OVERWORLD, entry.get("location").getAsString());
        assertEquals(report.rows().getFirst().tp(), entry.get("tp").getAsString());
        assertEquals("This manager's program takes 400 µs/t. Manager why.", entry.get("detailWhy").getAsString());
        assertEquals("Manager fix.", entry.get("detailFix").getAsString());
        assertEquals(List.of(0), indices(entry));

        String markdown = Exports.markdown(report, Breakdown.of(report), "Test server");
        assertTrue(markdown.contains("This manager's program takes 400 µs/t. Manager why."), markdown);
        assertTrue(markdown.contains("Manager fix."), markdown);
    }

    private static void assertNotOnlyAbout(String topic, String mustAlsoMention, String text) {
        String lower = text.toLowerCase(Locale.ROOT);
        assertTrue(!Pattern.compile(topic).matcher(lower).find() || Pattern.compile(mustAlsoMention).matcher(lower).find(), text);
    }

    @Test
    void ae2TotalDoesNotBlameTheNetworkForItsStorageBus() {
        Row grid = new Row(GRID.spot(), "ae2_grid", PIVOT, "ae2", "", "Alex", 1000.0, 200, new GridStats(42, 1, 0, Map.of()));
        Row bus = new Row(new Spot(OVERWORLD, 2, 64, 1), "ae2_node", "ae2:storage_bus", "ae2", "down -> minecraft:chest", "Alex", 900.0, 200);
        JsonObject total = diagnostic(json(report("world", List.of(grid, bus))), "Mod total: Applied Energistics 2");

        assertEquals(1000.0, total.get("impactUs").getAsDouble());
        assertEquals(bus.tp(), total.get("tp").getAsString());
        assertTrue(total.get("detailWhy").getAsString().contains("ae2:storage_bus"), total.toString());
        assertNotOnlyAbout("network|grid", "storage bus", total.get("why").getAsString());
        assertNotOnlyAbout("network|grid", "storage bus", total.get("simpleName").getAsString());
    }

    @Test
    void costlyMobAmongCheapDroppedItemsIsNotJustAnItemProblem() {
        Row items = new Row(new Spot(OVERWORLD, 1, 64, 0), "entity", "minecraft:item", "minecraft", "", "Alex", 60.0, 60L * 200);
        Row warden = new Row(new Spot(OVERWORLD, 2, 64, 0), "entity", "minecraft:warden", "minecraft", "", "Alex", 900.0, 200);
        JsonObject finding = diagnostic(json(report("world", List.of(items, warden))), "About 61 entities");

        assertEquals(warden.tp(), finding.get("tp").getAsString());
        for (String key : List.of("why", "fix")) {
            assertNotOnlyAbout("\\b(items?|drops?|dropped|pick|collect)\\b", "warden|mob|entit|creature|cull|spread|number", finding.get(key).getAsString());
        }
    }

    @Test
    void shortScanWarningSurvivesInTheDetailedFix() {
        JsonObject json = json(everyFinding(2));

        for (String title : List.of("SFM manager at ", "2 Pipez pipes", "About 60 entities", "Block total: ", "Mod total: Create", "100 tiny ME networks")) {
            String fix = diagnostic(json, title).get("detailFix").getAsString();
            assertTrue(fix.startsWith(Diagnostics.WARM_RESCAN), title + ": " + fix);
            assertFalse(Diagnostics.withoutRescan(fix).isBlank(), title + ": " + fix);
        }
    }

    private static List<Integer> indices(JsonObject finding) {
        return finding.getAsJsonArray("rowIndices").asList().stream().map(JsonElement::getAsInt).toList();
    }

    private static Row at(int x, String kind, String name, double micros, String inspected) {
        return new Row(new Spot(OVERWORLD, x, 64, 0), kind, name, name.split(":")[0], "", "Alex", micros, 200, null,
                inspected == null ? null : new Row.Inspection(inspected + " why.", inspected + " fix."));
    }

    private static JsonObject diagnostic(JsonObject json, String title) {
        return json.getAsJsonArray("diagnostics").asList().stream().map(JsonElement::getAsJsonObject)
                .filter(entry -> entry.get("title").getAsString().startsWith(title)).findFirst().orElseThrow();
    }

    @Test
    void rowIndexIsTheReportPositionAcrossInterleavedKinds() {
        Report report = report("world", List.of(at(0, "block", "create:saw", 9.0, null), at(1, "entity", "minecraft:cow", 8.0, null),
                at(2, "block", "create:saw", 7.0, null), at(3, "entity", "minecraft:cow", 6.0, null)));
        JsonObject kinds = json(report).getAsJsonObject("rows_by_kind");

        for (JsonElement kind : kinds.asMap().values()) {
            for (JsonElement element : kind.getAsJsonArray()) {
                JsonObject row = element.getAsJsonObject();
                assertEquals(report.rows().get(row.get("rowIndex").getAsInt()).spot().x(), row.get("x").getAsInt());
            }
        }
        assertEquals(1, kinds.getAsJsonArray("entity").get(0).getAsJsonObject().get("rowIndex").getAsInt());
        assertEquals(2, kinds.getAsJsonArray("block").get(1).getAsJsonObject().get("rowIndex").getAsInt());
    }

    @Test
    void findingsListExactlyTheirOwnRows() {
        JsonObject json = json(report("world", List.of(
                at(0, "block", "pipez:item_pipe", 900.0, null),
                at(1, "entity", "minecraft:cow", 800.0, null),
                at(40, "block", "pipez:item_pipe", 700.0, null),
                at(2, "block", "pipez:fluid_pipe", 600.0, null),
                at(3, "entity", "minecraft:player", 500.0, null),
                at(4, "block", "sfm:manager", 400.0, null))));

        assertEquals(List.of(0, 3), indices(diagnostic(json, "2 Pipez pipes")));
        assertEquals(List.of(2), indices(diagnostic(json, "1 Pipez pipe ")));
        assertEquals(List.of(0, 2, 3), indices(diagnostic(json, "Mod total: Pipez")));
        assertEquals(List.of(1), indices(diagnostic(json, "About 1 entity")));
        assertEquals(List.of(5), indices(diagnostic(json, "SFM manager at ")));
    }

    @Test
    void unmeasuredFindingsHaveNoRows() {
        Report report = new Report(0L, "world", 1, 50.0, 20.0, 0L, 0L, List.of(BLOCK), List.of(new Report.Point(50.0, 20.0, 0, 9_000)));

        assertEquals(List.of(), indices(diagnostic(json(report), "9000 loaded chunks")));
    }

    @Test
    void inspectionIsExportedOnlyWhenAvailable() {
        JsonArray rows = json(report("world", List.of(at(0, "block", "create:saw", 9.0, "Saw"), at(1, "block", "create:saw", 8.0, null))))
                .getAsJsonObject("rows_by_kind").getAsJsonArray("block");

        assertEquals(JsonParser.parseString("{\"why\":\"Saw why.\",\"fix\":\"Saw fix.\"}"), rows.get(0).getAsJsonObject().get("inspection"));
        assertFalse(rows.get(1).getAsJsonObject().has("inspection"));
    }

    @Test
    void singleSourceFindingsUseTheirInspection() {
        JsonObject json = json(report("world", List.of(
                at(0, "block", "sfm:manager", 400.0, "Manager"), at(1, "ae2_node", "ae2:import_bus", 300.0, "Bus"))));

        JsonObject manager = diagnostic(json, "SFM manager at ");
        assertEquals("This manager's program takes 400 µs/t. Manager why.", manager.get("detailWhy").getAsString());
        assertEquals("Manager fix.", manager.get("detailFix").getAsString());
        JsonObject bus = diagnostic(json, "ae2:import_bus");
        assertEquals("Bus why.", bus.get("detailWhy").getAsString());
        assertEquals("Bus fix.", bus.get("detailFix").getAsString());
        assertEquals(List.of(1), indices(bus));
    }

    @Test
    void networkInspectionKeepsTheMeasuredServiceCost() {
        Row grid = new Row(GRID.spot(), "ae2_grid", PIVOT, "ae2", "", "Alex", 400.0, 200,
                new GridStats(42, 7, 1, Map.of("CraftingService", 300.0)), new Row.Inspection("Network why.", "Network fix."));
        JsonObject finding = diagnostic(json(report("world", List.of(grid))), "ME Network");

        assertEquals("CraftingService takes 300 µs/t of this network's 400 µs/t. Network why. Pivot: " + PIVOT + ".",
                finding.get("detailWhy").getAsString());
        assertEquals("Network fix.", finding.get("detailFix").getAsString());
    }

    private static JsonObject pots(int ticks, double micros, String inspected) {
        return diagnostic(json(new Report(0L, "auto", ticks, 2000.0, 0.5, 0L, 0L, List.of(
                at(0, "block", "botanypots:botany_pot", micros, inspected), at(1, "block", "botanypots:botany_pot", 600.0, null)))),
                "Mod total: Botany Pots");
    }

    @Test
    void costlyPotInAShortScanIsAPossibleWarmUpAndNotBlamedOnItsState() {
        JsonObject finding = pots(2, 777_700.0, "Blocked");

        assertEquals("One botanypots:botany_pot at 0 64 0 in minecraft:overworld takes 777700 µs/t, 99.9% of this total. The other source takes"
                + " 600 µs/t. Observed when the scan ended, not proof of the cause: Blocked why. May overlap other findings; do not add them up.",
                finding.get("detailWhy").getAsString());
        String fix = finding.get("detailFix").getAsString();
        assertTrue(fix.startsWith("Before you change anything, rescan for at least 200 ticks"), fix);
        assertTrue(fix.contains("If it stays this costly: For the most expensive botanypots:botany_pot: Blocked fix. In general: "), fix);

        String uninspected = pots(5, 100_000.0, null).get("detailWhy").getAsString();
        assertTrue(uninspected.contains("only 5 ticks, so this can be a one-time soil and crop recipe cache warm-up"), uninspected);
        assertFalse(uninspected.contains("Observed"), uninspected);
    }

    @Test
    void sfmAdviceAlsoSpreadsTheTriggers() {
        String fix = diagnostic(json(report("world", List.of(at(0, "block", "sfm:manager", 400.0, null)))), "SFM manager at ")
                .get("detailFix").getAsString();
        assertTrue(fix.contains("EVERY 100 TICKS") && fix.contains("EVERY 100 GLOBAL PLUS 5 TICKS"), fix);
    }

    @Test
    void sfmManagersInAShortScanMayStillBeCompiling() {
        JsonObject json = json(new Report(0L, "auto", 2, 2000.0, 0.5, 0L, 0L, List.of(
                at(0, "block", "sfm:manager", 44_379.0, "Labels"), at(1, "block", "sfm:manager", 300.0, null))));

        for (String title : List.of("SFM manager at ", "Mod total: Super Factory Manager")) {
            JsonObject finding = diagnostic(json, title);
            String why = finding.get("detailWhy").getAsString();
            assertTrue(why.contains("one-time program compilation after the manager was loaded"), why);
            assertTrue(why.indexOf("not proof of the cause") < why.indexOf("Labels why."), why);
            assertTrue(finding.get("detailFix").getAsString().startsWith("Before you change anything, rescan for at least 200 ticks"));
        }
    }

    @Test
    void longScansAndCheaperPotsAreNotCalledWarmUp() {
        JsonObject longScan = pots(6, 777_700.0, "Blocked");
        assertFalse(longScan.get("detailWhy").getAsString().contains("This scan covers only"));
        assertTrue(longScan.get("detailFix").getAsString().startsWith("For the most expensive botanypots:botany_pot: Blocked fix. In general: "));

        JsonObject cheaper = pots(2, 99_999.0, null);
        assertFalse(cheaper.get("detailWhy").getAsString().contains("warm-up"));
        assertTrue(cheaper.get("detailFix").getAsString().startsWith("Before you change anything, rescan for at least 200 ticks"));
    }

    private static Row tinyGrid(int i, String owner, String dim, int nodes, double micros) {
        return new Row(new Spot(dim, i % 64, 64, 0), "ae2_grid", "[AE2 Grid] ae2:growth_accelerator", "ae2", "", owner, micros, 200,
                new GridStats(nodes, 0, 0, Map.of("TickManagerService", 1.0)));
    }

    private static List<JsonObject> tinyClusters(List<Row> rows) {
        return json(report("world", rows)).getAsJsonArray("diagnostics").asList().stream().map(JsonElement::getAsJsonObject)
                .filter(entry -> entry.get("title").getAsString().endsWith("tiny ME networks")).toList();
    }

    @Test
    void manyTinyNetworksAreOneFindingPerOwnerAndDimension() {
        List<Row> rows = new ArrayList<>();
        List<Integer> expected = new ArrayList<>();
        for (int i = 0; i < 100; i++) {
            expected.add(rows.size());
            rows.add(tinyGrid(i, "Alex", OVERWORLD, 1 + i % 2, 10.0));
            rows.add(tinyGrid(i, "Alex", OVERWORLD, i % 2 == 0 ? 3 : GridStats.UNKNOWN, 10.0));
            if (i < 99) {
                rows.add(tinyGrid(i, "Sam", OVERWORLD, 2, 10.0));
                rows.add(tinyGrid(i, "Alex", "minecraft:the_nether", 2, 10.0));
            }
        }
        List<JsonObject> clusters = tinyClusters(rows);

        assertEquals(1, clusters.size());
        JsonObject finding = clusters.getFirst();
        assertEquals("100 tiny ME networks", finding.get("title").getAsString());
        assertEquals(1000.0, finding.get("impactUs").getAsDouble());
        assertEquals("Alex", finding.get("owner").getAsString());
        assertEquals(expected, indices(finding));
        String why = finding.get("detailWhy").getAsString();
        assertTrue(why.contains("1000 µs/t in 4 chunks. Most common pivot: 100 × [AE2 Grid] ae2:growth_accelerator."), why);
        String fix = finding.get("detailFix").getAsString();
        assertTrue(fix.startsWith("Remove idle growth accelerators first."), fix);
        assertTrue(fix.contains("only one crystal resonance generator, so a combined network needs another shared power source"), fix);
    }

    @Test
    void tinyNetworksNeedAWarmScanBeforeAnyAdvice() {
        List<Row> rows = IntStream.range(0, 100).mapToObj(i -> tinyGrid(i, "Alex", OVERWORLD, 2, 10.0)).toList();
        String fix = diagnostic(json(new Report(0L, "auto", 199, 50.0, 20.0, 0L, 0L, rows)), "100 tiny").get("detailFix").getAsString();

        assertTrue(fix.startsWith("Before you change anything, rescan for at least 200 ticks"), fix);
        assertTrue(fix.contains("If it stays this costly: Remove idle growth accelerators first."), fix);
        assertTrue(Diagnostics.withoutRescan(fix).startsWith("Remove idle growth accelerators first."), fix);
    }

    @Test
    void cheapTinyNetworksGiveNoClusterFinding() {
        assertEquals(List.of(), tinyClusters(IntStream.range(0, 100).mapToObj(i -> tinyGrid(i, null, OVERWORLD, 2, 4.9)).toList()));
        assertEquals(1, tinyClusters(IntStream.range(0, 100).mapToObj(i -> tinyGrid(i, null, OVERWORLD, 2, 5.0)).toList()).size());
    }

    @Test
    void pathingInAShortScanIsNotCalledAReboot() {
        Row grid = new Row(GRID.spot(), "ae2_grid", PIVOT, "ae2", "", "Alex", 900.0, 2,
                new GridStats(42, 0, 0, Map.of("PathingService", 800.0)), new Row.Inspection("Network why.", "Network fix."));
        JsonObject finding = diagnostic(json(new Report(0L, "auto", 2, 50.0, 20.0, 0L, 0L, List.of(grid))), "ME Network");

        assertEquals("ME Network (42 nodes): channel calculation", finding.get("title").getAsString());
        String why = finding.get("detailWhy").getAsString();
        assertFalse(why.contains("reboot"), why);
        assertTrue(why.contains("covers only 2 ticks"), why);
        assertTrue(why.contains("not shown to cause this time: Network why."), why);
        assertTrue(finding.get("detailFix").getAsString().endsWith("If it stays this costly: Network fix."));
        assertEquals("Network fix.", Diagnostics.withoutRescan(finding.get("detailFix").getAsString()));
    }

    @Test
    void groupFindingsTieTheInspectionToTheCostliestInspectedSource() {
        JsonObject finding = diagnostic(json(report("world", List.of(at(0, "block", "pipez:item_pipe", 900.0, null),
                at(1, "block", "pipez:item_pipe", 800.0, "Second"), at(2, "block", "pipez:item_pipe", 700.0, "Third")))), "3 Pipez pipes");

        assertEquals("Together they take 2400 µs/t; the most expensive one takes 900 µs/t. "
                + "pipez:item_pipe at 1 64 0 in minecraft:overworld (800 µs/t, 33.3% of this total): Second why.", finding.get("detailWhy").getAsString());
        assertTrue(finding.get("detailFix").getAsString().startsWith("Use fewer extracting sides"));
        assertTrue(finding.get("detailFix").getAsString().endsWith(" For the pipez:item_pipe at 1 64 0 in minecraft:overworld (33.3% of this total): Second fix."));
        assertEquals(List.of(0, 1, 2), indices(finding));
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
        assertTrue(findings.size() <= Exports.DETAILED_FINDINGS);
        assertTrue(markdown.contains("## What to fix first (" + findings.size() + " of " + findings.size() + ")\n\n### 1. "
                + findings.get(0).title() + "\n\n- What: "));
        int previous = -1;
        for (int i = 0; i < findings.size(); i++) {
            Diagnostics.Finding finding = findings.get(i);
            int start = markdown.indexOf("### " + (i + 1) + ". " + finding.title() + "\n");
            assertTrue(start > previous, finding.title());
            assertTrue(markdown.indexOf("- Why: " + finding.why().replace(Diagnostics.OVERLAP, "") + "\n- Evidence: ", start) > start, finding.title());
            assertTrue(markdown.indexOf("- What to change: " + finding.fix() + "\n", start) > start, finding.title());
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
    void markdownSummarisesAShortScanAndTabulatesLowerFindings() {
        List<Row> rows = IntStream.range(0, 7).mapToObj(i -> at(i, "block", "sfm:manager", 1000.0 - i, i == 0 ? "Labels" : null)).toList();
        Report report = new Report(0L, "auto", 2, 2061.03, 0.5, 0L, 0L, rows,
                List.of(new Report.Point(3646.25, 0.01, 376, 42_561), new Report.Point(475.81, 2.1, 233, 42_161)));
        List<Diagnostics.Finding> findings = Diagnostics.findings(report);
        String markdown = Exports.markdown(report, Breakdown.of(report), "Test server");

        assertTrue(markdown.startsWith("# Lag report: Test server\n\n## Summary\n\n- Speed: 2061.03 ms per tick on average, which is over the 50 ms limit"));
        assertTrue(markdown.contains("- Warning: This scan is too short to show lasting costs. Its ticks took between 475.81 and 3646.25 ms."));
        assertEquals(markdown.indexOf(Diagnostics.WARM_RESCAN), markdown.lastIndexOf(Diagnostics.WARM_RESCAN));
        assertFalse(markdown.contains(Diagnostics.OVERLAP));
        assertTrue(markdown.contains("## What to fix first (5 of 8)\n\n### 1. "));
        assertTrue(markdown.contains("- Evidence: Timing, plus the state of 1 of 7 sources when the scan ended.\n"));
        assertTrue(markdown.contains("- Evidence: Timing only. No block was inspected"));
        assertFalse(markdown.contains("### 6. "));
        assertTrue(markdown.contains("## Other findings (3 of 3)"));
        assertTrue(markdown.contains("| 6 | " + findings.get(5).title() + " | "));
        assertTrue(markdown.contains("## Server-wide warnings\n\n### 42561 loaded chunks (cost not measured)\n\n- Why: "));
        assertEquals(9, json(report).getAsJsonArray("diagnostics").size());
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

        assertTrue(markdown.contains("## What to fix first (0 of 0)\n\nNone\n"));
        assertFalse(markdown.contains("## Other findings"));
        assertFalse(markdown.contains("## Server-wide warnings"));
        assertFalse(markdown.contains("- Warning: "));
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
