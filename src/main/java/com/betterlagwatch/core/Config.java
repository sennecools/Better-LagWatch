package com.betterlagwatch.core;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.net.URI;
import java.net.URISyntaxException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;
import net.neoforged.fml.loading.FMLPaths;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public record Config(
        String serverName,
        String discordWebhookUrl,
        String discordAlertMention,
        int discordAlertCooldownMinutes,
        double thresholdMs,
        int sustainedSeconds,
        int autoSeconds,
        int alertCooldownSeconds,
        int scanSeconds,
        int scanCooldownSeconds,
        int startupGraceSeconds,
        int autoMinTicks,
        WebUi webUi) {
    static final Config DEFAULTS = new Config(
            "Minecraft Server", "", "", 15, 45, 10, 8, 300, 5, 120, 60, 20, WebUi.DEFAULTS);

    private static final Logger LOGGER = LoggerFactory.getLogger("BetterLagWatch");
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();
    private static final String FILE_NAME = "betterlagwatch.json";
    private static final int MAX_NAME_LENGTH = 100;
    private static final int MAX_COOLDOWN_SECONDS = 86_400;
    private static final int MAX_COOLDOWN_MINUTES = MAX_COOLDOWN_SECONDS / 60;
    private static final int MAX_PORT = 65_535;
    private static final Pattern ROLE = Pattern.compile("\\d{17,20}|<@&\\d{17,20}>");
    private static final Set<String> WEBHOOK_HOSTS =
            Set.of("discord.com", "canary.discord.com", "ptb.discord.com", "discordapp.com");

    public record WebUi(boolean enabled, String bindHost, int port, String publicBaseUrl,
            String publicViewerUrl, String uploadUrl, String uploadToken) {
        static final WebUi DEFAULTS = new WebUi(true, "127.0.0.1", 8790, "");

        public WebUi(boolean enabled, String bindHost, int port, String publicBaseUrl) {
            this(enabled, bindHost, port, publicBaseUrl, "", "", "");
        }

        /** Without a viewer there would be no link to share, so an upload needs both URLs. */
        public boolean uploads() {
            return !uploadUrl.isEmpty() && !publicViewerUrl.isEmpty();
        }
    }

    public Config(
            String serverName,
            String discordWebhookUrl,
            double thresholdMs,
            int sustainedSeconds,
            int autoSeconds,
            int alertCooldownSeconds,
            int scanSeconds,
            int scanCooldownSeconds,
            int startupGraceSeconds,
            int autoMinTicks,
            WebUi webUi) {
        this(serverName, discordWebhookUrl, DEFAULTS.discordAlertMention, DEFAULTS.discordAlertCooldownMinutes,
                thresholdMs, sustainedSeconds, autoSeconds, alertCooldownSeconds, scanSeconds, scanCooldownSeconds,
                startupGraceSeconds, autoMinTicks, webUi);
    }

    public Config(
            String serverName,
            String discordWebhookUrl,
            double thresholdMs,
            int sustainedSeconds,
            int autoSeconds,
            int alertCooldownSeconds,
            int scanSeconds,
            int scanCooldownSeconds) {
        this(serverName, discordWebhookUrl, thresholdMs, sustainedSeconds, autoSeconds, alertCooldownSeconds,
                scanSeconds, scanCooldownSeconds, DEFAULTS.startupGraceSeconds, DEFAULTS.autoMinTicks, WebUi.DEFAULTS);
    }

    /** Legacy name of {@link #discordWebhookUrl()}. */
    public String webhookUrl() {
        return discordWebhookUrl;
    }

    public static Config load() {
        return load(FMLPaths.CONFIGDIR.get().resolve(FILE_NAME));
    }

    static Config load(Path file) {
        try {
            if (Files.notExists(file)) {
                writeDefaults(file);
                return DEFAULTS;
            }
            return parse(Files.readString(file));
        } catch (IOException e) {
            LOGGER.error("Cannot access {}, using default settings", file, e);
        } catch (JsonParseException e) {
            // The parser message can quote file contents, including the webhook secret.
            LOGGER.error("{} is not a valid JSON object, using default settings; the file was left unchanged", file);
        }
        return DEFAULTS;
    }

    static Config parse(String json) {
        JsonElement root = JsonParser.parseString(json);
        if (!root.isJsonObject()) {
            throw new JsonParseException("Expected a JSON object");
        }
        JsonObject object = root.getAsJsonObject();
        return new Config(
                name(object),
                webhook(object),
                mention(object),
                integer(object, "discordAlertCooldownMinutes", DEFAULTS.discordAlertCooldownMinutes,
                        0, MAX_COOLDOWN_MINUTES),
                number(object, "thresholdMs", DEFAULTS.thresholdMs, 1, 10_000),
                integer(object, "sustainedSeconds", DEFAULTS.sustainedSeconds, 1, 3_600),
                integer(object, "autoSeconds", DEFAULTS.autoSeconds, 1, 60),
                integer(object, "alertCooldownSeconds", DEFAULTS.alertCooldownSeconds, 0, MAX_COOLDOWN_SECONDS),
                integer(object, "scanSeconds", DEFAULTS.scanSeconds, 1, 60),
                integer(object, "scanCooldownSeconds", DEFAULTS.scanCooldownSeconds, 0, MAX_COOLDOWN_SECONDS),
                integer(object, "startupGraceSeconds", DEFAULTS.startupGraceSeconds, 0, 3_600),
                integer(object, "autoMinTicks", DEFAULTS.autoMinTicks, 1, 1_200),
                webUi(object));
    }

    private static void writeDefaults(Path file) throws IOException {
        Path directory = file.toAbsolutePath().getParent();
        Files.createDirectories(directory);
        Path temporary = Files.createTempFile(directory, FILE_NAME, ".tmp");
        try {
            Files.writeString(temporary, GSON.toJson(DEFAULTS) + System.lineSeparator());
            Files.move(temporary, file, StandardCopyOption.ATOMIC_MOVE);
        } finally {
            Files.deleteIfExists(temporary);
        }
    }

    private static String name(JsonObject object) {
        String value = string(object, "serverName", DEFAULTS.serverName);
        if (value.isEmpty() || value.length() > MAX_NAME_LENGTH || value.chars().anyMatch(Character::isISOControl)) {
            LOGGER.warn("Config serverName must be 1 to {} printable characters, using \"{}\"",
                    MAX_NAME_LENGTH, DEFAULTS.serverName);
            return DEFAULTS.serverName;
        }
        return value;
    }

    private static String webhook(JsonObject object) {
        String key = object.has("discordWebhookUrl") ? "discordWebhookUrl" : "webhookUrl";
        String value = string(object, key, DEFAULTS.discordWebhookUrl);
        if (value.isEmpty() || isDiscordWebhook(value)) {
            return value;
        }
        LOGGER.warn("Config {} is not an https Discord webhook URL, webhook alerts are disabled", key);
        return "";
    }

    private static String mention(JsonObject object) {
        String value = string(object, "discordAlertMention", DEFAULTS.discordAlertMention);
        if (value.isEmpty()) {
            return value;
        }
        if (ROLE.matcher(value).matches()) {
            return value.startsWith("<") ? value : "<@&" + value + ">";
        }
        LOGGER.warn("Config discordAlertMention must be a Discord role ID or <@&role ID>, alerts mention nobody");
        return "";
    }

    private static boolean isDiscordWebhook(String value) {
        try {
            URI uri = new URI(value);
            return "https".equalsIgnoreCase(uri.getScheme())
                    && uri.getHost() != null
                    && WEBHOOK_HOSTS.contains(uri.getHost().toLowerCase(Locale.ROOT))
                    && uri.getUserInfo() == null
                    && uri.getPort() == -1
                    && uri.getPath().matches("/api/(v\\d+/)?webhooks/\\d+/[\\w-]+");
        } catch (URISyntaxException e) {
            return false;
        }
    }

    private static WebUi webUi(JsonObject object) {
        JsonElement element = object.get("webUi");
        if (element == null) {
            return WebUi.DEFAULTS;
        }
        if (!element.isJsonObject()) {
            LOGGER.warn("Config webUi must be an object, using the defaults");
            return WebUi.DEFAULTS;
        }
        JsonObject webUi = element.getAsJsonObject();
        WebUi parsed = new WebUi(
                bool(webUi, "enabled", WebUi.DEFAULTS.enabled),
                bindHost(webUi),
                integer(webUi, "port", WebUi.DEFAULTS.port, 1, MAX_PORT),
                baseUrl(webUi, "publicBaseUrl"),
                baseUrl(webUi, "publicViewerUrl"),
                uploadUrl(webUi),
                uploadToken(webUi));
        if (parsed.uploadUrl.isEmpty() != parsed.publicViewerUrl.isEmpty()) {
            LOGGER.warn("Config uploadUrl and publicViewerUrl must both be set, report uploads are disabled");
        }
        return parsed;
    }

    private static String bindHost(JsonObject webUi) {
        String value = string(webUi, "bindHost", WebUi.DEFAULTS.bindHost);
        if (isHost(value)) {
            return value;
        }
        LOGGER.warn("Config bindHost must be a host name or IP address, using {}", WebUi.DEFAULTS.bindHost);
        return WebUi.DEFAULTS.bindHost;
    }

    private static boolean isHost(String value) {
        try {
            String host = new URI("http", null, value, -1, null, null, null).getHost();
            return value.equals(host) || ("[" + value + "]").equals(host);
        } catch (URISyntaxException e) {
            return false;
        }
    }

    private static String baseUrl(JsonObject webUi, String key) {
        String value = string(webUi, key, "");
        if (value.isEmpty() || isHttpUrl(value) && URI.create(value).getRawQuery() == null) {
            return value.replaceFirst("/+$", "");
        }
        LOGGER.warn("Config {} must be an http or https URL without credentials, query or fragment, ignoring it", key);
        return "";
    }

    private static String uploadUrl(JsonObject webUi) {
        String value = string(webUi, "uploadUrl", "");
        if (value.isEmpty() || isHttpUrl(value)) {
            return value;
        }
        LOGGER.warn("Config uploadUrl must be an http or https URL without credentials or fragment, ignoring it");
        return "";
    }

    private static String uploadToken(JsonObject webUi) {
        String value = string(webUi, "uploadToken", "");
        if (value.matches("[\\x21-\\x7e]*")) {
            return value;
        }
        LOGGER.warn("Config uploadToken must be printable ASCII without spaces, ignoring it");
        return "";
    }

    private static boolean isHttpUrl(String value) {
        try {
            URI uri = new URI(value);
            return ("https".equalsIgnoreCase(uri.getScheme()) || "http".equalsIgnoreCase(uri.getScheme()))
                    && uri.getHost() != null
                    && uri.getUserInfo() == null
                    && uri.getPort() != 0
                    && uri.getPort() <= MAX_PORT
                    && uri.getFragment() == null;
        } catch (URISyntaxException e) {
            return false;
        }
    }

    private static boolean bool(JsonObject object, String key, boolean fallback) {
        JsonElement element = object.get(key);
        if (element == null) {
            return fallback;
        }
        if (!element.isJsonPrimitive() || !element.getAsJsonPrimitive().isBoolean()) {
            LOGGER.warn("Config {} must be true or false, using {}", key, fallback);
            return fallback;
        }
        return element.getAsBoolean();
    }

    private static String string(JsonObject object, String key, String fallback) {
        JsonElement element = object.get(key);
        if (element == null) {
            return fallback;
        }
        if (!element.isJsonPrimitive() || !element.getAsJsonPrimitive().isString()) {
            LOGGER.warn("Config {} must be a string, using the default", key);
            return fallback;
        }
        return element.getAsString().strip();
    }

    private static int integer(JsonObject object, String key, int fallback, int min, int max) {
        double value = number(object, key, fallback, min, max);
        if (value != Math.rint(value)) {
            LOGGER.warn("Config {} must be a whole number, using {}", key, fallback);
            return fallback;
        }
        return (int) value;
    }

    private static double number(JsonObject object, String key, double fallback, double min, double max) {
        JsonElement element = object.get(key);
        if (element == null) {
            return fallback;
        }
        if (!element.isJsonPrimitive() || !element.getAsJsonPrimitive().isNumber()) {
            LOGGER.warn("Config {} must be a number, using {}", key, fallback);
            return fallback;
        }
        double value = element.getAsDouble();
        double bounded = Math.clamp(value, min, max);
        if (bounded != value) {
            LOGGER.warn("Config {} must be between {} and {}, using {}", key, min, max, bounded);
        }
        return bounded;
    }
}
