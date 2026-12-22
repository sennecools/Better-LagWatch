package com.betterlagwatch.report;

import com.betterlagwatch.profiler.GridStats;
import com.betterlagwatch.profiler.Report;
import com.betterlagwatch.profiler.Row;

import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

final class AeFindings {
    static final double COSTLY_MICROS = 100.0;
    static final int TINY_NODES = 2;
    static final int MANY_TINY_GRIDS = 100;

    private static final String TARGET_SEPARATOR = " -> ";
    private static final String PATHING = "PathingService";
    private static final Set<String> LARGE_STORAGE_MODS = Set.of(
            "sophisticatedstorage", "sophisticatedbackpacks", "functionalstorage", "ironchest", "ironchests");

    private AeFindings() {
    }

    private record Diagnosis(String problem, String why, String fix) {
        Diagnosis inspected(Row row) {
            Row.Inspection inspection = row.inspection();
            return inspection == null ? this : new Diagnosis(problem, inspection.why(), inspection.fix());
        }
    }

    private record Service(String name, double micros, Diagnosis diagnosis) {
    }

    private record Area(String owner, String dim) {
    }

    /** Costly ME networks, ME devices and clusters of tiny networks, most expensive first; device and cluster time is also network time. */
    static List<Diagnostics.Finding> collect(Report report) {
        Stream<Diagnostics.Finding> single = report.rows().stream()
                .map(row -> switch (row.kind()) {
                    case "ae2_grid" -> network(row, report);
                    case "ae2_node" -> device(row, report.mspt());
                    default -> null;
                })
                .filter(Objects::nonNull);
        return Stream.concat(single, tinyNetworks(report))
                .sorted(Comparator.comparingDouble(Diagnostics.Finding::impactUs).reversed())
                .toList();
    }

    private static Stream<Diagnostics.Finding> tinyNetworks(Report report) {
        Map<Area, List<Row>> areas = report.rows().stream().filter(AeFindings::tiny).collect(Collectors.groupingBy(
                row -> new Area(row.owner() == null ? "" : row.owner(), row.spot().dim()), LinkedHashMap::new, Collectors.toList()));
        return areas.values().stream()
                .filter(grids -> grids.size() >= MANY_TINY_GRIDS && Breakdown.inclusiveMicros(grids) >= Diagnostics.COSTLY_TOTAL_MICROS)
                .map(grids -> tinyNetworks(grids, report));
    }

    private static boolean tiny(Row row) {
        return row.kind().equals("ae2_grid") && row.grid() != null && row.grid().nodes() >= 1 && row.grid().nodes() <= TINY_NODES;
    }

    private static Diagnostics.Finding tinyNetworks(List<Row> grids, Report report) {
        double micros = Breakdown.inclusiveMicros(grids);
        long chunks = grids.stream().map(row -> List.of(row.spot().x() >> 4, row.spot().z() >> 4)).distinct().count();
        Map.Entry<String, Long> commonest = grids.stream()
                .collect(Collectors.groupingBy(Row::name, LinkedHashMap::new, Collectors.counting()))
                .entrySet().stream().max(Map.Entry.comparingByValue()).orElseThrow();
        String why = String.format(Locale.ROOT, "Each has only 1 or 2 nodes, but AE2 ticks every network separately. Together they take %s"
                + " in %d %s. Most common pivot: %d × %s. This includes profiler overhead, which adds up over many small networks."
                + " May overlap other findings; do not add them up.",
                cost(micros), chunks, chunks == 1 ? "chunk" : "chunks", commonest.getValue(), commonest.getKey());
        Row hottest = grids.stream().max(Comparator.comparingDouble(Row::micros)).orElseThrow();
        return finding(hottest, grids.size() + " tiny ME networks", micros, report.mspt(), "", why,
                (report.ticks() < Diagnostics.WARM_SCAN_TICKS ? Diagnostics.WARM_RESCAN + " If it stays this costly: " : "")
                + "Remove idle growth accelerators first. You can also connect isolated devices into fewer networks, but a network can use"
                + " only one crystal resonance generator, so a combined network needs another shared power source.", grids);
    }

    private static Diagnostics.Finding network(Row row, Report report) {
        GridStats grid = row.grid();
        if (grid == null) {
            return null;
        }
        return dominant(grid).map(service -> {
            Diagnosis diagnosis = service.name().equals(PATHING) && Diagnostics.shortScan(report)
                    ? startup(report.ticks(), row.inspection()) : service.diagnosis().inspected(row);
            String why = String.format(Locale.ROOT, "%s takes %s of this network's %s. %s%s Pivot: %s.",
                    service.name(), cost(service.micros()), cost(row.micros()), diagnosis.why(), others(grid, service.name()), row.name());
            return finding(row, row.displayName() + ": " + diagnosis.problem(), service.micros(), report.mspt(), "", why, diagnosis.fix(), List.of(row));
        }).orElse(null);
    }

    // Every network paths once when it loads, so a short scan cannot tell that from repeated reboots.
    private static Diagnosis startup(int ticks, Row.Inspection inspection) {
        return new Diagnosis("channel calculation",
                "AE2 calculates channels once when a network loads and again when it changes. This scan covers only " + ticks
                        + (ticks == 1 ? " tick" : " ticks") + ", so it cannot tell which of the two this was."
                        + (inspection == null ? "" : " Observed separately, not shown to cause this time: " + inspection.why()),
                Diagnostics.WARM_RESCAN + (inspection == null ? "" : " If it stays this costly: " + inspection.fix()));
    }

    /** The AE2 service that a finding about this network describes. */
    static Optional<String> dominantService(GridStats grid) {
        return dominant(grid).map(Service::name);
    }

    private static Optional<Service> dominant(GridStats grid) {
        return grid.services().entrySet().stream()
                .filter(service -> service.getValue() >= COSTLY_MICROS)
                .map(service -> new Service(service.getKey(), service.getValue(), diagnose(service.getKey(), grid)))
                .filter(service -> service.diagnosis() != null)
                .max(Comparator.comparingDouble(Service::micros));
    }

    private static Diagnosis diagnose(String service, GridStats grid) {
        return switch (service) {
            case PATHING -> new Diagnosis("network reboots",
                    "AE2 only recalculates channels after the network changes, such as a cable, device or chunk joining or leaving, so it rebooted during the scan.",
                    "One reboot is harmless; if a second scan shows it again, force-load every chunk the network crosses and look for"
                            + " toggle buses, quantum links or a power supply that keep switching on and off.");
            case "StorageService" -> storage(grid.storageBuses());
            case "CraftingService" -> new Diagnosis("heavy autocrafting",
                    "Every crafting CPU works on its job each tick" + counted(grid.activeCpus(), "busy CPU", "busy CPUs") + ".",
                    "Run fewer or smaller crafting jobs at once and use fewer co-processors per CPU.");
            case "TickManagerService" -> new Diagnosis("many ticking devices",
                    "Buses, interfaces, pattern providers and machines tick here" + counted(grid.nodes(), "node", "nodes") + ".",
                    "Fix the costly devices listed separately first, then remove idle import, export and storage buses.");
            default -> null;
        };
    }

    private static Diagnosis storage(int buses) {
        String why = "AE2 goes through every stored item type each tick while level emitters or storage monitors watch the network";
        if (buses == 0) {
            return new Diagnosis("too many stored item types", why + ".",
                    "Remove unneeded level emitters and storage monitors and store fewer different item types.");
        }
        return new Diagnosis("large external inventories",
                why + ", including the contents of external inventories" + counted(buses, "storage bus", "storage buses") + ".",
                "Take large Sophisticated Storage or Functional Storage inventories off the storage buses or move their items to ME drives,"
                        + " and remove unneeded level emitters and storage monitors.");
    }

    private static String others(GridStats grid, String dominant) {
        String others = grid.services().entrySet().stream()
                .filter(service -> service.getValue() >= COSTLY_MICROS && !service.getKey().equals(dominant))
                .sorted(Map.Entry.<String, Double>comparingByValue().reversed())
                .map(service -> service.getKey() + " " + cost(service.getValue()))
                .collect(Collectors.joining(", "));
        return others.isEmpty() ? "" : " Also costly: " + others + ".";
    }

    private static Diagnostics.Finding device(Row row, double mspt) {
        if (row.micros() < COSTLY_MICROS) {
            return null;
        }
        String target = target(row.side());
        Diagnosis diagnosis = diagnose(row.name(), target).inspected(row);
        String title = diagnosis.problem() + (target.isEmpty() ? "" : TARGET_SEPARATOR + target);
        return finding(row, title, row.micros(), mspt, row.side(), diagnosis.why(), diagnosis.fix(), List.of(row));
    }

    private static Diagnosis diagnose(String device, String target) {
        String facing = target.isEmpty() ? "the block it faces" : target;
        if (device.endsWith("storage_bus")) {
            boolean large = LARGE_STORAGE_MODS.contains(target.split(":", 2)[0]);
            return new Diagnosis("Storage bus",
                    "AE2 keeps rescanning every slot of " + facing + (large ? ", which can be a very large inventory." : "."),
                    "Move the items to ME drives or point the storage bus at a smaller inventory.");
        }
        if (device.contains("pattern_provider")) {
            return new Diagnosis("Pattern provider",
                    "It ticks while it still has ingredients to push into " + (target.isEmpty() ? "its machines" : target)
                            + " or results to return to the network.",
                    "Keep the machine inputs and the ME storage from filling up and spread busy patterns over more providers and machines.");
        }
        return new Diagnosis(device, "This single ME device is expensive to tick.",
                "Check what it is working on, and remove it or give it less work if it is not needed.");
    }

    private static Diagnostics.Finding finding(Row row, String title, double micros, double mspt, String side, String why, String fix,
            List<Row> rows) {
        String position = row.spot().x() + " " + row.spot().y() + " " + row.spot().z() + " in " + row.spot().dim();
        return new Diagnostics.Finding(title, micros, mspt > 0 ? micros / (mspt * 1000.0) * 100.0 : 0.0,
                row.owner() == null ? "" : row.owner(),
                side.isEmpty() ? position : position + ", facing " + side, row.tp(), why, fix, true, rows);
    }

    static String target(String side) {
        int separator = side.indexOf(TARGET_SEPARATOR);
        return separator < 0 ? "" : side.substring(separator + TARGET_SEPARATOR.length());
    }

    private static String counted(int count, String one, String many) {
        return count < 0 ? "" : " (" + count + " " + (count == 1 ? one : many) + ")";
    }

    private static String cost(double micros) {
        return String.format(Locale.ROOT, "%.0f µs/t", micros);
    }
}
