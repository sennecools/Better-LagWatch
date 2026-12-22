package com.betterlagwatch.profiler;

import java.util.List;

public record Report(long timestamp, String scope, int ticks, double mspt, double tps, long heapBytes, long gcMillis, List<Row> rows,
        List<Point> timeline, List<ForcedTeam> forceLoadedTeams) {
    public Report {
        rows = List.copyOf(rows);
        timeline = List.copyOf(timeline);
        forceLoadedTeams = List.copyOf(forceLoadedTeams);
    }

    public Report(long timestamp, String scope, int ticks, double mspt, double tps, long heapBytes, long gcMillis, List<Row> rows,
            List<Point> timeline) {
        this(timestamp, scope, ticks, mspt, tps, heapBytes, gcMillis, rows, timeline, List.of());
    }

    public Report(long timestamp, String scope, int ticks, double mspt, double tps, long heapBytes, long gcMillis, List<Row> rows) {
        this(timestamp, scope, ticks, mspt, tps, heapBytes, gcMillis, rows, List.of());
    }

    /** One measured server tick; the entity and chunk counts are totals over all dimensions at the end of that tick. */
    public record Point(double mspt, double tps, int entities, int chunks) {
    }

    /** The chunks a team keeps loaded over all dimensions, with the ground block of one of them; y is null without known safe ground. */
    public record ForcedTeam(String team, int count, String dim, int x, Integer y, int z) {
    }
}
