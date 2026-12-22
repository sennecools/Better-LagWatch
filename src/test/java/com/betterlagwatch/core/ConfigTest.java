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
import org.junit.jupiter.params.provider.ValueSource;

class ConfigTest {
    private static final String WEBHOOK = "https://discord.com/api/webhooks/123/abc_DEF-4";

    @TempDir
    Path directory;

    @Test
    void createsDefaultsOnFirstLoad() throws IOException {
        Path file = directory.resolve("config/betterlagwatch.json");

        Config config = Config.load(file);

        assertEquals(new Config("Minecraft Server", "", 45, 10, 8, 300, 5, 120), config);
        assertEquals(8, JsonParser.parseString(Files.readString(file)).getAsJsonObject().size());
        assertEquals(config, Config.load(file));
        try (var files = Files.list(file.getParent())) {
            assertEquals(List.of(file), files.toList());
        }
    }

    @Test
    void readsEveryField() throws IOException {
        Path file = directory.resolve("betterlagwatch.json");
        Files.writeString(file, """
                {"serverName": " ATM10 ", "webhookUrl": "%s", "thresholdMs": 47.5, "sustainedSeconds": 11,
                 "autoSeconds": 12, "alertCooldownSeconds": 13, "scanSeconds": 14, "scanCooldownSeconds": 15}
                """.formatted(WEBHOOK));

        assertEquals(new Config("ATM10", WEBHOOK, 47.5, 11, 12, 13, 14, 15), Config.load(file));
    }

    @Test
    void missingFieldsUseDefaults() {
        assertEquals(new Config("Minecraft Server", "", 45, 10, 8, 300, 9, 120), Config.parse("{\"scanSeconds\": 9}"));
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
        assertEquals("", Config.parse("{\"webhookUrl\": \"" + url + "\"}").webhookUrl());
    }

    @Test
    void acceptsVersionedWebhook() {
        String url = "https://canary.discord.com/api/v10/webhooks/123/abc";
        assertFalse(Config.parse("{\"webhookUrl\": \"" + url + "\"}").webhookUrl().isEmpty());
    }

    private static String allNumbers(String value) {
        return """
                {"thresholdMs": %1$s, "sustainedSeconds": %1$s, "autoSeconds": %1$s,
                 "alertCooldownSeconds": %1$s, "scanSeconds": %1$s, "scanCooldownSeconds": %1$s}
                """.formatted(value);
    }
}
