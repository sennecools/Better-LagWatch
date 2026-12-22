package com.betterlagwatch.report;

import com.betterlagwatch.core.Config;
import com.betterlagwatch.profiler.Report;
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
import java.util.List;
import java.util.Locale;
import java.util.function.ToIntFunction;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.slf4j.Logger;

public final class Discord {
    static final int TOP = 3;
    static final double SEVERE_MSPT = 100.0;
    static final int AMBER = 0xF39C12;
    static final int RED = 0xE74C3C;
    private static final int MAX_TEXT = 100;
    private static final int MAX_COMMAND = 256;
    private static final Pattern ROLE_MENTION = Pattern.compile("<@&(\\d+)>");
    private static final Duration TIMEOUT = Duration.ofSeconds(10);
    private static final Logger LOGGER = LogUtils.getLogger();

    private Discord() {
    }

    /** Sends an automatic alert without a viewer link; blocks like the full variant. */
    public static void send(Report report, Config config) {
        send(report, config, "", false);
    }

    /** Blocks until Discord answers or times out, so never call it from the server thread; the report may be null for a test. */
    public static boolean send(Report report, Config config, String viewerUrl, boolean test) {
        String url = config.webhookUrl();
        if (url.isBlank()) {
            return false;
        }
        JsonObject payload = payload(report, config.serverName(), config.discordAlertMention(), viewerUrl, test);
        HttpRequest request = HttpRequest.newBuilder(URI.create(url))
            .timeout(TIMEOUT)
            .header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString(payload.toString()))
            .build();
        try (HttpClient client = HttpClient.newBuilder().connectTimeout(TIMEOUT).build()) {
            int status = client.send(request, HttpResponse.BodyHandlers.discarding()).statusCode();
            if (status / 100 == 2) {
                return true;
            }
            LOGGER.warn("Lag alert rejected by Discord: HTTP {}", status);
        } catch (IOException e) {
            // Only the type: exception messages can carry the secret webhook URL.
            LOGGER.warn("Lag alert not sent: {}", e.getClass().getSimpleName());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            LOGGER.warn("Lag alert not sent: interrupted");
        }
        return false;
    }

    static JsonObject payload(Report report, String serverName, String mention, String viewerUrl, boolean test) {
        boolean severe = report != null && report.mspt() >= SEVERE_MSPT;
        JsonObject payload = new JsonObject();
        JsonObject allowedMentions = new JsonObject();
        allowedMentions.add("parse", new JsonArray());
        if (severe && !test && "auto".equals(report.scope())) {
            Matcher role = ROLE_MENTION.matcher(mention == null ? "" : mention.strip());
            if (role.matches()) {
                payload.addProperty("content", role.group());
                JsonArray roles = new JsonArray();
                roles.add(role.group(1));
                allowedMentions.add("roles", roles);
            }
        }
        payload.add("allowed_mentions", allowedMentions);
        JsonArray embeds = new JsonArray();
        embeds.add(embed(report, serverName, viewerUrl, test, severe));
        payload.add("embeds", embeds);
        return payload;
    }

    private static JsonObject embed(Report report, String serverName, String viewerUrl, boolean test, boolean severe) {
        JsonObject embed = new JsonObject();
        embed.addProperty("title", (test ? "[TEST] " : "") + "⚠️ Lag Alert — " + text(serverName, "Unnamed"));
        embed.addProperty("color", severe ? RED : AMBER);
        Instant time = report == null ? Instant.now() : Instant.ofEpochMilli(report.timestamp());
        embed.addProperty("timestamp", time.toString());

        StringBuilder description = new StringBuilder();
        if (test) {
            description.append("**This is a test alert, not a real lag warning.**\n");
        }
        if (report != null) {
            List<Diagnostics.Finding> causes = Diagnostics.findings(report).stream()
                .filter(finding -> finding.impactUs() > 0 && !finding.tp().isBlank())
                .limit(TOP)
                .toList();
            description.append("Severity: **").append(severe ? "Severe" : "Warning").append("**\n");
            if (causes.isEmpty()) {
                description.append("No single measured cause stands out.\n");
            }
            embed.add("fields", fields(report, causes));
        }
        if (viewerUrl != null && !viewerUrl.isBlank()) {
            embed.addProperty("url", viewerUrl.strip());
            description.append("[Open the full lag report](<").append(viewerUrl.strip()).append(">)");
        }
        embed.addProperty("description", description.toString().strip());
        return embed;
    }

    private static JsonArray fields(Report report, List<Diagnostics.Finding> causes) {
        JsonArray fields = new JsonArray();
        fields.add(field("TPS", number(report.tps()), true));
        fields.add(field("MSPT", number(report.mspt()), true));
        fields.add(field("Loaded chunks", peak(report, Report.Point::chunks), true));
        fields.add(field("Entities", peak(report, Report.Point::entities), true));
        for (int i = 0; i < causes.size(); i++) {
            Diagnostics.Finding cause = causes.get(i);
            String name = (i + 1) + ". " + text(cause.simpleName(), "Unknown") + " — " + number(cause.impactUs() / 1000.0) + " ms/t";
            String value = "**Owner/team:** " + text(cause.owner(), "Unclaimed")
                + "\n**Why:** " + text(cause.simpleWhy(), "Unknown")
                + "\n**Fix:** " + text(cause.simpleFix(), "Unknown")
                + "\n```\n" + clip(cause.tp(), MAX_COMMAND) + "\n```";
            fields.add(field(name, value, false));
        }
        return fields;
    }

    private static String peak(Report report, ToIntFunction<Report.Point> count) {
        return report.timeline().isEmpty() ? "Unknown"
            : String.format(Locale.ROOT, "%,d", report.timeline().stream().mapToInt(count).max().orElseThrow());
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
