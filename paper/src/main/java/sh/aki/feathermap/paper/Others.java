package sh.aki.feathermap.paper;

import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.logging.Logger;

/**
 * The other servers whose maps this page shows too: "servers" in config.yml. Each runs FeatherMap itself and makes
 * its own tiles; this one only passes answers on, so the others need not be reachable from outside. They are asked
 * how they are only while someone has the page open.
 */
final class Others {

    /** This server's own entry in the list. */
    static final String THIS = "this";
    private static final long EVERY_MS = 1500, EVERY_DOWN_MS = 8000, GONE_MS = 8000;

    /** What may be asked of another server through this page. */
    private static final List<String> OPEN = List.of("/api/tile/", "/api/far/", "/api/head/", "/api/names/", "/api/changes", "/api/pins",
            "/api/markers", "/api/icon.png", "/api/atlas.png", "/api/atlas.json", "/api/biomes.json", "/api/blocks.json");

    private static final class Other {
        final String id, name, address;
        volatile JsonObject self; // its last answer
        volatile long answered, asked;
        volatile CompletableFuture<Void> asking = CompletableFuture.completedFuture(null);

        Other(String id, String name, String address) {
            this.id = id;
            this.name = name;
            this.address = address;
        }

        boolean up() {
            return self != null && System.currentTimeMillis() - answered < GONE_MS + EVERY_MS;
        }
    }

    private final HttpClient http = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1)
            .connectTimeout(Duration.ofSeconds(3)).followRedirects(HttpClient.Redirect.NEVER).build();
    private final Map<String, Other> others = new LinkedHashMap<>();
    /** Every server on the page in its order; {@link #THIS} stands for this one. */
    private final List<String> order = new ArrayList<>();

    Others(Map<String, Settings.Entry> servers, Logger log) {
        if (!servers.containsKey(THIS)) order.add(THIS);
        for (var e : servers.entrySet()) {
            String id = e.getKey(), address = e.getValue().address().replaceAll("/+$", "");
            if (e.getValue().hidden()) continue;
            if (!id.equals(THIS)) {
                if (!id.matches("[A-Za-z0-9_-]+")) {
                    log.warning("servers: \"" + id + "\" is left out; use only letters, digits, - and _ (the shown name can be anything)");
                    continue;
                }
                if (!usable(address)) {
                    log.warning("servers: \"" + id + "\" is left out; its address must look like http://10.0.0.2:8190");
                    continue;
                }
                others.put(id, new Other(id, e.getValue().name(), address));
            }
            order.add(id);
        }
    }

    private static boolean usable(String address) {
        try {
            URI u = URI.create(address);
            return ("http".equals(u.getScheme()) || "https".equals(u.getScheme())) && u.getHost() != null && u.getRawQuery() == null && u.getRawFragment() == null;
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    void close() {
        http.shutdownNow();
    }

    /** Whether each other server answers, by its name. Asks them first. */
    CompletableFuture<Map<String, Boolean>> state() {
        return ask().thenApply(v -> {
            Map<String, Boolean> out = new LinkedHashMap<>();
            for (Other o : others.values()) out.put(o.name.isEmpty() ? o.id : o.name, o.up());
            return out;
        });
    }

    /** All servers with their worlds and players, {@code own} being this server's part. */
    CompletableFuture<String> all(String own) {
        return ask().thenApply(v -> {
            StringBuilder b = new StringBuilder("[");
            for (String id : order) {
                if (b.length() > 1) b.append(',');
                Other o = others.get(id);
                JsonObject self = new JsonObject();
                if (o == null) {
                    self = JsonParser.parseString(own).getAsJsonObject();
                } else if (o.self != null) {
                    self = o.self.deepCopy();
                }
                boolean up = o == null || o.up();
                if (!up) self.remove("people");
                if (o != null && !o.name.isEmpty()) self.addProperty("name", o.name);
                if (!self.has("name")) self.addProperty("name", id);
                self.addProperty("id", id);
                self.addProperty("up", up);
                b.append(self);
            }
            return b.append(']').toString();
        });
    }

    /** Asks those whose answer is old. Waits, briefly, only for one not heard from yet or whose answer is too old to show. */
    private CompletableFuture<Void> ask() {
        List<CompletableFuture<Void>> wait = new ArrayList<>();
        for (Other o : others.values()) {
            long now = System.currentTimeMillis();
            boolean first = o.asked == 0, old = o.self != null && now - o.answered > GONE_MS && now - o.asked > GONE_MS;
            synchronized (o) {
                if (o.asking.isDone() && now - o.asked >= (o.up() || first ? EVERY_MS : EVERY_DOWN_MS)) {
                    o.asked = now;
                    HttpRequest r = HttpRequest.newBuilder(URI.create(o.address + "/api/self")).timeout(Duration.ofSeconds(5)).build();
                    o.asking = http.sendAsync(r, HttpResponse.BodyHandlers.ofString()).handle((res, e) -> {
                        if (e == null && res.statusCode() == 200) {
                            try {
                                JsonObject self = JsonParser.parseString(res.body()).getAsJsonObject();
                                if (self.has("worlds")) {
                                    o.self = self;
                                    o.answered = System.currentTimeMillis();
                                }
                            } catch (JsonParseException | IllegalStateException bad) {
                                // something else answers there: the same as no answer
                            }
                        }
                        return null;
                    });
                }
            }
            if (first || old) wait.add(o.asking);
        }
        return CompletableFuture.allOf(wait.toArray(CompletableFuture[]::new)).completeOnTimeout(null, 2, TimeUnit.SECONDS);
    }

    /**
     * Passes a request on: {@code path} as sent by the browser, still encoded. {@code null} if there is no such server
     * or this is nothing to ask of one.
     */
    CompletableFuture<HttpResponse<byte[]>> pass(String id, String path, String query, String encoding, String tag) {
        Other o = others.get(id);
        if (o == null || path.contains("..") || path.toLowerCase(java.util.Locale.ROOT).contains("%2e") || OPEN.stream().noneMatch(path::startsWith)) return null;
        HttpRequest.Builder r;
        try {
            r = HttpRequest.newBuilder(URI.create(o.address + path + (query == null ? "" : "?" + query))).timeout(Duration.ofSeconds(35));
        } catch (IllegalArgumentException e) {
            return null;
        }
        if (encoding != null && encoding.contains("gzip")) r.header("Accept-Encoding", "gzip");
        if (tag != null && tag.matches("[\\x21-\\x7e]+")) r.header("If-None-Match", tag);
        return http.sendAsync(r.build(), HttpResponse.BodyHandlers.ofByteArray());
    }
}
