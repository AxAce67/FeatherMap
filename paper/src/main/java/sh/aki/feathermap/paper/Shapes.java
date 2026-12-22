package sh.aki.feathermap.paper;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.ToIntFunction;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Reads the game's block shapes from its own files, in a compact form for the browser (blocks.json):
 *
 * <ul>
 *   <li>{@code states}: per block, either {@code {"v": [[condition, parts], ...]}} (the first variant whose condition
 *       matches the state is used) or {@code {"m": [[when, parts], ...]}} (every matching part is drawn). A condition is
 *       an object of state names to values; {@code when} keeps the game's own form (values like {@code "a|b"}, and
 *       {@code OR}/{@code AND} lists).
 *   <li>A part: {@code [model, x quarter turns, y quarter turns, uvlock 0/1]}.
 *   <li>{@code models}: a list of models, each a list of boxes: {@code [x1,y1,z1, x2,y2,z2, turn, face × 6]} with sides
 *       in the order up, down, north, south, east, west. {@code turn} is 0 or {@code [axis 0/1/2, angle, ox, oy, oz,
 *       rescale 0/1]}; a face is 0 or {@code [picture, u1, v1, u2, v2, rotation, tinted 0/1, cull side or -1]}.
 * </ul>
 */
final class Shapes {

    private static final List<String> SIDES = List.of("up", "down", "north", "south", "east", "west");

    private final ZipFile zip;
    private final ToIntFunction<String> slot;
    private final Map<String, Integer> index = new HashMap<>();
    private final List<Object> models = new ArrayList<>();

    /** {@code slot}: picture number for a texture name like "block/stone", or -1 if there is none. */
    Shapes(ZipFile zip, ToIntFunction<String> slot) {
        this.zip = zip;
        this.slot = slot;
    }

    List<Object> models() {
        return models;
    }

    /** The shapes of one block by state ({@code extra}: a model added to each, or -1), or {@code null} if it has none the map can draw. */
    Object state(String id, int extra) {
        JsonObject state = json("assets/minecraft/blockstates/" + id + ".json");
        if (state == null) return null;
        List<Object> out = new ArrayList<>();
        if (state.has("variants")) {
            for (var e : state.getAsJsonObject("variants").entrySet()) {
                List<Object> parts = parts(e.getValue());
                if (parts.isEmpty()) continue;
                if (extra >= 0) parts = List.of(parts.get(0), List.of(extra, 0, 0, 0));
                Map<String, String> cond = new LinkedHashMap<>();
                if (!e.getKey().isEmpty()) {
                    for (String pair : e.getKey().split(",")) {
                        int eq = pair.indexOf('=');
                        if (eq > 0) cond.put(pair.substring(0, eq), pair.substring(eq + 1));
                    }
                }
                out.add(List.of(cond, parts));
            }
            return out.isEmpty() ? null : Map.of("v", out);
        }
        if (state.has("multipart")) {
            for (JsonElement e : state.getAsJsonArray("multipart")) {
                JsonObject p = e.getAsJsonObject();
                List<Object> parts = parts(p.get("apply"));
                if (parts.isEmpty()) continue;
                out.add(Arrays.asList(p.has("when") ? p.get("when") : new JsonObject(), parts));
            }
            return out.isEmpty() ? null : Map.of("m", out);
        }
        return null;
    }

    /** A variant is one model or a random pick of several: the map always takes the first. */
    private List<Object> parts(JsonElement v) {
        if (v != null && v.isJsonArray()) v = v.getAsJsonArray().isEmpty() ? null : v.getAsJsonArray().get(0);
        if (v == null || !v.isJsonObject() || !v.getAsJsonObject().has("model")) return List.of();
        JsonObject o = v.getAsJsonObject();
        int m = model(o.get("model").getAsString());
        if (m < 0) return List.of();
        int x = o.has("x") ? Math.floorMod(o.get("x").getAsInt() / 90, 4) : 0;
        int y = o.has("y") ? Math.floorMod(o.get("y").getAsInt() / 90, 4) : 0;
        int uvlock = o.has("uvlock") && o.get("uvlock").getAsBoolean() ? 1 : 0;
        return List.of(List.of(m, x, y, uvlock));
    }

    /** The model's number, or -1 if it has no boxes (chests, signs and others the game draws in code). */
    private int model(String name) {
        Integer known = index.get(name);
        if (known != null) return known;
        Map<String, String> textures = new HashMap<>();
        JsonArray elements = null;
        String m = name;
        for (int depth = 0; m != null && depth < 16; depth++) {
            JsonObject j = json("assets/minecraft/models/" + strip(m) + ".json");
            if (j == null) break;
            if (j.has("textures")) {
                for (var e : j.getAsJsonObject("textures").entrySet()) {
                    String t = texture(e.getValue());
                    if (t != null) textures.putIfAbsent(e.getKey(), t);
                }
            }
            if (elements == null && j.has("elements")) elements = j.getAsJsonArray("elements");
            m = j.has("parent") ? j.get("parent").getAsString() : null;
        }
        int result = -1;
        if (elements != null) {
            List<Object> boxes = new ArrayList<>();
            for (JsonElement el : elements) {
                Object box = box(el.getAsJsonObject(), textures);
                if (box != null) boxes.add(box);
            }
            if (!boxes.isEmpty()) {
                result = models.size();
                models.add(boxes);
            }
        }
        index.put(name, result);
        return result;
    }

    private Object box(JsonObject el, Map<String, String> textures) {
        double[] from = vec(el.getAsJsonArray("from")), to = vec(el.getAsJsonArray("to"));
        List<Object> out = new ArrayList<>(13);
        for (double d : from) out.add(num(d));
        for (double d : to) out.add(num(d));
        Object turn = 0;
        if (el.has("rotation")) {
            JsonObject r = el.getAsJsonObject("rotation");
            String axisName = r.has("axis") ? r.get("axis").getAsString() : "y";
            double angle = r.has("angle") ? r.get("angle").getAsDouble() : 0;
            if (!r.has("axis")) {
                // Since 26.3 also a turn for each axis. The game uses it to turn further around one of them.
                double x = turn(r, "x"), y = turn(r, "y"), z = turn(r, "z");
                boolean over = Math.abs(x) == 180 && Math.abs(z) == 180; // the same as turning the rest of the way around y
                if (over || x == 0 && z == 0) angle = over ? 180 - y : y;
                else if (y == 0 && z == 0) { axisName = "x"; angle = x; }
                else if (x == 0 && y == 0) { axisName = "z"; angle = z; }
            }
            if (angle != 0) {
                double[] o = r.has("origin") ? vec(r.getAsJsonArray("origin")) : new double[] {8, 8, 8};
                int axis = "xyz".indexOf(axisName);
                boolean rescale = r.has("rescale") && r.get("rescale").getAsBoolean();
                turn = List.of(axis, num(angle), num(o[0]), num(o[1]), num(o[2]), rescale ? 1 : 0);
            }
        }
        out.add(turn);
        JsonObject faces = el.getAsJsonObject("faces");
        boolean any = false;
        for (int side = 0; side < 6; side++) {
            JsonObject f = faces == null ? null : faces.getAsJsonObject(SIDES.get(side));
            Object face = f == null ? null : face(f, side, from, to, textures);
            out.add(face == null ? 0 : face);
            any |= face != null;
        }
        return any ? out : null;
    }

    private static double turn(JsonObject rotation, String axis) {
        return rotation.has(axis) ? rotation.get(axis).getAsDouble() : 0;
    }

    /** The picture's name in a model's texture list: plain text, or since Minecraft 26.1 also an object with "sprite". */
    static String texture(JsonElement e) {
        if (e.isJsonObject()) e = e.getAsJsonObject().get("sprite");
        return e != null && e.isJsonPrimitive() ? e.getAsString() : null;
    }

    private Object face(JsonObject f, int side, double[] a, double[] b, Map<String, String> textures) {
        String tex = resolve(textures, f.get("texture").getAsString());
        if (tex == null) return null;
        int picture = slot.applyAsInt(strip(tex));
        if (picture < 0) return null;
        double[] uv = f.has("uv") ? vec(f.getAsJsonArray("uv")) : switch (side) {
            case 0 -> new double[] {a[0], a[2], b[0], b[2]};
            case 1 -> new double[] {a[0], 16 - b[2], b[0], 16 - a[2]};
            case 2 -> new double[] {16 - b[0], 16 - b[1], 16 - a[0], 16 - a[1]};
            case 3 -> new double[] {a[0], 16 - b[1], b[0], 16 - a[1]};
            case 4 -> new double[] {16 - b[2], 16 - b[1], 16 - a[2], 16 - a[1]};
            default -> new double[] {a[2], 16 - b[1], b[2], 16 - a[1]};
        };
        int rotation = f.has("rotation") ? Math.floorMod(f.get("rotation").getAsInt() / 90, 4) : 0;
        int tinted = f.has("tintindex") ? 1 : 0;
        int cull = f.has("cullface") ? SIDES.indexOf(f.get("cullface").getAsString().replace("bottom", "down")) : -1;
        return List.of(picture, num(uv[0]), num(uv[1]), num(uv[2]), num(uv[3]), rotation, tinted, cull);
    }

    /** Whole numbers without ".0", to keep the file small. */
    private static Number num(double d) {
        return d == Math.rint(d) ? (Number) (int) d : (Number) d;
    }

    private static double[] vec(JsonArray a) {
        double[] v = new double[a.size()];
        for (int i = 0; i < v.length; i++) v[i] = a.get(i).getAsDouble();
        return v;
    }

    private static String resolve(Map<String, String> textures, String ref) {
        for (int i = 0; i < 10 && ref != null && ref.startsWith("#"); i++) ref = textures.get(ref.substring(1));
        return ref == null || ref.startsWith("#") ? null : ref;
    }

    private static String strip(String name) {
        return name.startsWith("minecraft:") ? name.substring(10) : name;
    }

    private JsonObject json(String path) {
        ZipEntry e = zip.getEntry(path);
        if (e == null) return null;
        try (InputStreamReader r = new InputStreamReader(zip.getInputStream(e), StandardCharsets.UTF_8)) {
            return JsonParser.parseReader(r).getAsJsonObject();
        } catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
    }
}
