package sh.aki.feathermap.paper;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.URL;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.logging.Level;
import java.util.logging.Logger;
import java.util.zip.ZipFile;
import javax.imageio.ImageIO;
import org.bukkit.entity.Player;

/**
 * Player faces for the map: the front of the head (with the hat layer) cut from the player's skin, 8 by 8 pixels.
 * Skins come only from Mojang's skin server; players without one (offline servers) get the game's default face for
 * their id, from the game files the block pictures came from. Faces are kept on disk and fetched again after a day.
 */
final class Heads {

    private static final long MAX_AGE_MS = 24 * 60 * 60 * 1000L, RETRY_MS = 5 * 60 * 1000L;
    private static final String[] DEFAULTS = {"alex", "ari", "efe", "kai", "makena", "noor", "steve", "sunny", "zuri"};

    private final Path dir;
    private final Assets assets;
    private final Logger log;
    private final Map<UUID, byte[]> faces = new ConcurrentHashMap<>();
    /** Player -> when to look again: in a day, or soon if it did not work. */
    private final Map<UUID, Long> next = new ConcurrentHashMap<>();
    private final ExecutorService worker = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "FeatherMap-heads");
        t.setDaemon(true);
        return t;
    });
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();

    Heads(Path dir, Assets assets, Logger log) {
        this.dir = dir;
        this.assets = assets;
        this.log = log;
    }

    /** The face as a PNG, or {@code null} if not made (yet). Any thread. */
    byte[] face(UUID id) {
        return faces.get(id);
    }

    /** Makes the player's face in the background if it is missing or old. Main thread (reads the profile). */
    void want(Player player) {
        UUID id = player.getUniqueId();
        long now = System.currentTimeMillis();
        if (next.getOrDefault(id, 0L) > now) return;
        next.put(id, now + RETRY_MS);
        URL skin = player.getPlayerProfile().getTextures().getSkin();
        worker.execute(() -> make(id, skin));
    }

    private void make(UUID id, URL skin) {
        Path file = dir.resolve(id + ".png");
        try {
            if (Files.isRegularFile(file)) {
                faces.putIfAbsent(id, Files.readAllBytes(file)); // an old one too, until there is a new one
                long until = Files.getLastModifiedTime(file).toMillis() + MAX_AGE_MS;
                if (until > System.currentTimeMillis()) {
                    next.put(id, until);
                    return;
                }
            }
            BufferedImage picture = null;
            if (skin != null && skin.getHost().equals("textures.minecraft.net")) {
                HttpRequest req = HttpRequest.newBuilder(URI.create(skin.toString().replace("http://", "https://")))
                        .timeout(Duration.ofSeconds(20)).build();
                HttpResponse<byte[]> res = http.send(req, HttpResponse.BodyHandlers.ofByteArray());
                if (res.statusCode() != 200) throw new IOException("HTTP " + res.statusCode());
                picture = ImageIO.read(new ByteArrayInputStream(res.body()));
            }
            if (picture == null) picture = standard(id);
            if (picture == null) return;
            byte[] png = face(picture);
            Files.createDirectories(dir);
            Files.write(file, png);
            faces.put(id, png);
            next.put(id, System.currentTimeMillis() + MAX_AGE_MS);
        } catch (IOException | RuntimeException e) {
            log.log(Level.FINE, "Could not make the face of " + id, e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /** The game's default skin for this id, as the game picks it. */
    private BufferedImage standard(UUID id) throws IOException {
        Path jar = assets.gameJar();
        if (jar == null) return null;
        String name = DEFAULTS[Math.floorMod(id.hashCode(), DEFAULTS.length * 2) % DEFAULTS.length];
        try (ZipFile zip = new ZipFile(jar.toFile())) {
            var entry = zip.getEntry("assets/minecraft/textures/entity/player/wide/" + name + ".png");
            if (entry == null) return null;
            try (InputStream in = zip.getInputStream(entry)) {
                return ImageIO.read(in);
            }
        }
    }

    /** The front of the head with the hat layer over it. */
    static byte[] face(BufferedImage skin) throws IOException {
        BufferedImage out = new BufferedImage(8, 8, BufferedImage.TYPE_INT_ARGB);
        int scale = Math.max(1, skin.getWidth() / 64);
        for (int y = 0; y < 8; y++) {
            for (int x = 0; x < 8; x++) {
                int c = skin.getRGB((8 + x) * scale, (8 + y) * scale) | 0xff000000;
                int hat = skin.getRGB((40 + x) * scale, (8 + y) * scale);
                if ((hat >>> 24) >= 128) c = hat | 0xff000000;
                out.setRGB(x, y, c);
            }
        }
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        ImageIO.write(out, "png", b);
        return b.toByteArray();
    }

    void close() {
        worker.shutdownNow();
    }
}
