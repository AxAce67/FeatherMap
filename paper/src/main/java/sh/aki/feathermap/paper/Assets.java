package sh.aki.feathermap.paper;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import io.papermc.paper.registry.RegistryAccess;
import io.papermc.paper.registry.RegistryKey;
import java.awt.color.ColorSpace;
import java.awt.image.BufferedImage;
import java.awt.image.IndexColorModel;
import java.awt.image.Raster;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.ToIntFunction;
import java.util.logging.Level;
import java.util.logging.Logger;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import javax.imageio.ImageIO;
import org.bukkit.Bukkit;
import org.bukkit.block.Biome;
import sh.aki.feathermap.core.BiomeColours;

/**
 * The game's own block pictures, for the map's real textures. They are not shipped with the plugin: when the server
 * owner agrees in config.yml, the game file is downloaded once from Mojang, checked, and the pictures are packed into
 * one image (atlas.png) with a list of which picture goes on which side of each block (atlas.json). The game's block
 * shapes (stairs, fences, torches...) and which block state uses which shape go in blocks.json. Grass, leaf and water
 * colours per biome go in biomes.json. The game's names for blocks and biomes go in names-en.json and names-ja.json.
 */
final class Assets {

    private static final String MANIFEST = "https://piston-meta.mojang.com/mc/game/version_manifest_v2.json";
    private static final String[] SIDES = {"up", "down", "north", "south", "east", "west"};
    private static final int COLUMNS = 64;
    /** Bump when packing changes, so packed files from older plugin versions are made again. */
    private static final int FORMAT = 7;
    /** Tint codes in atlas.json: 0 none, 1 grass, 2 leaves, 3 water; anything above is a fixed colour + FIXED. */
    private static final int GRASS = 1, FOLIAGE = 2, WATER = 3, FIXED = 0x1000000;

    /** The files, once made. */
    record Files3(Path atlasPng, Path atlasJson, Path biomesJson, Path blocksJson) {
        boolean exist() {
            return Files.isRegularFile(atlasPng) && Files.isRegularFile(atlasJson) && Files.isRegularFile(biomesJson)
                    && Files.isRegularFile(blocksJson);
        }
    }

    private static final Object ONE = new Object();

    private final Path dir;
    private final Logger log;
    private volatile Files3 ready;

    Assets(Path dir, Logger log) {
        this.dir = dir;
        this.log = log;
    }

    /** The game's own files, kept after the pictures are made; {@code null} if never downloaded. */
    Path gameJar() {
        Path jar = dir.resolve("minecraft-" + Bukkit.getMinecraftVersion() + ".jar");
        return Files.isRegularFile(jar) ? jar : null;
    }

    /** The files, or {@code null} while they are not made (or the owner has not agreed to the download). */
    Files3 ready() {
        return ready;
    }

    /** Makes the files on a background thread if needed; {@code onReady} runs on that thread once they are made. */
    void start(boolean accepted, Runnable onReady) {
        String version = Bukkit.getMinecraftVersion();
        Path out = dir.resolve(version).resolve("v" + FORMAT);
        Files3 files = new Files3(out.resolve("atlas.png"), out.resolve("atlas.json"), out.resolve("biomes.json"),
                out.resolve("blocks.json"));
        if (files.exist()) {
            ready = files;
            if (accepted) background(() -> makeNames(version));
            return;
        }
        if (!accepted) {
            log.info("The map shows plain colours. For real block textures, set textures.accept-download: true in config.yml"
                    + " (downloads Minecraft " + version + " from Mojang once).");
            return;
        }
        List<String> biomes = new ArrayList<>();
        for (Biome b : RegistryAccess.registryAccess().getRegistry(RegistryKey.BIOME)) biomes.add(b.getKey().toString());
        background(() -> {
            try {
                synchronized (ONE) { // a reload of the settings must not start a second download into the same file
                    if (!files.exist()) make(gameFile(version), files, biomes);
                }
                ready = files;
                log.info("Block textures ready; reload the map page to see them.");
                onReady.run();
            } catch (Exception e) {
                log.log(Level.WARNING, "Could not prepare block textures; the map keeps plain colours", e);
                return;
            }
            makeNames(version);
        });
    }

    private static void background(Runnable work) {
        Thread t = new Thread(work, "FeatherMap-textures");
        t.setDaemon(true);
        t.start();
    }

    /**
     * Block id -> the state names its shape depends on (facing, half...), read from blocks.json; {@code null} while the
     * files are not made. Tiles carry these parts of each block's state so the browser can pick the shape.
     */
    Map<String, java.util.Set<String>> properties() {
        Files3 files = ready;
        if (files == null) return null;
        try {
            JsonObject states = JsonParser.parseString(Files.readString(files.blocksJson())).getAsJsonObject().getAsJsonObject("states");
            Map<String, java.util.Set<String>> out = new HashMap<>();
            for (var e : states.entrySet()) {
                java.util.Set<String> names = new java.util.HashSet<>();
                JsonObject st = e.getValue().getAsJsonObject();
                if (st.has("v")) {
                    for (JsonElement v : st.getAsJsonArray("v")) names.addAll(v.getAsJsonArray().get(0).getAsJsonObject().keySet());
                } else {
                    for (JsonElement m : st.getAsJsonArray("m")) conditionNames(m.getAsJsonArray().get(0), names);
                }
                out.put(e.getKey(), names);
            }
            return out;
        } catch (IOException | RuntimeException e) {
            log.log(Level.WARNING, "Could not read blocks.json; stairs and fences show as boxes", e);
            return null;
        }
    }

    private static void conditionNames(JsonElement when, java.util.Set<String> names) {
        if (when == null || !when.isJsonObject()) return;
        for (var e : when.getAsJsonObject().entrySet()) {
            if (e.getKey().equals("OR") || e.getKey().equals("AND")) {
                for (JsonElement w : e.getValue().getAsJsonArray()) conditionNames(w, names);
            } else {
                names.add(e.getKey());
            }
        }
    }

    // ---- download ----

    private Path gameFile(String version) throws IOException, InterruptedException {
        Path jar = dir.resolve("minecraft-" + version + ".jar");
        if (Files.isRegularFile(jar)) return jar;
        log.info("Downloading Minecraft " + version + " from Mojang for block textures...");
        HttpClient http = client();
        JsonObject client = versionInfo(http, version).getAsJsonObject("downloads").getAsJsonObject("client");
        Files.createDirectories(dir);
        Path tmp = dir.resolve(jar.getFileName() + ".part");
        HttpResponse<Path> res = http.send(HttpRequest.newBuilder(URI.create(client.get("url").getAsString()))
                .timeout(Duration.ofMinutes(10)).build(), HttpResponse.BodyHandlers.ofFile(tmp));
        if (res.statusCode() != 200) throw new IOException("Download failed: HTTP " + res.statusCode());
        String sha1 = sha1(tmp);
        if (!sha1.equalsIgnoreCase(client.get("sha1").getAsString())) {
            Files.deleteIfExists(tmp);
            throw new IOException("Downloaded file does not match Mojang's checksum");
        }
        Files.move(tmp, jar, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        return jar;
    }

    private static HttpClient client() {
        return HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(20)).followRedirects(HttpClient.Redirect.NORMAL).build();
    }

    /** What Mojang publishes for this version: where its files are, and their checksums. */
    private static JsonObject versionInfo(HttpClient http, String version) throws IOException, InterruptedException {
        for (JsonElement v : JsonParser.parseString(text(http, MANIFEST)).getAsJsonObject().getAsJsonArray("versions")) {
            JsonObject o = v.getAsJsonObject();
            if (o.get("id").getAsString().equals(version)) return JsonParser.parseString(text(http, o.get("url").getAsString())).getAsJsonObject();
        }
        throw new IOException("Mojang does not list version " + version);
    }

    /** A small text file, refused unless it matches Mojang's checksum. */
    private static String checked(HttpClient http, String url, String sha1) throws IOException, InterruptedException {
        HttpResponse<byte[]> res = http.send(HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(60)).build(),
                HttpResponse.BodyHandlers.ofByteArray());
        if (res.statusCode() != 200) throw new IOException(url + ": HTTP " + res.statusCode());
        try {
            String got = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-1").digest(res.body()));
            if (!got.equalsIgnoreCase(sha1)) throw new IOException(url + " does not match Mojang's checksum");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
        return new String(res.body(), StandardCharsets.UTF_8);
    }

    private static String text(HttpClient http, String url) throws IOException, InterruptedException {
        HttpResponse<String> res = http.send(HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(30)).build(),
                HttpResponse.BodyHandlers.ofString());
        if (res.statusCode() != 200) throw new IOException(url + ": HTTP " + res.statusCode());
        return res.body();
    }

    private static String sha1(Path file) throws IOException {
        try (InputStream in = Files.newInputStream(file)) {
            MessageDigest md = MessageDigest.getInstance("SHA-1");
            byte[] buf = new byte[1 << 16];
            for (int n; (n = in.read(buf)) > 0; ) md.update(buf, 0, n);
            return HexFormat.of().formatHex(md.digest());
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    // ---- names ----

    private static final String OBJECTS = "https://resources.download.minecraft.net/";
    private static final String JAPANESE = "minecraft/lang/ja_jp.json";

    /** The names file for "en" or "ja"; {@code null} while it is not made. */
    Path names(String lang) {
        Path f = dir.resolve(Bukkit.getMinecraftVersion()).resolve("names-" + lang + ".json");
        return Files.isRegularFile(f) ? f : null;
    }

    /** Makes the missing names files: English is in the game file, Japanese is a download of its own (about 1 MB). */
    private void makeNames(String version) {
        try {
            Path jar = gameJar();
            if (names("en") == null && jar != null) {
                try (ZipFile zip = new ZipFile(jar.toFile())) {
                    keepNames(json(zip, "assets/minecraft/lang/en_us.json"), version, "en");
                }
            }
            if (names("ja") == null) {
                log.info("Downloading the Japanese block names from Mojang...");
                HttpClient http = client();
                JsonObject index = versionInfo(http, version).getAsJsonObject("assetIndex");
                JsonObject objects = JsonParser.parseString(checked(http, index.get("url").getAsString(), index.get("sha1").getAsString()))
                        .getAsJsonObject().getAsJsonObject("objects");
                if (!objects.has(JAPANESE)) throw new IOException("Mojang does not list " + JAPANESE);
                String hash = objects.getAsJsonObject(JAPANESE).get("hash").getAsString();
                String body = checked(http, OBJECTS + hash.substring(0, 2) + "/" + hash, hash);
                keepNames(JsonParser.parseString(body).getAsJsonObject(), version, "ja");
                log.info("Japanese block names ready.");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (IOException | RuntimeException e) {
            log.log(Level.WARNING, "Could not prepare the names of blocks; the map shows their ids. Tried again at the next start", e);
        }
    }

    private void keepNames(JsonObject all, String version, String lang) throws IOException {
        if (all == null) throw new IOException("No " + lang + " names in the game's files");
        Path out = dir.resolve(version).resolve("names-" + lang + ".json");
        Files.createDirectories(out.getParent());
        Path tmp = out.resolveSibling(out.getFileName() + ".part");
        Files.writeString(tmp, new Gson().toJson(pickNames(all)));
        Files.move(tmp, out, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
    }

    /** Only the names of blocks and biomes: { "blocks": { id: name }, "biomes": { id: name } }. */
    static JsonObject pickNames(JsonObject all) {
        JsonObject out = new JsonObject();
        for (String[] kind : new String[][] {{"blocks", "block.minecraft."}, {"biomes", "biome.minecraft."}}) {
            JsonObject names = new JsonObject();
            for (var e : all.entrySet()) {
                String id = e.getKey().startsWith(kind[1]) ? e.getKey().substring(kind[1].length()) : "";
                if (!id.isEmpty() && id.indexOf('.') < 0) names.add("minecraft:" + id, e.getValue());
            }
            out.add(kind[0], names);
        }
        return out;
    }

    // ---- packing ----

    /** One side of a block: which picture, and how it is tinted. */
    private record Face(String texture, int tint) {}

    private void make(Path jar, Files3 files, List<String> biomes) throws IOException {
        try (ZipFile zip = new ZipFile(jar.toFile())) {
            Map<String, Face[]> blocks = new LinkedHashMap<>();
            String prefix = "assets/minecraft/blockstates/";
            for (ZipEntry e : zip.stream().toList()) {
                String n = e.getName();
                if (!n.startsWith(prefix) || !n.endsWith(".json")) continue;
                String id = n.substring(prefix.length(), n.length() - 5);
                Face[] faces = faces(zip, id);
                if (faces == null && Furniture.plain(id) != null) faces = all(new Face(Furniture.plain(id), 0));
                if (faces != null) blocks.put("minecraft:" + id, faces);
            }

            // One slot of 16×16 per picture.
            Map<String, Integer> slots = new LinkedHashMap<>();
            List<BufferedImage> pictures = new ArrayList<>();
            Map<String, int[][]> out = new LinkedHashMap<>();
            for (var entry : blocks.entrySet()) {
                boolean leaves = entry.getKey().endsWith("leaves");
                int[] f = new int[6], t = new int[6];
                for (int i = 0; i < 6; i++) {
                    Face face = entry.getValue()[i];
                    f[i] = -1;
                    if (face == null) continue;
                    String slotKey = face.texture() + (leaves ? "#filled" : "");
                    Integer slot = slots.get(slotKey);
                    if (slot == null) {
                        BufferedImage img = picture(zip, face.texture(), leaves);
                        if (img == null) continue;
                        slot = pictures.size();
                        pictures.add(img);
                        slots.put(slotKey, slot);
                    }
                    f[i] = slot;
                    t[i] = face.tint();
                }
                out.put(entry.getKey(), new int[][] {f, t});
            }

            ToIntFunction<String> pick = texture -> {
                Integer slot = slots.get(texture);
                if (slot == null) {
                    BufferedImage img;
                    try {
                        img = picture(zip, texture, false);
                    } catch (IOException e) {
                        throw new java.io.UncheckedIOException(e);
                    }
                    if (img == null) return -1;
                    slot = pictures.size();
                    pictures.add(img);
                    slots.put(texture, slot);
                }
                return slot;
            };
            Shapes shapes = new Shapes(zip, pick);
            Furniture furniture = new Furniture(pick, shapes.models());
            Map<String, Object> states = new LinkedHashMap<>();
            Map<String, Integer> tints = new LinkedHashMap<>();
            for (String id : blocks.keySet()) {
                String bare = id.substring(10);
                Object st = shapes.state(bare, bare.equals("bell") ? furniture.bell() : -1);
                if (st == null) st = furniture.state(bare);
                if (st != null) states.put(id, st);
                tints.put(id, tint(bare));
            }

            int rows = (pictures.size() + COLUMNS - 1) / COLUMNS;
            int height = Integer.highestOneBit(Math.max(1, rows * 16 - 1)) << 1;
            BufferedImage atlas = new BufferedImage(COLUMNS * 16, height, BufferedImage.TYPE_INT_ARGB);
            for (int i = 0; i < pictures.size(); i++) {
                atlas.getRaster().setDataElements((i % COLUMNS) * 16, (i / COLUMNS) * 16, 16, 16,
                        pictures.get(i).getRGB(0, 0, 16, 16, null, 0, 16));
            }
            Files.createDirectories(files.atlasPng().getParent());
            Path tmp = files.atlasPng().resolveSibling("atlas.png.tmp");
            ImageIO.write(atlas, "png", tmp.toFile());
            Files.move(tmp, files.atlasPng(), StandardCopyOption.REPLACE_EXISTING);

            Map<String, Object> json = new LinkedHashMap<>();
            json.put("size", new int[] {atlas.getWidth(), atlas.getHeight()});
            Map<String, Object> list = new LinkedHashMap<>();
            out.forEach((k, v) -> list.put(k, Map.of("f", v[0], "t", v[1])));
            json.put("blocks", list);
            Files.writeString(files.atlasJson(), new Gson().toJson(json));
            Map<String, Object> blocksJson = new LinkedHashMap<>();
            blocksJson.put("states", states);
            blocksJson.put("models", shapes.models());
            blocksJson.put("tints", tints);
            Files.writeString(files.blocksJson(), new Gson().toJson(blocksJson));

            BiomeColours colours = new BiomeColours(map(zip, "grass"), map(zip, "foliage"));
            Map<String, int[]> b = new LinkedHashMap<>();
            for (String id : biomes) {
                var c = colours.of(id);
                b.put(id, new int[] {c.grass(), c.foliage(), c.water()});
            }
            Files.writeString(files.biomesJson(), new Gson().toJson(b));
            log.info("Packed " + pictures.size() + " block pictures and " + shapes.models().size() + " shapes for "
                    + blocks.size() + " blocks.");
        }
    }

    /** The picture for each side of a block's usual look, or {@code null} if it has no plain model (chests, signs). */
    private Face[] faces(ZipFile zip, String id) throws IOException {
        if (id.equals("water") || id.equals("bubble_column")) return all(new Face("block/water_still", WATER));
        if (id.equals("lava")) return all(new Face("block/lava_still", 0));
        JsonObject state = json(zip, "assets/minecraft/blockstates/" + id + ".json");
        if (state == null) return null;
        String model = null;
        if (state.has("variants")) {
            for (var e : state.getAsJsonObject("variants").entrySet()) {
                model = modelName(e.getValue());
                break;
            }
        } else if (state.has("multipart")) {
            JsonArray parts = state.getAsJsonArray("multipart");
            if (!parts.isEmpty()) model = modelName(parts.get(0).getAsJsonObject().get("apply"));
        }
        if (model == null) return null;

        Map<String, String> textures = new HashMap<>();
        JsonArray elements = null;
        for (int depth = 0; model != null && depth < 16; depth++) {
            JsonObject m = json(zip, "assets/minecraft/models/" + strip(model) + ".json");
            if (m == null) break;
            if (m.has("textures")) {
                for (var e : m.getAsJsonObject("textures").entrySet()) {
                    String t = Shapes.texture(e.getValue());
                    if (t != null) textures.putIfAbsent(e.getKey(), t);
                }
            }
            if (elements == null && m.has("elements")) elements = m.getAsJsonArray("elements");
            model = m.has("parent") ? m.get("parent").getAsString() : null;
        }
        if (elements == null) return null;

        Face[] faces = new Face[6];
        boolean any = false;
        for (int i = 0; i < 6; i++) {
            for (JsonElement el : elements) {
                JsonObject f = el.getAsJsonObject().getAsJsonObject("faces");
                if (f == null || !f.has(SIDES[i])) continue;
                JsonObject face = f.getAsJsonObject(SIDES[i]);
                String tex = resolve(textures, face.get("texture").getAsString());
                if (tex == null) break;
                faces[i] = new Face(strip(tex), face.has("tintindex") ? tint(id) : 0);
                any = true;
                break;
            }
        }
        return any ? faces : null;
    }

    private static Face[] all(Face f) {
        return new Face[] {f, f, f, f, f, f};
    }

    private static String modelName(JsonElement v) {
        if (v == null) return null;
        if (v.isJsonArray()) v = v.getAsJsonArray().isEmpty() ? null : v.getAsJsonArray().get(0);
        return v != null && v.isJsonObject() && v.getAsJsonObject().has("model") ? v.getAsJsonObject().get("model").getAsString() : null;
    }

    private static String resolve(Map<String, String> textures, String ref) {
        for (int i = 0; i < 10 && ref != null && ref.startsWith("#"); i++) ref = textures.get(ref.substring(1));
        return ref == null || ref.startsWith("#") ? null : ref;
    }

    private static String strip(String name) {
        return name.startsWith("minecraft:") ? name.substring(10) : name;
    }

    private static final Map<String, Integer> DYES = Map.ofEntries(
            Map.entry("white", 0xf9fffe), Map.entry("orange", 0xf9801d), Map.entry("magenta", 0xc74ebd), Map.entry("light_blue", 0x3ab3da),
            Map.entry("yellow", 0xfed83d), Map.entry("lime", 0x80c71f), Map.entry("pink", 0xf38baa), Map.entry("gray", 0x474f52),
            Map.entry("light_gray", 0x9d9d97), Map.entry("cyan", 0x169c9c), Map.entry("purple", 0x8932b8), Map.entry("blue", 0x3c44aa),
            Map.entry("brown", 0x835432), Map.entry("green", 0x5e7c16), Map.entry("red", 0xb02e26), Map.entry("black", 0x1d1d21));

    /** Which colour a tinted side takes; some models ask for one although the game gives them none. */
    static int tint(String id) {
        return switch (id) {
            case "cherry_leaves", "pale_oak_leaves", "bamboo", "bamboo_sapling", "stonecutter", "lava_cauldron", "powder_snow_cauldron" -> 0;
            case "water_cauldron" -> WATER;
            case "leaf_litter" -> FIXED | 0xa07b4f; // dry leaves, about as in a forest
            case "spruce_leaves" -> FIXED | 0x619961;
            case "birch_leaves" -> FIXED | 0x80a755;
            case "lily_pad" -> FIXED | 0x208030;
            case "redstone_wire" -> FIXED | 0xa01010;
            case "pumpkin_stem", "melon_stem", "attached_pumpkin_stem", "attached_melon_stem" -> FIXED | 0x8ab33e;
            default -> id.endsWith("_banner") ? FIXED | DYES.get(id.replaceAll("(_wall)?_banner$", "")) : id.endsWith("leaves") || id.equals("vine") ? FOLIAGE : GRASS;
        };
    }

    /**
     * The picture with its colours as they stand in the file. Java takes black-and-white ones (stone, grass, leaves) for
     * linear light and would hand them out far too bright.
     */
    static BufferedImage plain(BufferedImage src) {
        if (src == null || src.getColorModel().getColorSpace().getType() != ColorSpace.TYPE_GRAY
                || src.getColorModel() instanceof IndexColorModel) return src;
        Raster data = src.getRaster();
        int max = (1 << src.getColorModel().getComponentSize(0)) - 1;
        BufferedImage out = new BufferedImage(src.getWidth(), src.getHeight(), BufferedImage.TYPE_INT_ARGB);
        for (int y = 0; y < src.getHeight(); y++) for (int x = 0; x < src.getWidth(); x++) {
            int v = data.getSample(x, y, 0) * 255 / max;
            int alpha = data.getNumBands() > 1 ? data.getSample(x, y, 1) * 255 / max : 255;
            out.setRGB(x, y, alpha << 24 | v << 16 | v << 8 | v);
        }
        return out;
    }

    /** A 16×16 picture: the first frame of animated ones, or a {@link Furniture#cut} part of a sheet; leaves get their gaps filled so they draw solid from afar. */
    private static BufferedImage picture(ZipFile zip, String texture, boolean fillGaps) throws IOException {
        int at = texture.indexOf('@');
        ZipEntry e = zip.getEntry("assets/minecraft/textures/" + (at < 0 ? texture : texture.substring(0, at)) + ".png");
        if (e == null) return null;
        BufferedImage src;
        try (InputStream in = zip.getInputStream(e)) {
            src = plain(ImageIO.read(in));
        }
        if (src == null) return null;
        int w = src.getWidth();
        BufferedImage img = new BufferedImage(16, 16, BufferedImage.TYPE_INT_ARGB);
        if (at >= 0) {
            int[] r = java.util.Arrays.stream(texture.substring(at + 1).split(",")).mapToInt(Integer::parseInt).toArray();
            int pw = Math.min(16, r[2]), ph = Math.min(16, r[3]);
            // Smaller pictures go on with their edge, so that nothing shows through where two sides meet.
            for (int y = 0; y < 16; y++) for (int x = 0; x < 16; x++) {
                int sx = r[0] + Math.min(x, pw - 1) * r[2] / pw, sy = r[1] + Math.min(y, ph - 1) * r[3] / ph;
                if (sx < w && sy < src.getHeight()) img.setRGB(x, y, src.getRGB(sx, sy));
            }
            return img;
        }
        for (int y = 0; y < 16; y++) for (int x = 0; x < 16; x++) img.setRGB(x, y, src.getRGB(x * w / 16, y * w / 16));
        if (fillGaps) {
            long r = 0, g = 0, b = 0, n = 0;
            for (int y = 0; y < 16; y++) for (int x = 0; x < 16; x++) {
                int c = img.getRGB(x, y);
                if ((c >>> 24) < 128) continue;
                r += (c >> 16) & 255; g += (c >> 8) & 255; b += c & 255; n++;
            }
            // The average colour in shadow, like the leaves deeper in the tree showing through the gaps in the game.
            int fill = n == 0 ? 0xff000000
                    : 0xff000000 | (int) (r / n * 11 / 20) << 16 | (int) (g / n * 11 / 20) << 8 | (int) (b / n * 11 / 20);
            for (int y = 0; y < 16; y++) for (int x = 0; x < 16; x++) {
                if ((img.getRGB(x, y) >>> 24) < 128) img.setRGB(x, y, fill);
            }
        }
        return img;
    }

    private static int[] map(ZipFile zip, String name) throws IOException {
        ZipEntry e = zip.getEntry("assets/minecraft/textures/colormap/" + name + ".png");
        if (e == null) throw new IOException("missing colour map " + name);
        try (InputStream in = zip.getInputStream(e)) {
            BufferedImage img = ImageIO.read(in);
            return img.getRGB(0, 0, 256, 256, null, 0, 256);
        }
    }

    private static JsonObject json(ZipFile zip, String path) throws IOException {
        ZipEntry e = zip.getEntry(path);
        if (e == null) return null;
        try (InputStreamReader r = new InputStreamReader(zip.getInputStream(e), StandardCharsets.UTF_8)) {
            return JsonParser.parseReader(r).getAsJsonObject();
        }
    }
}
