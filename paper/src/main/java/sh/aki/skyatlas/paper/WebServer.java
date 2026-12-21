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
        try (ex) {
            if (!ex.getRequestMethod().equals("GET") && !ex.getRequestMethod().equals("HEAD")) {
                send(ex, 405, "text/plain", new byte[0]);
                return;
            }
            String path = ex.getRequestURI().getPath();
            if (path.startsWith("/api/tile/")) tile(ex, path.substring(10));
            else if (path.equals("/api/worlds")) json(ex, live.worlds());
            else if (path.equals("/api/players")) json(ex, live.players());
            else if (path.equals("/api/atlas.png")) asset(ex, Assets.Files3::atlasPng, "image/png");
            else if (path.equals("/api/atlas.json")) asset(ex, Assets.Files3::atlasJson, "application/json");
            else if (path.equals("/api/biomes.json")) asset(ex, Assets.Files3::biomesJson, "application/json");
            else page(ex, path);
        } catch (IOException e) {
            // The viewer closed the page or lost the connection; nothing to do.
        } catch (RuntimeException e) {
            log.log(Level.WARNING, "Web request failed: " + ex.getRequestURI(), e);
        }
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
        send(ex, 200, type, Files.readAllBytes(file));
    }

    private void json(HttpExchange ex, String body) throws IOException {
        ex.getResponseHeaders().set("Cache-Control", "no-store");
        send(ex, 200, "application/json; charset=utf-8", body.getBytes(StandardCharsets.UTF_8));
    }

    /** /api/tile/&lt;world&gt;/&lt;x&gt;/&lt;z&gt; */
    private void tile(HttpExchange ex, String rest) throws IOException {
        String[] parts = rest.split("/");
        World world = parts.length == 3 ? Bukkit.getWorld(parts[0]) : null;
        int tx, tz;
        try {
            tx = Integer.parseInt(parts[1]);
            tz = Integer.parseInt(parts[2]);
        } catch (RuntimeException e) {
            world = null;
            tx = tz = 0;
        }
        if (world == null || Math.abs(tx) > MAX_TILE || Math.abs(tz) > MAX_TILE) {
            send(ex, 404, "text/plain", new byte[0]);
            return;
        }
        Tiles.Stored stored;
        try {
            stored = tiles.get(world, tx, tz).get(30, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return;
        } catch (Exception e) {
            send(ex, 503, "text/plain", new byte[0]);
            return;
        }
        if (stored == null) {
            send(ex, 204, "text/plain", null);
            return;
        }
        ex.getResponseHeaders().set("Cache-Control", "no-cache");
        ex.getResponseHeaders().set("ETag", stored.tag());
        if (stored.tag().equals(ex.getRequestHeaders().getFirst("If-None-Match"))) {
            send(ex, 304, null, null);
            return;
        }
        ex.getResponseHeaders().set("Content-Encoding", "gzip");
        send(ex, 200, "application/octet-stream", Files.readAllBytes(stored.file()));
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
