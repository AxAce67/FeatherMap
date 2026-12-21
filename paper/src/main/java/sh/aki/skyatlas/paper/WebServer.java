package sh.aki.skyatlas.paper;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.logging.Level;
import java.util.logging.Logger;
import org.bukkit.Bukkit;
import org.bukkit.World;

/** The map's own small web server: the page from the jar, tiles, and the worlds and players as JSON. */
final class WebServer {

    private static final Map<String, String> PAGES = Map.of(
            "/", "index.html",
            "/index.html", "index.html",
            "/app.js", "app.js",
            "/worker.js", "worker.js",
            "/style.css", "style.css");
    /** Far enough for any world border (30 million blocks). */
    private static final int MAX_TILE = 30_000_000 / 32 + 1;

    private final HttpServer server;
    private final ExecutorService threads;
    private final Tiles tiles;
    private final Live live;
    private final Assets assets;
    private final Logger log;
    private final java.nio.file.Path custom;

    /** {@code custom}: a folder whose files replace the built-in page files of the same name, if present. */
    WebServer(String bind, int port, Tiles tiles, Live live, Assets assets, Logger log, java.nio.file.Path custom) throws IOException {
        this.assets = assets;
        this.custom = custom;
        this.tiles = tiles;
        this.live = live;
        this.log = log;
        AtomicInteger n = new AtomicInteger();
        threads = Executors.newFixedThreadPool(8, r -> {
            Thread t = new Thread(r, "SkyAtlas-web-" + n.incrementAndGet());
            t.setDaemon(true);
            return t;
        });
        server = HttpServer.create(new InetSocketAddress(bind, port), 64);
        server.setExecutor(threads);
        server.createContext("/", this::handle);
        server.start();
    }

    void close() {
        server.stop(0);
        threads.shutdownNow();
    }

    private void handle(HttpExchange ex) throws IOException {
        String path = ex.getRequestURI().getPath();
        if (path.startsWith("/api/tile/") && isGet(ex)) {
            // Answered when the tile is ready, without holding one of the few web threads while it is made.
            tile(ex, path.substring(10));
            return;
        }
        try (ex) {
            if (!isGet(ex)) {
                send(ex, 405, "text/plain", new byte[0]);
                return;
            }
            if (path.equals("/api/worlds")) json(ex, live.worlds());
            else if (path.equals("/api/changes")) changes(ex);
            else if (path.equals("/api/players")) json(ex, live.players());
            else if (path.equals("/api/atlas.png")) asset(ex, Assets.Files3::atlasPng, "image/png");
            else if (path.equals("/api/atlas.json")) asset(ex, Assets.Files3::atlasJson, "application/json");
            else if (path.equals("/api/biomes.json")) asset(ex, Assets.Files3::biomesJson, "application/json");
            else if (path.equals("/api/blocks.json")) asset(ex, Assets.Files3::blocksJson, "application/json");
            else page(ex, path);
        } catch (IOException e) {
            // The viewer closed the page or lost the connection; nothing to do.
        } catch (RuntimeException e) {
            log.log(Level.WARNING, "Web request failed: " + ex.getRequestURI(), e);
        }
    }

    private static boolean isGet(HttpExchange ex) {
        return ex.getRequestMethod().equals("GET") || ex.getRequestMethod().equals("HEAD");
    }

    /** /api/changes?world=&lt;name&gt;&amp;since=&lt;ms&gt;: tiles whose blocks changed since then, for open pages. */
    private void changes(HttpExchange ex) throws IOException {
        String world = null;
        long since = 0;
        String q = ex.getRequestURI().getRawQuery();
        if (q != null) {
            for (String pair : q.split("&")) {
                int eq = pair.indexOf('=');
                if (eq < 0) continue;
                String v = java.net.URLDecoder.decode(pair.substring(eq + 1), StandardCharsets.UTF_8);
                if (pair.startsWith("world=")) world = v;
                else if (pair.startsWith("since=")) {
                    try {
                        since = Long.parseLong(v);
                    } catch (NumberFormatException e) {
                        since = 0;
                    }
                }
            }
        }
        long now = System.currentTimeMillis();
        StringBuilder out = new StringBuilder("{\"now\":").append(now).append(",\"tiles\":[");
        if (world != null && since > 0) {
            boolean first = true;
            for (int[] t : tiles.changedSince(world, since)) {
                if (!first) out.append(',');
                out.append('[').append(t[0]).append(',').append(t[1]).append(']');
                first = false;
            }
        }
        json(ex, out.append("]}").toString());
    }

    private void page(HttpExchange ex, String path) throws IOException {
        String name = PAGES.get(path);
        if (name == null) {
            send(ex, 404, "text/plain", "Not found".getBytes(StandardCharsets.UTF_8));
            return;
        }
        byte[] body;
        java.nio.file.Path own = custom.resolve(name);
        if (Files.isRegularFile(own)) body = Files.readAllBytes(own);
        else try (InputStream in = WebServer.class.getResourceAsStream("/web/" + name)) {
            if (in == null) throw new IOException("missing " + name);
            body = in.readAllBytes();
        }
        String type = name.endsWith(".js") ? "text/javascript" : name.endsWith(".css") ? "text/css" : "text/html";
        ex.getResponseHeaders().set("Cache-Control", "no-cache");
        send(ex, 200, type + "; charset=utf-8", body);
    }

    /** A texture file, or 404 while there are none (the page then uses plain colours). */
    private void asset(HttpExchange ex, java.util.function.Function<Assets.Files3, java.nio.file.Path> pick, String type) throws IOException {
        Assets.Files3 files = assets.ready();
        if (files == null) {
            send(ex, 404, "text/plain", new byte[0]);
            return;
        }
        java.nio.file.Path file = pick.apply(files);
        String tag = "\"" + Files.getLastModifiedTime(file).toMillis() + "\"";
        ex.getResponseHeaders().set("Cache-Control", "no-cache");
        ex.getResponseHeaders().set("ETag", tag);
        if (tag.equals(ex.getRequestHeaders().getFirst("If-None-Match"))) {
            send(ex, 304, null, null);
            return;
        }
        String enc = ex.getRequestHeaders().getFirst("Accept-Encoding");
        if (type.startsWith("application/json") && enc != null && enc.contains("gzip")) {
            ex.getResponseHeaders().set("Content-Encoding", "gzip");
            send(ex, 200, type, gzipped(file, tag));
            return;
        }
        send(ex, 200, type, Files.readAllBytes(file));
    }

    /** Compressed copies of the JSON files, made once per version of the file. */
    private final Map<java.nio.file.Path, Object[]> zipped = new java.util.concurrent.ConcurrentHashMap<>();

    private byte[] gzipped(java.nio.file.Path file, String tag) throws IOException {
        Object[] known = zipped.get(file);
        if (known != null && known[0].equals(tag)) return (byte[]) known[1];
        java.io.ByteArrayOutputStream bytes = new java.io.ByteArrayOutputStream();
        try (OutputStream out = new java.util.zip.GZIPOutputStream(bytes)) {
            out.write(Files.readAllBytes(file));
        }
        byte[] body = bytes.toByteArray();
        zipped.put(file, new Object[] {tag, body});
        return body;
    }

    private void json(HttpExchange ex, String body) throws IOException {
        ex.getResponseHeaders().set("Cache-Control", "no-store");
        send(ex, 200, "application/json; charset=utf-8", body.getBytes(StandardCharsets.UTF_8));
    }

    /** /api/tile/&lt;world&gt;/&lt;x&gt;/&lt;z&gt; */
    private void tile(HttpExchange ex, String rest) {
        String[] parts = rest.split("/");
        World world = parts.length == 3 ? Bukkit.getWorld(java.net.URLDecoder.decode(parts[0], StandardCharsets.UTF_8)) : null;
        int tx = 0, tz = 0;
        try {
            if (world != null) {
                tx = Integer.parseInt(parts[1]);
                tz = Integer.parseInt(parts[2]);
            }
        } catch (RuntimeException e) {
            world = null;
        }
        if (world == null || Math.abs(tx) > MAX_TILE || Math.abs(tz) > MAX_TILE) {
            finish(ex, 404, null, null);
            return;
        }
        tiles.get(world, tx, tz).orTimeout(30, TimeUnit.SECONDS).whenCompleteAsync((stored, e) -> {
            if (e != null) {
                // Too busy, or slow: the page tries again shortly.
                ex.getResponseHeaders().set("Retry-After", "3");
                finish(ex, 503, null, null);
            } else if (stored == null) {
                finish(ex, 204, null, null);
            } else {
                ex.getResponseHeaders().set("Cache-Control", "no-cache");
                ex.getResponseHeaders().set("ETag", stored.tag());
                if (stored.tag().equals(ex.getRequestHeaders().getFirst("If-None-Match"))) {
                    finish(ex, 304, null, null);
                    return;
                }
                ex.getResponseHeaders().set("Content-Encoding", "gzip");
                finish(ex, 200, "application/octet-stream", stored);
            }
        }, threads);
    }

    /** Sends and closes, from any thread. */
    private void finish(HttpExchange ex, int status, String type, Tiles.Stored stored) {
        try (ex) {
            send(ex, status, type, stored == null ? null : Files.readAllBytes(stored.file()));
        } catch (IOException e) {
            // The viewer left.
        } catch (RuntimeException e) {
            log.log(Level.WARNING, "Web request failed: " + ex.getRequestURI(), e);
        }
    }

    private static void send(HttpExchange ex, int status, String type, byte[] body) throws IOException {
        if (type != null) ex.getResponseHeaders().set("Content-Type", type);
        boolean empty = body == null || body.length == 0 || ex.getRequestMethod().equals("HEAD");
        ex.sendResponseHeaders(status, empty ? -1 : body.length);
        if (!empty) {
            try (OutputStream out = ex.getResponseBody()) {
                out.write(body);
            }
        }
    }
}
