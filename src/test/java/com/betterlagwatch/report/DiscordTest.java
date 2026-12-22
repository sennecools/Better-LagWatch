package com.betterlagwatch.report;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.betterlagwatch.core.Config;
import com.betterlagwatch.profiler.Report;
import com.betterlagwatch.profiler.Row;
import com.betterlagwatch.profiler.Spot;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.util.Collections;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class DiscordTest {
    private static final String DIM = "minecraft:overworld";

    private static Row row(String kind, String name, String owner, int x, int z, double micros) {
        return new Row(new Spot(DIM, x, 64, z), kind, name, "create", "", owner, micros, 1);
    }

    private static Report report(List<Row> rows) {
        return new Report(0, "auto", 200, 72.456, 13.8, 0, 0, rows);
    }

    private static JsonArray fields(JsonObject payload) {
        return embed(payload).getAsJsonArray("fields");
    }

    private static JsonObject embed(JsonObject payload) {
        return payload.getAsJsonArray("embeds").get(0).getAsJsonObject();
    }

    private static String value(JsonArray fields, int index) {
        return fields.get(index).getAsJsonObject().get("value").getAsString();
    }

    @Test
    void containsServerStatsOwnersAndTeleports() {
        Row press = row("create_block", "Press", "Team Red", -1, 20, 9000);
        Row drill = row("block", "Drill", "", 100, 100, 1500);
        JsonObject payload = Discord.payload(report(List.of(press, drill)), "Survival");
        JsonArray fields = fields(payload);

        assertEquals("1970-01-01T00:00:00Z", embed(payload).get("timestamp").getAsString());
        assertEquals(6, fields.size());
        assertEquals("Survival", value(fields, 0));
        assertEquals("13.80", value(fields, 1));
        assertEquals("72.46", value(fields, 2));
        assertEquals("minecraft\\:overworld [-1, 1] - 9.00 ms/tick\nOwner: Team Red", value(fields, 3));
        assertEquals("#1 - 9.00 ms/tick", fields.get(4).getAsJsonObject().get("name").getAsString());
        assertEquals("**Press** (create)\nOwner: Team Red\n```\n/lagwatch tp minecraft:overworld -1 64 20\n```", value(fields, 4));
        assertTrue(value(fields, 5).contains("Owner: Unclaimed"));
    }

    @Test
    void topChunkSumsRowsWithoutCountingGridsTwice() {
        List<Row> rows = List.of(
            row("ae2_grid", "Grid", "A", 0, 0, 5000),
            row("block", "Single", "B", 32, 32, 4000),
            row("ae2_node", "Node 1", "C", 64, 64, 2500),
            row("ae2_node", "Node 2", "C", 79, 79, 2500));
        String chunk = value(fields(Discord.payload(report(rows), "S")), 3);
        assertEquals("minecraft\\:overworld [4, 4] - 5.00 ms/tick\nOwner: C", chunk);
    }

    @Test
    void staysWithinDiscordLimits() {
        String huge = "*".repeat(5000);
        Row row = new Row(new Spot("d".repeat(5000), 0, 0, 0), "block", huge, huge, "", huge, 1, 1);
        JsonObject payload = Discord.payload(report(Collections.nCopies(50, row)), huge);
        JsonArray fields = fields(payload);
        int total = embed(payload).get("title").getAsString().length();
        for (int i = 0; i < fields.size(); i++) {
            int name = fields.get(i).getAsJsonObject().get("name").getAsString().length();
            assertTrue(name <= 256 && value(fields, i).length() <= 1024);
            total += name + value(fields, i).length();
        }
        assertEquals(4 + Discord.TOP, fields.size());
        assertTrue(total <= 6000, "embed total " + total);
    }

    @Test
    void escapesPlayerTextAndDisablesMentions() {
        Row row = row("block", "[x](https://evil.test)", "@everyone\n<@1>", 0, 0, 1);
        JsonObject payload = Discord.payload(report(List.of(row)), "S");
        String value = value(fields(payload), 4);
        assertTrue(value.contains("\\[x\\]\\(https\\:\\/\\/evil\\.test\\)"));
        assertTrue(value.contains("Owner: \\@everyone \\<\\@1\\>"));
        assertTrue(payload.getAsJsonObject("allowed_mentions").getAsJsonArray("parse").isEmpty());
    }

    @Test
    void clippingKeepsSurrogatePairsWhole() {
        String server = value(fields(Discord.payload(report(List.of()), "a".repeat(99) + "\uD83D\uDE00")), 0);
        assertEquals("a".repeat(99), server);
    }

    @Test
    void emptyReportStillHasStats() {
        assertEquals(3, fields(Discord.payload(report(List.of()), null)).size());
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "   "})
    void blankWebhookIsDisabled(String url) {
        Config config = new Config("S", url, 50, 10, 10, 600, 10, 60);
        assertDoesNotThrow(() -> Discord.send(report(List.of()), config));
    }
}
