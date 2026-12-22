package com.betterlagwatch.profiler;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class SamplerTest {
    private static final Spot A = new Spot("minecraft:overworld", 1, 64, 1);
    private static final Spot B = new Spot("minecraft:overworld", 2, 64, 2);
    private static final Spot NETHER_A = new Spot("minecraft:the_nether", 1, 64, 1);

    @AfterEach
    void reset() {
        Sampler.cancel();
    }

    @Test
    void averagesPerTickAndSortsDescending() {
        Sampler.start(spot -> true);
        block(A, 10_000);
        block(A, 30_000);
        block(B, 100_000);

        List<Row> rows = Sampler.finish(20, spot -> "owner" + spot.x());

        assertEquals(List.of(
            new Row(B, "block", "furnace", "minecraft", "server", "owner2", 5.0, 1),
            new Row(A, "block", "furnace", "minecraft", "server", "owner1", 2.0, 2)), rows);
    }

    @Test
    void keepsEveryIdentityFieldSeparate() {
        Sampler.start(spot -> true);
        Sampler.record(A, "block", "furnace", "minecraft", "north", 1_000);
        Sampler.record(NETHER_A, "block", "furnace", "minecraft", "north", 1_000);
        Sampler.record(A, "entity", "furnace", "minecraft", "north", 1_000);
        Sampler.record(A, "block", "hopper", "minecraft", "north", 1_000);
        Sampler.record(A, "block", "furnace", "other", "north", 1_000);
        Sampler.record(A, "block", "furnace", "minecraft", "south", 1_000);

        assertEquals(6, finish().size());
    }

    @Test
    void excludesSpotsOutsideScopeAndChecksThemOnce() {
        AtomicInteger checks = new AtomicInteger();
        Sampler.start(spot -> {
            checks.incrementAndGet();
            return spot.equals(A);
        });
        block(A, 1_000);
        block(A, 1_000);
        block(B, 1_000);
        block(B, 1_000);

        assertEquals(2, checks.get());
        assertEquals(List.of(A), spots(finish()));
    }

    @Test
    void recheckOnFinishDropsRevokedSpotsWithoutResolvingTheirOwner() {
        Set<Spot> claimed = new HashSet<>(Set.of(A, B));
        Sampler.start(claimed::contains);
        block(A, 1_000);
        block(B, 1_000);
        claimed.remove(B);

        Set<Spot> resolved = new HashSet<>();
        List<Row> rows = Sampler.finish(1, spot -> {
            resolved.add(spot);
            return "owner";
        });

        assertEquals(List.of(A), spots(rows));
        assertEquals(Set.of(A), resolved);
    }

    @Test
    void deniedSpotStaysDeniedWhenScopeGrowsDuringTheSession() {
        Set<Spot> claimed = new HashSet<>();
        Sampler.start(claimed::contains);
        block(A, 1_000);
        claimed.add(A);
        block(A, 1_000);

        assertTrue(finish().isEmpty());
    }

    @Test
    void failingScopeCheckExcludesTheSpot() {
        Sampler.start(spot -> {
            if (spot.equals(B)) {
                throw new IllegalStateException("claims unavailable");
            }
            return true;
        });
        block(A, 1_000);
        block(B, 1_000);

        assertEquals(List.of(A), spots(finish()));
    }

    @Test
    void scopeCheckFailingOnlyOnFinishExcludesTheSpot() {
        AtomicInteger checks = new AtomicInteger();
        Sampler.start(spot -> {
            if (checks.getAndIncrement() > 0) {
                throw new IllegalStateException("claims unavailable");
            }
            return true;
        });
        block(A, 1_000);

        assertTrue(finish().isEmpty());
    }

    @Test
    void ignoresMissingSpotAndNegativeDuration() {
        Sampler.start(spot -> true);
        block(null, 1_000);
        block(A, -1);

        assertTrue(finish().isEmpty());
    }

    @Test
    void cancelDiscardsSamples() {
        Sampler.start(spot -> true);
        block(A, 1_000);
        Sampler.cancel();
        assertFalse(Sampler.active());
        block(A, 1_000);
        assertThrows(IllegalStateException.class, SamplerTest::finish);

        Sampler.start(spot -> true);
        block(B, 1_000);
        assertEquals(List.of(B), spots(finish()));
    }

    @Test
    void finishEndsTheSession() {
        assertFalse(Sampler.active());
        Sampler.start(spot -> true);
        assertTrue(Sampler.active());
        finish();
        assertFalse(Sampler.active());
        assertThrows(IllegalStateException.class, SamplerTest::finish);
    }

    @Test
    void invalidTickCountStillEndsTheSession() {
        Sampler.start(spot -> true);
        assertThrows(IllegalArgumentException.class, () -> Sampler.finish(0, spot -> "owner"));
        assertFalse(Sampler.active());
    }

    @Test
    void secondStartKeepsTheRunningSessionAndItsScope() {
        Sampler.start(A::equals);
        assertThrows(IllegalStateException.class, () -> Sampler.start(spot -> true));
        block(A, 1_000);
        block(B, 1_000);

        assertEquals(List.of(A), spots(finish()));
    }

    @Test
    void missingScopeNeverStartsASession() {
        assertThrows(NullPointerException.class, () -> Sampler.start(null));
        assertFalse(Sampler.active());
    }

    @Test
    void otherThreadsCannotRecordOrFinish() throws InterruptedException {
        Sampler.start(spot -> true);
        block(A, 1_000);

        assertNull(failureOnOtherThread(() -> {
            assertFalse(Sampler.active());
            block(B, 1_000);
            assertThrows(IllegalStateException.class, SamplerTest::finish);
        }));

        assertTrue(Sampler.active());
        assertEquals(List.of(A), spots(finish()));
    }

    @Test
    void boundsSourcesButKeepsCountingKnownOnes() {
        Sampler.start(spot -> true);
        for (int i = 0; i < Sampler.MAX_SOURCES + 10; i++) {
            block(new Spot("d", i, 0, 0), 1_000);
        }
        block(new Spot("d", 0, 0, 0), 4_000);

        List<Row> rows = finish();
        assertEquals(Sampler.MAX_SOURCES, rows.size());
        assertEquals(new Spot("d", 0, 0, 0), rows.getFirst().spot());
        assertEquals(5.0, rows.getFirst().micros());
    }

    @Test
    void fullDeniedCacheStillExcludesSpots() {
        Sampler.start(A::equals);
        for (int i = 0; i < Sampler.MAX_DENIED + 10; i++) {
            block(new Spot("d", i, 0, 0), 1_000);
        }
        block(A, 1_000);

        assertEquals(List.of(A), spots(finish()));
    }

    private static void block(Spot spot, long nanos) {
        Sampler.record(spot, "block", "furnace", "minecraft", "server", nanos);
    }

    private static List<Row> finish() {
        return Sampler.finish(1, spot -> "owner");
    }

    private static List<Spot> spots(List<Row> rows) {
        return rows.stream().map(Row::spot).toList();
    }

    private static Throwable failureOnOtherThread(Runnable action) throws InterruptedException {
        AtomicReference<Throwable> failure = new AtomicReference<>();
        Thread thread = new Thread(action);
        thread.setUncaughtExceptionHandler((ignored, error) -> failure.set(error));
        thread.start();
        thread.join();
        return failure.get();
    }
}
