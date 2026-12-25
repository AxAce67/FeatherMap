package sh.aki.feathermap.paper;

import com.google.gson.JsonParser;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Asks CraftShelf, the author's site, for the newest version that runs on this Minecraft version, and tells the admins
 * and the console about it. Nothing is downloaded or installed.
 */
final class Updates implements Listener {

    /** Where the bot test puts a server of its own. */
    private static final String SITE = System.getProperty("feathermap.updates", "https://shelf.aki.sh");
    private static final Pattern VERSION = Pattern.compile("\\d{1,9}(\\.\\d{1,9}){1,3}");
    private static final long TWELVE_HOURS = 12 * 60 * 60 * 20L;
    /** After the other messages of joining. */
    private static final long JOIN_DELAY = 60L;

    private final FeatherMapPlugin plugin;
    private final String current;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
    /** Who heard of {@link #newer} since the server started. */
    private final Set<UUID> told = new HashSet<>();
    private String newer;

    @SuppressWarnings("deprecation") // the other way to read the version is experimental in the oldest supported API
    Updates(FeatherMapPlugin plugin) {
        this.plugin = plugin;
        this.current = plugin.getDescription().getVersion();
    }

    /** Again after each reload, which ends every task and listener of this plugin. */
    void start() {
        Bukkit.getPluginManager().registerEvents(this, plugin);
        Bukkit.getScheduler().runTaskTimer(plugin, this::check, 100L, TWELVE_HOURS);
    }

    private void check() {
        if (!plugin.getConfig().getBoolean("update-check", true)) {
            return;
        }
        HttpRequest request = HttpRequest.newBuilder(URI.create(SITE + "/api/v1/projects/feathermap/latest?on=paper&mc="
                        + Bukkit.getMinecraftVersion()))
                .timeout(Duration.ofSeconds(20)).header("User-Agent", "FeatherMap/" + current).build();
        // A site that cannot be reached is no news: the server's owner can do nothing about it.
        http.sendAsync(request, HttpResponse.BodyHandlers.ofString()).thenAccept(r -> {
            String found = r.statusCode() == 200 ? JsonParser.parseString(r.body()).getAsJsonObject().get("number").getAsString() : "";
            if (isNewer(found, current) && plugin.isEnabled()) {
                Bukkit.getScheduler().runTask(plugin, () -> found(found));
            }
        });
    }

    private void found(String version) {
        if (version.equals(newer)) {
            return;
        }
        newer = version;
        told.clear();
        plugin.getLogger().info("FeatherMap " + version + " is out (this is " + current
                + "): https://shelf.aki.sh/en/p/feathermap/v/" + version);
        Bukkit.getOnlinePlayers().forEach(this::tell);
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        if (newer != null) {
            Bukkit.getScheduler().runTaskLater(plugin, () -> tell(e.getPlayer()), JOIN_DELAY);
        }
    }

    private void tell(Player p) {
        if (plugin.getConfig().getBoolean("update-check", true) && p.isOnline() && p.hasPermission("feathermap.admin") && told.add(p.getUniqueId())) {
            Lang.send(p, "update.new", newer, current);
        }
    }

    /** Whether {@code a} is a version, and a later one than {@code b}. */
    static boolean isNewer(String a, String b) {
        if (!VERSION.matcher(a).matches() || !VERSION.matcher(b).matches()) {
            return false;
        }
        String[] x = a.split("\\."), y = b.split("\\.");
        for (int i = 0; i < Math.max(x.length, y.length); i++) {
            int d = (i < x.length ? Integer.parseInt(x[i]) : 0) - (i < y.length ? Integer.parseInt(y[i]) : 0);
            if (d != 0) {
                return d > 0;
            }
        }
        return false;
    }
}
