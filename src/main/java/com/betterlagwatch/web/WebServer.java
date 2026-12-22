package com.betterlagwatch.web;

import com.betterlagwatch.core.Config;
import com.google.gson.Gson;
import com.google.gson.stream.JsonReader;
import com.sun.net.httpserver.Headers;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.channels.Channels;
import java.nio.channels.SeekableByteChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryIteratorException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.time.DateTimeException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class WebServer implements AutoCloseable {
    static final int MAX_LISTED_REPORTS = 500;

    private static final Logger LOGGER = LoggerFactory.getLogger(WebServer.class);
    private static final Gson GSON = new Gson();
    private static final String INDEX = "/web/index.html";
    private static final String ASSET_PATH = "/assets/";
    private static final Pattern ASSET_FILE = Pattern.compile("[A-Za-z0-9_-]+(?:\\.[A-Za-z0-9_-]+)*\\.([a-z0-9]+)");
    private static final Map<String, String> ASSET_TYPES = Map.ofEntries(
            Map.entry("js", "text/javascript; charset=utf-8"),
            Map.entry("css", "text/css; charset=utf-8"),
            Map.entry("json", "application/json; charset=utf-8"),
            Map.entry("svg", "image/svg+xml"),
            Map.entry("png", "image/png"),
            Map.entry("jpg", "image/jpeg"),
            Map.entry("jpeg", "image/jpeg"),
            Map.entry("gif", "image/gif"),
            Map.entry("webp", "image/webp"),
            Map.entry("avif", "image/avif"),
            Map.entry("ico", "image/x-icon"),
            Map.entry("woff", "font/woff"),
            Map.entry("woff2", "font/woff2"));
    private static final String REPORT_PATH = "/api/report/";
    private static final Pattern REPORT_FILE = Pattern.compile(
            "(\\d{4}-\\d{2}-\\d{2}_\\d{2}-\\d{2}-\\d{2}-\\d{3}-[A-Za-z0-9_-]{0,226})\\.(json|md)");
    private static final String CONTENT_SECURITY_POLICY = "default-src 'none'; script-src 'self'; "
            + "style-src 'self' 'unsafe-inline'; img-src 'self' data:; font-src 'self'; connect-src 'self'; "
            + "base-uri 'none'; form-action 'none'; frame-ancestors 'none'";
    private static final int THREADS = 8;
    private static final int MAX_QUEUED_REQUESTS = 64;
    private static final int BACKLOG = 50;
    private static final int BUFFER_BYTES = 16 * 1024;

    private final HttpServer server;
    private final ExecutorService executor;
    private final Path reports;
    private final Function<String, InputStream> resources;
    private final byte[] index;
    private final String url;

    private WebServer(HttpServer server, Path reports, Function<String, InputStream> resources, byte[] index,
            String url) {
        this.server = server;
        this.reports = reports;
        this.resources = resources;
        this.index = index;
        this.url = url;
        this.executor = new ThreadPoolExecutor(THREADS, THREADS, 0, TimeUnit.SECONDS,
                new LinkedBlockingQueue<>(MAX_QUEUED_REQUESTS),
                Thread.ofPlatform().daemon().name("BetterLagWatch-Web-", 0).factory());
    }

    public static WebServer start(Path worldRoot, Config.WebUi config) throws IOException {
        return start(worldRoot, config, WebServer.class::getResourceAsStream);
    }

    static WebServer start(Path worldRoot, Config.WebUi config, Function<String, InputStream> resources)
            throws IOException {
        Path reports = worldRoot.toRealPath().resolve("data").resolve("betterlagwatch").resolve("reports");
        byte[] index = readIndex(resources);
        InetAddress host = InetAddress.getByName(config.bindHost());
        HttpServer server = HttpServer.create(new InetSocketAddress(host, config.port()), BACKLOG);
        WebServer web = new WebServer(server, reports, resources, index,
                url(config, host, server.getAddress().getPort()));
        server.setExecutor(web.executor);
        server.createContext("/", web::handle);
        server.start();
        return web;
    }

    public String url() {
        return url;
    }

    @Override
    public void close() {
        server.stop(0);
        executor.shutdownNow();
    }

    private static byte[] readIndex(Function<String, InputStream> resources) throws IOException {
        try (InputStream in = resources.apply(INDEX)) {
            if (in == null) {
                throw new FileNotFoundException("Missing dashboard resource " + INDEX);
            }
            return in.readAllBytes();
        }
    }

    private static String url(Config.WebUi config, InetAddress host, int port) {
        String publicUrl = config.publicBaseUrl();
        if (!publicUrl.isBlank()) {
            return publicUrl.endsWith("/") ? publicUrl : publicUrl + "/";
        }
        String name = host.isAnyLocalAddress() ? "localhost" : config.bindHost();
        if (host instanceof Inet6Address && name.contains(":") && !name.startsWith("[")) {
            name = "[" + name + "]";
        }
        return "http://" + name + ":" + port + "/";
    }

    private void handle(HttpExchange exchange) throws IOException {
        try (exchange) {
            Headers headers = exchange.getResponseHeaders();
            headers.set("Cache-Control", "no-store");
            headers.set("X-Content-Type-Options", "nosniff");
            headers.set("Referrer-Policy", "no-referrer");
            headers.set("Content-Security-Policy", CONTENT_SECURITY_POLICY);
            if (!"GET".equals(exchange.getRequestMethod())) {
                headers.set("Allow", "GET");
                sendText(exchange, 405, "Method not allowed");
                return;
            }
            route(exchange);
        } catch (RuntimeException e) {
            LOGGER.error("Dashboard request failed", e);
        }
    }

    private void route(HttpExchange exchange) throws IOException {
        URI uri = exchange.getRequestURI();
        String path = uri.getRawPath();
        if ("/".equals(path)) {
            send(exchange, 200, "text/html; charset=utf-8", index);
        } else if (path != null && path.startsWith(ASSET_PATH)) {
            sendAsset(exchange, path.substring(ASSET_PATH.length()));
        } else if ("/api/reports".equals(path) || "/api/local-reports".equals(path)) {
            sendReports(exchange);
        } else if (path != null && path.startsWith(REPORT_PATH)) {
            sendReport(exchange, path.substring(REPORT_PATH.length()));
        } else {
            sendText(exchange, 404, "Not found");
        }
    }

    private void sendAsset(HttpExchange exchange, String fileName) throws IOException {
        Matcher matcher = ASSET_FILE.matcher(fileName);
        String type = matcher.matches() ? ASSET_TYPES.get(matcher.group(1)) : null;
        if (type == null) {
            sendText(exchange, 404, "Not found");
            return;
        }
        byte[] body;
        try (InputStream in = resources.apply("/web" + ASSET_PATH + fileName)) {
            if (in == null) {
                sendText(exchange, 404, "Not found");
                return;
            }
            body = in.readAllBytes();
        }
        send(exchange, 200, type, body);
    }

    private void sendReports(HttpExchange exchange) throws IOException {
        byte[] body;
        try {
            body = GSON.toJson(summaries()).getBytes(StandardCharsets.UTF_8);
        } catch (IOException e) {
            LOGGER.error("Could not list lag reports in {}", reports, e);
            sendText(exchange, 500, "Could not list reports");
            return;
        }
        send(exchange, 200, "application/json; charset=utf-8", body);
    }

    private void sendReport(HttpExchange exchange, String fileName) throws IOException {
        Matcher matcher = REPORT_FILE.matcher(fileName);
        if (!matcher.matches()) {
            sendText(exchange, 404, "Not found");
            return;
        }
        SeekableByteChannel channel;
        try {
            channel = open(directory(), fileName);
        } catch (NoSuchFileException e) {
            sendText(exchange, 404, "Not found");
            return;
        } catch (IOException e) {
            LOGGER.error("Could not read lag report {}", fileName, e);
            sendText(exchange, 500, "Could not read report");
            return;
        }
        try (channel) {
            String type = "json".equals(matcher.group(2)) ? "application/json" : "text/markdown";
            stream(exchange, type + "; charset=utf-8", channel);
        }
    }

    private Path directory() throws IOException {
        Path real = reports.toRealPath();
        if (!real.equals(reports)) {
            throw new IOException("Refusing to serve reports through a symbolic link to " + real);
        }
        return real;
    }

    private static SeekableByteChannel open(Path directory, String fileName) throws IOException {
        Path file = directory.resolve(fileName);
        if (!Files.readAttributes(file, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS).isRegularFile()) {
            throw new NoSuchFileException(file.toString(), null, "Not a regular file");
        }
        return Files.newByteChannel(file, Set.of(StandardOpenOption.READ, LinkOption.NOFOLLOW_LINKS));
    }

    private List<Summary> summaries() throws IOException {
        Path directory;
        try {
            directory = directory();
        } catch (NoSuchFileException e) {
            return List.of();
        }
        List<Summary> summaries = new ArrayList<>();
        for (String id : newestIds(directory)) {
            try {
                summaries.add(summary(directory, id));
            } catch (IOException | IllegalStateException | NumberFormatException | DateTimeException e) {
                LOGGER.debug("Leaving unreadable lag report {} out of the list", id, e);
            }
        }
        return summaries;
    }

    private static List<String> newestIds(Path directory) throws IOException {
        PriorityQueue<String> newest = new PriorityQueue<>();
        try (DirectoryStream<Path> files = Files.newDirectoryStream(directory, "*.json")) {
            for (Path file : files) {
                Matcher matcher = REPORT_FILE.matcher(file.getFileName().toString());
                if (matcher.matches() && Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) {
                    newest.add(matcher.group(1));
                    if (newest.size() > MAX_LISTED_REPORTS) {
                        newest.remove();
                    }
                }
            }
        } catch (DirectoryIteratorException e) {
            throw e.getCause();
        }
        return newest.stream().sorted(Comparator.reverseOrder()).toList();
    }

    private static Summary summary(Path directory, String id) throws IOException {
        try (JsonReader json = new JsonReader(new InputStreamReader(
                Channels.newInputStream(open(directory, id + ".json")), StandardCharsets.UTF_8))) {
            Instant time = null;
            String scope = null;
            Double mspt = null;
            Double tps = null;
            json.beginObject();
            // Exports writes these fields first, so the large row arrays are normally never read.
            while (time == null || scope == null || mspt == null || tps == null) {
                switch (json.nextName()) {
                    case "time" -> time = Instant.parse(json.nextString());
                    case "scope" -> scope = json.nextString();
                    case "mspt" -> mspt = json.nextDouble();
                    case "tps" -> tps = json.nextDouble();
                    default -> json.skipValue();
                }
            }
            return new Summary(id, time.toEpochMilli(), scope, mspt, tps);
        }
    }

    private static void sendText(HttpExchange exchange, int status, String message) throws IOException {
        send(exchange, status, "text/plain; charset=utf-8", message.getBytes(StandardCharsets.UTF_8));
    }

    private static void send(HttpExchange exchange, int status, String type, byte[] body) throws IOException {
        exchange.getResponseHeaders().set("Content-Type", type);
        exchange.sendResponseHeaders(status, body.length == 0 ? -1 : body.length);
        exchange.getResponseBody().write(body);
    }

    private static void stream(HttpExchange exchange, String type, SeekableByteChannel channel) throws IOException {
        long remaining = channel.size();
        exchange.getResponseHeaders().set("Content-Type", type);
        exchange.sendResponseHeaders(200, remaining == 0 ? -1 : remaining);
        InputStream in = Channels.newInputStream(channel);
        OutputStream out = exchange.getResponseBody();
        byte[] buffer = new byte[BUFFER_BYTES];
        while (remaining > 0) {
            int read = in.read(buffer, 0, (int) Math.min(buffer.length, remaining));
            if (read < 0) {
                throw new IOException("Report was truncated while it was being sent");
            }
            out.write(buffer, 0, read);
            remaining -= read;
        }
    }

    private record Summary(String id, long timestamp, String scope, double mspt, double tps) {
    }
}
