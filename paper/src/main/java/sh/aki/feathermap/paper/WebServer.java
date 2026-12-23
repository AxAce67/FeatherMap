package sh.aki.feathermap.paper;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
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
            "/controls.js", "controls.js",
            "/ui.js", "ui.js",
            "/worker.js", "worker.js",
            "/material.js", "material.js",
            "/LICENSES.txt", "LICENSES.txt",
            "/style.css", "style.css");
    /** Far enough for any world border (30 million blocks). */
    private static final int MAX_TILE = 30_000_000 / 32 + 1;

    private static final int MAX_THREADS = 64;
    /** Java's own setting for how many seconds a request may take to arrive; without it, forever. */
    private static final String REQUEST_TIME = "sun.net.httpserver.maxReqTime";
    /** The same for the answer: a visitor who never finishes reading would hold a thread for good. */
    private static final String ANSWER_TIME = "sun.net.httpserver.maxRspTime";

    private final HttpServer server;
    private final ExecutorService threads;
    private final Tiles tiles;
    private final Live live;
    private final Heads heads;
    private final Markers markers;
    private final Pins pins;
    private final String title, name;
    private final Shown shown;
    private final Others others;
    private final Given given;
    private final Assets assets;
    private final Logger log;
    private final java.nio.file.Path custom;

    /** {@code custom}: a folder whose files replace the built-in page files of the same name, if present. */
    WebServer(String bind, int port, String title, String name, Shown shown, Others others, Given given, Tiles tiles, Live live, Heads heads, Markers markers, Pins pins, Assets assets, Logger log, java.nio.file.Path custom) throws IOException {
        this.assets = assets;
        this.custom = custom;
        this.tiles = tiles;
        this.live = live;
        this.heads = heads;
        this.markers = markers;
        this.pins = pins;
        this.title = title;
        this.name = name;
        this.shown = shown;
        this.others = others;
        this.given = given;
        this.log = log;
        AtomicInteger n = new AtomicInteger();
        // Visitors on slow lines hold a thread each, so there are many; unused ones end. One who never finishes asking is cut off.
        ThreadPoolExecutor pool = new ThreadPoolExecutor(MAX_THREADS, MAX_THREADS, 20, TimeUnit.SECONDS, new LinkedBlockingQueue<>(), r -> {
            Thread t = new Thread(r, "FeatherMap-web-" + n.incrementAndGet());
            t.setDaemon(true);
            return t;
        });
        pool.allowCoreThreadTimeOut(true);
        threads = pool;
        if (System.getProperty(REQUEST_TIME) == null) System.setProperty(REQUEST_TIME, "20");
        if (System.getProperty(ANSWER_TIME) == null) System.setProperty(ANSWER_TIME, "180");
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
        try {
            route(ex);
        } catch (RuntimeException e) {
            // Without an answer the visitor's connection would stay open for good.
            log.log(Level.WARNING, "Web request failed: " + ex.getRequestURI(), e);
            finish(ex, 500, null, null);
        }
    }

    private void route(HttpExchange ex) throws IOException {
        String path = ex.getRequestURI().getPath();
        String raw = ex.getRequestURI().getRawPath(); // still encoded: a world's name may have a slash in it
        if (raw.startsWith("/api/far/") && isGet(ex)) {
            far(ex, raw.substring(9));
            return;
        }
        if (raw.startsWith("/api/tile/") && isGet(ex)) {
            // Answered when the tile is ready, without holding one of the few web threads while it is made.
            tile(ex, raw.substring(10));
            return;
        }
        if (path.startsWith("/s/") && isGet(ex)) {
            pass(ex);
            return;
        }
        if (path.equals("/api/servers") && isGet(ex)) {
            others.all(self()).whenCompleteAsync((list, e) -> {
                try (ex) {
                    if (e == null) json(ex, "{\"title\":" + Live.quote(title) + ",\"servers\":" + list + "}");
                    else send(ex, 503, null, null);
                } catch (IOException gone) {
                    // The viewer left.
                }
            }, threads);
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
            else if (path.equals("/api/self")) json(ex, self());
            else if (path.equals("/api/pins")) json(ex, allPins());
            else if (path.equals("/api/markers")) json(ex, markers.all());
            else if (path.startsWith("/api/pins/")) json(ex, pinsIn(path.substring(10)));
            else if (path.startsWith("/api/head/")) head(ex, path.substring(10));
            else if (path.startsWith("/api/markers/")) json(ex, markers.of(path.substring(13)));
            else if (path.equals("/api/icon.png")) asset(ex, icon(), "image/png");
            else if (path.equals("/api/atlas.png")) asset(ex, Assets.Files3::atlasPng, "image/png");
            else if (path.equals("/api/atlas.json")) asset(ex, Assets.Files3::atlasJson, "application/json");
            else if (path.equals("/api/biomes.json")) asset(ex, Assets.Files3::biomesJson, "application/json");
            else if (path.equals("/api/blocks.json")) asset(ex, Assets.Files3::blocksJson, "application/json");
            else if (path.equals("/api/names/en.json")) asset(ex, assets.names("en"), "application/json");
            else if (path.equals("/api/names/ja.json")) asset(ex, assets.names("ja"), "application/json");
            else page(ex, path);
        } catch (IOException e) {
            // The viewer closed the page or lost the connection; nothing to do.
        } catch (RuntimeException e) {
            log.log(Level.WARNING, "Web request failed: " + ex.getRequestURI(), e);
        }
    }

    /** This server as the page's list has it: also what another server's page asks for. */
    private String self() {
        return "{\"name\":" + Live.quote(name) + ",\"players\":" + live.showsPlayers() + ",\"groups\":" + given.names() + ",\"worlds\":" + live.worlds() + ",\"people\":" + live.players() + "}";
    }

    private String pinsIn(String world) {
        String own = pins.json(world, shown);
        return shown.hidden(world) ? own : Given.join(own, given.markers(world));
    }

    private String allPins() {
        String out = pins.json(null, shown);
        for (String world : live.names()) out = Given.join(out, given.markers(world));
        return out;
    }

    /** /s/&lt;server&gt;/api/...: answered by that server. */
    private void pass(HttpExchange ex) {
        String path = ex.getRequestURI().getRawPath();
        int cut = path.indexOf('/', 3);
        var answer = cut < 0 ? null : others.pass(path.substring(3, cut), path.substring(cut), ex.getRequestURI().getRawQuery(),
                ex.getRequestHeaders().getFirst("Accept-Encoding"), ex.getRequestHeaders().getFirst("If-None-Match"));
        if (answer == null) {
            finish(ex, 404, null, null);
            return;
        }
        answer.whenCompleteAsync((res, e) -> {
            try (ex) {
                if (e != null) {
                    ex.getResponseHeaders().set("Retry-After", "3");
                    send(ex, 502, null, null);
                    return;
                }
                for (String h : java.util.List.of("Content-Type", "Content-Encoding", "ETag", "Cache-Control", "Retry-After")) {
                    res.headers().firstValue(h).ifPresent(v -> ex.getResponseHeaders().set(h, v));
                }
                send(ex, res.statusCode(), null, res.body());
            } catch (IOException gone) {
                // The viewer left.
            }
        }, threads);
    }

    /** The server's own picture, as in the game's server list; {@code null} if it has none. */
    private static java.nio.file.Path icon() {
        java.nio.file.Path icon = java.nio.file.Path.of("server-icon.png");
        return Files.isRegularFile(icon) ? icon : null;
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
        if (world != null && since > 0 && !shown.hidden(world)) {
            boolean first = true;
            for (int[] t : tiles.changedSince(world, since)) {
                if (!first) out.append(',');
                out.append('[').append(t[0]).append(',').append(t[1]).append(']');
                first = false;
            }
        }
        out.append(']');
        if (world != null && since > 0 && tiles.forgotten(world, since)) out.append(",\"missed\":true"); // the page looks at all of its tiles again
        json(ex, out.append('}').toString());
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
        String type = name.endsWith(".js") ? "text/javascript" : name.endsWith(".css") ? "text/css" : name.endsWith(".txt") ? "text/plain" : "text/html";
        ex.getResponseHeaders().set("Cache-Control", "no-cache");
        String enc = ex.getRequestHeaders().getFirst("Accept-Encoding");
        if (enc != null && enc.contains("gzip")) {
            java.io.ByteArrayOutputStream small = new java.io.ByteArrayOutputStream();
            try (OutputStream out = new java.util.zip.GZIPOutputStream(small)) {
                out.write(body);
            }
            ex.getResponseHeaders().set("Content-Encoding", "gzip");
            body = small.toByteArray();
        }
        send(ex, 200, type + "; charset=utf-8", body);
    }

    /** A texture file, or 404 while there are none (the page then uses plain colours). */
    private void asset(HttpExchange ex, java.util.function.Function<Assets.Files3, java.nio.file.Path> pick, String type) throws IOException {
        Assets.Files3 files = assets.ready();
        asset(ex, files == null ? null : pick.apply(files), type);
    }

    private void asset(HttpExchange ex, java.nio.file.Path file, String type) throws IOException {
        if (file == null) {
            send(ex, 404, "text/plain", new byte[0]);
            return;
        }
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

    /** /api/head/&lt;uuid&gt;.png: a player's face, 8 by 8. */
    private void head(HttpExchange ex, String rest) throws IOException {
        byte[] png = null;
        try {
            png = heads.face(java.util.UUID.fromString(rest.endsWith(".png") ? rest.substring(0, rest.length() - 4) : rest));
        } catch (IllegalArgumentException e) {
            // not an id
        }
        if (png == null) {
            send(ex, 404, "text/plain", new byte[0]);
            return;
        }
        ex.getResponseHeaders().set("Cache-Control", "max-age=3600");
        send(ex, 200, "image/png", png);
    }

    private void json(HttpExchange ex, String body) throws IOException {
        ex.getResponseHeaders().set("Cache-Control", "no-store");
        send(ex, 200, "application/json; charset=utf-8", body.getBytes(StandardCharsets.UTF_8));
    }

    /** The world with this name, as it stands in an address. */
    private static World world(String encoded) {
        return Bukkit.getWorld(java.net.URLDecoder.decode(encoded.replace("+", "%2B"), StandardCharsets.UTF_8));
    }

    /** /api/tile/&lt;world&gt;/&lt;x&gt;/&lt;z&gt; (the copy below: giving up on waiting must not stop the tile itself) */
    private void tile(HttpExchange ex, String rest) {
        String[] parts = rest.split("/");
        World world = parts.length == 3 ? world(parts[0]) : null;
        int tx = 0, tz = 0;
        try {
            if (world != null) {
                tx = Integer.parseInt(parts[1]);
                tz = Integer.parseInt(parts[2]);
            }
        } catch (RuntimeException e) {
            world = null;
        }
        if (world == null || shown.hidden(world.getName()) || Math.abs(tx) > MAX_TILE || Math.abs(tz) > MAX_TILE) {
            finish(ex, 404, null, null);
            return;
        }
        tiles.get(world, tx, tz).copy().orTimeout(30, TimeUnit.SECONDS).whenCompleteAsync((stored, e) -> {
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

    /**
     * /api/far/&lt;world&gt;?t=x,z;x,z;... (up to 64): many far views in one answer. For each, in the order asked:
     * int x, int z, int length, then that many bytes (one gzip file). Length 0: never generated; -1: not ready, ask again.
     */
    private void far(HttpExchange ex, String rest) {
        World world = world(rest);
        String q = ex.getRequestURI().getRawQuery();
        java.util.List<int[]> list = new java.util.ArrayList<>();
        try {
            if (q != null && q.startsWith("t=")) {
                for (String pair : q.substring(2).split(";")) {
                    if (pair.isEmpty() || list.size() >= 64) continue;
                    String[] xz = pair.split(",");
                    int tx = Integer.parseInt(xz[0]), tz = Integer.parseInt(xz[1]);
                    if (Math.abs(tx) <= MAX_TILE && Math.abs(tz) <= MAX_TILE) list.add(new int[] {tx, tz});
                }
            }
        } catch (RuntimeException e) {
            list.clear();
        }
        if (world == null || shown.hidden(world.getName()) || list.isEmpty()) {
            finish(ex, 404, null, null);
            return;
        }
        java.util.List<CompletableFuture<Tiles.Stored>> parts = new java.util.ArrayList<>();
        for (int[] t : list) {
            parts.add(tiles.getFar(world, t[0], t[1]).copy().orTimeout(30, TimeUnit.SECONDS).exceptionally(e -> BUSY));
        }
        CompletableFuture.allOf(parts.toArray(CompletableFuture[]::new)).whenCompleteAsync((v, e) -> {
            try (ex) {
                java.io.ByteArrayOutputStream bytes = new java.io.ByteArrayOutputStream();
                java.io.DataOutputStream out = new java.io.DataOutputStream(bytes);
                for (int i = 0; i < list.size(); i++) {
                    Tiles.Stored s = parts.get(i).join();
                    out.writeInt(list.get(i)[0]);
                    out.writeInt(list.get(i)[1]);
                    if (s == BUSY) {
                        out.writeInt(-1);
                    } else if (s == null) {
                        out.writeInt(0);
                    } else {
                        byte[] b = Files.readAllBytes(s.file());
                        out.writeInt(b.length);
                        out.write(b);
                    }
                }
                ex.getResponseHeaders().set("Cache-Control", "no-store");
                send(ex, 200, "application/octet-stream", bytes.toByteArray());
            } catch (IOException err) {
                // The viewer left.
            } catch (RuntimeException err) {
                log.log(Level.WARNING, "Web request failed: " + ex.getRequestURI(), err);
            }
        }, threads);
    }

    /** Stands for "not ready" in a far answer. */
    private static final Tiles.Stored BUSY = new Tiles.Stored(null, "");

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
