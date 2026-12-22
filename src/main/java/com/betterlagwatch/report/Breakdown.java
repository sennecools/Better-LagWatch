package com.betterlagwatch.report;

import com.betterlagwatch.profiler.Report;
import com.betterlagwatch.profiler.Row;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

public record Breakdown(Map<String, List<Row>> kinds, List<Total<String>> mods, List<Total<Chunk>> chunks, double trackedMicros) {
    // Row times are inclusive, so a parent kind already contains the time of its nested kind.
    static final Map<String, String> PARENT_KINDS = Map.of("ae2_node", "ae2_grid");

    public record Chunk(String dim, int x, int z) {
    }

    public record Total<K>(K key, double micros, int sources, Row hottest) {
        public double percent(double mspt) {
            return mspt > 0 ? micros / (mspt * 1000.0) * 100.0 : 0.0;
        }
    }

    private record Share(Row row, double micros) {
    }

    public static Breakdown of(Report report) {
        Map<String, List<Row>> kinds = new LinkedHashMap<>();
        for (Row row : report.rows()) {
            kinds.computeIfAbsent(row.kind(), kind -> new ArrayList<>()).add(row);
        }
        Map<String, Double> ownFractions = ownFractions(kinds);
        List<Share> shares = report.rows().stream()
                .map(row -> new Share(row, row.micros() * ownFractions.get(row.kind())))
                .toList();
        return new Breakdown(
                kinds,
                totals(shares, Row::mod),
                totals(shares, row -> new Chunk(row.spot().dim(), row.spot().x() >> 4, row.spot().z() >> 4)),
                shares.stream().mapToDouble(Share::micros).sum());
    }

    static double inclusiveMicros(List<Row> rows) {
        return rows.stream().mapToDouble(Row::micros).sum();
    }

    private static Map<String, Double> ownFractions(Map<String, List<Row>> kinds) {
        Map<String, Double> nested = new HashMap<>();
        kinds.forEach((kind, rows) -> {
            String parent = PARENT_KINDS.get(kind);
            if (parent != null) {
                nested.merge(parent, inclusiveMicros(rows), Double::sum);
            }
        });
        Map<String, Double> fractions = new HashMap<>();
        kinds.forEach((kind, rows) -> {
            double inclusive = inclusiveMicros(rows);
            double own = Math.max(0.0, inclusive - nested.getOrDefault(kind, 0.0));
            fractions.put(kind, inclusive > 0 ? own / inclusive : 0.0);
        });
        return fractions;
    }

    private static <K> List<Total<K>> totals(List<Share> shares, Function<Row, K> key) {
        Map<K, List<Share>> groups = new LinkedHashMap<>();
        for (Share share : shares) {
            groups.computeIfAbsent(key.apply(share.row()), k -> new ArrayList<>()).add(share);
        }
        List<Total<K>> totals = new ArrayList<>();
        groups.forEach((k, group) -> totals.add(new Total<>(
                k,
                group.stream().mapToDouble(Share::micros).sum(),
                group.size(),
                group.stream().max(Comparator.comparingDouble(Share::micros)).orElseThrow().row())));
        totals.sort(Comparator.comparingDouble((Total<K> total) -> total.micros()).reversed());
        return totals;
    }
}
