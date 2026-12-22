package com.betterlagwatch.profiler;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

public record GridStats(int nodes, int storageBuses, int activeCpus, Map<String, Double> services) {
    public static final int UNKNOWN = -1;

    public GridStats {
        nodes = Math.max(UNKNOWN, nodes);
        storageBuses = Math.max(UNKNOWN, storageBuses);
        activeCpus = Math.max(UNKNOWN, activeCpus);
        // Map.copyOf would lose the order, which is most expensive service first.
        services = Collections.unmodifiableMap(new LinkedHashMap<>(services));
    }
}
