package sh.aki.feathermap.paper;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.logging.Level;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.WorldBorder;
import org.bukkit.plugin.Plugin;

/**
 * Areas shown on the map, read from the game and from other plugins when they are installed: the world border,
 * ChunkyBorder borders, WorldGuard regions and GriefPrevention claims. The other plugins are read through their
 * public classes by name, so none of them is needed to build or run this plugin. Refreshed on the main thread every
 * few seconds; web threads read the finished JSON.
 *
 * <p>Each area is an outline (x, z points) between two heights, with a colour, a label and the kind it came from.
 */
final class Markers {

    record Area(String kind, String label, List<double[]> points, int y0, int y1, int rgb, String text) {
        Area(String kind, String label, List<double[]> points, int y0, int y1, int rgb) {
            this(kind, label, points, y0, y1, rgb, "");
        }
    }

    private final Plugin plugin;
    private final Shown shown;
    private final Given given;
    private final boolean border, chunkyBorder, worldGuard, griefPrevention;
    private volatile Map<String, String> json = Map.of();
    private final java.util.Set<String> failed = new java.util.HashSet<>();

    Markers(Plugin plugin, Shown shown, Given given, boolean border, boolean chunkyBorder, boolean worldGuard, boolean griefPrevention) {
        this.plugin = plugin;
        this.shown = shown;
        this.given = given;
        this.border = border;
        this.chunkyBorder = chunkyBorder;
        this.worldGuard = worldGuard;
        this.griefPrevention = griefPrevention;
    }

    /** The areas of this world as a JSON array. Any thread. */
    String of(String world) {
        return shown.hidden(world) ? "[]" : Given.join(json.getOrDefault(world, "[]"), given.areas(world));
    }

    /** The areas of every world on the map, by the world's name. Any thread. */
    String all() {
        StringBuilder b = new StringBuilder("{");
        json.keySet().forEach(world -> {
            if (!shown.hidden(world)) b.append(b.length() > 1 ? "," : "").append(Live.quote(world)).append(':').append(of(world));
        });
        return b.append('}').toString();
    }

    /** Main thread. */
    void refresh() {
        Map<String, List<Area>> all = new HashMap<>();
        for (World w : Bukkit.getWorlds()) all.put(w.getName(), new ArrayList<>());
        for (World w : Bukkit.getWorlds()) {
            List<Area> out = all.get(w.getName());
            int sea = w.getSeaLevel();
            if (border) worldBorder(w, sea, out);
            if (chunkyBorder) safely("ChunkyBorder", () -> chunkyBorder(w, sea, out));
            if (worldGuard) safely("WorldGuard", () -> worldGuard(w, sea, out));
        }
        if (griefPrevention) safely("GriefPrevention", () -> griefPrevention(all));
        Map<String, String> next = new HashMap<>();
        for (var e : all.entrySet()) next.put(e.getKey(), toJson(e.getValue()));
        json = next;
    }

    private interface Reader {
        void read() throws Exception;
    }

    /** Reads one plugin if it is enabled; a plugin whose classes do not fit is logged once and then skipped. */
    private void safely(String name, Reader reader) {
        Plugin p = Bukkit.getPluginManager().getPlugin(name);
        if (p == null || !p.isEnabled() || failed.contains(name)) return;
        try {
            reader.read();
        } catch (Exception | LinkageError e) {
            failed.add(name);
            plugin.getLogger().log(Level.WARNING, "Could not read " + name + " for the map; its areas are left out", e);
        }
    }

    // ---- the world border ----

    private static void worldBorder(World w, int sea, List<Area> out) {
        WorldBorder b = w.getWorldBorder();
        double r = b.getSize() / 2;
        if (r >= 1_000_000) return; // the default: no border worth showing
        Location c = b.getCenter();
        out.add(new Area("border", "", box(c.getX() - r, c.getZ() - r, c.getX() + r, c.getZ() + r), sea - 8, sea + 40, 0x4aa3ff));
    }

    // ---- ChunkyBorder: ChunkyBorderProvider.get().getBorder(world) -> Optional<BorderData>; its getBorder() is the shape ----

    private static void chunkyBorder(World w, int sea, List<Area> out) throws Exception {
        Object chunky = Class.forName("org.popcraft.chunkyborder.ChunkyBorderProvider").getMethod("get").invoke(null);
        Optional<?> found = (Optional<?>) call(chunky, "getBorder", w.getName());
        if (found.isEmpty()) return;
        Object shape = call(found.get(), "getBorder"); // a Chunky shape: AbstractPolygon has points(), AbstractEllipse has radii()
        List<double[]> pts = new ArrayList<>();
        if (shape.getClass().getSuperclass().getSimpleName().equals("AbstractPolygon")) {
            for (Object p : (List<?>) call(shape, "points")) pts.add(new double[] {coord(p, "x"), coord(p, "z")});
        } else {
            Object c = call(shape, "center"), r = call(shape, "radii");
            pts = ellipse(coord(c, "x"), coord(c, "z"), coord(r, "x"), coord(r, "z"), 96);
        }
        out.add(new Area("border", "", pts, sea - 8, sea + 40, 0x4aa3ff));
    }

    // ---- WorldGuard: WorldGuard.getInstance().getPlatform().getRegionContainer().get(adapt(world)).getRegions() ----

    private static void worldGuard(World w, int sea, List<Area> out) throws Exception {
        Object wg = Class.forName("com.sk89q.worldguard.WorldGuard").getMethod("getInstance").invoke(null);
        Object container = call(call(wg, "getPlatform"), "getRegionContainer");
        Object weWorld = Class.forName("com.sk89q.worldedit.bukkit.BukkitAdapter").getMethod("adapt", World.class).invoke(null, w);
        Method get = container.getClass().getMethod("get", Class.forName("com.sk89q.worldedit.world.World"));
        Object manager = get.invoke(container, weWorld);
        if (manager == null) return;
        Map<?, ?> regions = (Map<?, ?>) call(manager, "getRegions");
        for (Object r : regions.values()) {
            String type = String.valueOf(call(r, "getType"));
            if (type.equals("GLOBAL")) continue;
            List<double[]> pts = new ArrayList<>();
            if (type.equals("CUBOID")) {
                Object lo = call(r, "getMinimumPoint"), hi = call(r, "getMaximumPoint");
                pts = box(coord(lo, "x"), coord(lo, "z"), coord(hi, "x") + 1, coord(hi, "z") + 1);
            } else {
                for (Object p : (List<?>) call(r, "getPoints")) pts.add(new double[] {coord(p, "x") + 0.5, coord(p, "z") + 0.5});
            }
            if (pts.size() < 3) continue;
            int lo = (int) coord(call(r, "getMinimumPoint"), "y"), hi = (int) coord(call(r, "getMaximumPoint"), "y") + 1;
            // Regions from the bottom to the top of the world: shown around sea level, like the border.
            if (lo <= w.getMinHeight() + 1 && hi >= w.getMaxHeight() - 1) {
                lo = sea - 4;
                hi = sea + 12;
            }
            out.add(new Area("region", (String) call(r, "getId"), pts, lo, hi, 0xe0533d));
        }
    }

    /** A vector's coordinate: x() in newer WorldEdit, getX() in older ones and in Chunky. */
    private static double coord(Object v, String axis) throws Exception {
        Object n;
        try {
            n = call(v, axis);
        } catch (NoSuchMethodException e) {
            n = call(v, "get" + axis.toUpperCase(Locale.ROOT));
        }
        return ((Number) n).doubleValue();
    }

    // ---- GriefPrevention: GriefPrevention.instance.dataStore.getClaims() ----

    private static void griefPrevention(Map<String, List<Area>> all) throws Exception {
        Class<?> gp = Class.forName("me.ryanhamshire.GriefPrevention.GriefPrevention");
        Object instance = gp.getField("instance").get(null);
        Object store = gp.getField("dataStore").get(instance);
        for (Object claim : (Collection<?>) call(store, "getClaims")) {
            Location lo = (Location) call(claim, "getLesserBoundaryCorner"), hi = (Location) call(claim, "getGreaterBoundaryCorner");
            if (lo.getWorld() == null) continue;
            List<Area> out = all.get(lo.getWorld().getName());
            if (out == null) continue;
            String owner = String.valueOf(call(claim, "getOwnerName"));
            int y = lo.getBlockY();
            out.add(new Area("claim", owner, box(lo.getBlockX(), lo.getBlockZ(), hi.getBlockX() + 1, hi.getBlockZ() + 1), y, y + 8, 0xf2b01e));
        }
    }

    // ---- shapes ----

    private static List<double[]> box(double x0, double z0, double x1, double z1) {
        return new ArrayList<>(List.of(new double[] {x0, z0}, new double[] {x1, z0}, new double[] {x1, z1}, new double[] {x0, z1}));
    }

    private static List<double[]> ellipse(double cx, double cz, double rx, double rz, int n) {
        List<double[]> out = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            double a = 2 * Math.PI * i / n;
            out.add(new double[] {cx + rx * Math.cos(a), cz + rz * Math.sin(a)});
        }
        return out;
    }

    private static Object call(Object target, String name, Object... args) throws Exception {
        for (Method m : target.getClass().getMethods()) {
            if (m.getName().equals(name) && m.getParameterCount() == args.length) {
                m.setAccessible(true);
                return m.invoke(target, args);
            }
        }
        throw new NoSuchMethodException(target.getClass().getName() + "." + name);
    }

    private static String toJson(List<Area> areas) {
        return Given.join("[]", areas.stream().map(Markers::toJson).toList());
    }

    static String toJson(Area a) {
        StringBuilder b = new StringBuilder();
        b.append("{\"kind\":").append(Live.quote(a.kind()))
                .append(",\"label\":").append(Live.quote(a.label()))
                .append(",\"y0\":").append(a.y0()).append(",\"y1\":").append(a.y1())
                .append(",\"rgb\":").append(a.rgb()).append(",\"points\":[");
        for (int i = 0; i < a.points().size(); i++) {
            double[] p = a.points().get(i);
            if (i > 0) b.append(',');
            b.append('[').append(Math.round(p[0] * 10) / 10.0).append(',').append(Math.round(p[1] * 10) / 10.0).append(']');
        }
        b.append(']');
        if (!a.text().isEmpty()) b.append(",\"text\":").append(Live.quote(a.text()));
        return b.append('}').toString();
    }
}
