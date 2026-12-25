package sh.aki.feathermap.paper;

import java.io.File;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.nio.channels.FileLock;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.logging.Level;
import org.bukkit.Bukkit;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.event.HandlerList;
import org.bukkit.plugin.ServicePriority;
import org.bukkit.plugin.java.JavaPlugin;
import sh.aki.feathermap.api.FeatherMapApi;
import sh.aki.feathermap.paper.bstats.Metrics;

/** A 3D web map: tiles of the blocks you can see, made when first looked at, drawn in the browser. */
public final class FeatherMapPlugin extends JavaPlugin {

    private Tiles tiles;
    private WebServer web;
    private Heads heads;
    private Premaker premaker;
    private Live live;
    private Pins pins;
    private final Given given = new Given();
    private Shown shown;
    private Others others;
    private FileLock lock;
    private boolean paused;
    private Updates updates;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        MapCommand command = new MapCommand(this);
        getCommand("map").setExecutor(command);
        getCommand("feathermap").setExecutor(command);
        getServer().getServicesManager().register(FeatherMapApi.class, given, this, ServicePriority.Normal);
        updates = new Updates(this);
        start();
        new Metrics(this, 36204);
    }

    @Override
    public void onDisable() {
        stop();
    }

    /** Whether config.yml can be read; the reason goes to the log. */
    boolean readable() {
        try {
            new YamlConfiguration().load(new File(getDataFolder(), "config.yml"));
        } catch (FileNotFoundException e) {
            return true; // made anew
        } catch (IOException | InvalidConfigurationException e) {
            getLogger().warning("config.yml: " + e.getMessage());
            return false;
        }
        return true;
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
        updates.start();
        FileConfiguration c = getConfig();
        Path own = getDataFolder().toPath(), data = Settings.folder(c.getString("folders.data"), own, getLogger());
        Path tilesIn = tilesFolder(c.getString("folders.tiles"), data, own);
        bringPins(own, data);
        Map<String, Settings.Entry> servers = entries("servers");
        Settings.Entry here = servers.getOrDefault(Others.THIS, new Settings.Entry("", "", false));
        String title = c.getString("web.title", "FeatherMap");
        shown = new Shown(entries("worlds"), here.hidden());
        others = new Others(servers, getLogger());
        Assets assets = new Assets(data.resolve("textures"), getLogger());
        assets.start(c.getBoolean("textures.accept-download", false),
                () -> Bukkit.getScheduler().runTask(this, () -> tiles.useKinds(new Kinds(assets.properties()))));
        tiles = new Tiles(this, tilesIn, new Kinds(assets.properties()),
                Math.max(1, c.getInt("render-threads", 1)),
                Math.max(0.2, c.getDouble("main-thread-ms-per-tick", 2.0)),
                Math.max(0, c.getInt("refresh-minutes", 360)));
        heads = new Heads(data.resolve("heads"), assets, getLogger());
        pins = new Pins(data.resolve("pins.yml"), getLogger());
        live = new Live(this, c.getBoolean("show-players", true), heads, shown);
        live.refresh();
        Bukkit.getScheduler().runTaskTimer(this, live::refresh, 20, 20);
        getServer().getPluginManager().registerEvents(new Changes(tiles), this);
        getServer().getPluginManager().registerEvents(given, this);
        premaker = c.getBoolean("premake", true) ? new Premaker(this, tiles, shown) : null;
        if (premaker != null) premaker.pause(paused);
        Markers markers = new Markers(this, shown, given, c.getBoolean("markers.world-border", true), c.getBoolean("markers.chunkyborder", true),
                c.getBoolean("markers.worldguard", true), c.getBoolean("markers.griefprevention", true));
        // After every plugin is enabled, then every 10 seconds.
        Bukkit.getScheduler().runTaskTimer(this, markers::refresh, 1, 200);

        int port = c.getInt("web.port", 8190);
        try {
            web = new WebServer(c.getString("web.bind", "0.0.0.0"), port, title,
                    here.name().isEmpty() ? title : here.name(), shown, others, given, tiles, live, heads, markers, pins, assets, getLogger(), own.resolve("web"));
            getLogger().info("Map ready on port " + port);
        } catch (IOException e) {
            getLogger().log(Level.SEVERE, "Could not open the map on port " + port + "; change web.port in config.yml", e);
        }
    }

    private void stop() {
        if (web != null) web.close();
        if (tiles != null) tiles.close();
        if (heads != null) heads.close();
        if (others != null) others.close();
        web = null;
        try {
            if (lock != null) lock.channel().close();
        } catch (IOException e) {
            getLogger().log(Level.FINE, "Could not let go of the tiles folder", e);
        }
        lock = null;
    }

    private Map<String, Settings.Entry> entries(String section) {
        try {
            return Settings.entries(Files.readString(getDataFolder().toPath().resolve("config.yml")), section);
        } catch (IOException | InvalidConfigurationException e) {
            // What is hidden is not known now, so nothing is shown rather than too much.
            getLogger().log(Level.SEVERE, "Could not read \"" + section + "\" in config.yml; this server's map stays hidden", e);
            return Map.of(Others.THIS, new Settings.Entry("", "", true), Shown.OTHERS, new Settings.Entry("", "", true));
        }
    }

    /** Where tiles go; back in the plugin's own folder if another server is using the chosen one. */
    private Path tilesFolder(String set, Path data, Path own) {
        for (Path p : List.of(Settings.folder(set, data.resolve("tiles"), getLogger()), own.resolve("tiles"))) {
            try {
                lock = Settings.take(p);
                if (lock != null) return p;
                getLogger().severe("Another server keeps its map in " + p + "; each server needs a folder of its own (folders in config.yml)");
            } catch (IOException e) {
                getLogger().log(Level.SEVERE, "Cannot use the folder " + p, e);
            }
        }
        return own.resolve("tiles");
    }

    /** Markers are the owner's work: they come along when the files get a new folder. */
    private void bringPins(Path from, Path to) {
        Path old = from.resolve("pins.yml"), now = to.resolve("pins.yml");
        if (from.equals(to) || !Files.exists(old) || Files.exists(now)) return;
        try {
            Files.copy(old, now);
        } catch (IOException e) {
            getLogger().log(Level.WARNING, "Could not copy the markers to " + now, e);
        }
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

    Shown shown() {
        return shown;
    }

    Others others() {
        return others;
    }

    Live live() {
        return live;
    }

    Pins pins() {
        return pins;
    }
}
