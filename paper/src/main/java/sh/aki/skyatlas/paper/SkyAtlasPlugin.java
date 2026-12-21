package sh.aki.skyatlas.paper;

import java.io.IOException;
import java.util.logging.Level;
import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.plugin.java.JavaPlugin;

/** A 3D web map: tiles of the blocks you can see, made when first looked at, drawn in the browser. */
public final class SkyAtlasPlugin extends JavaPlugin {

    private Tiles tiles;
    private WebServer web;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        FileConfiguration c = getConfig();
        tiles = new Tiles(this, getDataFolder().toPath().resolve("tiles"),
                Math.max(1, c.getInt("render-threads", 1)),
                Math.max(0.2, c.getDouble("main-thread-ms-per-tick", 2.0)));
        Assets assets = new Assets(getDataFolder().toPath().resolve("textures"), getLogger());
        assets.start(c.getBoolean("textures.accept-download", false));
        Live live = new Live(c.getBoolean("show-players", true));
        live.refresh();
        Bukkit.getScheduler().runTaskTimer(this, live::refresh, 20, 20);
        getServer().getPluginManager().registerEvents(new Changes(tiles), this);

        String bind = c.getString("web.bind", "0.0.0.0");
        int port = c.getInt("web.port", 8190);
        try {
            web = new WebServer(bind, port, tiles, live, assets, getLogger(), getDataFolder().toPath().resolve("web"));
            getLogger().info("Map ready on port " + port);
        } catch (IOException e) {
            getLogger().log(Level.SEVERE, "Could not open the map on port " + port + "; change web.port in config.yml", e);
        }
    }

    @Override
    public void onDisable() {
        if (web != null) web.close();
        if (tiles != null) tiles.close();
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        sender.sendMessage("SkyAtlas: " + tiles.stats());
        return true;
    }
}
