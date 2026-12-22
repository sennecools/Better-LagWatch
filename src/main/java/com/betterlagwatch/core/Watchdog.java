package com.betterlagwatch.core;

import java.util.concurrent.TimeUnit;

public final class Watchdog {
    private static final int WINDOW_TICKS = 100;
    private static final double NANOS_PER_MILLI = 1_000_000.0;
    private static final double MAX_TPS = 20.0;
    private static final double RECOVERY_RATIO = 0.8;

    private final long[] durations = new long[WINDOW_TICKS];
    private final double thresholdMs;
    private final long sustainedNanos;
    private final long cooldownNanos;

    private int next;
    private int size;
    private long totalNanos;

    private boolean lagging;
    private long laggingSince;
    private boolean awaitingRecovery;
    private boolean coolingDown;
    private long firedAt;

    public Watchdog(Config config) {
        thresholdMs = config.thresholdMs();
        sustainedNanos = TimeUnit.SECONDS.toNanos(config.sustainedSeconds());
        cooldownNanos = TimeUnit.SECONDS.toNanos(config.alertCooldownSeconds());
    }

    public boolean tick(long nowNanos, long durationNanos) {
        push(durationNanos);
        double mspt = mspt();

        if (coolingDown && nowNanos - firedAt >= cooldownNanos) {
            coolingDown = false;
        }
        if (mspt < thresholdMs * RECOVERY_RATIO) {
            awaitingRecovery = false;
        }
        if (mspt < thresholdMs) {
            lagging = false;
            return false;
        }
        if (!lagging) {
            lagging = true;
            laggingSince = nowNanos;
        }
        if (awaitingRecovery || coolingDown || nowNanos - laggingSince < sustainedNanos) {
            return false;
        }
        awaitingRecovery = true;
        coolingDown = true;
        firedAt = nowNanos;
        return true;
    }

    public double mspt() {
        return size == 0 ? 0.0 : totalNanos / NANOS_PER_MILLI / size;
    }

    public double tps() {
        return Math.min(MAX_TPS, 1000.0 / mspt());
    }

    private void push(long durationNanos) {
        totalNanos += durationNanos - durations[next];
        durations[next] = durationNanos;
        next = (next + 1) % WINDOW_TICKS;
        size = Math.min(size + 1, WINDOW_TICKS);
    }
}
