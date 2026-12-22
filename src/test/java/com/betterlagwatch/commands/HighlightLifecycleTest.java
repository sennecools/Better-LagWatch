package com.betterlagwatch.commands;

import com.betterlagwatch.profiler.Spot;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;

class HighlightLifecycleTest {
    private static final String OVERWORLD = "minecraft:overworld";
    private static final String NETHER = "minecraft:the_nether";
    private static final Spot SPOT = new Spot(OVERWORLD, 1, 2, 3);
    private static final Spot OTHER_SPOT = new Spot(OVERWORLD, 4, 5, 6);
    private static final UUID ALICE = new UUID(0, 1);
    private static final UUID BOB = new UUID(0, 2);

    private final List<String> removed = new ArrayList<>();
    private final HighlightLifecycle lifecycle = new HighlightLifecycle(20);

    @Test
    void expiresOnceAfterTheDuration() {
        show(ALICE, SPOT, 100, "a");

        lifecycle.tick(119, viewer -> OVERWORLD);
        assertEquals(List.of(), removed);

        lifecycle.tick(120, viewer -> OVERWORLD);
        lifecycle.tick(121, viewer -> OVERWORLD);
        assertEquals(List.of("a"), removed);
    }

    @Test
    void eachSpotExpiresOnItsOwnTime() {
        show(ALICE, SPOT, 0, "first");
        show(ALICE, OTHER_SPOT, 10, "second");

        lifecycle.tick(20, viewer -> OVERWORLD);
        assertEquals(List.of("first"), removed);

        lifecycle.tick(30, viewer -> OVERWORLD);
        assertEquals(List.of("first", "second"), removed);
    }

    @Test
    void showingASpotAgainReplacesItAndRestartsItsTime() {
        show(ALICE, SPOT, 0, "old");
        show(ALICE, SPOT, 15, "new");
        assertEquals(List.of("old"), removed);

        lifecycle.tick(20, viewer -> OVERWORLD);
        assertEquals(List.of("old"), removed);

        lifecycle.tick(35, viewer -> OVERWORLD);
        assertEquals(List.of("old", "new"), removed);
    }

    @Test
    void expiryHandlesTheNanoClockWrappingAround() {
        show(ALICE, SPOT, Long.MAX_VALUE - 5, "a");

        lifecycle.tick(Long.MIN_VALUE + 5, viewer -> OVERWORLD);
        assertEquals(List.of(), removed);

        lifecycle.tick(Long.MIN_VALUE + 14, viewer -> OVERWORLD);
        assertEquals(List.of("a"), removed);
    }

    @Test
    void aDimensionChangeRemovesOnlyThatViewersHighlights() {
        show(ALICE, SPOT, 0, "alice");
        show(BOB, SPOT, 0, "bob");

        lifecycle.tick(1, viewer -> viewer.equals(ALICE) ? NETHER : OVERWORLD);
        assertEquals(List.of("alice"), removed);
    }

    @Test
    void anOfflineViewerIsRemoved() {
        show(ALICE, SPOT, 0, "a");

        lifecycle.tick(1, viewer -> null);
        lifecycle.tick(2, viewer -> OVERWORLD);
        assertEquals(List.of("a"), removed);
    }

    @Test
    void clearRemovesOneViewerImmediatelyAndOnce() {
        show(ALICE, SPOT, 0, "alice");
        show(BOB, SPOT, 0, "bob");

        lifecycle.clear(ALICE);
        lifecycle.clear(ALICE);
        lifecycle.tick(1, viewer -> OVERWORLD);
        assertEquals(List.of("alice"), removed);
    }

    @Test
    void clearAllRemovesEveryViewer() {
        show(ALICE, SPOT, 0, "alice");
        show(BOB, SPOT, 0, "bob");

        lifecycle.clearAll();
        lifecycle.tick(20, viewer -> OVERWORLD);
        assertEquals(List.of("alice", "bob"), removed.stream().sorted().toList());
    }

    private void show(UUID viewer, Spot spot, long now, String name) {
        lifecycle.show(viewer, spot, now, () -> removed.add(name));
    }
}
