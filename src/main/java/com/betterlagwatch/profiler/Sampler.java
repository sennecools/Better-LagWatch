package com.betterlagwatch.profiler;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Predicate;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class Sampler {
    static final int MAX_SOURCES = 1 << 17;
    static final int MAX_DENIED = 1 << 17;
    static final int MAX_GRIDS = 1 << 14;
    static final int MAX_SERVICES = 64;

    private static final String GRID_KIND = "ae2_grid";

    private static final Logger LOGGER = LoggerFactory.getLogger(Sampler.class);

    private static volatile Session session;

    private Sampler() {
    }

    public static boolean active() {
        return current() != null;
    }

    public static void record(Spot spot, String kind, String name, String mod, String side, long nanos) {
        Session current = current();
        if (current == null || spot == null || nanos < 0) {
            return;
        }
        current.record(new Source(spot, kind, name, mod, side), nanos);
    }

    /** Same as the overload with a side, for a pivot recorded with side "". */
    public static void service(Spot spot, String serviceName, long nanos) {
        service(spot, "", serviceName, nanos);
    }

    /** Adds time already contained in the ae2_grid row recorded with this spot and side; it never adds to a total. */
    public static void service(Spot spot, String side, String serviceName, long nanos) {
        Session current = current();
        if (current == null || spot == null || serviceName == null || nanos < 0) {
            return;
        }
        current.service(new Pivot(spot, side), serviceName, nanos);
    }

    /** Same as the overload with a side, for a pivot recorded with side "". */
    public static boolean needsGridStats(Spot spot) {
        return needsGridStats(spot, "");
    }

    /** True until {@code gridStats} was called for this spot and side, so the grid is only counted once per session. */
    public static boolean needsGridStats(Spot spot, String side) {
        Session current = current();
        if (current == null || spot == null) {
            return false;
        }
        Grid grid = current.grid(new Pivot(spot, side));
        return grid != null && !grid.counted;
    }

    /** Same as the overload with a side, for a pivot recorded with side "". */
    public static void gridStats(Spot spot, int nodes, int storageBuses, int activeCpus) {
        gridStats(spot, "", nodes, storageBuses, activeCpus);
    }

    public static void gridStats(Spot spot, String side, int nodes, int storageBuses, int activeCpus) {
        Session current = current();
        Grid grid = current == null || spot == null ? null : current.grid(new Pivot(spot, side));
        if (grid != null) {
            grid.count(nodes, storageBuses, activeCpus);
        }
    }

    public static synchronized void start(Predicate<Spot> allowed) {
        Objects.requireNonNull(allowed, "allowed");
        if (session != null) {
            throw new IllegalStateException("A sampling session is already running");
        }
        session = new Session(Thread.currentThread(), allowed);
    }

    public static List<Row> finish(int ticks, Function<Spot, String> owner) {
        return end().rows(ticks, owner);
    }

    public static synchronized void cancel() {
        session = null;
    }

    private static Session current() {
        Session current = session;
        return current != null && current.thread == Thread.currentThread() ? current : null;
    }

    private static synchronized Session end() {
        Session current = session;
        if (current == null) {
            throw new IllegalStateException("No sampling session is running");
        }
        if (current.thread != Thread.currentThread()) {
            throw new IllegalStateException("Sampling must finish on the thread that started it");
        }
        session = null;
        return current;
    }

    private record Source(Spot spot, String kind, String name, String mod, String side) {
    }

    private record Pivot(Spot spot, String side) {
    }

    private static final class Total {
        private long nanos;
        private long calls;
    }

    private static final class Grid {
        private final Map<String, Long> services = new HashMap<>();
        private boolean counted;
        private int nodes = GridStats.UNKNOWN;
        private int storageBuses = GridStats.UNKNOWN;
        private int activeCpus = GridStats.UNKNOWN;

        private void count(int nodes, int storageBuses, int activeCpus) {
            counted = true;
            this.nodes = nodes;
            this.storageBuses = storageBuses;
            this.activeCpus = activeCpus;
        }

        private GridStats stats(int ticks) {
            if (!counted && services.isEmpty()) {
                return null;
            }
            Map<String, Double> micros = new LinkedHashMap<>();
            services.entrySet().stream()
                .sorted(Map.Entry.<String, Long>comparingByValue().reversed())
                .forEach(service -> micros.put(service.getKey(), microsPerTick(service.getValue(), ticks)));
            return new GridStats(nodes, storageBuses, activeCpus, micros);
        }
    }

    private static double microsPerTick(long nanos, int ticks) {
        return nanos / 1_000.0 / ticks;
    }

    private static final class Session {
        private final Thread thread;
        private final Predicate<Spot> allowed;
        private final Map<Source, Total> totals = new HashMap<>();
        private final Set<Spot> denied = new HashSet<>();
        private final Map<Pivot, Grid> grids = new HashMap<>();
        private long skipped;
        private long skippedGridSamples;
        private boolean scopeFailed;

        private Session(Thread thread, Predicate<Spot> allowed) {
            this.thread = thread;
            this.allowed = allowed;
        }

        private void record(Source source, long nanos) {
            Total total = totals.get(source);
            if (total == null) {
                total = admit(source);
                if (total == null) {
                    return;
                }
            }
            total.nanos += nanos;
            total.calls++;
        }

        private Total admit(Source source) {
            if (denied.contains(source.spot())) {
                return null;
            }
            if (totals.size() >= MAX_SOURCES) {
                skipped++;
                return null;
            }
            if (!admits(source.spot())) {
                return null;
            }
            Total total = new Total();
            totals.put(source, total);
            return total;
        }

        private void service(Pivot pivot, String name, long nanos) {
            Grid grid = grid(pivot);
            if (grid == null) {
                return;
            }
            if (grid.services.size() >= MAX_SERVICES && !grid.services.containsKey(name)) {
                skippedGridSamples++;
                return;
            }
            grid.services.merge(name, nanos, Long::sum);
        }

        private Grid grid(Pivot pivot) {
            Grid grid = grids.get(pivot);
            if (grid != null || denied.contains(pivot.spot())) {
                return grid;
            }
            if (grids.size() >= MAX_GRIDS) {
                skippedGridSamples++;
                return null;
            }
            if (!admits(pivot.spot())) {
                return null;
            }
            grid = new Grid();
            grids.put(pivot, grid);
            return grid;
        }

        private boolean admits(Spot spot) {
            if (inScope(spot)) {
                return true;
            }
            if (denied.size() < MAX_DENIED) {
                denied.add(spot);
            }
            return false;
        }

        private boolean inScope(Spot spot) {
            try {
                return allowed.test(spot);
            } catch (RuntimeException e) {
                if (!scopeFailed) {
                    scopeFailed = true;
                    LOGGER.warn("Scope check failed, excluding the affected positions", e);
                }
                return false;
            }
        }

        private List<Row> rows(int ticks, Function<Spot, String> owner) {
            if (ticks <= 0) {
                throw new IllegalArgumentException("ticks must be positive: " + ticks);
            }
            Objects.requireNonNull(owner, "owner");
            if (skipped > 0) {
                LOGGER.warn("Source limit of {} reached, ignored {} samples from further sources", MAX_SOURCES, skipped);
            }
            if (skippedGridSamples > 0) {
                LOGGER.warn("Limit of {} grids with {} services each reached, ignored {} grid samples", MAX_GRIDS, MAX_SERVICES, skippedGridSamples);
            }
            List<Row> rows = new ArrayList<>();
            totals.forEach((source, total) -> {
                Spot spot = source.spot();
                if (inScope(spot)) {
                    double micros = microsPerTick(total.nanos, ticks);
                    rows.add(new Row(spot, source.kind(), source.name(), source.mod(), source.side(), owner.apply(spot), micros, total.calls));
                }
            });
            rows.sort(Comparator.comparingDouble(Row::micros).reversed());
            rows.replaceAll(row -> withGrid(row, ticks));
            return List.copyOf(rows);
        }

        // Removed because a pivot whose block changed mid-session has several rows, and its services may only show once.
        private Row withGrid(Row row, int ticks) {
            Grid grid = row.kind().equals(GRID_KIND) ? grids.remove(new Pivot(row.spot(), row.side())) : null;
            return grid == null ? row : row.withGrid(grid.stats(ticks));
        }
    }
}
