package sh.aki.feathermap.paper;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import org.bukkit.Bukkit;
import org.bukkit.World;

/** Which worlds are on the map, in what order and under what name: "worlds" in config.yml. Any thread. */
record Shown(Map<String, Settings.Entry> worlds, boolean nothing) {

    /** The entry for every world that has none of its own. */
    static final String OTHERS = "*";

    boolean hidden(String world) {
        Settings.Entry e = worlds.getOrDefault(world, worlds.get(OTHERS));
        return nothing || e != null && e.hidden();
    }

    /** The name from the settings, or {@code null}: the page then chooses one. */
    String name(String world) {
        Settings.Entry e = worlds.get(world);
        return e == null || e.name().isEmpty() ? null : e.name();
    }

    /** Those on the map: first the ones named in the settings, as written there, then the rest in their own order. */
    <T> List<T> order(List<T> all, Function<T, String> name) {
        List<T> out = new ArrayList<>();
        for (String key : worlds.keySet()) for (T t : all) if (name.apply(t).equals(key)) out.add(t);
        for (T t : all) if (!out.contains(t)) out.add(t);
        out.removeIf(t -> hidden(name.apply(t)));
        return out;
    }

    /** Main thread. */
    List<World> list() {
        return order(Bukkit.getWorlds(), World::getName);
    }
}
