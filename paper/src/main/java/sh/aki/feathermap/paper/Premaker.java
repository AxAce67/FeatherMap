package sh.aki.feathermap.paper;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.logging.Level;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.bukkit.Bukkit;
import org.bukkit.Chunk;
import org.bukkit.World;
import org.bukkit.plugin.Plugin;

/**
 * Makes tiles ahead of time while nobody is waiting for one, so the map opens quickly everywhere. Which chunks were
 * ever generated is read from the headers of the world's region files (no chunk is loaded for that); tiles are then
 * made nearest the spawn first, a few at a time. Looks again every few minutes, so land made since (by players
 * or by a pre-generator like Chunky) is picked up too.
 */
final class Premaker {

    private static final int IN_FLIGHT = 6;
    private static final long RESCAN_MS = 3 * 60 * 1000L;
    private static final Pattern REGION = Pattern.compile("r\\.(-?\\d+)\\.(-?\\d+)\\.mca");

    private record Job(String world, int tx, int tz) {}

    private record Place(String name, Path folder, World.Environment env, int spawnTx, int spawnTz, Set<Long> loaded) {}

    private final Plugin plugin;
    private final Tiles tiles;
    private final Shown shown;
    private final Deque<Job> plan = new ArrayDeque<>();
    private int inFlight;
    private boolean scanning, paused;
    private long lastScan;
    private int planned;

    Premaker(Plugin plugin, Tiles tiles, Shown shown) {
        this.shown = shown;
        this.plugin = plugin;
        this.tiles = tiles;
        Bukkit.getScheduler().runTaskTimer(plugin, this::step, 100, 5);
    }

    void pause(boolean on) {
        paused = on;
    }

    boolean paused() {
        return paused;
    }

    /** Looks again right away for tiles to make. */
    void again() {
        plan.clear();
        lastScan = 0;
    }

    /** Tiles still to be made ahead of time. */
    int left() {
        return plan.size() + inFlight;
    }

    /** Main thread. */
    private void step() {
        if (scanning || paused) return;
        if (plan.isEmpty() && inFlight == 0) {
            if (System.currentTimeMillis() - lastScan > RESCAN_MS) scan();
            return;
        }
        // Viewers first: only work when no tile is being made for a page.
        while (inFlight < IN_FLIGHT && tiles.busy() <= inFlight && !plan.isEmpty()) {
            Job job = plan.poll();
            World world = Bukkit.getWorld(job.world());
            if (world == null) continue;
            inFlight++;
            tiles.get(world, job.tx(), job.tz()).whenComplete((s, e) -> Bukkit.getScheduler().runTask(plugin, () -> {
                inFlight--;
                if (e != null && (e instanceof Tiles.Busy || e.getCause() instanceof Tiles.Busy)) plan.addFirst(job);
                if (plan.isEmpty() && inFlight == 0 && planned > 0) {
                    plugin.getLogger().info("Map tiles made ahead of time: " + planned);
                    planned = 0;
                }
            }));
        }
    }

    private void scan() {
        scanning = true;
        lastScan = System.currentTimeMillis();
        List<Place> places = new ArrayList<>();
        for (World w : shown.list()) {
            // Chunks in memory may not be in the region files yet.
            Set<Long> loaded = new HashSet<>();
            for (Chunk c : w.getLoadedChunks()) loaded.add(Tiles.at(c.getX() >> 1, c.getZ() >> 1));
            places.add(new Place(w.getName(), w.getWorldFolder().toPath(), w.getEnvironment(),
                    w.getSpawnLocation().getBlockX() >> 5, w.getSpawnLocation().getBlockZ() >> 5, loaded));
        }
        Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
            List<Job> jobs = new ArrayList<>();
            for (Place p : places) {
                List<Job> here = new ArrayList<>();
                Path folder = regionFolder(p);
                Set<Long> land = generatedTiles(folder);
                if (land == null) continue; // could not be read: nothing is known about this world
                land.addAll(p.loaded());
                tiles.landKnown(p.name(), land);
                for (long t : land) {
                    int tx = (int) (t >> 32), tz = (int) t;
                    if (!tiles.done(p.name(), tx, tz)) here.add(new Job(p.name(), tx, tz));
                }
                // Around the explored land lie chunks that were only begun. One region file after another.
                here.sort(Comparator.comparingInt((Job j) -> j.tx() >> 4).thenComparingInt(j -> j.tz() >> 4));
                try (Regions regions = new Regions(folder)) {
                    here.removeIf(j -> {
                        if (p.loaded().contains(Tiles.at(j.tx(), j.tz())) || !regions.unfinished(j.tx(), j.tz())) return false;
                        tiles.foundNothing(j.world(), j.tx(), j.tz());
                        return true;
                    });
                } catch (IOException e) {
                    plugin.getLogger().log(Level.FINE, "Could not close a region file in " + folder, e);
                }
                here.sort(Comparator.comparingLong(j -> (long) (j.tx() - p.spawnTx()) * (j.tx() - p.spawnTx())
                        + (long) (j.tz() - p.spawnTz()) * (j.tz() - p.spawnTz())));
                jobs.addAll(here);
            }
            Bukkit.getScheduler().runTask(plugin, () -> {
                scanning = false;
                plan.clear();
                plan.addAll(jobs);
                planned = jobs.size();
                if (!jobs.isEmpty()) plugin.getLogger().info("Making " + jobs.size() + " map tiles ahead of time, while nobody is waiting for one");
            });
        });
    }

    private static Path regionFolder(Place p) {
        return switch (p.env()) {
            case NETHER -> p.folder().resolve("DIM-1").resolve("region");
            case THE_END -> p.folder().resolve("DIM1").resolve("region");
            default -> p.folder().resolve("region");
        };
    }

    /** Tiles holding at least one chunk saved in the region files, or {@code null} if those could not be read. */
    private Set<Long> generatedTiles(Path folder) {
        Set<Long> out = new HashSet<>();
        if (!Files.isDirectory(folder)) return out;
        try (var files = Files.list(folder)) {
            for (Path f : files.toList()) {
                Matcher m = REGION.matcher(f.getFileName().toString());
                if (!m.matches()) continue;
                int rx = Integer.parseInt(m.group(1)), rz = Integer.parseInt(m.group(2));
                byte[] head = new byte[4096];
                try (InputStream in = Files.newInputStream(f)) {
                    if (in.readNBytes(head, 0, head.length) < head.length) continue;
                }
                for (int i = 0; i < 1024; i++) {
                    int o = i * 4;
                    if ((head[o] | head[o + 1] | head[o + 2]) == 0) continue; // no chunk saved here
                    int cx = rx * 32 + (i & 31), cz = rz * 32 + (i >> 5);
                    out.add(Tiles.at(cx >> 1, cz >> 1));
                }
            }
        } catch (IOException e) {
            plugin.getLogger().log(Level.FINE, "Could not read the region files in " + folder, e);
            return null;
        }
        return out;
    }
}
