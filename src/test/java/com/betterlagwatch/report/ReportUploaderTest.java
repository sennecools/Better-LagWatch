package com.betterlagwatch.report;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.betterlagwatch.core.Config;
import com.betterlagwatch.profiler.Report;
import com.betterlagwatch.profiler.Row;
import com.betterlagwatch.profiler.Spot;
import com.sun.net.httpserver.Headers;
import com.sun.net.httpserver.HttpServer;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.TimeUnit;
import java.util.zip.GZIPInputStream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

class ReportUploaderTest {
    private static final String ID = "3f2b8c1e-9d47-4a6b-8e15-0c7d92f4ab36";
    private static final Report REPORT = new Report(0, "world", 160, 10, 20, 0, 0,
            List.of(new Row(new Spot("minecraft:overworld", 1, 64, 2), "block", "Höpper", "mod", "", "", 50, 1)));

    private record Received(String method, String uri, Headers headers, byte[] body) {
    }

    private HttpServer server;
    private volatile Received received;
    private volatile int status = 201;
    private volatile String response = "{\"id\":\"" + ID + "\"}";

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            try (exchange) {
                received = new Received(exchange.getRequestMethod(), exchange.getRequestURI().toString(),
                        exchange.getRequestHeaders(), exchange.getRequestBody().readAllBytes());
                byte[] body = response.getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().set("Location", "/elsewhere");
                exchange.sendResponseHeaders(status, body.length == 0 ? -1 : body.length);
                exchange.getResponseBody().write(body);
            }
        });
        server.start();
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    private Config config(String token) {
        String url = "http://127.0.0.1:" + server.getAddress().getPort() + "/api/upload?server=1";
        return new Config("Survival", "", 45, 10, 8, 300, 5, 120, 60, 20,
                new Config.WebUi(true, "127.0.0.1", 8790, "", "https://view.example.com/lag", url, token));
    }

    private Optional<String> upload(String token) throws Exception {
        try (ReportUploader uploader = new ReportUploader(config(token))) {
            return uploader.upload(REPORT).get(20, TimeUnit.SECONDS);
        }
    }

    @Test
    void postsTheGzippedReportToTheExactUrl() throws Exception {
        assertEquals(Optional.of("https://view.example.com/lag/r/" + ID), upload("s3cret"));

        assertEquals("POST", received.method());
        assertEquals("/api/upload?server=1", received.uri());
        assertEquals("application/octet-stream", received.headers().getFirst("Content-Type"));
        assertEquals("Bearer s3cret", received.headers().getFirst("Authorization"));
        assertNull(received.headers().getFirst("Content-Encoding"));
        try (GZIPInputStream in = new GZIPInputStream(new ByteArrayInputStream(received.body()))) {
            byte[] json = in.readAllBytes();
            assertArrayEquals(Exports.json(REPORT, Breakdown.of(REPORT), "Survival").getBytes(StandardCharsets.UTF_8), json);
            assertTrue(new String(json, StandardCharsets.UTF_8).contains("\"timeline\":[]"));
        }
    }

    @Test
    void sendsNoAuthorizationWithoutAToken() throws Exception {
        assertEquals(Optional.of("https://view.example.com/lag/r/" + ID), upload(""));
        assertNull(received.headers().getFirst("Authorization"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "null", "{}", "[]", "<html>", "{\"id\":null}", "{\"id\":7}", "{\"id\":\"../admin\"}"})
    void invalidResponsesGiveNoLink(String body) throws Exception {
        response = body;
        assertEquals(Optional.empty(), upload(""));
    }

    @ParameterizedTest
    @CsvSource({"302", "401", "413", "500"})
    void errorStatusesGiveNoLinkAndRedirectsAreNotFollowed(int code) throws Exception {
        status = code;
        assertEquals(Optional.empty(), upload("s3cret"));
        assertEquals("/api/upload?server=1", received.uri());
    }

    @Test
    void unreachableServerGivesNoLink() throws Exception {
        Config config = config("");
        server.stop(0);
        try (ReportUploader uploader = new ReportUploader(config)) {
            assertEquals(Optional.empty(), uploader.upload(REPORT).get(20, TimeUnit.SECONDS));
        }
    }

    @Test
    void needsAConfiguredUpload() {
        assertThrows(IllegalArgumentException.class,
                () -> new ReportUploader(new Config("S", "", 45, 10, 8, 300, 5, 120)));
    }
}
