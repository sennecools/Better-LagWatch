package com.betterlagwatch.report;

import com.betterlagwatch.profiler.Report;
import com.betterlagwatch.profiler.Row;
import com.betterlagwatch.profiler.Spot;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.ToDoubleFunction;
import java.util.stream.Collectors;

public final class Diagnostics {
    static final double COSTLY_MICROS = 100.0;
    static final double COSTLY_ENTITY_MICROS = 500.0;
    static final double COSTLY_TOTAL_MICROS = 500.0;
    static final int CROWDED_ENTITIES = 50;
    static final int MANY_ENTITIES = 2_000;
    static final int MANY_CHUNKS = 5_000;

    private static final double DOMINANT_SHARE = 0.5;
    private static final String AE2 = "ae2";
    private static final String VANILLA = "minecraft";
    private static final String GRID_KIND = "ae2_grid";
    private static final Set<String> ENTITY_KINDS = Set.of("entity", "create_entity");
    private static final Set<String> SFM_MANAGERS = Set.of("sfm:manager", "sfm:tunnelled_manager");
    private static final String SFM_FIX =
            "Run the program less often (for example EVERY 100 TICKS) and use fewer labels and inventories.";
    private static final String PIPEZ_FIX =
            "Use fewer extracting sides, add filters and avoid pulling from empty or into full inventories.";
    private static final Map<String, String> MOD_NAMES = Map.of(
            AE2, "Applied Energistics 2",
            "botanypots", "Botany Pots",
            "create", "Create",
            "mekanism", "Mekanism",
            "mysticalagriculture", "Mystical Agriculture",
            "pipez", "Pipez",
            "sfm", "Super Factory Manager");

    private Diagnostics() {
    }

    /** One problem; metadata that is not available is an empty string, and an impact of 0 means the cost was not measured. */
    public record Finding(String title, double impactUs, double percentOfTick, String owner, String location, String tp,
            String why, String fix, boolean ae2) {
    }

    /** All findings, highest measured impact first. Totals overlap the findings for single sources, so impacts must not be summed. */
    public static List<Finding> findings(Report report) {
        List<Finding> findings = new ArrayList<>(AeFindings.collect(report));
        List<List<Row>> reported = new ArrayList<>();
        addManagers(report, findings, reported);
        addPipes(report, findings, reported);
        addCrowds(report, findings, reported);
        addTotals(report, findings, reported);
        addServerLoad(report.timeline(), findings);
        findings.sort(Comparator.comparingDouble(Finding::impactUs).reversed());
        return List.copyOf(findings);
    }

    private static void addManagers(Report report, List<Finding> findings, List<List<Row>> reported) {
        for (Row row : report.rows()) {
            if (SFM_MANAGERS.contains(row.name()) && row.micros() >= COSTLY_MICROS) {
                findings.add(finding(report, "Costly SFM manager", row.micros(), row,
                        "This manager's program takes " + cost(row.micros()) + ".", SFM_FIX, false));
                reported.add(List.of(row));
            }
        }
    }

    private static void addPipes(Report report, List<Finding> findings, List<List<Row>> reported) {
        for (List<Row> pipes : byChunk(report.rows(), row -> row.mod().equals("pipez"))) {
            double micros = Breakdown.inclusiveMicros(pipes);
            if (micros >= COSTLY_MICROS) {
                Row hottest = hottest(pipes, Row::micros);
                findings.add(finding(report, count(pipes.size(), "Pipez pipe", "Pipez pipes") + " in one chunk", micros, hottest,
                        "Together they take " + cost(micros) + "; the most expensive one takes " + cost(hottest.micros()) + ".",
                        PIPEZ_FIX, false));
                reported.add(pipes);
            }
        }
    }

    private static void addCrowds(Report report, List<Finding> findings, List<List<Row>> reported) {
        for (List<Row> entities : byChunk(report.rows(), row -> row.kind().equals("entity") && !row.name().equals("minecraft:player"))) {
            double micros = Breakdown.inclusiveMicros(entities);
            // Entities of one type on one block share a row, so only the merged calls tell how many there are.
            long count = report.ticks() <= 0 ? 0
                    : Math.round((double) entities.stream().mapToLong(Row::calls).sum() / report.ticks());
            boolean crowded = count >= CROWDED_ENTITIES && micros >= COSTLY_MICROS;
            if (crowded || micros >= COSTLY_ENTITY_MICROS) {
                findings.add(finding(report,
                        (count > 0 ? "About " + count(count, "entity", "entities") : "Costly entities") + " in one chunk",
                        micros, hottest(entities, Row::micros),
                        "Ticking them takes " + cost(micros) + ", mostly " + commonest(entities) + ".",
                        "Cull or spread out mobs and collect dropped items.", false));
                reported.add(entities);
            }
        }
    }

    // Vanilla is split per block because one total over furnaces, hoppers and mobs would point at nothing.
    private static void addTotals(Report report, List<Finding> findings, List<List<Row>> reported) {
        Map<String, Double> fractions = Breakdown.ownFractions(Breakdown.of(report).kinds());
        ToDoubleFunction<Row> own = row -> row.micros() * fractions.get(row.kind());
        group(report.rows(), Row::mod).forEach((mod, rows) -> {
            if (mod.equals(VANILLA)) {
                List<Row> blocks = rows.stream().filter(row -> !ENTITY_KINDS.contains(row.kind())).toList();
                group(blocks, Row::name).forEach((name, same) ->
                        total(report, "Block total: " + name, same, own, blockFix(name)).ifPresent(findings::add));
            } else if (mod.equals(AE2) || !alreadyReported(reported, mod, rows)) {
                total(report, "Mod total: " + MOD_NAMES.getOrDefault(mod, mod), rows, own, modFix(mod, rows, own))
                        .map(Diagnostics::overlapping).ifPresent(findings::add);
            }
        });
    }

    private static boolean alreadyReported(List<List<Row>> reported, String mod, List<Row> rows) {
        return reported.stream().anyMatch(group -> group.size() == rows.size()
                && group.stream().allMatch(row -> row.mod().equals(mod)));
    }

    private static Optional<Finding> total(Report report, String title, List<Row> rows, ToDoubleFunction<Row> own, String fix) {
        double micros = sum(rows, own);
        if (micros < COSTLY_TOTAL_MICROS) {
            return Optional.empty();
        }
        Map.Entry<String, List<Row>> block = heaviest(rows, Diagnostics::source, own);
        Map.Entry<String, List<Row>> owner = heaviest(rows, Diagnostics::owner, own);
        Map.Entry<Breakdown.Chunk, List<Row>> chunk = heaviest(owner.getValue(), Diagnostics::chunk, own);
        String why = String.format(Locale.ROOT, "Top source: %d × %s (%s). Top owner: %s (%s), most in chunk %d %d (%s).",
                block.getValue().size(), block.getKey(), cost(sum(block.getValue(), own)),
                owner.getKey().isEmpty() ? "none known" : owner.getKey(), cost(sum(owner.getValue(), own)),
                chunk.getKey().x(), chunk.getKey().z(), cost(sum(chunk.getValue(), own)));
        double highest = own.applyAsDouble(hottest(rows, own));
        if (rows.size() > 1 && highest >= micros * DOMINANT_SHARE) {
            why += String.format(Locale.ROOT, " A single source takes %s (%.0f%% of this total), so check that one first.",
                    cost(highest), highest / micros * 100.0);
        }
        return Optional.of(finding(report, title + ", " + count(rows.size(), "source", "sources"), micros,
                hottest(chunk.getValue(), own), why, fix,
                rows.getFirst().mod().equals(AE2)));
    }

    private static Finding overlapping(Finding total) {
        return new Finding(total.title(), total.impactUs(), total.percentOfTick(), total.owner(), total.location(), total.tp(),
                total.why() + " May overlap other findings; do not add them up.", total.fix(), total.ae2());
    }

    private static String modFix(String mod, List<Row> rows, ToDoubleFunction<Row> own) {
        return switch (mod) {
            case AE2 -> "Start with the most expensive ME network findings. Merge or remove small networks; "
                    + "unconnected devices such as growth accelerators each form their own network.";
            case "botanypots" -> "Use fewer pots with better soil, give hopping pots room for their output and remove idle pots.";
            case "create" -> "Stop idle machines and contraptions with a clutch, and shorten belts and shaft networks.";
            case "mekanism" -> "Shorten cable and transporter networks, limit sorters and extracting sides, and remove idle machines.";
            case "mysticalagriculture", "mysticalagradditions" ->
                    "Use fewer growth accelerators and fewer, higher-tier machines; stop farms whose output is full.";
            case "pipez" -> PIPEZ_FIX;
            case "sfm" -> SFM_FIX;
            default -> {
                String block = heaviest(rows, Diagnostics::source, own).getKey();
                yield block.endsWith("growth_accelerator")
                        ? "Use fewer growth accelerators, and only next to crops that are harvested."
                        : "Check the most expensive " + block + " first, then use fewer of them or switch off idle ones.";
            }
        };
    }

    private static String blockFix(String name) {
        return name.equals("minecraft:hopper")
                ? "Lock idle hoppers with redstone, put a composter on hoppers that need not collect items, and shorten hopper chains."
                : "Use fewer of these blocks or remove idle ones.";
    }

    private static void addServerLoad(List<Report.Point> timeline, List<Finding> findings) {
        int entities = timeline.stream().mapToInt(Report.Point::entities).max().orElse(0);
        int chunks = timeline.stream().mapToInt(Report.Point::chunks).max().orElse(0);
        if (entities >= MANY_ENTITIES) {
            findings.add(unmeasured(entities + " loaded entities",
                    "This is the peak over all dimensions. The scan times entity ticks, but not tracking and network cost, "
                            + "so the impact of this count is unknown.",
                    "Cull mob farms, collect dropped items and lower the mob spawn limits."));
        }
        if (chunks > MANY_CHUNKS) {
            findings.add(unmeasured(chunks + " loaded chunks",
                    "This is the peak over all dimensions. The scan does not time chunk ticking, random ticks and spawning, "
                            + "so the impact of this count is unknown.",
                    "Lower the view and simulation distance, and remove unused force-loaded chunks and chunk loaders."));
        }
    }

    private static Finding unmeasured(String title, String why, String fix) {
        return new Finding(title + " (cost not measured)", 0.0, 0.0, "", "", "", why, fix, false);
    }

    private static Finding finding(Report report, String title, double micros, Row at, String why, String fix, boolean ae2) {
        double percent = report.mspt() > 0 ? micros / (report.mspt() * 1000.0) * 100.0 : 0.0;
        Spot spot = at.spot();
        String location = spot.x() + " " + spot.y() + " " + spot.z() + " in " + spot.dim();
        return new Finding(title, micros, percent, owner(at), location, at.tp(), why, fix, ae2);
    }

    private static String commonest(List<Row> entities) {
        Map<String, Long> calls = new LinkedHashMap<>();
        entities.forEach(row -> calls.merge(row.name(), row.calls(), Long::sum));
        return calls.entrySet().stream().max(Map.Entry.comparingByValue()).orElseThrow().getKey();
    }

    private static List<List<Row>> byChunk(List<Row> rows, Predicate<Row> rule) {
        return List.copyOf(group(rows.stream().filter(rule).toList(), Diagnostics::chunk).values());
    }

    private static <K> Map<K, List<Row>> group(List<Row> rows, Function<Row, K> key) {
        return rows.stream().collect(Collectors.groupingBy(key, LinkedHashMap::new, Collectors.toList()));
    }

    private static String owner(Row row) {
        return row.owner() == null ? "" : row.owner();
    }

    private static <K> Map.Entry<K, List<Row>> heaviest(List<Row> rows, Function<Row, K> key, ToDoubleFunction<Row> own) {
        return group(rows, key).entrySet().stream()
                .max(Comparator.comparingDouble(entry -> sum(entry.getValue(), own))).orElseThrow();
    }

    private static Breakdown.Chunk chunk(Row row) {
        return new Breakdown.Chunk(row.spot().dim(), row.spot().x() >> 4, row.spot().z() >> 4);
    }

    // Grids differ in node count and pivot, so their own names would never group.
    private static String source(Row row) {
        return row.kind().equals(GRID_KIND) ? "ME Network" : row.name();
    }

    private static Row hottest(List<Row> rows, ToDoubleFunction<Row> micros) {
        return rows.stream().max(Comparator.comparingDouble(micros)).orElseThrow();
    }

    private static double sum(List<Row> rows, ToDoubleFunction<Row> micros) {
        return rows.stream().mapToDouble(micros).sum();
    }

    private static String count(long count, String one, String many) {
        return count + " " + (count == 1 ? one : many);
    }

    private static String cost(double micros) {
        return String.format(Locale.ROOT, "%.0f µs/t", micros);
    }
}
