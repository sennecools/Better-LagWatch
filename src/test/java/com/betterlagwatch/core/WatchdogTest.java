package com.betterlagwatch.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class WatchdogTest {
    private static final int THRESHOLD_MS = 60;
    private static final int SUSTAINED_SECONDS = 10;
    private static final int COOLDOWN_SECONDS = 60;
    private static final int HEALTHY_MS = 10;
    private static final int HYSTERESIS_BAND_MS = 55;
    private static final int LAG_MS = 80;

    private final Watchdog watchdog = new Watchdog(
            new Config("test", "", THRESHOLD_MS, SUSTAINED_SECONDS, 10, COOLDOWN_SECONDS, 10, 60));
    private long now;

    @Test
    void reportsHealthyDefaultsBeforeFirstTick() {
        assertEquals(0.0, watchdog.mspt());
        assertEquals(20.0, watchdog.tps());
    }

    @Test
    void averagesPartiallyFilledWindow() {
        tick(20);
        tick(40);
        assertEquals(30.0, watchdog.mspt(), 1e-9);
    }

    @Test
    void evictsOldestTicksFromWindow() {
        for (int i = 0; i < 100; i++) tick(100);
        assertEquals(100.0, watchdog.mspt(), 1e-9);
        assertEquals(10.0, watchdog.tps(), 1e-9);

        for (int i = 0; i < 50; i++) tick(20);
        assertEquals(60.0, watchdog.mspt(), 1e-9);

        for (int i = 0; i < 50; i++) tick(20);
        assertEquals(20.0, watchdog.mspt(), 1e-9);
        assertEquals(20.0, watchdog.tps());
    }

    @ParameterizedTest
    @ValueSource(ints = {THRESHOLD_MS, LAG_MS, 400, 3000})
    void firesOnElapsedTimeRegardlessOfTickLength(int tickMs) {
        tick(tickMs);
        long start = now;
        runUntilFire(tickMs);
        long elapsed = now - start;
        assertTrue(elapsed >= seconds(SUSTAINED_SECONDS));
        assertTrue(elapsed < seconds(SUSTAINED_SECONDS) + TimeUnit.MILLISECONDS.toNanos(tickMs));
    }

    @Test
    void ignoresShortSpikes() {
        assertEquals(0, run(30, HEALTHY_MS));
        assertEquals(0, run(5, LAG_MS));
        assertEquals(0, run(30, HEALTHY_MS));
    }

    @Test
    void restartsSustainedTimerAfterDip() {
        assertEquals(0, run(6, LAG_MS));
        assertEquals(0, run(10, HEALTHY_MS));
        assertEquals(0, run(6, LAG_MS));
    }

    @Test
    void firesOncePerIncidentEvenPastCooldown() {
        assertEquals(1, run(COOLDOWN_SECONDS * 5, LAG_MS));
    }

    @Test
    void rearmsOnlyBelowRecoveryLevel() {
        assertEquals(1, run(20, LAG_MS));
        assertEquals(0, run(COOLDOWN_SECONDS * 2, HYSTERESIS_BAND_MS));
        assertEquals(0, run(30, LAG_MS));
        assertEquals(0, run(10, HEALTHY_MS));
        assertEquals(1, run(30, LAG_MS));
    }

    @Test
    void delaysNewIncidentUntilCooldownExpires() {
        runUntilFire(LAG_MS);
        long firedAt = now;
        assertEquals(0, run(10, HEALTHY_MS));
        runUntilFire(LAG_MS);
        long elapsed = now - firedAt;
        assertTrue(elapsed >= seconds(COOLDOWN_SECONDS));
        assertTrue(elapsed < seconds(COOLDOWN_SECONDS + 1));
    }

    @Test
    void survivesNanoTimeOverflow() {
        now = Long.MAX_VALUE - seconds(5);
        assertEquals(0, run(9, LAG_MS));
        assertTrue(now < 0);
        assertEquals(1, run(5, LAG_MS));
        assertEquals(0, run(10, HEALTHY_MS));
        assertEquals(0, run(20, LAG_MS));
    }

    private int run(int seconds, int tickMs) {
        int fires = 0;
        long start = now;
        while (now - start < seconds(seconds)) {
            if (tick(tickMs)) fires++;
        }
        return fires;
    }

    private void runUntilFire(int tickMs) {
        long start = now;
        while (!tick(tickMs)) {
            if (now - start > seconds(COOLDOWN_SECONDS * 2)) fail("watchdog never fired");
        }
    }

    private boolean tick(int tickMs) {
        now += TimeUnit.MILLISECONDS.toNanos(Math.max(50, tickMs));
        return watchdog.tick(now, TimeUnit.MILLISECONDS.toNanos(tickMs));
    }

    private static long seconds(int seconds) {
        return TimeUnit.SECONDS.toNanos(seconds);
    }
}
