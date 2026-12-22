package com.betterlagwatch.report;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.betterlagwatch.core.Config;
import com.betterlagwatch.profiler.Report;
import com.betterlagwatch.profiler.Row;
import com.betterlagwatch.profiler.Spot;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.util.List;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

class DiscordTest {
    private static final String DIM = "minecraft:overworld";
    private static final String ROLE = "<@&123456789012345678>";
    private static final String VIEWER = "https://viewer.test/r/abc";
    private static final int STATS = 4;

    private static Row row(String name, String mod, String owner, int x, double micros) {
        return new Row(new Spot(DIM, x, 64, 20), "block", name, mod, "", owner, micros, 1);
    }

    private static Report report(String scope, double mspt, List<Row> rows) {
        return new Report(0, scope, 200, mspt, 13.8, 0, 0, rows,
            List.of(new Report.Point(mspt, 13.8, 900, 1_200), new Report.Point(mspt, 13.8, 1_500, 1_100)));
    }

    private static Report auto(double mspt, Row... rows) {
        return report("auto", mspt, List.of(rows));
    }

    private static JsonObject payload(Report report) {
        return Discord.payload(report, "Survival", "", "", false);
    }

    private static JsonObject embed(JsonObject payload) {
        return payload.getAsJsonArray("embeds").get(0).getAsJsonObject();
    }

    private static JsonArray fields(JsonObject payload) {
        return embed(payload).getAsJsonArray("fields");
    }

    private static String name(JsonArray fields, int index) {
        return fields.get(index).getAsJsonObject().get("name").getAsString();
    }

    private static String value(JsonArray fields, int index) {
        return fields.get(index).getAsJsonObject().get("value").getAsString();
    }

    private static void assertNoPing(JsonObject payload) {
        assertFalse(payload.has("content"));
        JsonObject allowed = payload.getAsJsonObject("allowed_mentions");
        assertTrue(allowed.getAsJsonArray("parse").isEmpty());
        assertFalse(allowed.has("roles"));
    }

    @Test
    void showsServerStatsAndPeakCounts() {
        JsonObject payload = payload(auto(72.456));
        JsonArray fields = fields(payload);

        assertEquals("⚠️ Lag Alert — Survival", embed(payload).get("title").getAsString());
        assertEquals("1970-01-01T00:00:00Z", embed(payload).get("timestamp").getAsString());
        assertTrue(embed(payload).get("description").getAsString().contains("No single measured cause"));
        assertEquals(STATS, fields.size());
        assertEquals(List.of("TPS", "MSPT", "Loaded chunks", "Entities"), IntStream.range(0, STATS).mapToObj(i -> name(fields, i)).toList());
        assertEquals(List.of("13.80", "72.46", "1,200", "1,500"), IntStream.range(0, STATS).mapToObj(i -> value(fields, i)).toList());
    }

    @Test
    void missingTimelineAndServerNameStaySendable() {
        JsonObject payload = Discord.payload(new Report(0, "auto", 200, 60, 16, 0, 0, List.of()), null, null, null, false);
        assertEquals("⚠️ Lag Alert — Unnamed", embed(payload).get("title").getAsString());
        assertEquals("Unknown", value(fields(payload), 2));
        assertEquals("Unknown", value(fields(payload), 3));
        assertFalse(embed(payload).has("url"));
    }

    @Test
    void listsTheThreeMostExpensiveCausesWithAdviceAndCommand() {
        Report report = auto(80, row("create:press", "create", "Team Red", -1, 9000), row("mekanism:pump", "mekanism", "", 100, 4000),
            row("botanypots:pot", "botanypots", "Blue", 200, 3000), row("pipez:pipe", "pipez", "Green", 300, 2000));
        JsonArray fields = fields(payload(report));
        Diagnostics.Finding first = Diagnostics.findings(report).getFirst();

        assertEquals(STATS + 3, fields.size());
        assertTrue(name(fields, STATS).startsWith("1. ") && name(fields, STATS).endsWith(" — 9.00 ms/t"), name(fields, STATS));
        String value = value(fields, STATS);
        assertTrue(value.contains("**Owner/team:** Team Red\n**Why:** "), value);
        assertTrue(value.replace("\\", "").contains("**Fix:** " + first.simpleFix()), value);
        assertTrue(value.endsWith("```\n/lagwatch tp minecraft:overworld -1 64 20\n```"), value);
        assertTrue(value(fields, STATS + 1).contains("Unclaimed"));
    }

    @Test
    void leavesOutCausesWithoutMeasuredCost() {
        Report report = new Report(0, "auto", 200, 80, 12, 0, 0, List.of(), List.of(new Report.Point(80, 12, 50_000, 50_000)));
        assertFalse(Diagnostics.findings(report).isEmpty());
        assertEquals(STATS, fields(payload(report)).size());
    }

    @Test
    void severeAutomaticLagIsRedAndPingsOnlyTheRole() {
        JsonObject payload = Discord.payload(auto(Discord.SEVERE_MSPT), "S", ROLE, "", false);
        assertEquals(Discord.RED, embed(payload).get("color").getAsInt());
        assertEquals(ROLE, payload.get("content").getAsString());
        JsonObject allowed = payload.getAsJsonObject("allowed_mentions");
        assertTrue(allowed.getAsJsonArray("parse").isEmpty());
        assertEquals("[\"123456789012345678\"]", allowed.getAsJsonArray("roles").toString());
    }

    @Test
    void milderLagIsAmberWithoutPing() {
        JsonObject payload = Discord.payload(auto(99.9), "S", ROLE, "", false);
        assertEquals(Discord.AMBER, embed(payload).get("color").getAsInt());
        assertNoPing(payload);
    }

    @Test
    void manualScansNeverPing() {
        assertNoPing(Discord.payload(report("world", 500, List.of()), "S", ROLE, "", false));
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", " ", "@everyone", "@here", "<@123>", "<@!123>", "123", "<@&123> @everyone", "<@&>", "<@&abc>"})
    void onlyASingleRoleMentionIsAccepted(String mention) {
        assertNoPing(Discord.payload(auto(500), "S", mention, "", false));
    }

    @Test
    void testAlertsAreLabelledAndNeverPing() {
        for (Report report : new Report[] {null, auto(500, row("create:press", "create", "A", 0, 9000))}) {
            JsonObject payload = Discord.payload(report, "Survival", ROLE, VIEWER, true);
            assertEquals("[TEST] ⚠️ Lag Alert — Survival", embed(payload).get("title").getAsString());
            assertTrue(embed(payload).get("description").getAsString().contains("test alert"));
            assertNoPing(payload);
        }
    }

    @Test
    void linksTheViewer() {
        JsonObject embed = embed(Discord.payload(auto(60), "S", "", VIEWER, false));
        assertEquals(VIEWER, embed.get("url").getAsString());
        assertTrue(embed.get("description").getAsString().contains("](<" + VIEWER + ">)"));
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", "  "})
    void blankViewerHasNoLink(String url) {
        JsonObject embed = embed(Discord.payload(auto(60), "S", "", url, false));
        assertFalse(embed.has("url"));
        assertFalse(embed.get("description").getAsString().contains("]("));
    }

    @Test
    void escapesPlayerText() {
        String value = value(fields(payload(auto(80, row("create:press", "create", "@everyone\n<@1> [x](https://evil.test)", 0, 9000)))), STATS);
        assertTrue(value.contains("\\@everyone \\<\\@1\\> \\[x\\]\\(https\\:\\/\\/evil\\.test\\)"), value);
    }

    @Test
    void staysWithinDiscordLimits() {
        String huge = "*".repeat(5000);
        Row[] rows = IntStream.range(0, 10)
            .mapToObj(i -> new Row(new Spot("d".repeat(5000), i * 100, 0, 0), "block", huge + i, huge + i, "", huge, 9000, 1))
            .toArray(Row[]::new);
        JsonObject payload = Discord.payload(auto(500, rows), huge, ROLE, VIEWER, true);
        JsonArray fields = fields(payload);
        String title = embed(payload).get("title").getAsString();
        int total = title.length() + embed(payload).get("description").getAsString().length();
        for (int i = 0; i < fields.size(); i++) {
            assertTrue(name(fields, i).length() <= 256 && value(fields, i).length() <= 1024);
            total += name(fields, i).length() + value(fields, i).length();
        }
        assertEquals(STATS + Discord.TOP, fields.size());
        assertTrue(title.length() <= 256, "title " + title.length());
        assertTrue(total <= 6000, "embed total " + total);
    }

    @Test
    void clippingKeepsSurrogatePairsWhole() {
        JsonObject payload = Discord.payload(auto(60), "a".repeat(99) + "\uD83D\uDE00", "", "", false);
        assertEquals("⚠️ Lag Alert — " + "a".repeat(99), embed(payload).get("title").getAsString());
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "   "})
    void blankWebhookIsDisabled(String url) {
        Config config = new Config("S", url, 50, 10, 10, 600, 10, 60);
        assertFalse(Discord.send(null, config, VIEWER, true));
        assertDoesNotThrow(() -> Discord.send(auto(60), config));
    }
}
