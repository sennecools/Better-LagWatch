package com.betterlagwatch.core;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

public final class Cooldowns {
    private static final long NANOS_PER_SECOND = TimeUnit.SECONDS.toNanos(1);

    private final Map<UUID, Long> deadlines = new HashMap<>();

    public long remainingSeconds(UUID key, long nowNanos) {
        Long deadline = deadlines.get(key);
        return deadline == null ? 0 : Math.max(0, Math.ceilDiv(deadline - nowNanos, NANOS_PER_SECOND));
    }

    public void mark(UUID key, long nowNanos, int seconds) {
        deadlines.values().removeIf(deadline -> deadline - nowNanos <= 0);
        deadlines.put(key, nowNanos + TimeUnit.SECONDS.toNanos(seconds));
    }
}
