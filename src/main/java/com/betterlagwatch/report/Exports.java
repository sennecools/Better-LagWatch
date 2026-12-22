package com.betterlagwatch.report;

import com.betterlagwatch.core.Config;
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
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.BiConsumer;

public final class Exports {
    static final int TOP_ROWS = 20;

    private static final Logger LOGGER = LoggerFactory.getLogger(Exports.class);
    private static final Gson GSON = new GsonBuilder().disableHtmlEscaping().create();
    private static final DateTimeFormatter FILE_TIME =
            DateTimeFormatter.ofPattern("yyyy-MM-dd_HH-mm-ss-SSS", Locale.ROOT).withZone(ZoneOffset.UTC);
    private static final String TOTALS_NOTE = "Row and kind times are inclusive averages in microseconds per server tick. "
            + "ae2_node time is part of ae2_grid time; mod, chunk and tracked totals count it once. "
            + "Percent is the share of MSPT. Calls are counted over the whole scan.";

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
            rows.forEach(row -> entries.add(rowJson(row, mspt)));
            kinds.add(kind, entries);
        });
        root.add("rows_by_kind", kinds);
        return GSON.toJson(root);
    }

    private static void addTotal(JsonObject target, Breakdown.Total<?> total, double mspt) {
        target.addProperty("us_per_tick", round(total.micros()));
        target.addProperty("percent", round(total.percent(mspt)));
        target.addProperty("sources", total.sources());
        target.addProperty("hottest", total.hottest().name());
        target.addProperty("tp", total.hottest().tp());
    }

    private static JsonObject rowJson(Row row, double mspt) {
        JsonObject entry = new JsonObject();
        entry.addProperty("name", row.name());
        entry.addProperty("mod", row.mod());
        entry.addProperty("owner", row.owner());
        entry.addProperty("dim", row.spot().dim());
        entry.addProperty("x", row.spot().x());
        entry.addProperty("y", row.spot().y());
        entry.addProperty("z", row.spot().z());
        entry.addProperty("side", row.side());
        entry.addProperty("us_per_tick", round(row.micros()));
        entry.addProperty("percent", round(row.percent(mspt)));
        entry.addProperty("calls", row.calls());
        entry.addProperty("tp", row.tp());
        return entry;
    }

    static String markdown(Report report, Breakdown breakdown, String serverName) {
        double mspt = report.mspt();
        StringBuilder out = new StringBuilder("# Lag report: ").append(cell(serverName)).append("\n\n");
        out.append(TOTALS_NOTE).append(" The JSON file with the same name has every row.\n\n");
        out.append("- Time: ").append(Instant.ofEpochMilli(report.timestamp())).append('\n');
        out.append("- Scope: ").append(cell(report.scope())).append('\n');
        out.append("- Ticks: ").append(report.ticks()).append('\n');
        out.append("- MSPT: ").append(number(mspt)).append('\n');
        out.append("- TPS: ").append(number(report.tps())).append('\n');
        out.append("- Heap: ").append(report.heapBytes() / (1024 * 1024)).append(" MiB\n");
        out.append("- GC: ").append(report.gcMillis()).append(" ms\n");
        out.append("- Tracked: ").append(number(breakdown.trackedMicros())).append(" µs/t\n");

        out.append("\n## Kinds\n\n");
        header(out, "Kind", "µs/t", "Rows");
        breakdown.kinds().forEach((kind, rows) ->
                line(out, kind, number(Breakdown.inclusiveMicros(rows)), String.valueOf(rows.size())));

        section(out, "Mods", breakdown.mods().size());
        header(out, "Mod", "µs/t", "%", "Sources", "Hottest", "TP");
        for (Breakdown.Total<String> total : top(breakdown.mods())) {
            line(out, total.key(), number(total.micros()), number(total.percent(mspt)),
                    String.valueOf(total.sources()), total.hottest().name(), total.hottest().tp());
        }

        section(out, "Chunks", breakdown.chunks().size());
        header(out, "Dimension", "Chunk", "µs/t", "%", "Sources", "Hottest", "TP");
        for (Breakdown.Total<Breakdown.Chunk> total : top(breakdown.chunks())) {
            line(out, total.key().dim(), total.key().x() + " " + total.key().z(), number(total.micros()),
                    number(total.percent(mspt)), String.valueOf(total.sources()), total.hottest().name(), total.hottest().tp());
        }

        for (Map.Entry<String, List<Row>> kind : breakdown.kinds().entrySet()) {
            section(out, "Top " + cell(kind.getKey()), kind.getValue().size());
            header(out, "Name", "Mod", "Owner", "Dimension", "Position", "Side", "µs/t", "%", "Calls", "TP");
            for (Row row : top(kind.getValue())) {
                Spot spot = row.spot();
                line(out, row.name(), row.mod(), row.owner(), spot.dim(), spot.x() + " " + spot.y() + " " + spot.z(),
                        row.side(), number(row.micros()), number(row.percent(mspt)), String.valueOf(row.calls()), row.tp());
            }
        }
        return out.toString();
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

    private static double round(double value) {
        return Math.round(value * 100.0) / 100.0;
    }
}
