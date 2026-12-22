package sh.aki.feathermap.paper;

import java.io.IOException;
import java.nio.file.Path;
import java.util.logging.Level;
import org.bukkit.Bukkit;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.event.HandlerList;
import org.bukkit.plugin.java.JavaPlugin;

/** A 3D web map: tiles of the blocks you can see, made when first looked at, drawn in the browser. */
public final class FeatherMapPlugin extends JavaPlugin {

    private Tiles tiles;
    private WebServer web;
    private Heads heads;
    private Premaker premaker;
    private Live live;
    private Pins pins;
    private boolean paused;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        MapCommand command = new MapCommand(this);
        getCommand("map").setExecutor(command);
        getCommand("feathermap").setExecutor(command);
        start();
    }

    @Override
    public void onDisable() {
        stop();
    }

    /** Reads config.yml again and starts everything anew; false if the page could not start. */
    boolean restart() {
        stop();
        Bukkit.getScheduler().cancelTasks(this);
        HandlerList.unregisterAll(this);
        saveDefaultConfig();
        reloadConfig();
        start();
        return web != null;
    }

    private void start() {
        FileConfiguration c = getConfig();
        Path data = getDataFolder().toPath();
        Assets assets = new Assets(data.resolve("textures"), getLogger());
        assets.start(c.getBoolean("textures.accept-download", false),
                () -> Bukkit.getScheduler().runTask(this, () -> tiles.useKinds(new Kinds(assets.properties()))));
        tiles = new Tiles(this, data.resolve("tiles"), new Kinds(assets.properties()),
                Math.max(1, c.getInt("render-threads", 1)),
                Math.max(0.2, c.getDouble("main-thread-ms-per-tick", 2.0)),
                Math.max(0, c.getInt("refresh-minutes", 360)));
        heads = new Heads(data.resolve("heads"), assets, getLogger());
        pins = new Pins(data.resolve("pins.yml"), getLogger());
        live = new Live(this, c.getBoolean("show-players", true), heads);
        live.refresh();
        Bukkit.getScheduler().runTaskTimer(this, live::refresh, 20, 20);
        getServer().getPluginManager().registerEvents(new Changes(tiles), this);
        premaker = c.getBoolean("premake", true) ? new Premaker(this, tiles) : null;
        if (premaker != null) premaker.pause(paused);
        Markers markers = new Markers(this, c.getBoolean("markers.world-border", true), c.getBoolean("markers.chunkyborder", true),
                c.getBoolean("markers.worldguard", true), c.getBoolean("markers.griefprevention", true));
        // After every plugin is enabled, then every 10 seconds.
        Bukkit.getScheduler().runTaskTimer(this, markers::refresh, 1, 200);

        int port = c.getInt("web.port", 8190);
        try {
            web = new WebServer(c.getString("web.bind", "0.0.0.0"), port, c.getString("web.title", "FeatherMap"),
                    tiles, live, heads, markers, pins, assets, getLogger(), data.resolve("web"));
            getLogger().info("Map ready on port " + port);
        } catch (IOException e) {
            getLogger().log(Level.SEVERE, "Could not open the map on port " + port + "; change web.port in config.yml", e);
        }
    }

    private void stop() {
        if (web != null) web.close();
        if (tiles != null) tiles.close();
        if (heads != null) heads.close();
        web = null;
    }

    /** Stops or continues making tiles ahead of time; kept over a reload of the settings. */
    void pause(boolean on) {
        paused = on;
        if (premaker != null) premaker.pause(on);
    }

    boolean serving() {
        return web != null;
    }

    Tiles tiles() {
        return tiles;
    }

    /** {@code null} when making ahead of time is off. */
    Premaker premaker() {
        return premaker;
    }

    Live live() {
        return live;
    }

    Pins pins() {
        return pins;
    }
}
