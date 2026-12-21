package sh.aki.feathermap.paper;

import java.io.IOException;
import java.util.logging.Level;
import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.plugin.java.JavaPlugin;

/** A 3D web map: tiles of the blocks you can see, made when first looked at, drawn in the browser. */
public final class FeatherMapPlugin extends JavaPlugin {

    private Tiles tiles;
    private WebServer web;
    private Heads heads;
    private Premaker premaker;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        FileConfiguration c = getConfig();
        Assets assets = new Assets(getDataFolder().toPath().resolve("textures"), getLogger());
        assets.start(c.getBoolean("textures.accept-download", false),
                () -> Bukkit.getScheduler().runTask(this, () -> tiles.useKinds(new Kinds(assets.properties()))));
        tiles = new Tiles(this, getDataFolder().toPath().resolve("tiles"), new Kinds(assets.properties()),
                Math.max(1, c.getInt("render-threads", 1)),
                Math.max(0.2, c.getDouble("main-thread-ms-per-tick", 2.0)),
                Math.max(0, c.getInt("refresh-minutes", 360)));
        heads = new Heads(getDataFolder().toPath().resolve("heads"), assets, getLogger());
        Live live = new Live(c.getBoolean("show-players", true), heads);
        live.refresh();
        Bukkit.getScheduler().runTaskTimer(this, live::refresh, 20, 20);
        getServer().getPluginManager().registerEvents(new Changes(tiles), this);
        if (c.getBoolean("premake", true)) premaker = new Premaker(this, tiles);
        Markers markers = new Markers(this, c.getBoolean("markers.world-border", true), c.getBoolean("markers.chunkyborder", true),
                c.getBoolean("markers.worldguard", true), c.getBoolean("markers.griefprevention", true));
        // After every plugin is enabled, then every 10 seconds.
        Bukkit.getScheduler().runTaskTimer(this, markers::refresh, 1, 200);

        String bind = c.getString("web.bind", "0.0.0.0");
        int port = c.getInt("web.port", 8190);
        try {
            web = new WebServer(bind, port, tiles, live, heads, markers, assets, getLogger(), getDataFolder().toPath().resolve("web"));
            getLogger().info("Map ready on port " + port);
        } catch (IOException e) {
            getLogger().log(Level.SEVERE, "Could not open the map on port " + port + "; change web.port in config.yml", e);
        }
    }

    @Override
    public void onDisable() {
        if (web != null) web.close();
        if (tiles != null) tiles.close();
        if (heads != null) heads.close();
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        boolean ja = sender instanceof org.bukkit.entity.Player p && p.locale().getLanguage().equals("ja");
        String ahead = premaker == null ? "" : ja ? "、先に作る残り " + premaker.left() + " 枚" : ", " + premaker.left() + " left to make ahead";
        sender.sendMessage("FeatherMap: " + tiles.stats(ja) + ahead);
        return true;
    }
}
