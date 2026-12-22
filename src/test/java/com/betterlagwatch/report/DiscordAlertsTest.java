package com.betterlagwatch.report;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.betterlagwatch.core.Config;
import com.betterlagwatch.profiler.Report;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import org.junit.jupiter.api.Test;

class DiscordAlertsTest {
    private static final String WEBHOOK = "https://example.invalid/webhook";
    private static final String VIEWER = "https://example.invalid/r/1";
    private static final Report AUTO = report("auto");

    private final List<Sent> sent = new ArrayList<>();
    private final List<Report> uploads = new ArrayList<>();
    private boolean delivered = true;

    private record Sent(Report report, String viewerUrl, boolean test) {
    }

    @Test
    void defaultCooldownIsFifteenMinutesWhateverTheWatchdogUses() {
        DiscordAlerts alerts = alerts(new Config("S", WEBHOOK, 45, 10, 8, 1, 5, 120));

        assertTrue(alerts.send(AUTO, 0));
        assertFalse(alerts.send(AUTO, minutes(5)));
        assertFalse(alerts.send(AUTO, minutes(15) - 1));
        assertTrue(alerts.send(AUTO, minutes(15)));
        assertFalse(alerts.send(AUTO, minutes(29)));
        assertEquals(2, sent.size());
        assertEquals(2, uploads.size());
    }

    @Test
    void cooldownIsConfigurable() {
        DiscordAlerts alerts = alerts(config(WEBHOOK, 2));

        assertTrue(alerts.send(AUTO, 0));
        assertFalse(alerts.send(AUTO, minutes(2) - 1));
        assertTrue(alerts.send(AUTO, minutes(2)));
    }

    @Test
    void zeroCooldownAlwaysSends() {
        DiscordAlerts alerts = alerts(config(WEBHOOK, 0));

        assertTrue(alerts.send(AUTO, 0));
        assertTrue(alerts.send(AUTO, 0));
    }

    @Test
    void cooldownSurvivesNanoTimeOverflow() {
        DiscordAlerts alerts = alerts(config(WEBHOOK, 15));
        long now = Long.MAX_VALUE - minutes(5);

        assertTrue(alerts.send(AUTO, now));
        assertFalse(alerts.send(AUTO, now + minutes(14)));
        assertTrue(alerts.send(AUTO, now + minutes(15)));
    }

    @Test
    void failedAlertDoesNotStartTheCooldown() {
        DiscordAlerts alerts = alerts(config(WEBHOOK, 15));
        delivered = false;
        assertFalse(alerts.send(AUTO, 0));

        delivered = true;
        assertTrue(alerts.send(AUTO, 1));
        assertFalse(alerts.send(AUTO, 2));
    }

    @Test
    void onlyAutomaticReportsAlert() {
        DiscordAlerts alerts = alerts(config(WEBHOOK, 15));

        assertFalse(alerts.send(report("world"), 0));
        assertFalse(alerts.send(report("player"), 0));
        assertTrue(alerts.send(AUTO, 0));
        assertEquals(List.of(new Sent(AUTO, VIEWER, false)), sent);
        assertEquals(List.of(AUTO), uploads);
    }

    @Test
    void nothingIsUploadedWithoutWebhook() {
        assertFalse(alerts(config("", 15)).send(AUTO, 0));

        assertTrue(uploads.isEmpty());
        assertTrue(sent.isEmpty());
    }

    @Test
    void failedUploadStillAlertsWithoutLink() {
        List<Function<Report, CompletableFuture<Optional<String>>>> failures = List.of(
                report -> CompletableFuture.completedFuture(Optional.empty()),
                report -> CompletableFuture.failedFuture(new IllegalStateException()),
                report -> {
                    throw new RejectedExecutionException();
                });
        for (Function<Report, CompletableFuture<Optional<String>>> upload : failures) {
            assertTrue(new DiscordAlerts(config(WEBHOOK, 15), upload, this::record).send(AUTO, 0));
        }

        assertEquals(Arrays.asList(null, null, null), sent.stream().map(Sent::viewerUrl).toList());
    }

    @Test
    void testAlertIgnoresTheCooldown() {
        DiscordAlerts alerts = alerts(config(WEBHOOK, 15));

        assertTrue(alerts.sendTest());
        assertTrue(alerts.send(AUTO, 0));
        assertTrue(alerts.sendTest());
        assertFalse(alerts.send(AUTO, 1));

        Sent test = new Sent(null, null, true);
        assertEquals(List.of(test, new Sent(AUTO, VIEWER, false), test), sent);
        assertEquals(List.of(AUTO), uploads);
    }

    @Test
    void testAlertReportsFailure() {
        delivered = false;

        assertFalse(alerts(config(WEBHOOK, 15)).sendTest());
    }

    private DiscordAlerts alerts(Config config) {
        return new DiscordAlerts(config, report -> {
            uploads.add(report);
            return CompletableFuture.completedFuture(Optional.of(VIEWER));
        }, this::record);
    }

    private boolean record(Report report, Config config, String viewerUrl, boolean test) {
        sent.add(new Sent(report, viewerUrl, test));
        return delivered;
    }

    private static Config config(String webhook, int cooldownMinutes) {
        return new Config("S", webhook, "", cooldownMinutes, 45, 10, 8, 300, 5, 120, 60, 20,
                new Config.WebUi(false, "127.0.0.1", 8790, ""));
    }

    private static Report report(String scope) {
        return new Report(1, scope, 160, 60, 15, 0, 0, List.of());
    }

    private static long minutes(int minutes) {
        return TimeUnit.MINUTES.toNanos(minutes);
    }
}
