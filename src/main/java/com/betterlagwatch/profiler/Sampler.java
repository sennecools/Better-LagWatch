package com.betterlagwatch.profiler;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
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

    private static final Logger LOGGER = LoggerFactory.getLogger(Sampler.class);

    private static volatile Session session;

    private Sampler() {
    }

    public static boolean active() {
        Session current = session;
        return current != null && current.thread == Thread.currentThread();
    }

    public static void record(Spot spot, String kind, String name, String mod, String side, long nanos) {
        Session current = session;
        if (current == null || current.thread != Thread.currentThread() || spot == null || nanos < 0) {
            return;
        }
        current.record(new Source(spot, kind, name, mod, side), nanos);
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

    private static final class Total {
        private long nanos;
        private long calls;
    }

    private static final class Session {
        private final Thread thread;
        private final Predicate<Spot> allowed;
        private final Map<Source, Total> totals = new HashMap<>();
        private final Set<Spot> denied = new HashSet<>();
        private long skipped;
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
            if (!inScope(source.spot())) {
                if (denied.size() < MAX_DENIED) {
                    denied.add(source.spot());
                }
                return null;
            }
            Total total = new Total();
            totals.put(source, total);
            return total;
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
            List<Row> rows = new ArrayList<>();
            totals.forEach((source, total) -> {
                Spot spot = source.spot();
                if (inScope(spot)) {
                    double micros = total.nanos / 1_000.0 / ticks;
                    rows.add(new Row(spot, source.kind(), source.name(), source.mod(), source.side(), owner.apply(spot), micros, total.calls));
                }
            });
            rows.sort(Comparator.comparingDouble(Row::micros).reversed());
            return List.copyOf(rows);
        }
    }
}
