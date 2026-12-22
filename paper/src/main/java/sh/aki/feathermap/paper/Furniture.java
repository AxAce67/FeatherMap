package sh.aki.feathermap.paper;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.IntUnaryOperator;
import java.util.function.ToIntFunction;
import java.util.function.UnaryOperator;

/**
 * Shapes for blocks the game draws in code instead of from its block files: chests, beds, signs, banners, heads,
 * shulker boxes, pots, conduits, bells and the End's portals. Their boxes are listed here the way the game builds them,
 * with pictures cut out of its own entity textures. The result has the same form as in {@link Shapes}.
 */
final class Furniture {

    private static final List<String> COLOURS = List.of("white", "orange", "magenta", "light_blue", "yellow", "lime", "pink",
            "gray", "light_gray", "cyan", "purple", "blue", "brown", "green", "red", "black");
    private static final Set<String> HEADS = Set.of("skeleton", "wither_skeleton", "zombie", "creeper", "player", "piglin", "dragon");
    /** Quarter turns that bring a shape made facing north to face this way. */
    private static final Map<String, Integer> FACING = Map.of("north", 0, "east", 1, "south", 2, "west", 3);

    private final ToIntFunction<String> slot;
    private final List<Object> models;

    /** {@code slot}: picture number for a texture name (see {@link #cut}), or -1; {@code models}: where new shapes go. */
    Furniture(ToIntFunction<String> slot, List<Object> models) {
        this.slot = slot;
        this.models = models;
    }

    /** A part of a texture as a picture of its own: "entity/chest/normal@14,14,14,14" (x, y, width, height). */
    static String cut(String texture, int x, int y, int w, int h) {
        return texture + "@" + x + "," + y + "," + w + "," + h;
    }

    /** What the block looks like from far away, as a plain texture name; {@code null} for blocks that are not drawn here. */
    static String plain(String id) {
        for (String c : COLOURS) {
            if (id.equals(c + "_bed") || id.equals(c + "_banner") || id.equals(c + "_wall_banner")) return "block/" + c + "_wool";
            if (id.equals(c + "_shulker_box")) return "block/" + id;
        }
        if (id.equals("shulker_box")) return "block/shulker_box";
        if (id.endsWith("_sign")) return wood(id).equals("bamboo") ? "block/bamboo_planks" : "block/" + wood(id) + "_planks";
        if (id.equals("ender_chest")) return "block/obsidian";
        if (chest(id) != null) return id.contains("copper") ? "block/" + id.replace("waxed_", "").replace("_chest", "").replaceAll("^copper$", "copper_block") : "block/oak_planks";
        if (head(id) != null) return switch (head(id)) {
            case "skeleton" -> "block/bone_block_side";
            case "wither_skeleton", "dragon" -> "block/coal_block";
            case "zombie", "creeper" -> "block/moss_block";
            default -> "block/terracotta";
        };
        return switch (id) {
            case "decorated_pot" -> "block/terracotta";
            case "conduit" -> "block/conduit";
            case "end_portal", "end_gateway" -> "block/black_concrete";
            default -> null;
        };
    }

    /** The shapes of one block by state as in blocks.json, or {@code null} if the game's block files have them. */
    Object state(String id) {
        List<Object> out = new ArrayList<>();
        if (chest(id) != null) {
            String t = "entity/chest/" + chest(id);
            boolean single = id.equals("ender_chest");
            for (String type : single ? List.of("") : List.of("single", "left", "right")) {
                int m = chestModel(type.equals("left") || type.equals("right") ? t + "_" + type : t, type);
                // Made facing south, as the game does.
                for (var f : FACING.entrySet()) {
                    add(out, single ? Map.of("facing", f.getKey()) : Map.of("facing", f.getKey(), "type", type), m, 0, f.getValue() + 2);
                }
            }
        } else if (id.endsWith("_bed")) {
            for (String part : List.of("head", "foot")) {
                int m = bed("entity/bed/" + id.substring(0, id.length() - 4), part.equals("head"));
                for (var f : FACING.entrySet()) add(out, Map.of("facing", f.getKey(), "part", part), m, 0, f.getValue());
            }
        } else if (id.endsWith("_wall_hanging_sign")) {
            int m = hangingSign("entity/signs/hanging/" + wood(id), true, false, 0);
            for (var f : FACING.entrySet()) add(out, Map.of("facing", f.getKey()), m, 0, f.getValue() + 2);
        } else if (id.endsWith("_hanging_sign")) {
            for (String attached : List.of("true", "false")) {
                around(out, attached, step -> hangingSign("entity/signs/hanging/" + wood(id), false, attached.equals("true"), step));
            }
        } else if (id.endsWith("_wall_sign")) {
            int m = sign("entity/signs/" + wood(id), true, 0);
            for (var f : FACING.entrySet()) add(out, Map.of("facing", f.getKey()), m, 0, f.getValue() + 2);
        } else if (id.endsWith("_sign")) {
            around(out, null, step -> sign("entity/signs/" + wood(id), false, step));
        } else if (id.endsWith("_wall_banner")) {
            int m = banner(true, 0);
            for (var f : FACING.entrySet()) add(out, Map.of("facing", f.getKey()), m, 0, f.getValue() + 2);
        } else if (id.endsWith("_banner")) {
            around(out, null, step -> banner(false, step));
        } else if (head(id) != null) {
            if (id.contains("_wall_")) {
                int m = head(head(id), true, 0);
                for (var f : FACING.entrySet()) add(out, Map.of("facing", f.getKey()), m, 0, f.getValue());
            } else {
                around(out, null, step -> head(head(id), false, step));
            }
        } else if (id.endsWith("shulker_box")) {
            String colour = id.equals("shulker_box") ? "" : "_" + id.substring(0, id.length() - 12);
            int m = shulker("entity/shulker/shulker" + colour);
            add(out, Map.of("facing", "up"), m, 0, 0);
            add(out, Map.of("facing", "down"), m, 2, 0);
            for (var f : FACING.entrySet()) add(out, Map.of("facing", f.getKey()), m, 1, f.getValue());
        } else if (id.equals("decorated_pot")) {
            int m = pot();
            for (var f : FACING.entrySet()) add(out, Map.of("facing", f.getKey()), m, 0, f.getValue());
        } else if (id.equals("conduit")) {
            add(out, Map.of(), model(box("entity/conduit/base", 0, 0, 5, 5, 5, 6, 6, 6, p -> p, 0)), 0, 0);
        } else if (id.equals("end_portal")) {
            add(out, Map.of(), model(slab(12)), 0, 0);
        } else if (id.equals("end_gateway")) {
            add(out, Map.of(), model(slab(16)), 0, 0);
        }
        return out.isEmpty() ? null : Map.of("v", out);
    }

    /** What hangs in a bell's frame; the frame itself is in the block files. */
    int bell() {
        List<Object> boxes = box("entity/bell/bell_body", 0, 0, 5, 6, 5, 6, 7, 6, p -> p, 0);
        boxes.addAll(box("entity/bell/bell_body", 0, 13, 4, 4, 4, 8, 2, 8, p -> p, 0));
        return model(boxes);
    }

    // ---- names ----

    private static String wood(String id) {
        return id.replaceAll("(_wall)?(_hanging)?_sign$", "");
    }

    private static String chest(String id) {
        return switch (id) {
            case "chest" -> "normal";
            case "trapped_chest" -> "trapped";
            case "ender_chest" -> "ender";
            case "copper_chest", "waxed_copper_chest" -> "copper";
            default -> id.endsWith("_copper_chest") ? "copper_" + id.replace("waxed_", "").replace("_copper_chest", "") : null;
        };
    }

    private static String head(String id) {
        String kind = id.replaceAll("(_wall)?_(skull|head)$", "");
        return !kind.equals(id) && HEADS.contains(kind) ? kind : null;
    }

    // ---- shapes, in sixteenths of a block ----

    private int chestModel(String t, String type) {
        int x = type.equals("left") ? 0 : 1, w = type.equals("left") || type.equals("right") ? 15 : 14;
        List<Object> boxes = box(t, 0, 19, x, 0, 1, w, 10, 14, p -> p, 0);
        boxes.addAll(box(t, 0, 0, x, 9, 1, w, 5, 14, p -> p, 0));
        if (type.equals("left")) boxes.addAll(box(t, 0, 0, 0, 7, 15, 1, 4, 1, p -> p, 0));
        else if (type.equals("right")) boxes.addAll(box(t, 0, 0, 15, 7, 15, 1, 4, 1, p -> p, 0));
        else boxes.addAll(box(t, 0, 0, 7, 7, 15, 2, 4, 1, p -> p, 0));
        return model(boxes);
    }

    private int bed(String t, boolean head) {
        // The game stands the mattress up and lays it down: what was its height becomes the length.
        List<Object> boxes = box(t, 0, head ? 0 : 22, 0, 0, 0, 16, 16, 6, p -> new double[] {p[0], 9 - p[2], p[1]}, 0);
        int z = head ? 0 : 13;
        for (int x : new int[] {0, 13}) boxes.addAll(plainBox(cut(t, 53, 9, 3, 3), x, 0, z, x + 3, 3, z + 3));
        return model(boxes);
    }

    private static final double SMALL = 2 / 3.0;

    private int sign(String t, boolean wall, int step) {
        double y = wall ? 3 : 8, z = wall ? 1 : 8;
        UnaryOperator<double[]> place = p -> new double[] {8 + p[0] * SMALL, y - p[1] * SMALL, z - p[2] * SMALL};
        List<Object> boxes = box(t, 0, 0, -12, -14, -1, 24, 12, 2, place, step);
        if (!wall) boxes.addAll(box(t, 0, 14, -1, -2, -1, 2, 14, 2, place, step));
        return model(boxes);
    }

    private int hangingSign(String t, boolean wall, boolean attached, int step) {
        UnaryOperator<double[]> place = p -> new double[] {8 + p[0], 10 - p[1], 8 - p[2]};
        List<Object> boxes = box(t, 0, 12, -7, 0, -1, 14, 10, 2, place, step);
        if (wall) boxes.addAll(box(t, 0, 0, -8, -6, -2, 16, 2, 4, place, step));
        if (attached) {
            boxes.addAll(sheet(cut(t, 14, 6, 12, 6), 2, 10, 14, 16, step));
        } else {
            boxes.addAll(sheet(cut(t, 0, 6, 3, 6), 1.5, 10, 4.5, 16, step));
            boxes.addAll(sheet(cut(t, 0, 6, 3, 6), 11.5, 10, 14.5, 16, step));
        }
        return model(boxes);
    }

    private int banner(boolean wall, int step) {
        double y = wall ? 8 - 32 / 3.0 - 5 : 8, z = wall ? 1 : 8; // its depth is in whole sixteenths, or cloth and pole would lie in one plane
        UnaryOperator<double[]> place = p -> new double[] {8 + p[0] * SMALL, y - p[1] * SMALL, z - p[2]};
        String t = "entity/banner_base";
        // The cloth is white in the game's files and takes the banner's colour.
        List<Object> boxes = tinted(box(t, 0, 0, -10, -32, -2, 20, 40, 1, place, step));
        if (!wall) boxes.addAll(box(t, 44, 0, -1, -30, -1, 2, 42, 2, place, step));
        boxes.addAll(box(t, 0, 42, -10, -32, -1, 20, 2, 2, place, step));
        return model(boxes);
    }

    private int head(String kind, boolean wall, int step) {
        String t = switch (kind) {
            case "skeleton", "wither_skeleton" -> "entity/skeleton/" + kind;
            case "player" -> "entity/player/wide/steve";
            case "dragon" -> "entity/enderdragon/dragon";
            default -> "entity/" + kind + "/" + kind;
        };
        double y = wall ? 4 : 0, z = wall ? 12 : 8;
        if (kind.equals("dragon")) {
            double s = 0.75;
            return model(box(t, 112, 30, -8, -16, -8, 16, 16, 16, p -> new double[] {8 - p[0] * s, y - p[1] * s, z + p[2] * s}, step));
        }
        UnaryOperator<double[]> place = p -> new double[] {8 - p[0], y - p[1], z + p[2]};
        if (kind.equals("piglin")) {
            List<Object> boxes = box(t, 0, 0, -5, -8, -4, 10, 8, 8, place, step);
            boxes.addAll(box(t, 31, 1, -2, -4, -5, 4, 4, 1, place, step));
            return model(boxes);
        }
        return model(box(t, 0, 0, -4, -8, -4, 8, 8, 8, place, step));
    }

    private int shulker(String t) {
        UnaryOperator<double[]> place = p -> new double[] {8 - p[0], -p[1], 8 + p[2]};
        List<Object> boxes = box(t, 0, 28, -8, -8, -8, 16, 8, 16, place, 0);
        boxes.addAll(box(t, 0, 0, -8, -16, -8, 16, 12, 16, place, 0));
        return model(boxes);
    }

    private int pot() {
        String base = "entity/decorated_pot/decorated_pot_base", side = "entity/decorated_pot/decorated_pot_side";
        List<Object> boxes = plainBox(cut(side, 1, 0, 14, 16), 1, 0, 1, 15, 16, 15);
        for (Object b : boxes) {
            // Its top and bottom are drawn on the other sheet.
            @SuppressWarnings("unchecked") List<Object> box = (List<Object>) b;
            box.set(7, face(cut(base, 0, 13, 14, 14), 0, 0, 14, 14, 0, 0));
            box.set(8, face(cut(base, 14, 13, 14, 14), 0, 0, 14, 14, 0, 0));
        }
        boxes.addAll(box(base, 0, 0, 4, 17, 4, 8, 3, 8, p -> p, 0));
        boxes.addAll(box(base, 0, 5, 5, 16, 5, 6, 1, 6, p -> p, 0));
        return model(boxes);
    }

    private List<Object> slab(int height) {
        return plainBox(cut("entity/end_portal", 0, 0, 16, 16), 0, 0, 0, 16, height, 16);
    }

    // ---- boxes ----

    /** Adds a shape for each of the 16 ways a block can stand, made the way it faces at rotation 0. */
    private static void around(List<Object> out, String attached, IntUnaryOperator shape) {
        for (int step = 0; step < 4; step++) {
            int m = shape.applyAsInt(step);
            for (int q = 0; q < 4; q++) {
                String rotation = String.valueOf(q * 4 + step);
                add(out, attached == null ? Map.of("rotation", rotation) : Map.of("rotation", rotation, "attached", attached), m, 0, q);
            }
        }
    }

    private static void add(List<Object> out, Map<String, String> when, int model, int x, int y) {
        if (model >= 0) out.add(List.of(when, List.of(List.of(model, x, y & 3, 0))));
    }

    private int model(List<Object> boxes) {
        if (boxes.isEmpty()) return -1;
        models.add(compact(boxes));
        return models.size() - 1;
    }

    /** Numbers rounded and without ".0", to keep the file small. */
    private static Object compact(Object o) {
        if (o instanceof List<?> l) return l.stream().map(Furniture::compact).toList();
        if (!(o instanceof Double d)) return o;
        double r = Math.round(d * 1000) / 1000.0;
        return r == Math.rint(r) ? (Object) (int) r : (Object) r;
    }

    private static List<Object> tinted(List<Object> boxes) {
        for (Object b : boxes) {
            @SuppressWarnings("unchecked") List<Object> box = (List<Object>) b;
            for (int i = 7; i < 13; i++) {
                if (!(box.get(i) instanceof List<?> f)) continue;
                List<Object> copy = new ArrayList<>(f);
                copy.set(6, 1);
                box.set(i, copy);
            }
        }
        return boxes;
    }

    /** One picture on every side. */
    private List<Object> plainBox(String picture, double x0, double y0, double z0, double x1, double y1, double z1) {
        int[] size = size(picture);
        Object f = face(picture, 0, 0, size[0], size[1], 0, 0);
        List<Object> out = new ArrayList<>();
        if (f instanceof Integer) return out;
        out.add(new ArrayList<>(List.of(x0, y0, z0, x1, y1, z1, 0, f, f, f, f, f, f)));
        return out;
    }

    /** A picture with no thickness, seen from the front and the back. */
    private List<Object> sheet(String picture, double x0, double y0, double x1, double y1, int step) {
        int[] size = size(picture);
        Object f = face(picture, 0, 0, size[0], size[1], 0, 0);
        List<Object> out = new ArrayList<>();
        if (f instanceof Integer) return out;
        out.add(new ArrayList<>(List.of(x0, y0, 8, x1, y1, 8, turn(step), 0, 0, f, f, 0, 0)));
        return out;
    }

    private static Object turn(int step) {
        return step == 0 ? (Object) 0 : List.of(1, -22.5 * step, 8, 8, 8, 0);
    }

    /**
     * A box as the game's code makes it: its place and size in the creature's own space, with its six pictures laid out
     * around {@code (u, v)} on the sheet. {@code place} moves a point from there into the block; it may mirror, and turn
     * by quarters.
     */
    private List<Object> box(String sheet, int u, int v, double x, double y, double z, int w, int h, int d,
                             UnaryOperator<double[]> place, int step) {
        double[] a = place.apply(new double[] {x, y, z}), b = place.apply(new double[] {x + w, y + h, z + d});
        double[] from = new double[3], to = new double[3];
        for (int i = 0; i < 3; i++) {
            from[i] = Math.min(a[i], b[i]);
            to[i] = Math.max(a[i], b[i]);
        }
        Object[] faces = {0, 0, 0, 0, 0, 0};
        // Each side of the creature's box: corners 0 or 1 along x, y, z in the order top right, top left, bottom left,
        // bottom right of its picture, and where that picture lies.
        int[][][] sides = {
                {{1, 0, 1}, {0, 0, 1}, {0, 0, 0}, {1, 0, 0}, {u + d, v, w, d}},
                {{1, 1, 0}, {0, 1, 0}, {0, 1, 1}, {1, 1, 1}, {u + d + w, v, w, d}},
                {{0, 0, 0}, {0, 0, 1}, {0, 1, 1}, {0, 1, 0}, {u, v + d, d, h}},
                {{1, 0, 0}, {0, 0, 0}, {0, 1, 0}, {1, 1, 0}, {u + d, v + d, w, h}},
                {{1, 0, 1}, {1, 0, 0}, {1, 1, 0}, {1, 1, 1}, {u + d + w, v + d, d, h}},
                {{0, 0, 1}, {1, 0, 1}, {1, 1, 1}, {0, 1, 1}, {u + d + w + d, v + d, w, h}}};
        for (int s = 0; s < 6; s++) {
            int[] r = sides[s][4];
            // The game reads the picture under its box upside down.
            boolean flip = s == 1;
            String picture = cut(sheet, r[0], r[1], r[2], r[3]);
            int[] size = size(picture);
            double[][] at = new double[4][];
            double[][] uv = {{size[0], 0}, {0, 0}, {0, size[1]}, {size[0], size[1]}};
            if (flip) uv = new double[][] {{size[0], size[1]}, {0, size[1]}, {0, 0}, {size[0], 0}};
            for (int i = 0; i < 4; i++) {
                int[] c = sides[s][i];
                at[i] = place.apply(new double[] {x + c[0] * w, y + c[1] * h, z + c[2] * d});
            }
            int side = side(at, from, to);
            double[][] corners = corners(side, from, to);
            double[][] want = new double[4][];
            for (int i = 0; i < 4; i++) {
                for (int j = 0; j < 4; j++) if (near(corners[i], at[j])) want[i] = uv[j];
            }
            // The four corners in order must be (u1,v1) (u1,v2) (u2,v2) (u2,v1), started somewhere: that is the rotation.
            for (int rot = 0; rot < 4; rot++) {
                double[] p0 = want[Math.floorMod(-rot, 4)], p1 = want[Math.floorMod(1 - rot, 4)], p2 = want[Math.floorMod(2 - rot, 4)];
                if (p0[0] == p1[0] && p1[1] == p2[1]) {
                    faces[side] = face(picture, p0[0], p0[1], p2[0], p2[1], rot, 0);
                    break;
                }
            }
        }
        List<Object> out = new ArrayList<>(13);
        for (double n : from) out.add(n);
        for (double n : to) out.add(n);
        out.add(turn(step));
        out.addAll(List.of(faces));
        List<Object> list = new ArrayList<>();
        for (Object f : faces) {
            if (f instanceof List<?>) {
                list.add(out);
                break;
            }
        }
        return list;
    }

    /** The size of a cut picture in its 16×16 slot: bigger ones are shrunk to fit. */
    private static int[] size(String picture) {
        String[] n = picture.substring(picture.indexOf('@') + 1).split(",");
        return new int[] {Math.min(16, Integer.parseInt(n[2])), Math.min(16, Integer.parseInt(n[3]))};
    }

    private Object face(String picture, double u1, double v1, double u2, double v2, int rotation, int tinted) {
        int s = slot.applyAsInt(picture);
        return s < 0 ? (Object) 0 : List.of(s, u1, v1, u2, v2, rotation, tinted, -1);
    }

    /** Which side of the block these four corners lie on: up, down, north, south, east, west. */
    private static int side(double[][] at, double[] from, double[] to) {
        for (int axis = 0; axis < 3; axis++) {
            double n = at[0][axis];
            if (Math.abs(at[1][axis] - n) + Math.abs(at[2][axis] - n) > 1e-6) continue;
            boolean high = Math.abs(n - to[axis]) < Math.abs(n - from[axis]);
            return switch (axis) {
                case 0 -> high ? 4 : 5;
                case 1 -> high ? 0 : 1;
                default -> high ? 3 : 2;
            };
        }
        throw new IllegalStateException("not a side");
    }

    /** The corners of a side in the order the browser draws them. */
    private static double[][] corners(int side, double[] a, double[] b) {
        return switch (side) {
            case 0 -> new double[][] {{a[0], b[1], a[2]}, {a[0], b[1], b[2]}, {b[0], b[1], b[2]}, {b[0], b[1], a[2]}};
            case 1 -> new double[][] {{a[0], a[1], b[2]}, {a[0], a[1], a[2]}, {b[0], a[1], a[2]}, {b[0], a[1], b[2]}};
            case 2 -> new double[][] {{b[0], b[1], a[2]}, {b[0], a[1], a[2]}, {a[0], a[1], a[2]}, {a[0], b[1], a[2]}};
            case 3 -> new double[][] {{a[0], b[1], b[2]}, {a[0], a[1], b[2]}, {b[0], a[1], b[2]}, {b[0], b[1], b[2]}};
            case 4 -> new double[][] {{b[0], b[1], b[2]}, {b[0], a[1], b[2]}, {b[0], a[1], a[2]}, {b[0], b[1], a[2]}};
            default -> new double[][] {{a[0], b[1], a[2]}, {a[0], a[1], a[2]}, {a[0], a[1], b[2]}, {a[0], b[1], b[2]}};
        };
    }

    private static boolean near(double[] p, double[] q) {
        return Math.abs(p[0] - q[0]) + Math.abs(p[1] - q[1]) + Math.abs(p[2] - q[2]) < 1e-6;
    }
}
