package com.betterlagwatch.web;

import com.betterlagwatch.core.Config;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.io.InputStream;
import java.net.BindException;
import java.net.ConnectException;
import java.net.Socket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class WebServerTest {
    private static final String OLD = "2026-12-20_10-00-00-000-world";
    private static final String NEW = "2026-12-21_10-00-00-250-auto";
    private static final String SECRET = "outside-secret";

    @TempDir
    Path temp;

    private Path world;
    private Path reports;
    private WebServer web;
    private HttpClient client;

    @BeforeEach
    void start() throws IOException {
        world = Files.createDirectory(temp.resolve("world"));
        reports = world.resolve("data/betterlagwatch/reports");
        web = WebServer.start(world, config("127.0.0.1", 0, ""));
        client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    }

    @AfterEach
    void stop() {
        client.close();
        web.close();
    }

    private static Config.WebUi config(String host, int port, String publicBaseUrl) {
        return new Config.WebUi(true, host, port, publicBaseUrl);
    }

    private static String report(String time, String scope) {
        return "{\"note\":\"n\",\"server\":\"s\",\"time\":\"" + time + "\",\"scope\":\"" + scope
                + "\",\"ticks\":100,\"mspt\":51.25,\"tps\":19.5,\"mods\":[]}";
    }

    private void write(String fileName, String content) throws IOException {
        Files.createDirectories(reports);
        Files.writeString(reports.resolve(fileName), content);
    }

    private HttpResponse<String> request(String method, String path) throws IOException, InterruptedException {
        HttpRequest request = HttpRequest.newBuilder(URI.create(web.url()).resolve(path))
                .timeout(Duration.ofSeconds(10))
                .method(method, HttpRequest.BodyPublishers.noBody())
                .build();
        return client.send(request, HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<String> get(String path) throws IOException, InterruptedException {
        return request("GET", path);
    }

    private JsonArray list() throws IOException, InterruptedException {
        HttpResponse<String> response = get("/api/reports");
        assertEquals(200, response.statusCode());
        assertEquals("application/json; charset=utf-8", type(response));
        return JsonParser.parseString(response.body()).getAsJsonArray();
    }

    private String raw(String target) throws IOException {
        URI uri = URI.create(web.url());
        try (Socket socket = new Socket(uri.getHost(), uri.getPort())) {
            socket.setSoTimeout(10_000);
            socket.getOutputStream().write(("GET " + target + " HTTP/1.1\r\nHost: localhost\r\nConnection: close\r\n\r\n")
                    .getBytes(StandardCharsets.ISO_8859_1));
            return new String(socket.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    private static String type(HttpResponse<?> response) {
        return response.headers().firstValue("Content-Type").orElseThrow();
    }

    @Test
    void servesDashboardWithSecurityHeaders() throws Exception {
        HttpResponse<String> response = get("/");

        assertEquals(200, response.statusCode());
        assertEquals("text/html; charset=utf-8", type(response));
        try (InputStream index = WebServer.class.getResourceAsStream("/web/index.html")) {
            assertArrayEquals(index.readAllBytes(), response.body().getBytes(StandardCharsets.UTF_8));
        }
        assertEquals("nosniff", response.headers().firstValue("X-Content-Type-Options").orElseThrow());
        assertTrue(response.headers().firstValue("Content-Security-Policy").orElseThrow().contains("default-src 'none'"));
        assertTrue(response.headers().firstValue("Access-Control-Allow-Origin").isEmpty());
    }

    @Test
    void dashboardShowsFindingsBeforeTheOtherOverviewSections() throws Exception {
        String page = get("/").body();

        int stats = page.indexOf("id=\"stats\"");
        int findings = page.indexOf("id=\"top-findings\"");
        int timeline = page.indexOf("id=\"timeline\"");
        assertTrue(page.contains("Main Lag Sources &amp; How to Fix"));
        assertTrue(0 < stats && stats < findings && findings < timeline);
    }

    @Test
    void dashboardLinksModsAndFindingsToTheirSourcesInADialog() throws Exception {
        String page = get("/").body();

        assertTrue(page.contains("<dialog class=\"detail\" id=\"detail\" aria-labelledby=\"detail-title\""));
        assertTrue(page.contains("id=\"detail-title\""));
        assertTrue(page.contains("item.rowIndices"));
        assertTrue(page.contains("entry.rowIndex"));
        assertTrue(page.contains("entry.inspection"));
    }

    @Test
    void servesRowLinksAndInspectionsUnchanged() throws Exception {
        String json = report("2026-12-20T10:00:00Z", "world").replaceFirst("\\{", """
                {"diagnostics":[{"title":"Botany Pots","why":"Warm-up","fix":"Scan again","rowIndices":[7]}],
                "rows_by_kind":{"block":[{"rowIndex":7,"name":"botanypots:botany_pot",
                "inspection":{"why":"Output is full","fix":"Empty it"}},{"rowIndex":3,"name":"minecraft:hopper"}]},""");
        write(OLD + ".json", json);

        assertEquals(1, list().size());
        assertEquals(json, get("/api/report/" + OLD + ".json").body());
    }

    @Test
    void listsAndServesReportsWithFindingObjects() throws Exception {
        String json = report("2026-12-20T10:00:00Z", "world").replaceFirst("\\{", """
                {"diagnostics":[{"title":"SFM manager","impactUs":44379.0,"percentOfTick":2.15,"owner":"","location":"",
                "tp":"/lagwatch tp minecraft:overworld -525 105 955","why":"","fix":"Run it less often","ae2":false}],""");
        write(OLD + ".json", json);

        assertEquals(1, list().size());
        assertEquals(json, get("/api/report/" + OLD + ".json").body());
    }

    @Test
    void listIsEmptyBeforeTheFirstReport() throws Exception {
        assertTrue(list().isEmpty());
    }

    @Test
    void listsNewestFirstWithExactlyTheSummaryFields() throws Exception {
        write(OLD + ".json", report("2026-12-20T10:00:00Z", "world"));
        write(NEW + ".json", report("2026-12-21T10:00:00.250Z", "auto"));
        write(NEW + ".md", "# report");

        JsonArray list = list();

        assertEquals(2, list.size());
        JsonObject newest = list.get(0).getAsJsonObject();
        assertEquals(Set.of("id", "timestamp", "scope", "mspt", "tps"), newest.keySet());
        assertEquals(NEW, newest.get("id").getAsString());
        assertEquals(Instant.parse("2026-12-21T10:00:00.250Z").toEpochMilli(), newest.get("timestamp").getAsLong());
        assertEquals("auto", newest.get("scope").getAsString());
        assertEquals(51.25, newest.get("mspt").getAsDouble());
        assertEquals(19.5, newest.get("tps").getAsDouble());
        assertEquals(OLD, list.get(1).getAsJsonObject().get("id").getAsString());
    }

    @Test
    void listSkipsBrokenAndForeignFiles() throws Exception {
        write(OLD + ".json", report("2026-12-20T10:00:00Z", "world"));
        write("2026-12-21_10-00-00-001-broken.json", "{\"note\":");
        write("2026-12-21_10-00-00-002-empty.json", "");
        write("2026-12-21_10-00-00-003-array.json", "[]");
        write("2026-12-21_10-00-00-004-fields.json", "{\"scope\":\"world\"}");
        write("2026-12-21_10-00-00-005-time.json", report("yesterday", "world"));
        write("notes.json", report("2026-12-20T10:00:00Z", "world"));
        Files.createDirectory(reports.resolve("2026-12-21_10-00-00-006-directory.json"));

        JsonArray list = list();

        assertEquals(1, list.size());
        assertEquals(OLD, list.get(0).getAsJsonObject().get("id").getAsString());
    }

    @Test
    void listKeepsOnlyTheNewestReports() throws Exception {
        for (int i = 0; i < WebServer.MAX_LISTED_REPORTS + 5; i++) {
            write("2026-12-20_10-00-00-%03d-world.json".formatted(i), report("2026-12-20T10:00:00Z", "world"));
        }

        JsonArray list = list();

        assertEquals(WebServer.MAX_LISTED_REPORTS, list.size());
        assertEquals("2026-12-20_10-00-00-%03d-world".formatted(WebServer.MAX_LISTED_REPORTS + 4),
                list.get(0).getAsJsonObject().get("id").getAsString());
        assertEquals("2026-12-20_10-00-00-005-world",
                list.get(list.size() - 1).getAsJsonObject().get("id").getAsString());
    }

    @Test
    void servesJsonAndMarkdownUnchanged() throws Exception {
        String json = report("2026-12-20T10:00:00Z", "world") + " ".repeat(100_000);
        write(OLD + ".json", json);
        write(OLD + ".md", "# Report µs/t\n");
        write(NEW + ".md", "");

        HttpResponse<String> jsonResponse = get("/api/report/" + OLD + ".json");
        HttpResponse<String> markdownResponse = get("/api/report/" + OLD + ".md");
        HttpResponse<String> emptyResponse = get("/api/report/" + NEW + ".md");

        assertEquals(200, jsonResponse.statusCode());
        assertEquals("application/json; charset=utf-8", type(jsonResponse));
        assertEquals(json, jsonResponse.body());
        assertEquals(200, markdownResponse.statusCode());
        assertEquals("text/markdown; charset=utf-8", type(markdownResponse));
        assertEquals("# Report µs/t\n", markdownResponse.body());
        assertEquals(200, emptyResponse.statusCode());
        assertEquals("", emptyResponse.body());
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "/api/report/../secret.json",
            "/api/report/../../../../secret.json",
            "/api/report/..%2fsecret.json",
            "/api/report/%2e%2e/secret.json",
            "/api/report/%2e%2e%2fsecret.json",
            "/api/report/..%5csecret.json",
            "/api/report/%252e%252e%252fsecret.json",
            "/api/report//secret.json",
            "/api/report/secret.json",
            "/api/report/2026-12-20_10-00-00-000-world.json%00.md",
            "/api/report/2026-12-20_10-00-00-000-world.json/",
            "/api/report/2026-12-20_10-00-00-000-../../secret.json",
            "/api/report/2026-12-20_10-00-00-000-world.txt",
            "/api/report/2026-12-20_10-00-00-000-world",
            "/api/report/",
            "/api/reports/",
            "/web/index.html"})
    void rejectsTraversalAndUnknownPaths(String target) throws Exception {
        write(OLD + ".json", report("2026-12-20T10:00:00Z", "world"));
        write(OLD + ".txt", SECRET);
        write("secret.json", SECRET);
        Files.writeString(reports.resolveSibling("secret.json"), SECRET);
        Files.writeString(world.resolve("secret.json"), SECRET);

        String response = raw(target);

        assertTrue(response.startsWith("HTTP/1.1 404 "), response);
        assertFalse(response.contains(SECRET), response);
    }

    @Test
    void ignoresSymlinkedReportFiles() throws Exception {
        Path outside = Files.writeString(temp.resolve("outside.json"), report("2026-12-20T10:00:00Z", SECRET));
        Files.createDirectories(reports);
        Files.createSymbolicLink(reports.resolve(OLD + ".json"), outside);
        Files.createSymbolicLink(reports.resolve(OLD + ".md"), outside);

        assertTrue(list().isEmpty());
        assertEquals(404, get("/api/report/" + OLD + ".json").statusCode());
        assertEquals(404, get("/api/report/" + OLD + ".md").statusCode());
    }

    @ParameterizedTest
    @ValueSource(strings = {"data", "data/betterlagwatch", "data/betterlagwatch/reports"})
    void refusesSymlinkedReportDirectories(String linked) throws Exception {
        Path link = world.resolve(linked);
        Path outside = Files.createDirectory(temp.resolve("outside"));
        Path target = Files.createDirectories(outside.resolve(link.relativize(reports).toString()));
        Files.writeString(target.resolve(OLD + ".json"), report("2026-12-20T10:00:00Z", SECRET));
        Files.createDirectories(link.getParent());
        Files.createSymbolicLink(link, outside);

        HttpResponse<String> list = get("/api/reports");
        HttpResponse<String> report = get("/api/report/" + OLD + ".json");

        assertEquals(500, list.statusCode());
        assertEquals(500, report.statusCode());
        assertFalse((list.body() + report.body()).contains(SECRET));
    }

    @Test
    void acceptsAWorldRootThatIsItselfASymlink() throws Exception {
        write(OLD + ".json", report("2026-12-20T10:00:00Z", "world"));
        Path link = Files.createSymbolicLink(temp.resolve("world-link"), world);
        web.close();
        web = WebServer.start(link, config("127.0.0.1", 0, ""));

        assertEquals(1, list().size());
    }

    @ParameterizedTest
    @ValueSource(strings = {"POST", "PUT", "DELETE", "PATCH", "OPTIONS"})
    void allowsOnlyGet(String method) throws Exception {
        write(OLD + ".json", report("2026-12-20T10:00:00Z", "world"));

        HttpResponse<String> response = request(method, "/api/report/" + OLD + ".json");

        assertEquals(405, response.statusCode());
        assertEquals("GET", response.headers().firstValue("Allow").orElseThrow());
        assertTrue(Files.exists(reports.resolve(OLD + ".json")));
    }

    @Test
    void urlUsesTheBoundAddressOrThePublicBaseUrl() throws Exception {
        assertTrue(web.url().matches("http://127\\.0\\.0\\.1:[1-9]\\d*/"), web.url());
        try (WebServer wildcard = WebServer.start(world, config("0.0.0.0", 0, " "));
             WebServer proxied = WebServer.start(world, config("127.0.0.1", 0, "https://lag.example/base"))) {
            assertTrue(wildcard.url().matches("http://localhost:[1-9]\\d*/"), wildcard.url());
            assertEquals("https://lag.example/base/", proxied.url());
        }
    }

    @Test
    void startFailsWhenThePortIsTaken() {
        int port = URI.create(web.url()).getPort();

        assertThrows(BindException.class, () -> WebServer.start(world, config("127.0.0.1", port, "")));
    }

    @Test
    void closeStopsServingAndCanBeRepeated() {
        web.close();
        web.close();

        assertThrows(ConnectException.class, () -> get("/"));
    }
}
