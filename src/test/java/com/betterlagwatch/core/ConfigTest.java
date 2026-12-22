package com.betterlagwatch.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonParser;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

class ConfigTest {
    private static final String WEBHOOK = "https://discord.com/api/webhooks/123/abc_DEF-4";
    private static final String ROLE_ID = "123456789012345678";

    @TempDir
    Path directory;

    @Test
    void createsDefaultsOnFirstLoad() throws IOException {
        Path file = directory.resolve("config/betterlagwatch.json");

        Config config = Config.load(file);

        assertEquals(new Config("Minecraft Server", "", 45, 10, 8, 300, 5, 120, 60, 20,
                new Config.WebUi(true, "127.0.0.1", 8790, "")), config);
        assertEquals(13, JsonParser.parseString(Files.readString(file)).getAsJsonObject().size());
        assertEquals(config, Config.load(file));
        assertEquals("", config.discordAlertMention());
        assertEquals(15, config.discordAlertCooldownMinutes());
        try (var files = Files.list(file.getParent())) {
            assertEquals(List.of(file), files.toList());
        }
    }

    @Test
    void readsEveryField() throws IOException {
        Path file = directory.resolve("betterlagwatch.json");
        Files.writeString(file, """
                {"serverName": " ATM10 ", "discordWebhookUrl": "%s", "discordAlertMention": " <@&%s> ",
                 "discordAlertCooldownMinutes": 18, "thresholdMs": 47.5, "sustainedSeconds": 11,
                 "autoSeconds": 12, "alertCooldownSeconds": 13, "scanSeconds": 14, "scanCooldownSeconds": 15,
                 "startupGraceSeconds": 16, "autoMinTicks": 17,
                 "webUi": {"enabled": false, "bindHost": " 0.0.0.0 ", "port": 9000,
                           "publicBaseUrl": "https://lag.example.com/watch/",
                           "publicViewerUrl": "https://view.example.com/", "uploadToken": " s3cret ",
                           "uploadUrl": "https://up.example.com/api/upload/?server=1"}}
                """.formatted(WEBHOOK, ROLE_ID));

        assertEquals(new Config("ATM10", WEBHOOK, "<@&" + ROLE_ID + ">", 18, 47.5, 11, 12, 13, 14, 15, 16, 17,
                new Config.WebUi(false, "0.0.0.0", 9000, "https://lag.example.com/watch", "https://view.example.com",
                        "https://up.example.com/api/upload/?server=1", "s3cret")), Config.load(file));
    }

    @Test
    void missingFieldsUseDefaults() {
        assertEquals(new Config("Minecraft Server", "", 45, 10, 8, 300, 9, 120), Config.parse("{\"scanSeconds\": 9}"));
    }

    @Test
    void configFromBeforeStartupGraceKeepsItsValuesAndGetsNewDefaults() {
        Config config = Config.parse(allNumbers("30"));

        assertEquals(new Config("Minecraft Server", "", 30, 30, 30, 30, 30, 30), config);
        assertEquals(60, config.startupGraceSeconds());
        assertEquals(20, config.autoMinTicks());
    }

    @ParameterizedTest
    @CsvSource({"-1, 0, 1", "0, 0, 1", "1200, 1200, 1200", "3601, 3600, 1200", "7.5, 60, 20", "null, 60, 20"})
    void boundsStartupGraceAndAutoMinTicks(String value, int graceSeconds, int minTicks) {
        Config config = Config.parse("{\"startupGraceSeconds\": %1$s, \"autoMinTicks\": %1$s}".formatted(value));

        assertEquals(graceSeconds, config.startupGraceSeconds());
        assertEquals(minTicks, config.autoMinTicks());
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "[]", "null", "{\"scanSeconds\":", "{} trailing"})
    void malformedFileUsesDefaultsAndIsPreserved(String content) throws IOException {
        Path file = directory.resolve("betterlagwatch.json");
        Files.writeString(file, content);

        assertEquals(Config.DEFAULTS, Config.load(file));
        assertEquals(content, Files.readString(file));
    }

    @Test
    void unreadablePathUsesDefaults() {
        assertEquals(Config.DEFAULTS, Config.load(directory));
        assertTrue(Files.isDirectory(directory));
    }

    @Test
    void clampsNumbersToLowerBounds() {
        assertEquals(new Config("Minecraft Server", "", 1, 1, 1, 0, 1, 0), Config.parse(allNumbers("-1e999")));
    }

    @Test
    void clampsNumbersToUpperBounds() {
        assertEquals(new Config("Minecraft Server", "", 10_000, 3_600, 60, 86_400, 60, 86_400),
                Config.parse(allNumbers("1e999")));
    }

    @ParameterizedTest
    @ValueSource(strings = {"null", "true", "\"7\"", "NaN", "[7]", "{}"})
    void wronglyTypedNumbersUseDefaults(String value) {
        assertEquals(Config.DEFAULTS, Config.parse(allNumbers(value)));
    }

    @Test
    void fractionalSecondsUseDefault() {
        assertEquals(5, Config.parse("{\"scanSeconds\": 7.5}").scanSeconds());
    }

    @ParameterizedTest
    @ValueSource(strings = {"\"\"", "\"  \"", "\"a\\nb\"", "7", "null"})
    void invalidServerNameUsesDefault(String value) {
        assertEquals("Minecraft Server", Config.parse("{\"serverName\": " + value + "}").serverName());
    }

    @Test
    void overlongServerNameUsesDefault() {
        assertEquals("Minecraft Server", Config.parse("{\"serverName\": \"" + "a".repeat(101) + "\"}").serverName());
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "http://discord.com/api/webhooks/123/abc",
        "https://example.com/api/webhooks/123/abc",
        "https://discord.com.example.com/api/webhooks/123/abc",
        "https://discord.com@example.com/api/webhooks/123/abc",
        "https://discord.com:8443/api/webhooks/123/abc",
        "https://discord.com/api/users/123",
        "mailto:someone",
        "not a url"
    })
    void rejectsUnsafeWebhook(String url) {
        assertEquals("", Config.parse("{\"webhookUrl\": \"" + url + "\"}").discordWebhookUrl());
        assertEquals("", Config.parse("{\"discordWebhookUrl\": \"" + url + "\"}").discordWebhookUrl());
    }

    @Test
    void legacyWebhookKeyAndAccessorStillWork() {
        Config config = Config.parse("{\"webhookUrl\": \"" + WEBHOOK + "\"}");

        assertEquals(WEBHOOK, config.discordWebhookUrl());
        assertEquals(WEBHOOK, config.webhookUrl());
    }

    @ParameterizedTest
    @CsvSource({WEBHOOK + "9, " + WEBHOOK + "9", "'', ''", "not a url, ''"})
    void discordWebhookKeyWinsOverLegacyKey(String url, String expected) {
        String json = "{\"webhookUrl\": \"" + WEBHOOK + "\", \"discordWebhookUrl\": \"" + url + "\"}";

        assertEquals(expected, Config.parse(json).discordWebhookUrl());
    }

    @ParameterizedTest
    @ValueSource(strings = {ROLE_ID, "<@&" + ROLE_ID + ">", "  " + ROLE_ID + " "})
    void normalizesRoleMention(String mention) {
        assertEquals("<@&" + ROLE_ID + ">", mention("\"" + mention + "\""));
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "null", "123456789012345678", "\"\"", "\"@everyone\"", "\"@here\"", "\"<@123456789012345678>\"",
        "\"<@&123456789012345678\"", "\"123456789012345678>\"", "\"<@&123>\"",
        "\"<@&123456789012345678> @everyone\""
    })
    void rejectsAnythingButOneRoleMention(String value) {
        assertEquals("", mention(value));
    }

    @ParameterizedTest
    @CsvSource({"-1, 0", "0, 0", "30, 30", "1441, 1440", "7.5, 15", "null, 15"})
    void boundsDiscordAlertCooldown(String value, int expected) {
        assertEquals(expected,
                Config.parse("{\"discordAlertCooldownMinutes\": " + value + "}").discordAlertCooldownMinutes());
    }

    @Test
    void olderConstructorsUseDiscordDefaults() {
        Config.WebUi webUi = new Config.WebUi(false, "0.0.0.0", 9000, "", "https://view.example.com",
                "https://up.example.com/upload", "s3cret");

        assertEquals(new Config("S", WEBHOOK, "", 15, 45, 10, 8, 300, 5, 120, 60, 20, webUi),
                new Config("S", WEBHOOK, 45, 10, 8, 300, 5, 120, 60, 20, webUi));
        assertEquals(new Config("S", WEBHOOK, "", 15, 45, 10, 8, 300, 5, 120, 60, 20, Config.WebUi.DEFAULTS),
                new Config("S", WEBHOOK, 45, 10, 8, 300, 5, 120));
    }

    @Test
    void acceptsVersionedWebhook() {
        String url = "https://canary.discord.com/api/v10/webhooks/123/abc";
        assertFalse(Config.parse("{\"webhookUrl\": \"" + url + "\"}").webhookUrl().isEmpty());
    }

    @Test
    void missingWebUiFieldsUseDefaults() {
        assertEquals(new Config.WebUi(true, "127.0.0.1", 9000, ""), webUi("{\"port\": 9000}"));
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "null", "true", "7", "\"on\"", "[]", "{}",
        "{\"enabled\": \"false\", \"bindHost\": 7, \"port\": \"9000\", \"publicBaseUrl\": null}",
        "{\"publicViewerUrl\": null, \"uploadUrl\": 7, \"uploadToken\": []}"
    })
    void wronglyTypedWebUiUsesDefaults(String value) {
        assertEquals(Config.WebUi.DEFAULTS, webUi(value));
    }

    @ParameterizedTest
    @CsvSource({"-1, 1", "0, 1", "65535, 65535", "65536, 65535", "80.5, 8790"})
    void boundsWebUiPort(String value, int expected) {
        assertEquals(expected, webUi("{\"port\": " + value + "}").port());
    }

    @ParameterizedTest
    @ValueSource(strings = {"localhost", "lag.example.com", "192.168.1.5", "0.0.0.0", "::", "::1", "[::1]"})
    void acceptsBindHost(String host) {
        assertEquals(host, webUi("{\"bindHost\": \"" + host + "\"}").bindHost());
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "", "  ", "localhost:80", "http://localhost", "user@localhost", "localhost/x", "a b", "999.0.0.1"
    })
    void invalidBindHostUsesDefault(String host) {
        assertEquals("127.0.0.1", webUi("{\"bindHost\": \"" + host + "\"}").bindHost());
    }

    @ParameterizedTest
    @CsvSource({
        "https://lag.example.com, https://lag.example.com",
        "http://192.168.1.5:8790/, http://192.168.1.5:8790",
        "https://example.com/lag//, https://example.com/lag"
    })
    void acceptsPublicBaseUrlWithoutTrailingSlash(String url, String expected) {
        assertEquals(expected, webUi("{\"publicBaseUrl\": \"" + url + "\"}").publicBaseUrl());
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "lag.example.com",
        "ftp://example.com",
        "javascript:alert(1)",
        "https://",
        "https://user:pass@example.com",
        "https://example.com:0",
        "https://example.com:65536",
        "https://example.com?a=b",
        "https://example.com#top",
        "not a url"
    })
    void rejectsInvalidPublicUrls(String url) {
        assertEquals("", webUi("{\"publicBaseUrl\": \"" + url + "\"}").publicBaseUrl());
        assertEquals("", webUi("{\"publicViewerUrl\": \"" + url + "\"}").publicViewerUrl());
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "example.com/upload", "ftp://example.com/upload", "https://user:pass@example.com/upload",
        "https://example.com:0/upload", "https://example.com/upload#top", "not a url"
    })
    void rejectsInvalidUploadUrl(String url) {
        assertEquals("", webUi("{\"uploadUrl\": \"" + url + "\"}").uploadUrl());
    }

    @ParameterizedTest
    @ValueSource(strings = {"two words", "line\\nbreak", "caf\u00e9"})
    void rejectsTokensThatCannotBeAHeaderValue(String token) {
        assertEquals("", webUi("{\"uploadToken\": \"" + token + "\"}").uploadToken());
    }

    @Test
    void uploadsNeedBothUrls() {
        String viewer = "\"publicViewerUrl\": \"https://view.example.com\"";
        String upload = "\"uploadUrl\": \"https://up.example.com/upload\"";

        assertTrue(webUi("{" + viewer + ", " + upload + "}").uploads());
        assertFalse(webUi("{" + viewer + "}").uploads());
        assertFalse(webUi("{" + upload + "}").uploads());
        assertFalse(Config.WebUi.DEFAULTS.uploads());
    }

    private static String mention(String value) {
        return Config.parse("{\"discordAlertMention\": " + value + "}").discordAlertMention();
    }

    private static Config.WebUi webUi(String value) {
        return Config.parse("{\"webUi\": " + value + "}").webUi();
    }

    private static String allNumbers(String value) {
        return """
                {"thresholdMs": %1$s, "sustainedSeconds": %1$s, "autoSeconds": %1$s,
                 "alertCooldownSeconds": %1$s, "scanSeconds": %1$s, "scanCooldownSeconds": %1$s}
                """.formatted(value);
    }
}
