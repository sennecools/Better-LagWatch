package com.betterlagwatch.report;

import com.betterlagwatch.core.Config;
import com.betterlagwatch.profiler.Report;
import com.betterlagwatch.profiler.Row;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.mojang.logging.LogUtils;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;
import org.slf4j.Logger;

public final class Discord {
    static final int TOP = 5;
    private static final int MAX_TEXT = 100;
    private static final int MAX_COMMAND = 256;
    private static final int COLOR = 0xE74C3C;
    private static final Duration TIMEOUT = Duration.ofSeconds(10);
    private static final Logger LOGGER = LogUtils.getLogger();

    private Discord() {
    }

    private record Chunk(String dim, int x, int z) {
        static Chunk of(Row row) {
            return new Chunk(row.spot().dim(), row.spot().x() >> 4, row.spot().z() >> 4);
        }
    }

    /** Blocks until Discord answers or the timeout passes; never call from the server thread. */
    public static void send(Report report, Config config) {
        String url = config.webhookUrl();
        if (url.isBlank()) {
            return;
        }
        HttpRequest request = HttpRequest.newBuilder(URI.create(url))
            .timeout(TIMEOUT)
            .header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString(payload(report, config.serverName()).toString()))
            .build();
        try (HttpClient client = HttpClient.newBuilder().connectTimeout(TIMEOUT).build()) {
            int status = client.send(request, HttpResponse.BodyHandlers.discarding()).statusCode();
            if (status / 100 != 2) {
                LOGGER.warn("Lag alert rejected by Discord: HTTP {}", status);
            }
        } catch (IOException e) {
            // Only the type: exception messages can carry the secret webhook URL.
            LOGGER.warn("Lag alert not sent: {}", e.getClass().getSimpleName());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            LOGGER.warn("Lag alert not sent: interrupted");
        }
    }

    static JsonObject payload(Report report, String serverName) {
        JsonArray fields = new JsonArray();
        fields.add(field("Server", text(serverName, "Unnamed"), true));
        fields.add(field("TPS", number(report.tps()), true));
        fields.add(field("MSPT", number(report.mspt()), true));
        topChunk(report.rows()).ifPresent(chunk -> fields.add(field("Top chunk", chunk, false)));
        List<Row> rows = report.rows();
        for (int i = 0; i < Math.min(TOP, rows.size()); i++) {
            Row row = rows.get(i);
            String value = "**" + text(row.name(), "Unknown") + "** (" + text(row.mod(), "unknown") + ")\n"
                + "Owner: " + owner(row) + "\n```\n" + clip(row.tp(), MAX_COMMAND) + "\n```";
            fields.add(field("#" + (i + 1) + " - " + millis(row.micros()), value, false));
        }

        JsonObject embed = new JsonObject();
        embed.addProperty("title", "Sustained lag alert");
        embed.addProperty("color", COLOR);
        embed.addProperty("timestamp", Instant.ofEpochMilli(report.timestamp()).toString());
        embed.add("fields", fields);

        JsonArray embeds = new JsonArray();
        embeds.add(embed);
        JsonObject mentions = new JsonObject();
        mentions.add("parse", new JsonArray());
        JsonObject payload = new JsonObject();
        payload.add("embeds", embeds);
        payload.add("allowed_mentions", mentions);
        return payload;
    }

    private static Optional<String> topChunk(List<Row> rows) {
        // An ae2_grid row already contains its ae2_node rows, and only the nodes sit in their real chunk.
        Map<Chunk, List<Row>> chunks = rows.stream()
            .filter(row -> !row.kind().equals("ae2_grid"))
            .collect(Collectors.groupingBy(Chunk::of));
        return chunks.entrySet().stream()
            .max(Comparator.comparingDouble(entry -> micros(entry.getValue())))
            .map(entry -> {
                Chunk chunk = entry.getKey();
                return text(chunk.dim(), "unknown") + " [" + chunk.x() + ", " + chunk.z() + "] - "
                    + millis(micros(entry.getValue())) + "\nOwner: " + owner(entry.getValue().getFirst());
            });
    }

    private static double micros(List<Row> rows) {
        return rows.stream().mapToDouble(Row::micros).sum();
    }

    private static String owner(Row row) {
        return text(row.owner(), "Unclaimed");
    }

    private static String millis(double micros) {
        return number(micros / 1000.0) + " ms/tick";
    }

    private static String number(double value) {
        return String.format(Locale.ROOT, "%.2f", value);
    }

    private static JsonObject field(String name, String value, boolean inline) {
        JsonObject field = new JsonObject();
        field.addProperty("name", name);
        field.addProperty("value", value);
        field.addProperty("inline", inline);
        return field;
    }

    private static String text(String value, String fallback) {
        if (value == null || value.isBlank()) {
            return fallback;
        }
        String line = value.strip().replaceAll("[\\s\\p{Cntrl}]+", " ");
        return clip(line, MAX_TEXT).replaceAll("\\p{Punct}", "\\\\$0");
    }

    private static String clip(String value, int max) {
        if (value.length() <= max) {
            return value;
        }
        int end = Character.isHighSurrogate(value.charAt(max - 1)) ? max - 1 : max;
        return value.substring(0, end);
    }
}
