package com.betterlagwatch.report;

import com.betterlagwatch.core.Config;
import com.betterlagwatch.profiler.Report;
import com.google.gson.Gson;
import com.google.gson.JsonParseException;
import com.mojang.logging.LogUtils;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.zip.GZIPOutputStream;
import org.slf4j.Logger;

public final class ReportUploader implements AutoCloseable {
    private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(10);
    private static final Duration TIMEOUT = Duration.ofSeconds(30);
    private static final Gson GSON = new Gson();
    private static final Logger LOGGER = LogUtils.getLogger();

    private final Config config;
    private final ExecutorService worker = Executors.newSingleThreadExecutor(
            Thread.ofPlatform().name("BetterLagWatch upload").daemon().factory());
    private final HttpClient client = HttpClient.newBuilder().connectTimeout(CONNECT_TIMEOUT).build();

    public ReportUploader(Config config) {
        if (!config.webUi().uploads()) {
            throw new IllegalArgumentException("Report uploads are not configured");
        }
        this.config = config;
    }

    private record Uploaded(UUID id) {
    }

    private static final class RejectedException extends RuntimeException {
        private RejectedException(String message) {
            super(message);
        }
    }

    /** Completes off the server thread with the public link, or empty after logging why the upload failed. */
    public CompletableFuture<Optional<String>> upload(Report report) {
        return CompletableFuture.supplyAsync(() -> request(report), worker)
                .thenCompose(request -> client.sendAsync(request, HttpResponse.BodyHandlers.ofString()))
                .orTimeout(TIMEOUT.toSeconds(), TimeUnit.SECONDS)
                .thenApply(response -> Optional.of(link(response)))
                .exceptionally(error -> {
                    LOGGER.warn("Lag report not uploaded: {}", reason(error));
                    return Optional.empty();
                });
    }

    @Override
    public void close() {
        worker.shutdownNow();
        client.shutdownNow();
    }

    private HttpRequest request(Report report) {
        Config.WebUi webUi = config.webUi();
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(webUi.uploadUrl()))
                .timeout(TIMEOUT)
                .header("Content-Type", "application/octet-stream")
                .POST(HttpRequest.BodyPublishers.ofByteArray(
                        gzip(Exports.json(report, Breakdown.of(report), config.serverName()))));
        if (!webUi.uploadToken().isEmpty()) {
            request.header("Authorization", "Bearer " + webUi.uploadToken());
        }
        return request.build();
    }

    private static byte[] gzip(String text) {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (GZIPOutputStream out = new GZIPOutputStream(bytes)) {
            out.write(text.getBytes(StandardCharsets.UTF_8));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return bytes.toByteArray();
    }

    private String link(HttpResponse<String> response) {
        if (response.statusCode() / 100 != 2) {
            throw new RejectedException("HTTP " + response.statusCode());
        }
        return config.webUi().publicViewerUrl() + "/r/" + id(response.body());
    }

    private static UUID id(String body) {
        Uploaded uploaded;
        try {
            uploaded = GSON.fromJson(body, Uploaded.class);
        } catch (JsonParseException e) {
            throw new RejectedException("the response is not valid");
        }
        if (uploaded == null || uploaded.id() == null) {
            throw new RejectedException("the response has no report id");
        }
        return uploaded.id();
    }

    // Only the type of other errors: their messages can carry the configured URL or token.
    private static String reason(Throwable error) {
        Throwable cause = error instanceof CompletionException && error.getCause() != null ? error.getCause() : error;
        return cause instanceof RejectedException ? cause.getMessage() : cause.getClass().getSimpleName();
    }
}
