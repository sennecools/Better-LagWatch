package com.betterlagwatch.report;

import com.betterlagwatch.core.Config;
import com.betterlagwatch.profiler.GridStats;
import com.betterlagwatch.profiler.Report;
import com.betterlagwatch.profiler.Row;
import com.betterlagwatch.profiler.Spot;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.Comparator;
import java.util.DoubleSummaryStatistics;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.BiConsumer;
import java.util.stream.Collectors;

public final class Exports {
    static final int TOP_ROWS = 20;
    static final int DETAILED_FINDINGS = 5;
    private static final double TICK_BUDGET_MS = 50.0;
    private static final String GRID_KIND = "ae2_grid";
    private static final Set<String> ADMIN_SCOPES = Set.of("world", "auto");
    private static final String TARGET_SEPARATOR = " -> ";

    private static final Logger LOGGER = LoggerFactory.getLogger(Exports.class);
    private static final Gson GSON = new GsonBuilder().disableHtmlEscaping().create();
    private static final DateTimeFormatter FILE_TIME =
            DateTimeFormatter.ofPattern("yyyy-MM-dd_HH-mm-ss-SSS", Locale.ROOT).withZone(ZoneOffset.UTC);
    private static final String TOTALS_NOTE = "Row and kind times are inclusive averages in microseconds per server tick. "
            + "ae2_node time is part of ae2_grid time; mod, chunk and tracked totals count it once. "
            + "Percent is the share of MSPT. Calls are counted over the whole scan. "
            + "Grid service times are microseconds per server tick; a grid count of -1 is unknown.";

    private Exports() {
    }

    public static void save(Path worldRoot, Report report, Config config) {
        save(worldRoot, report, config, Discord::send);
    }

    static void save(Path worldRoot, Report report, Config config, BiConsumer<Report, Config> webhook) {
        Path directory = worldRoot.resolve("data").resolve("betterlagwatch").resolve("reports");
        String name = fileName(report);
        Breakdown breakdown = Breakdown.of(report);
        try {
            Files.createDirectories(directory);
            Files.writeString(directory.resolve(name + ".json"), json(report, breakdown, config.serverName()));
            Files.writeString(directory.resolve(name + ".md"), markdown(report, breakdown, config.serverName()));
        } catch (IOException e) {
            LOGGER.error("Could not save lag report {} in {}", name, directory, e);
        }
        if ("auto".equals(report.scope())) {
            webhook.accept(report, config);
        }
    }

    static String fileName(Report report) {
        return FILE_TIME.format(Instant.ofEpochMilli(report.timestamp())) + "-" + report.scope().replaceAll("[^A-Za-z0-9_-]", "_");
    }

    static String json(Report report, Breakdown breakdown, String serverName) {
        double mspt = report.mspt();
        JsonObject root = new JsonObject();
        root.addProperty("note", TOTALS_NOTE);
        root.addProperty("server", serverName);
        root.addProperty("time", Instant.ofEpochMilli(report.timestamp()).toString());
        root.addProperty("scope", report.scope());
        root.addProperty("ticks", report.ticks());
        root.addProperty("mspt", round(mspt));
        root.addProperty("tps", round(report.tps()));
        root.addProperty("heap_bytes", report.heapBytes());
        root.addProperty("gc_ms", report.gcMillis());
        root.addProperty("tracked_us_per_tick", round(breakdown.trackedMicros()));

        Map<Row, Integer> rowIndices = new IdentityHashMap<>();
        for (int i = 0; i < report.rows().size(); i++) {
            rowIndices.put(report.rows().get(i), i);
        }

        JsonArray diagnostics = new JsonArray();
        Diagnostics.findings(report).forEach(finding -> diagnostics.add(findingJson(finding, rowIndices)));
        root.add("diagnostics", diagnostics);

        JsonArray timeline = new JsonArray();
        report.timeline().forEach(point -> timeline.add(pointJson(point)));
        root.add("timeline", timeline);

        List<Report.ForcedTeam> forcedTeams = forcedTeams(report);
        if (!forcedTeams.isEmpty()) {
            JsonArray teams = new JsonArray();
            forcedTeams.forEach(team -> teams.add(teamJson(team)));
            root.add("force_loaded_teams", teams);
        }

        JsonArray mods = new JsonArray();
        for (Breakdown.Total<String> total : breakdown.mods()) {
            JsonObject mod = new JsonObject();
            mod.addProperty("mod", total.key());
            addTotal(mod, total, mspt);
            mods.add(mod);
        }
        root.add("mods", mods);

        JsonArray chunks = new JsonArray();
        for (Breakdown.Total<Breakdown.Chunk> total : breakdown.chunks()) {
            JsonObject chunk = new JsonObject();
            chunk.addProperty("dim", total.key().dim());
            chunk.addProperty("chunk_x", total.key().x());
            chunk.addProperty("chunk_z", total.key().z());
            addTotal(chunk, total, mspt);
            chunks.add(chunk);
        }
        root.add("chunks", chunks);

        JsonObject kinds = new JsonObject();
        breakdown.kinds().forEach((kind, rows) -> {
            JsonArray entries = new JsonArray();
            rows.forEach(row -> entries.add(rowJson(row, rowIndices.get(row), mspt)));
            kinds.add(kind, entries);
        });
        root.add("rows_by_kind", kinds);
        return GSON.toJson(root);
    }

    private static void addTotal(JsonObject target, Breakdown.Total<?> total, double mspt) {
        target.addProperty("us_per_tick", round(total.micros()));
        target.addProperty("percent", round(total.percent(mspt)));
        target.addProperty("sources", total.sources());
        target.addProperty("hottest", total.hottest().displayName());
        target.addProperty("tp", total.hottest().tp());
    }

    private static JsonObject findingJson(Diagnostics.Finding finding, Map<Row, Integer> rowIndices) {
        JsonObject entry = new JsonObject();
        entry.addProperty("title", finding.title());
        entry.addProperty("simpleName", finding.simpleName());
        entry.addProperty("impactUs", round(finding.impactUs()));
        entry.addProperty("percentOfTick", round(finding.percentOfTick()));
        entry.addProperty("owner", finding.owner());
        entry.addProperty("location", finding.location());
        entry.addProperty("tp", finding.tp());
        entry.addProperty("why", finding.simpleWhy());
        entry.addProperty("fix", finding.simpleFix());
        entry.addProperty("detailWhy", finding.why());
        entry.addProperty("detailFix", finding.fix());
        entry.addProperty("ae2", finding.ae2());
        JsonArray indices = new JsonArray();
        finding.rows().forEach(row -> indices.add(rowIndices.get(row)));
        entry.add("rowIndices", indices);
        return entry;
    }

    private static JsonObject pointJson(Report.Point point) {
        JsonObject entry = new JsonObject();
        entry.addProperty("mspt", round(point.mspt()));
        entry.addProperty("tps", round(point.tps()));
        entry.addProperty("entities", point.entities());
        entry.addProperty("chunks", point.chunks());
        return entry;
    }

    // Player reports only cover the player's own claims, so other teams must stay out of them.
    private static List<Report.ForcedTeam> forcedTeams(Report report) {
        return ADMIN_SCOPES.contains(report.scope()) ? report.forceLoadedTeams() : List.of();
    }

    private static JsonObject teamJson(Report.ForcedTeam team) {
        JsonObject entry = new JsonObject();
        entry.addProperty("team", team.team());
        entry.addProperty("count", team.count());
        entry.addProperty("dim", team.dim());
        entry.addProperty("x", team.x());
        entry.addProperty("y", team.y());
        entry.addProperty("z", team.z());
        return entry;
    }

    private static JsonObject gridJson(GridStats grid) {
        JsonObject services = new JsonObject();
        grid.services().forEach((name, micros) -> services.addProperty(name, round(micros)));
        JsonObject entry = new JsonObject();
        entry.addProperty("nodes", grid.nodes());
        entry.addProperty("storageBuses", grid.storageBuses());
        entry.addProperty("activeCpus", grid.activeCpus());
        entry.add("services", services);
        return entry;
    }

    private static JsonObject rowJson(Row row, int rowIndex, double mspt) {
        JsonObject entry = new JsonObject();
        entry.addProperty("rowIndex", rowIndex);
        entry.addProperty("name", row.displayName());
        if (row.kind().equals(GRID_KIND)) {
            entry.addProperty("pivot", row.name());
        }
        entry.addProperty("mod", row.mod());
        entry.addProperty("owner", row.owner());
        entry.addProperty("dim", row.spot().dim());
        entry.addProperty("x", row.spot().x());
        entry.addProperty("y", row.spot().y());
        entry.addProperty("z", row.spot().z());
        entry.addProperty("side", side(row));
        entry.addProperty("target", target(row));
        entry.addProperty("us_per_tick", round(row.micros()));
        entry.addProperty("percent", round(row.percent(mspt)));
        entry.addProperty("calls", row.calls());
        entry.addProperty("tp", row.tp());
        if (row.grid() != null) {
            entry.add("grid", gridJson(row.grid()));
        }
        if (row.inspection() != null) {
            JsonObject inspection = new JsonObject();
            inspection.addProperty("why", row.inspection().why());
            inspection.addProperty("fix", row.inspection().fix());
            entry.add("inspection", inspection);
        }
        return entry;
    }

    static String markdown(Report report, Breakdown breakdown, String serverName) {
        double mspt = report.mspt();
        List<Diagnostics.Finding> findings = Diagnostics.findings(report);
        List<Diagnostics.Finding> measured = findings.stream().filter(Exports::measured).toList();
        StringBuilder out = new StringBuilder("# Lag report: ").append(cell(serverName)).append("\n\n");
        out.append("## Summary\n\n");
        summary(out, report, breakdown, measured);
        findings(out, measured);
        unmeasured(out, findings.stream().filter(finding -> !measured(finding)).toList(), forcedTeams(report));

        out.append("\n## How to read this report\n\n");
        out.append("- ").append(TOTALS_NOTE).append('\n');
        out.append("- 1000 µs/t is 1 ms per tick. Findings can overlap, so do not add them up.\n");
        out.append("- Costs are measured. An inspection only shows the state of a block when the scan ended, not that this state caused the cost.\n");
        out.append("- The JSON file with the same name has every finding (`diagnostics`) and every row (`rows_by_kind`)."
                + " The `rowIndices` of a finding match the `rowIndex` of its rows.\n");

        out.append("\n## Scan details\n\n");
        detail(out, "Time", Instant.ofEpochMilli(report.timestamp()).toString());
        detail(out, "Scope", cell(report.scope()));
        detail(out, "Ticks", String.valueOf(report.ticks()));
        detail(out, "MSPT", number(mspt));
        detail(out, "TPS", number(report.tps()));
        detail(out, "Heap", report.heapBytes() / (1024 * 1024) + " MiB");
        detail(out, "GC", report.gcMillis() + " ms");
        detail(out, "Tracked", number(breakdown.trackedMicros()) + " µs/t");

        if (!report.timeline().isEmpty()) {
            out.append("\n## Timeline\n\n");
            header(out, "Ticks", "Average MSPT", "Max MSPT", "Min TPS", "Max entities", "Max chunks");
            timeline(out, report.timeline());
        }

        out.append("\n## Kinds\n\n");
        header(out, "Kind", "µs/t", "Rows");
        breakdown.kinds().forEach((kind, rows) ->
                line(out, kind, number(Breakdown.inclusiveMicros(rows)), String.valueOf(rows.size())));

        section(out, "Mods", breakdown.mods().size());
        header(out, "Mod", "µs/t", "%", "Sources", "Hottest", "TP");
        for (Breakdown.Total<String> total : top(breakdown.mods())) {
            line(out, total.key(), number(total.micros()), number(total.percent(mspt)),
                    String.valueOf(total.sources()), total.hottest().displayName(), total.hottest().tp());
        }

        section(out, "Chunks", breakdown.chunks().size());
        header(out, "Dimension", "Chunk", "µs/t", "%", "Sources", "Hottest", "TP");
        for (Breakdown.Total<Breakdown.Chunk> total : top(breakdown.chunks())) {
            line(out, total.key().dim(), total.key().x() + " " + total.key().z(), number(total.micros()),
                    number(total.percent(mspt)), String.valueOf(total.sources()), total.hottest().displayName(), total.hottest().tp());
        }

        List<Row> grids = breakdown.kinds().values().stream().flatMap(List::stream).filter(row -> row.grid() != null).toList();
        if (!grids.isEmpty()) {
            section(out, "Grid stats", grids.size());
            header(out, "Name", "Owner", "Dimension", "Position", "µs/t", "Nodes", "Storage buses", "Active CPUs", "Services µs/t");
            for (Row row : top(grids)) {
                GridStats grid = row.grid();
                line(out, label(row), row.owner(), row.spot().dim(), position(row.spot()), number(row.micros()),
                        count(grid.nodes()), count(grid.storageBuses()), count(grid.activeCpus()), services(grid));
            }
        }

        for (Map.Entry<String, List<Row>> kind : breakdown.kinds().entrySet()) {
            section(out, "Top " + cell(kind.getKey()), kind.getValue().size());
            header(out, "Name", "Mod", "Owner", "Dimension", "Position", "Side", "Target", "µs/t", "%", "Calls", "TP");
            for (Row row : top(kind.getValue())) {
                line(out, label(row), row.mod(), row.owner(), row.spot().dim(), position(row.spot()),
                        side(row), target(row), number(row.micros()), number(row.percent(mspt)), String.valueOf(row.calls()), row.tp());
            }
        }
        return out.toString();
    }

    private static boolean measured(Diagnostics.Finding finding) {
        return finding.impactUs() > 0;
    }

    private static void summary(StringBuilder out, Report report, Breakdown breakdown, List<Diagnostics.Finding> measured) {
        double mspt = report.mspt();
        if (mspt > 0) {
            detail(out, "Speed", number(mspt) + " ms per tick on average, " + (mspt > TICK_BUDGET_MS
                    ? "which is over the 50 ms limit for 20 TPS" : "which is within the 50 ms limit for 20 TPS"));
        }
        detail(out, "Traced", millis(breakdown.trackedMicros()) + " ms per tick was traced to a source"
                + (mspt > 0 ? " (" + number(breakdown.trackedMicros() / (mspt * 1000.0) * 100.0) + "% of the average tick)" : ""));
        detail(out, "Largest finding", measured.isEmpty() ? "None"
                : cell(measured.getFirst().title()) + ", " + millis(measured.getFirst().impactUs()) + " ms per tick");
        boolean brief = Diagnostics.shortScan(report);
        if (brief || measured.stream().anyMatch(finding -> finding.fix().startsWith(Diagnostics.WARM_RESCAN))) {
            String range = report.timeline().size() < 2 ? "" : " Its ticks took between "
                    + number(report.timeline().stream().mapToDouble(Report.Point::mspt).min().orElseThrow()) + " and "
                    + number(report.timeline().stream().mapToDouble(Report.Point::mspt).max().orElseThrow()) + " ms.";
            detail(out, "Warning", (brief ? "This scan is too short to show lasting costs." : "This scan is too short for some findings.") + range + " " + Diagnostics.WARM_RESCAN);
        }
    }

    private static void findings(StringBuilder out, List<Diagnostics.Finding> measured) {
        int detailed = Math.min(DETAILED_FINDINGS, measured.size());
        out.append("\n## What to fix first (").append(detailed).append(" of ").append(measured.size()).append(")\n\n");
        if (measured.isEmpty()) {
            out.append("None\n");
            return;
        }
        for (int i = 0; i < detailed; i++) {
            Diagnostics.Finding finding = measured.get(i);
            out.append(i == 0 ? "" : "\n").append("### ").append(i + 1).append(". ").append(cell(finding.title())).append("\n\n");
            detail(out, "What", millis(finding.impactUs()) + " ms per tick (" + number(finding.impactUs()) + " µs/t, "
                    + number(finding.percentOfTick()) + "% of the average tick)");
            detail(out, "Where", cell(finding.location()));
            detail(out, "TP", "`" + finding.tp() + "`");
            detail(out, "Owner", finding.owner().isBlank() ? "Unknown" : cell(finding.owner()));
            detail(out, "Why", cell(finding.why().replace(Diagnostics.OVERLAP, "")));
            detail(out, "Evidence", evidence(finding.rows()));
            String fix = Diagnostics.withoutRescan(finding.fix());
            detail(out, "What to change", fix.isEmpty() ? "Nothing yet. Rescan first, as the warning in the summary says." : cell(fix));
        }
        List<Diagnostics.Finding> others = measured.subList(detailed, measured.size());
        if (others.isEmpty()) {
            return;
        }
        section(out, "Other findings", others.size());
        header(out, "Rank", "Finding", "µs/t", "%", "Owner", "Location", "TP");
        int rank = detailed;
        for (Diagnostics.Finding finding : top(others)) {
            line(out, String.valueOf(++rank), finding.title(), number(finding.impactUs()), number(finding.percentOfTick()),
                    finding.owner(), finding.location(), finding.tp());
        }
    }

    private static String evidence(List<Row> rows) {
        long inspected = rows.stream().filter(row -> row.inspection() != null).count();
        return inspected == 0 ? "Timing only. No block was inspected, so the change below is general advice."
                : "Timing, plus the state of " + inspected + " of " + rows.size() + (rows.size() == 1 ? " source" : " sources")
                        + " when the scan ended.";
    }

    private static void unmeasured(StringBuilder out, List<Diagnostics.Finding> warnings, List<Report.ForcedTeam> forcedTeams) {
        if (warnings.isEmpty()) {
            return;
        }
        out.append("\n## Server-wide warnings\n");
        for (Diagnostics.Finding warning : warnings) {
            out.append("\n### ").append(cell(warning.title())).append("\n\n");
            detail(out, "Why", cell(warning.why()));
            detail(out, "What to change", cell(warning.fix()));
            if (warning.title().contains(Diagnostics.LOADED_CHUNKS)) {
                forcedTeams(out, forcedTeams);
            }
        }
    }

    private static void forcedTeams(StringBuilder out, List<Report.ForcedTeam> teams) {
        if (teams.isEmpty()) {
            return;
        }
        out.append("\n#### Force-loaded chunks by team (").append(Math.min(TOP_ROWS, teams.size())).append(" of ")
                .append(teams.size()).append(")\n\n");
        header(out, "Team", "Force-loaded chunks", "Dimension", "Position", "TP");
        for (Report.ForcedTeam team : top(teams.stream()
                .sorted(Comparator.comparingInt(Report.ForcedTeam::count).reversed()).toList())) {
            boolean grounded = team.y() != null;
            String position = team.x() + " " + (grounded ? team.y() : "?") + " " + team.z();
            line(out, team.team(), String.valueOf(team.count()), team.dim(), position,
                    grounded ? "/lagwatch tp " + team.dim() + " " + position : "");
        }
    }

    private static void detail(StringBuilder out, String label, String value) {
        out.append("- ").append(label).append(": ").append(value).append('\n');
    }

    private static String label(Row row) {
        return row.kind().equals(GRID_KIND) ? row.displayName() + ", pivot: " + row.name() : row.displayName();
    }

    private static void timeline(StringBuilder out, List<Report.Point> points) {
        int window = Math.ceilDiv(points.size(), TOP_ROWS);
        for (int start = 0; start < points.size(); start += window) {
            int end = Math.min(start + window, points.size());
            List<Report.Point> ticks = points.subList(start, end);
            DoubleSummaryStatistics mspt = ticks.stream().mapToDouble(Report.Point::mspt).summaryStatistics();
            line(out, (start + 1) + "-" + end, number(mspt.getAverage()), number(mspt.getMax()),
                    number(ticks.stream().mapToDouble(Report.Point::tps).min().orElseThrow()),
                    String.valueOf(ticks.stream().mapToInt(Report.Point::entities).max().orElseThrow()),
                    String.valueOf(ticks.stream().mapToInt(Report.Point::chunks).max().orElseThrow()));
        }
    }

    private static String side(Row row) {
        int separator = row.side().indexOf(TARGET_SEPARATOR);
        return separator < 0 ? row.side() : row.side().substring(0, separator);
    }

    private static String target(Row row) {
        int separator = row.side().indexOf(TARGET_SEPARATOR);
        return separator < 0 ? null : row.side().substring(separator + TARGET_SEPARATOR.length());
    }

    private static String position(Spot spot) {
        return spot.x() + " " + spot.y() + " " + spot.z();
    }

    private static String services(GridStats grid) {
        return grid.services().entrySet().stream()
                .map(service -> service.getKey() + ": " + number(service.getValue()))
                .collect(Collectors.joining(", "));
    }

    private static String count(int value) {
        return value == GridStats.UNKNOWN ? "unknown" : String.valueOf(value);
    }

    private static <T> List<T> top(List<T> entries) {
        return entries.subList(0, Math.min(TOP_ROWS, entries.size()));
    }

    private static void section(StringBuilder out, String title, int size) {
        out.append("\n## ").append(title).append(" (").append(Math.min(TOP_ROWS, size)).append(" of ").append(size).append(")\n\n");
    }

    private static void header(StringBuilder out, String... columns) {
        line(out, columns);
        out.append("|---".repeat(columns.length)).append("|\n");
    }

    private static void line(StringBuilder out, String... values) {
        for (String value : values) {
            out.append("| ").append(cell(value)).append(' ');
        }
        out.append("|\n");
    }

    private static String cell(String value) {
        if (value == null || value.isBlank()) {
            return "-";
        }
        return value.replace("\\", "\\\\").replace("|", "\\|").replaceAll("\\R", " ");
    }

    private static String number(double value) {
        return String.format(Locale.ROOT, "%.2f", value);
    }

    private static String millis(double micros) {
        return number(micros / 1000.0);
    }

    private static double round(double value) {
        return Math.round(value * 100.0) / 100.0;
    }
}
