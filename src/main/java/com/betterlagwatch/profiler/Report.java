package com.betterlagwatch.profiler;

import java.util.List;

public record Report(long timestamp, String scope, int ticks, double mspt, double tps, long heapBytes, long gcMillis, List<Row> rows) {
    public Report {
        rows = List.copyOf(rows);
    }
}
