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
    private final long graceNanos;
    private final int autoMinTicks;

    private boolean started;
    private long startedAt;
    private boolean graceOver;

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
        graceNanos = TimeUnit.SECONDS.toNanos(config.startupGraceSeconds());
        autoMinTicks = config.autoMinTicks();
    }

    /** Starts the startup grace period; ticks that begin before it ends are ignored. */
    public void start(long nowNanos) {
        started = true;
        startedAt = nowNanos;
    }

    public boolean tick(long nowNanos, long durationNanos) {
        if (!graceOver) {
            if (!started || nowNanos - durationNanos - startedAt < graceNanos) {
                return false;
            }
            graceOver = true;
        }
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

    public boolean hasEnoughTicks(int ticks) {
        return ticks >= autoMinTicks;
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
