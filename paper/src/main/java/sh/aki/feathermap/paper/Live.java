package sh.aki.feathermap.paper;

import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.metadata.MetadataValue;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.Plugin;
import org.bukkit.potion.PotionEffectType;

/** The worlds and player positions as JSON, refreshed on the main thread each second so web threads can read them. */
final class Live {

    private volatile String worlds = "[]";
    private final Shown shown;
    private volatile java.util.List<String> names = java.util.List.of();
    private volatile String players = "[]";
    private final boolean showPlayers;
    private final Heads heads;
    /** On players who chose to keep their place to themselves (/map hide). */
    private final NamespacedKey off;

    Live(Plugin plugin, boolean showPlayers, Heads heads, Shown shown) {
        this.shown = shown;
        this.off = new NamespacedKey(plugin, "hidden");
        this.showPlayers = showPlayers;
        this.heads = heads;
    }

    String worlds() {
        return worlds;
    }

    /** The worlds on the map. */
    java.util.List<String> names() {
        return names;
    }

    boolean showsPlayers() {
        return showPlayers;
    }

    String players() {
        return players;
    }

    /** Shows where the player is, or keeps it off the page, at once. Main thread. */
    void show(Player player, boolean on) {
        if (on) player.getPersistentDataContainer().remove(off);
        else player.getPersistentDataContainer().set(off, PersistentDataType.BOOLEAN, true);
        refresh();
    }

    /** Main thread only. */
    void refresh() {
        StringBuilder w = new StringBuilder("[");
        for (World world : shown.list()) {
            if (w.length() > 1) w.append(',');
            Location s = world.getSpawnLocation();
            String label = shown.name(world.getName());
            w.append("{\"name\":").append(quote(world.getName()));
            if (label != null) w.append(",\"label\":").append(quote(label));
            w.append(",\"env\":").append(quote(world.getEnvironment().name().toLowerCase(java.util.Locale.ROOT)))
                    .append(",\"minY\":").append(world.getMinHeight())
                    .append(",\"maxY\":").append(world.getMaxHeight())
                    .append(",\"time\":").append(world.getFullTime()).append(",\"rain\":").append(world.hasStorm())
                    .append(",\"spawn\":[").append(s.getBlockX()).append(',').append(s.getBlockY()).append(',')
                    .append(s.getBlockZ()).append("]}");
        }
        worlds = w.append(']').toString();
        names = shown.list().stream().map(World::getName).toList();

        StringBuilder p = new StringBuilder("[");
        if (showPlayers) {
            for (Player player : Bukkit.getOnlinePlayers()) {
                if (hidden(player) || shown.hidden(player.getWorld().getName())) continue;
                heads.want(player);
                if (p.length() > 1) p.append(',');
                p.append("{\"name\":").append(quote(player.getName()))
                        .append(",\"uuid\":").append(quote(player.getUniqueId().toString()));
                if (player.getPersistentDataContainer().has(off)) {
                    p.append(",\"hidden\":true}"); // nothing about where they are leaves the server
                    continue;
                }
                Location l = player.getLocation();
                p.append(",\"world\":").append(quote(l.getWorld().getName()))
                        .append(",\"x\":").append(round(l.getX()))
                        .append(",\"y\":").append(round(l.getY()))
                        .append(",\"z\":").append(round(l.getZ()))
                        .append(",\"yaw\":").append(Math.round(l.getYaw()))
                        .append('}');
            }
        }
        players = p.append(']').toString();
    }

    /** Spectators, invisible players and players hidden by vanish plugins: the page does not even say that they are online. */
    private boolean hidden(Player p) {
        if (p.getGameMode() == GameMode.SPECTATOR || p.hasPotionEffect(PotionEffectType.INVISIBILITY)) return true;
        for (MetadataValue v : p.getMetadata("vanished")) {
            if (v.asBoolean()) return true;
        }
        return false;
    }

    private static String round(double d) {
        return Double.toString(Math.round(d * 10) / 10.0);
    }

    static String quote(String s) {
        StringBuilder b = new StringBuilder("\"");
        for (char c : s.toCharArray()) {
            switch (c) {
                case '"' -> b.append("\\\"");
                case '\\' -> b.append("\\\\");
                default -> {
                    if (c < 0x20) b.append(String.format("\\u%04x", (int) c));
                    else b.append(c);
                }
            }
        }
        return b.append('"').toString();
    }
}
