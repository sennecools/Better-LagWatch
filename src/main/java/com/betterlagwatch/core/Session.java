package com.betterlagwatch.core;

import com.betterlagwatch.integration.ForceLoads;
import com.betterlagwatch.profiler.Report;
import com.betterlagwatch.profiler.Row;
import com.betterlagwatch.profiler.Spot;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;

public final class Session {
    private static final double MAX_TPS = 20.0;
    private static final double NANOS_PER_SECOND = TimeUnit.SECONDS.toNanos(1);
    private static final double NANOS_PER_MILLI = TimeUnit.MILLISECONDS.toNanos(1);

    private final String scope;
    private final UUID player;
    private final Set<UUID> identities;
    private final long lengthNanos;
    private final List<Sample> samples = new ArrayList<>();

    private boolean started;
    private long startNanos;
    private long startGcMillis;
    private long workNanos;

    private Session(String scope, UUID player, Set<UUID> identities, int seconds) {
        if (seconds < 1) {
            throw new IllegalArgumentException("A session must last at least one second");
        }
        this.scope = scope;
        this.player = player;
        this.identities = Set.copyOf(identities);
        this.lengthNanos = TimeUnit.SECONDS.toNanos(seconds);
    }

    public static Session world(int seconds) {
        return new Session("world", null, Set.of(), seconds);
    }

    public static Session auto(int seconds) {
        return new Session("auto", null, Set.of(), seconds);
    }

    public static Session player(UUID player, Set<UUID> identities, int seconds) {
        return new Session("player", player, identities, seconds);
    }

    public String scope() {
        return scope;
    }

    /** The player whose land is scanned, or null for a whole-world session. */
    public UUID player() {
        return player;
    }

    public int ticks() {
        return samples.size();
    }

    public boolean started() {
        return started;
    }

    public boolean allows(UUID owner) {
        return player == null || owner != null && identities.contains(owner);
    }

    public void start(long nowNanos, long gcMillis) {
        if (started) {
            throw new IllegalStateException("Session already started");
        }
        started = true;
        startNanos = nowNanos;
        startGcMillis = gcMillis;
    }

    /** Counts one whole server tick and returns true once the session has run its full length. */
    public boolean tick(long tickStartNanos, long tickEndNanos, int entities, int chunks) {
        if (!started) {
            throw new IllegalStateException("Session not started");
        }
        long tickNanos = tickEndNanos - tickStartNanos;
        samples.add(new Sample(tickStartNanos, tickNanos, entities, chunks));
        workNanos += tickNanos;
        return tickEndNanos - startNanos >= lengthNanos;
    }

    /** Drops rows the player may no longer see, and AE2 grid totals because a grid can span other claims. */
    public List<Row> visible(List<Row> rows, Set<UUID> currentIdentities, Function<Spot, UUID> ownerId) {
        if (player == null) {
            return rows;
        }
        return rows.stream()
                .filter(row -> !row.kind().equals("ae2_grid"))
                .filter(row -> !row.name().equals("minecraft:player"))
                .filter(row -> {
                    UUID owner = ownerId.apply(row.spot());
                    return allows(owner) && currentIdentities.contains(owner);
                })
                .toList();
    }

    /** Whole-world reports also capture the force-loaded chunks, so those must be made on the server thread. */
    public Report report(long timestamp, long heapBytes, long gcMillis, List<Row> rows) {
        if (samples.isEmpty()) {
            throw new IllegalStateException("Session has no measured ticks");
        }
        return new Report(timestamp, scope, ticks(), workNanos / NANOS_PER_MILLI / ticks(), tps(), heapBytes,
                Math.max(0, gcMillis - startGcMillis), rows, timeline(),
                player == null ? ForceLoads.capture() : List.of());
    }

    private double tps() {
        if (samples.size() == 1) {
            return tps(1, workNanos);
        }
        return tps(samples.size() - 1, samples.getLast().startNanos() - startNanos);
    }

    private List<Report.Point> timeline() {
        List<Report.Point> points = new ArrayList<>(samples.size());
        for (int i = 0; i < samples.size(); i++) {
            Sample sample = samples.get(i);
            // The last tick has no successor to measure its full interval against, so only its own work counts.
            long interval = i + 1 < samples.size() ? samples.get(i + 1).startNanos() - sample.startNanos() : sample.workNanos();
            points.add(new Report.Point(sample.workNanos() / NANOS_PER_MILLI, tps(1, interval), sample.entities(), sample.chunks()));
        }
        return points;
    }

    private static double tps(int ticks, long nanos) {
        return Math.min(MAX_TPS, ticks * NANOS_PER_SECOND / Math.max(1, nanos));
    }

    private record Sample(long startNanos, long workNanos, int entities, int chunks) {
    }
}
