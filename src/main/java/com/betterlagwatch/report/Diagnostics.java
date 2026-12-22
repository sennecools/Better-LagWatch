package com.betterlagwatch.report;

import com.betterlagwatch.profiler.Row;
import com.betterlagwatch.profiler.Spot;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.BiFunction;
import java.util.function.Predicate;

public final class Diagnostics {
    static final int MAX_HINTS = 5;
    static final double COSTLY_MICROS = 100.0;
    static final double COSTLY_ENTITY_MICROS = 500.0;
    static final int CROWDED_ENTITIES = 50;

    private static final int UNKNOWN_TICKS = 0;
    private static final String TARGET_SEPARATOR = " -> ";
    private static final Set<String> LARGE_STORAGE_MODS = Set.of("sophisticatedstorage", "ironchest", "ironchests");
    private static final Set<String> CHESTS = Set.of("minecraft:chest", "minecraft:trapped_chest");
    private static final Set<String> SFM_MANAGERS = Set.of("sfm:manager", "sfm:tunnelled_manager");

    private Diagnostics() {
    }

    private record Hint(double micros, String text) {
    }

    /** Hints for a scan of unknown length, which leaves out entity counts. */
    public static List<String> hints(List<Row> rows) {
        return hints(rows, UNKNOWN_TICKS);
    }

    /** Returns at most {@link #MAX_HINTS} hints, most expensive problem first. */
    public static List<String> hints(List<Row> rows, int ticks) {
        List<Hint> hints = new ArrayList<>();
        hints.addAll(perChunk(rows, Diagnostics::isBusOnLargeStorage, Diagnostics::storageBuses));
        hints.addAll(perChunk(rows, row -> row.mod().equals("pipez"), Diagnostics::pipes));
        for (Row row : rows) {
            if (SFM_MANAGERS.contains(row.name())) {
                hints.add(manager(row));
            }
            if (row.grid() != null) {
                row.grid().services().forEach((service, micros) -> addService(hints, row, service, micros));
            }
        }
        hints.removeIf(hint -> hint.micros() < COSTLY_MICROS);
        hints.addAll(crowdedChunks(rows, ticks));
        return hints.stream()
                .sorted(Comparator.comparingDouble(Hint::micros).reversed())
                .limit(MAX_HINTS)
                .map(Hint::text)
                .toList();
    }

    private static boolean isBusOnLargeStorage(Row row) {
        String target = target(row);
        return row.name().endsWith("storage_bus")
                && (CHESTS.contains(target) || LARGE_STORAGE_MODS.contains(target.split(":", 2)[0]));
    }

    private static String target(Row row) {
        int separator = row.side().indexOf(TARGET_SEPARATOR);
        return separator < 0 ? "" : row.side().substring(separator + TARGET_SEPARATOR.length());
    }

    private static Hint storageBuses(List<Row> buses, double micros) {
        Row hottest = hottest(buses);
        return new Hint(micros, String.format(Locale.ROOT,
                "%s on large inventories: %s, %s at %s facing %s. AE2 keeps rescanning every slot; move the items to ME drives or use a smaller inventory.",
                count(buses.size(), "AE2 storage bus", "AE2 storage buses"), cost(micros), pointer(buses), at(hottest), target(hottest)));
    }

    private static Hint pipes(List<Row> pipes, double micros) {
        return new Hint(micros, String.format(Locale.ROOT,
                "%s in one chunk: %s, %s at %s. Use fewer extracting sides, add filters and avoid pulling from empty or into full inventories.",
                count(pipes.size(), "Pipez pipe", "Pipez pipes"), cost(micros), pointer(pipes), at(hottest(pipes))));
    }

    private static Hint manager(Row row) {
        return new Hint(row.micros(), String.format(Locale.ROOT,
                "SFM manager at %s: %s. Run its program less often (for example EVERY 100 TICKS) and use fewer labels and inventories.",
                at(row), cost(row.micros())));
    }

    private static void addService(List<Hint> hints, Row grid, String service, double micros) {
        String advice = switch (service) {
            case "CraftingService" -> "AE2 autocrafting" + known(grid.grid().activeCpus(), "active CPU", "active CPUs")
                    + " at %s: %s. Run fewer or smaller crafting jobs at once and use fewer co-processors.";
            case "StorageService" -> "AE2 storage" + known(grid.grid().storageBuses(), "storage bus", "storage buses")
                    + " at %s: %s. Remove unneeded storage buses, level emitters and storage monitors, and store fewer item types.";
            case "TickManagerService" -> "AE2 device ticking" + known(grid.grid().nodes(), "node", "nodes")
                    + " at %s: %s. Remove idle import, export and storage buses and check the most expensive ae2_node rows.";
            default -> null;
        };
        if (advice != null) {
            hints.add(new Hint(micros, String.format(Locale.ROOT, advice, at(grid), cost(micros))));
        }
    }

    private static List<Hint> crowdedChunks(List<Row> rows, int ticks) {
        List<Hint> hints = new ArrayList<>();
        for (List<Row> entities : byChunk(rows, row -> row.kind().equals("entity") && !row.name().equals("minecraft:player"))) {
            double micros = micros(entities);
            // Entities of one type on one block share a row, so only the merged calls tell how many there are.
            long count = ticks <= UNKNOWN_TICKS ? 0 : Math.round((double) entities.stream().mapToLong(Row::calls).sum() / ticks);
            boolean crowded = count >= CROWDED_ENTITIES && micros >= COSTLY_MICROS;
            if (crowded || micros >= COSTLY_ENTITY_MICROS) {
                hints.add(new Hint(micros, String.format(Locale.ROOT,
                        "%s in one chunk: %s, mostly %s, most expensive at %s. Cull or spread out mobs and collect dropped items.",
                        count > 0 ? "About " + count(count, "entity", "entities") : "Costly entities",
                        cost(micros), commonest(entities), at(hottest(entities)))));
            }
        }
        return hints;
    }

    private static String commonest(List<Row> entities) {
        Map<String, Long> calls = new LinkedHashMap<>();
        entities.forEach(row -> calls.merge(row.name(), row.calls(), Long::sum));
        return calls.entrySet().stream().max(Map.Entry.comparingByValue()).orElseThrow().getKey();
    }

    private static List<Hint> perChunk(List<Row> rows, Predicate<Row> rule, BiFunction<List<Row>, Double, Hint> hint) {
        return byChunk(rows, rule).stream().map(group -> hint.apply(group, micros(group))).toList();
    }

    private static List<List<Row>> byChunk(List<Row> rows, Predicate<Row> rule) {
        Map<Breakdown.Chunk, List<Row>> chunks = new LinkedHashMap<>();
        rows.stream().filter(rule).forEach(row -> chunks.computeIfAbsent(
                new Breakdown.Chunk(row.spot().dim(), row.spot().x() >> 4, row.spot().z() >> 4), chunk -> new ArrayList<>()).add(row));
        return List.copyOf(chunks.values());
    }

    private static double micros(List<Row> rows) {
        return Breakdown.inclusiveMicros(rows);
    }

    private static Row hottest(List<Row> rows) {
        return rows.stream().max(Comparator.comparingDouble(Row::micros)).orElseThrow();
    }

    private static String pointer(List<Row> rows) {
        return rows.size() == 1 ? "located" : "most expensive";
    }

    private static String known(int count, String one, String many) {
        return count < 0 ? "" : " (" + count(count, one, many) + ")";
    }

    private static String count(long count, String one, String many) {
        return count + " " + (count == 1 ? one : many);
    }

    private static String cost(double micros) {
        return String.format(Locale.ROOT, "%.0f µs/t", micros);
    }

    private static String at(Row row) {
        Spot spot = row.spot();
        return spot.x() + " " + spot.y() + " " + spot.z() + " in " + spot.dim();
    }
}
