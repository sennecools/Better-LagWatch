package com.betterlagwatch.core;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

class CooldownsTest {
    private static final UUID KEY = new UUID(0, 1);
    private static final UUID OTHER = new UUID(0, 2);

    private final Cooldowns cooldowns = new Cooldowns();

    @Test
    void unknownKeyIsReady() {
        assertEquals(0, cooldowns.remainingSeconds(KEY, 0));
    }

    @Test
    void roundsRemainingTimeUpUntilExpiry() {
        cooldowns.mark(KEY, 0, 30);
        assertEquals(30, cooldowns.remainingSeconds(KEY, 0));
        assertEquals(30, cooldowns.remainingSeconds(KEY, 1));
        assertEquals(1, cooldowns.remainingSeconds(KEY, seconds(30) - 1));
        assertEquals(0, cooldowns.remainingSeconds(KEY, seconds(30)));
        assertEquals(0, cooldowns.remainingSeconds(KEY, seconds(300)));
    }

    @Test
    void keysAreIndependent() {
        cooldowns.mark(KEY, 0, 30);
        cooldowns.mark(OTHER, seconds(10), 5);
        assertEquals(20, cooldowns.remainingSeconds(KEY, seconds(10)));
        assertEquals(5, cooldowns.remainingSeconds(OTHER, seconds(10)));
    }

    @Test
    void canBeMarkedAgainAfterExpiry() {
        cooldowns.mark(KEY, 0, 30);
        cooldowns.mark(KEY, seconds(40), 30);
        assertEquals(30, cooldowns.remainingSeconds(KEY, seconds(40)));
    }

    @Test
    void zeroSecondsIsReadyImmediately() {
        cooldowns.mark(KEY, 0, 0);
        assertEquals(0, cooldowns.remainingSeconds(KEY, 0));
    }

    @Test
    void survivesNanoTimeOverflow() {
        long now = Long.MAX_VALUE - seconds(5);
        cooldowns.mark(KEY, now, 30);
        assertEquals(30, cooldowns.remainingSeconds(KEY, now));
        assertEquals(20, cooldowns.remainingSeconds(KEY, now + seconds(10)));
        assertEquals(0, cooldowns.remainingSeconds(KEY, now + seconds(30)));
    }

    private static long seconds(int seconds) {
        return TimeUnit.SECONDS.toNanos(seconds);
    }
}
