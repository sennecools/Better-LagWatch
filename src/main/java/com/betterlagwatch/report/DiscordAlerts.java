package com.betterlagwatch.report;

import com.betterlagwatch.core.Config;
import com.betterlagwatch.profiler.Report;
import com.mojang.logging.LogUtils;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import org.slf4j.Logger;

/** Decides when lag alerts go out. Sending blocks on the network, so use one background thread for all calls. */
public final class DiscordAlerts {
    private static final Logger LOGGER = LogUtils.getLogger();

    private final Config config;
    private final Function<Report, CompletableFuture<Optional<String>>> upload;
    private final Sender sender;
    private final long cooldownNanos;

    private boolean coolingDown;
    private long sentAt;

    @FunctionalInterface
    interface Sender {
        boolean send(Report report, Config config, String viewerUrl, boolean test);
    }

    /** Without an uploader (null) the alerts carry no report link. */
    public DiscordAlerts(Config config, ReportUploader uploader) {
        this(config, uploader == null ? report -> CompletableFuture.completedFuture(Optional.empty()) : uploader::upload,
                Discord::send);
    }

    DiscordAlerts(Config config, Function<Report, CompletableFuture<Optional<String>>> upload, Sender sender) {
        this.config = config;
        this.upload = upload;
        this.sender = sender;
        this.cooldownNanos = TimeUnit.MINUTES.toNanos(config.discordAlertCooldownMinutes());
    }

    /** Alerts for an automatic report outside the cooldown; a failed alert does not start a new cooldown. */
    public boolean send(Report report, long nowNanos) {
        if (!report.scope().equals("auto") || config.webhookUrl().isBlank()
                || coolingDown && nowNanos - sentAt < cooldownNanos) {
            return false;
        }
        if (!sender.send(report, config, viewerUrl(report), false)) {
            return false;
        }
        coolingDown = true;
        sentAt = nowNanos;
        return true;
    }

    /** Sends a test alert, which neither respects nor starts the cooldown. */
    public boolean sendTest() {
        return sender.send(null, config, null, true);
    }

    private String viewerUrl(Report report) {
        try {
            return upload.apply(report).join().orElse(null);
        } catch (RuntimeException e) {
            LOGGER.warn("Sending the lag alert without a report link: {}", e.getClass().getSimpleName());
            return null;
        }
    }
}
