package sh.aki.feathermap.paper;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentSkipListMap;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.server.PluginDisableEvent;
import org.bukkit.plugin.Plugin;
import sh.aki.feathermap.api.Area;
import sh.aki.feathermap.api.FeatherMapApi;
import sh.aki.feathermap.api.Marker;
import sh.aki.feathermap.api.MarkerGroup;

/** Markers and areas given by other plugins, in memory only. Any thread. */
final class Given implements FeatherMapApi, Listener {

    private static final class Group implements MarkerGroup {
        final String key;
        final String plugin;
        volatile String name;
        final Map<String, Marker> markers = new LinkedHashMap<>();
        final Map<String, Area> areas = new LinkedHashMap<>();
        /** World -> its part of the answers, until something changes. */
        final Map<String, List<String>> markerJson = new ConcurrentHashMap<>(), areaJson = new ConcurrentHashMap<>();

        Group(String key, String plugin) {
            this.key = key;
            this.plugin = plugin;
        }

        @Override
        public synchronized void put(String id, Marker marker) {
            markers.put(id, Objects.requireNonNull(marker, "marker"));
            areas.remove(id);
            changed();
        }

        @Override
        public synchronized void put(String id, Area area) {
            areas.put(id, Objects.requireNonNull(area, "area"));
            markers.remove(id);
            changed();
        }

        @Override
        public synchronized void remove(String id) {
            markers.remove(id);
            areas.remove(id);
            changed();
        }

        @Override
        public synchronized void clear() {
            markers.clear();
            areas.clear();
            changed();
        }

        private void changed() {
            markerJson.clear();
            areaJson.clear();
        }

        synchronized List<String> markers(String world) {
            return markerJson.computeIfAbsent(world, w -> {
                List<String> out = new ArrayList<>();
                for (Marker m : markers.values()) {
                    if (!m.world().equals(w)) continue;
                    out.add("{\"label\":" + Live.quote(m.label()) + ",\"world\":" + Live.quote(w) + ",\"x\":" + m.x() + ",\"y\":" + m.y() + ",\"z\":" + m.z()
                            + ",\"group\":" + Live.quote(key) + ",\"icon\":" + Live.quote(m.icon().name().toLowerCase(Locale.ROOT)) + ",\"rgb\":" + m.color()
                            + (m.text().isEmpty() ? "" : ",\"text\":" + Live.quote(m.text())) + "}");
                }
                return out;
            });
        }

        synchronized List<String> areas(String world) {
            return areaJson.computeIfAbsent(world, w -> {
                List<String> out = new ArrayList<>();
                for (Area a : areas.values()) {
                    if (!a.world().equals(w)) continue;
                    List<double[]> points = a.outline().stream().map(p -> new double[] {p.x(), p.z()}).toList();
                    out.add(Markers.toJson(new Markers.Area(key, a.label(), points, a.bottom(), a.top(), a.color(), a.text())));
                }
                return out;
            });
        }
    }

    /** By key: "plugin:id". */
    private final Map<String, Group> groups = new ConcurrentSkipListMap<>();

    @Override
    public MarkerGroup group(Plugin owner, String id, String name) {
        if (!id.matches("[A-Za-z0-9_-]+")) throw new IllegalArgumentException("group id may only have letters, digits, - and _: " + id);
        Objects.requireNonNull(name, "name");
        Group g = groups.computeIfAbsent(owner.getName() + ":" + id, k -> new Group(k, owner.getName()));
        g.name = name;
        return g;
    }

    @EventHandler
    void on(PluginDisableEvent e) {
        groups.values().removeIf(g -> g.plugin.equals(e.getPlugin().getName()));
    }

    /** The groups' names for the page, as a JSON array. */
    String names() {
        List<String> out = new ArrayList<>();
        for (Group g : groups.values()) out.add("{\"id\":" + Live.quote(g.key) + ",\"name\":" + Live.quote(g.name) + "}");
        return "[" + String.join(",", out) + "]";
    }

    /** JSON objects of the markers in this world. */
    List<String> markers(String world) {
        List<String> out = new ArrayList<>();
        for (Group g : groups.values()) out.addAll(g.markers(world));
        return out;
    }

    /** JSON objects of the areas in this world. */
    List<String> areas(String world) {
        List<String> out = new ArrayList<>();
        for (Group g : groups.values()) out.addAll(g.areas(world));
        return out;
    }

    /** Adds objects to a finished JSON array. */
    static String join(String array, List<String> more) {
        if (more.isEmpty()) return array;
        String inside = array.substring(1, array.length() - 1);
        return "[" + inside + (inside.isEmpty() ? "" : ",") + String.join(",", more) + "]";
    }
}
