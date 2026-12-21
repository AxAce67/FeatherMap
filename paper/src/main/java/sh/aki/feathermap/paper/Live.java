package sh.aki.feathermap.paper;

import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.metadata.MetadataValue;
import org.bukkit.potion.PotionEffectType;

/** The worlds and player positions as JSON, refreshed on the main thread each second so web threads can read them. */
final class Live {

    private volatile String worlds = "[]";
    private volatile String players = "[]";
    private final boolean showPlayers;
    private final Heads heads;

    Live(boolean showPlayers, Heads heads) {
        this.showPlayers = showPlayers;
        this.heads = heads;
    }

    String worlds() {
        return worlds;
    }

    String players() {
        return players;
    }

    /** Main thread only. */
    void refresh() {
        StringBuilder w = new StringBuilder("[");
        for (World world : Bukkit.getWorlds()) {
            if (w.length() > 1) w.append(',');
            Location s = world.getSpawnLocation();
            w.append("{\"name\":").append(quote(world.getName()))
                    .append(",\"env\":").append(quote(world.getEnvironment().name().toLowerCase(java.util.Locale.ROOT)))
                    .append(",\"minY\":").append(world.getMinHeight())
                    .append(",\"maxY\":").append(world.getMaxHeight())
                    .append(",\"spawn\":[").append(s.getBlockX()).append(',').append(s.getBlockY()).append(',')
                    .append(s.getBlockZ()).append("]}");
        }
        worlds = w.append(']').toString();

        StringBuilder p = new StringBuilder("[");
        if (showPlayers) {
            for (Player player : Bukkit.getOnlinePlayers()) {
                if (hidden(player)) continue;
                heads.want(player);
                if (p.length() > 1) p.append(',');
                Location l = player.getLocation();
                p.append("{\"name\":").append(quote(player.getName()))
                        .append(",\"uuid\":").append(quote(player.getUniqueId().toString()))
                        .append(",\"world\":").append(quote(l.getWorld().getName()))
                        .append(",\"x\":").append(round(l.getX()))
                        .append(",\"y\":").append(round(l.getY()))
                        .append(",\"z\":").append(round(l.getZ()))
                        .append(",\"yaw\":").append(Math.round(l.getYaw()))
                        .append('}');
            }
        }
        players = p.append(']').toString();
    }

    /** Spectators, invisible players and players hidden by vanish plugins stay off the map. */
    private static boolean hidden(Player p) {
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
