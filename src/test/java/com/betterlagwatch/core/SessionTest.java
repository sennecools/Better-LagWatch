package com.betterlagwatch.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.betterlagwatch.profiler.Report;
import com.betterlagwatch.profiler.Row;
import com.betterlagwatch.profiler.Spot;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class SessionTest {
    private static final long MS = 1_000_000L;
    private static final UUID PLAYER = new UUID(0, 1);
    private static final UUID TEAM = new UUID(0, 2);
    private static final UUID STRANGER = new UUID(0, 3);

    @Test
    void worldAndAutoSessionsAllowEverySpot() {
        for (Session session : List.of(Session.world(5), Session.auto(5))) {
            assertNull(session.player());
            assertTrue(session.allows(null));
            assertTrue(session.allows(STRANGER));
        }
        assertEquals("world", Session.world(5).scope());
        assertEquals("auto", Session.auto(5).scope());
    }

    @Test
    void playerSessionAllowsOnlyOwnAndTeamClaims() {
        Session session = Session.player(PLAYER, Set.of(PLAYER, TEAM), 5);
        assertEquals("player", session.scope());
        assertEquals(PLAYER, session.player());
        assertTrue(session.allows(PLAYER));
        assertTrue(session.allows(TEAM));
        assertFalse(session.allows(STRANGER));
        assertFalse(session.allows(null));
    }

    @Test
    void identitiesAreASnapshot() {
        Set<UUID> identities = new HashSet<>(Set.of(PLAYER));
        Session session = Session.player(PLAYER, identities, 5);
        identities.add(STRANGER);
        assertFalse(session.allows(STRANGER));
    }

    @Test
    void endsAfterItsWallClockLengthAndNotAfterATickCount() {
        Session healthy = Session.world(1);
        assertEquals(21, run(healthy, 50, 10));
        Session lagging = Session.world(1);
        assertEquals(2, run(lagging, 500, 500));
    }

    @Test
    void handlesNegativeNanoTime() {
        Session session = Session.world(1);
        session.start(-2_000 * MS, 0);
        assertFalse(session.tick(-2_000 * MS, -1_900 * MS, 0, 0));
        assertTrue(session.tick(-1_050 * MS, -1_000 * MS, 0, 0));
    }

    @Test
    void reportAveragesTheMeasuredTicks() {
        Session session = Session.auto(1);
        session.start(0, 700);
        assertFalse(session.tick(0, 60 * MS, 0, 0));
        assertFalse(session.tick(100 * MS, 120 * MS, 0, 0));
        assertFalse(session.tick(200 * MS, 240 * MS, 0, 0));
        Report report = session.report(123, 456, 730, List.of());
        assertEquals(123, report.timestamp());
        assertEquals("auto", report.scope());
        assertEquals(3, report.ticks());
        assertEquals(40.0, report.mspt(), 1e-9);
        assertEquals(10.0, report.tps(), 1e-9);
        assertEquals(456, report.heapBytes());
        assertEquals(30, report.gcMillis());
    }

    @Test
    void timelineKeepsEveryTickInOrder() {
        Session session = Session.world(1);
        session.start(-500 * MS, 0);
        session.tick(-500 * MS, -400 * MS, 10, 100);
        session.tick(-375 * MS, -365 * MS, 12, 101);
        session.tick(-325 * MS, -324 * MS, 11, 99);
        session.tick(-320 * MS, -120 * MS, 9, 98);
        Report report = session.report(0, 0, 0, List.of());
        assertEquals(List.of(
                new Report.Point(100, 8, 10, 100),
                new Report.Point(10, 20, 12, 101),
                new Report.Point(1, 20, 11, 99),
                new Report.Point(200, 5, 9, 98)), report.timeline());
        assertEquals(report.ticks(), report.timeline().size());
        assertEquals(report.mspt(), report.timeline().stream().mapToDouble(Report.Point::mspt).average().orElseThrow(), 1e-9);
    }

    @Test
    void reportWithoutTimelineHasAnEmptyOne() {
        assertEquals(List.of(), new Report(0, "world", 1, 1, 20, 0, 0, List.of()).timeline());
    }

    @Test
    void reportTimelineIsASnapshot() {
        List<Report.Point> points = new ArrayList<>(List.of(new Report.Point(1, 20, 2, 3)));
        Report report = new Report(0, "world", 1, 1, 20, 0, 0, List.of(), points);
        points.clear();
        assertEquals(1, report.timeline().size());
        assertThrows(UnsupportedOperationException.class, () -> report.timeline().clear());
    }

    @Test
    void tpsIsCappedWhenTheServerCatchesUp() {
        Session session = Session.world(1);
        session.start(0, 0);
        session.tick(0, MS, 0, 0);
        session.tick(2 * MS, 3 * MS, 0, 0);
        assertEquals(20.0, session.report(0, 0, 0, List.of()).tps(), 1e-9);
    }

    @Test
    void singleHugeTickStillGivesATps() {
        Session session = Session.world(1);
        session.start(0, 0);
        assertTrue(session.tick(0, 4_000 * MS, 0, 0));
        assertEquals(0.25, session.report(0, 0, 0, List.of()).tps(), 1e-9);
    }

    @Test
    void playerRowsMustPassBothTheSnapshotAndTheCurrentClaims() {
        Spot own = new Spot("minecraft:overworld", 1, 64, 1);
        Spot leftTeam = new Spot("minecraft:overworld", 2, 64, 2);
        Spot newlyJoined = new Spot("minecraft:overworld", 3, 64, 3);
        Spot unclaimed = new Spot("minecraft:overworld", 4, 64, 4);
        Map<Spot, UUID> owners = Map.of(own, PLAYER, leftTeam, TEAM, newlyJoined, STRANGER);
        List<Row> rows = List.of(row(own, "block"), row(leftTeam, "block"), row(newlyJoined, "block"), row(unclaimed, "block"));
        Session session = Session.player(PLAYER, Set.of(PLAYER, TEAM), 5);
        assertEquals(List.of(rows.get(0)), session.visible(rows, Set.of(PLAYER, STRANGER), owners::get));
    }

    @Test
    void gridTotalsAreHiddenFromPlayersOnly() {
        Spot own = new Spot("minecraft:overworld", 1, 64, 1);
        List<Row> rows = List.of(row(own, "ae2_grid"), row(own, "ae2_node"),
                new Row(own, "entity", "minecraft:player", "minecraft", "", "owner", 1, 1));
        Session player = Session.player(PLAYER, Set.of(PLAYER), 5);
        assertEquals(List.of(rows.get(1)), player.visible(rows, Set.of(PLAYER), spot -> PLAYER));
        assertSame(rows, Session.world(5).visible(rows, Set.of(), spot -> null));
    }

    @Test
    void rejectsInvalidUse() {
        assertThrows(IllegalArgumentException.class, () -> Session.world(0));
        Session session = Session.world(1);
        assertFalse(session.started());
        assertThrows(IllegalStateException.class, () -> session.tick(0, 1, 0, 0));
        session.start(0, 0);
        assertTrue(session.started());
        assertThrows(IllegalStateException.class, () -> session.start(0, 0));
        assertThrows(IllegalStateException.class, () -> session.report(0, 0, 0, List.of()));
    }

    private static int run(Session session, long intervalMillis, long workMillis) {
        session.start(0, 0);
        long tickStart = 0;
        while (!session.tick(tickStart, tickStart + workMillis * MS, 0, 0)) {
            tickStart += intervalMillis * MS;
        }
        return session.ticks();
    }

    private static Row row(Spot spot, String kind) {
        return new Row(spot, kind, "name", "mod", "", "owner", 1, 1);
    }
}
