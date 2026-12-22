package sh.aki.feathermap.paper;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.logging.Level;
import org.bukkit.Bukkit;
import org.bukkit.ChunkSnapshot;
import org.bukkit.World;
import org.bukkit.plugin.Plugin;
import sh.aki.feathermap.core.FarBuilder;
import sh.aki.feathermap.core.Kind;
import sh.aki.feathermap.core.Roofed;
import sh.aki.feathermap.core.TileBuilder;
import sh.aki.feathermap.core.TileSource;

/**
 * Makes tiles when they are first looked at and keeps them on disk. A tile whose blocks changed is marked stale and
 * made again the next time someone looks at it. The main thread only copies chunks, a little each tick; packing runs
 * on its own threads.
 */
final class Tiles {

    /** A tile on disk, with a tag that changes whenever the file does. */
    record Stored(Path file, String tag) {}

    /** Thrown (wrapped) when too many tiles are being made at once; the viewer tries again a little later. */
    static final class Busy extends RuntimeException {
        private static final long serialVersionUID = 1L;

        Busy() {
            super("busy", null, false, false);
        }
    }

    /** Most tiles being made at once, over all viewers. */
    private static final int MAX_MAKING = 48;
    /** How long a chunk copy may be reused by the next tile. */
    private static final long SNAPSHOT_MS = 15_000;
    /** How long the list of recent changes for open pages is kept. */
    private static final long CHANGES_MS = 120_000;
    /** How long to wait before making again a tile whose chunks had no daylight worked out yet. */
    private static final long UNLIT_RETRY_MS = 30_000;

    private record Copy(ChunkSnapshot snapshot, long time) {}

    private final Plugin plugin;
    private final Path parent;
    /** Where this kind of tile is kept; changes once when block shapes become known (see {@link #useKinds}). */
    private volatile Path root;
    private volatile Kinds kinds;
    private final ExecutorService workers;
    private final long budgetNanos;
    private final long maxAgeMs;
    private final Set<String> stale = ConcurrentHashMap.newKeySet();
    /** Far views whose blocks changed; kept apart because the full tile and its far view are made at different times. */
    private final Set<String> staleFar = ConcurrentHashMap.newKeySet();
    private final Map<String, CompletableFuture<Stored>> making = new ConcurrentHashMap<>();
    private final Map<String, CompletableFuture<Stored>> makingFar = new ConcurrentHashMap<>();
    /** Tile key -> when its blocks last changed, for pages that are open. */
    private final Map<String, Long> changes = new ConcurrentHashMap<>();
    private final Queue<Runnable> mainJobs = new ArrayDeque<>();
    /** Far views, taking turns with full tiles: they are cheap and show the whole area quickly. */
    private final Queue<Runnable> farJobs = new ArrayDeque<>();
    /** Tiles none of whose chunks were generated, so the answer is quick; dropped when a chunk there is made. */
    private boolean farTurn;
    private final Set<String> nothing = ConcurrentHashMap.newKeySet();
    /** Recent chunk copies, main thread only. */
    private final LinkedHashMap<String, Copy> copies = new LinkedHashMap<>(64, 0.75f, true);
    /** World -> tiles with land, once the region files were looked through; everything else is known to be empty. */
    private final Map<String, Set<Long>> land = new ConcurrentHashMap<>();
    /** World -> tiles where a chunk was made or changed since start: the region files may not have it yet. */
    private final Map<String, Set<Long>> newLand = new ConcurrentHashMap<>();
    /** World -> tiles made before this time are made again (/feathermap render). */
    private final Map<String, Long> redoBefore = new ConcurrentHashMap<>();
    private final long started = System.currentTimeMillis();
    private final AtomicInteger made = new AtomicInteger();
    private final AtomicLong packNanos = new AtomicLong();

    /**
     * @param kinds     turns blocks into what the map draws
     * @param maxAgeMin tiles older than this are made again when looked at (catches changes no event reports); 0 = never
     */
    Tiles(Plugin plugin, Path root, Kinds kinds, int threads, double msPerTick, int maxAgeMin) {
        this.plugin = plugin;
        this.kinds = kinds;
        this.parent = root;
        this.root = root.resolve("v" + TileBuilder.VERSION + kinds.tag());
        this.budgetNanos = (long) (msPerTick * 1_000_000);
        this.maxAgeMs = maxAgeMin * 60_000L;
        AtomicInteger n = new AtomicInteger();
        this.workers = Executors.newFixedThreadPool(threads, r -> {
            Thread t = new Thread(r, "FeatherMap-tiles-" + n.incrementAndGet());
            t.setDaemon(true);
            t.setPriority(Thread.MIN_PRIORITY);
            return t;
        });
        loadStale();
        removeOldTiles(root);
        Bukkit.getScheduler().runTaskTimer(plugin, this::runMainJobs, 1, 1);
        // Also while running, so that a crash does not leave old blocks on the map.
        Bukkit.getScheduler().runTaskTimerAsynchronously(plugin, this::saveStale, 1200, 1200);
    }

    /**
     * Switches to blocks with their shapes, once the block pictures are made (on the first start, or after a plugin
     * update): tiles made until then are plain and kept apart, and are removed. Main thread.
     */
    void useKinds(Kinds next) {
        if (next.tag().equals(kinds.tag())) return;
        kinds = next;
        root = parent.resolve("v" + TileBuilder.VERSION + next.tag());
        stale.clear();
        staleFar.clear();
        nothing.clear();
        copies.clear();
        loadStale();
        removeOldTiles(parent);
    }

    static String key(String world, int tx, int tz) {
        return world + "/" + tx + "/" + tz;
    }

    /**
     * Marks the tile holding this block as stale, and the tile next to it when the block is on the edge (tiles look
     * one block past their edge). Cheap: safe to call from busy block events. Main thread.
     */
    void touch(World world, int blockX, int blockZ) {
        long now = System.currentTimeMillis();
        int tx = blockX >> 5, tz = blockZ >> 5, ix = blockX & 31, iz = blockZ & 31;
        int dx = ix == 0 ? -1 : ix == 31 ? 1 : 0, dz = iz == 0 ? -1 : iz == 31 ? 1 : 0;
        mark(world.getName(), tx, tz, now);
        if (dx != 0) mark(world.getName(), tx + dx, tz, now);
        if (dz != 0) mark(world.getName(), tx, tz + dz, now);
        copies.remove(world.getName() + "/" + (blockX >> 4) + "/" + (blockZ >> 4));
    }

    /** For a block that gives light, or did: also the tiles its light reaches. Main thread. */
    void touchLight(World world, int blockX, int blockZ, int reach) {
        long now = System.currentTimeMillis();
        for (int tx = blockX - reach >> 5; tx <= blockX + reach >> 5; tx++) {
            for (int tz = blockZ - reach >> 5; tz <= blockZ + reach >> 5; tz++) mark(world.getName(), tx, tz, now);
        }
        // Copies from before hold the old light.
        for (int cx = blockX - reach >> 4; cx <= blockX + reach >> 4; cx++) {
            for (int cz = blockZ - reach >> 4; cz <= blockZ + reach >> 4; cz++) copies.remove(world.getName() + "/" + cx + "/" + cz);
        }
    }

    private void mark(String world, int tx, int tz, long now) {
        String k = key(world, tx, tz);
        stale.add(k);
        staleFar.add(k);
        nothing.remove(k);
        newLand.computeIfAbsent(world, w -> ConcurrentHashMap.newKeySet()).add(at(tx, tz));
        changes.put(k, now);
    }

    /** Whether changes since then (ms) may have been forgotten, or missed because the server was off. */
    boolean forgotten(long since) {
        return since < Math.max(started, System.currentTimeMillis() - CHANGES_MS);
    }

    /** Tiles of this world whose blocks changed after {@code since} (ms), as [x, z] pairs, for open pages. */
    List<int[]> changedSince(String world, long since) {
        long now = System.currentTimeMillis();
        changes.values().removeIf(t -> t < now - CHANGES_MS);
        List<int[]> out = new ArrayList<>();
        String prefix = world + "/";
        for (var e : changes.entrySet()) {
            if (e.getValue() <= since || !e.getKey().startsWith(prefix)) continue;
            String[] p = e.getKey().substring(prefix.length()).split("/");
            if (p.length != 2) continue; // a world whose name starts with this one's and a slash
            out.add(new int[] {Integer.parseInt(p[0]), Integer.parseInt(p[1])});
        }
        return out;
    }

    /** The tile, made first if needed; completes with {@code null} if none of its chunks were ever generated. */
    CompletableFuture<Stored> get(World world, int tx, int tz) {
        String key = key(world.getName(), tx, tz);
        Path file = root.resolve(world.getName()).resolve(tx + "_" + tz + ".bin");
        if (!stale.contains(key) && fresh(world.getName(), file, true)) return CompletableFuture.completedFuture(stored(file));
        if (empty(key, world.getName(), tx, tz)) return CompletableFuture.completedFuture(null);
        CompletableFuture<Stored> already = making.get(key);
        if (already != null) return already;
        if (making.size() >= MAX_MAKING) return CompletableFuture.failedFuture(new Busy());
        return making.computeIfAbsent(key, k -> {
            stale.remove(k);
            CompletableFuture<Stored> f = copyChunks(world, tx, tz, true).thenApplyAsync(snaps -> {
                if (snaps == null) return null;
                long start = System.nanoTime();
                Source blocks = new Source(snaps, world);
                TileSource source = seen(blocks, world);
                byte[] bytes = new TileBuilder(world.getMinHeight()).build(tx, tz, source);
                // The far view comes almost free from the same copies.
                staleFar.remove(k);
                write(farFile(world, tx, tz), new FarBuilder(world.getMinHeight()).build(tx, tz, source));
                packNanos.addAndGet(System.nanoTime() - start);
                made.incrementAndGet();
                if (world.hasSkyLight() && blocks.unlit()) {
                    // Chunks just read from disk may not have their daylight worked out yet: make this tile again soon.
                    Bukkit.getScheduler().runTaskLater(plugin, () -> stale.add(k), UNLIT_RETRY_MS / 50);
                }
                return write(file, bytes);
            }, workers);
            f.whenComplete((s, e) -> {
                if (e != null) stale.add(k); // still to be made
                making.remove(k);
                if (e != null) plugin.getLogger().log(Level.WARNING, "Could not make tile " + k, e);
            });
            return f;
        });
    }

    /**
     * Whether the tile is made and no change to it is known (or it has nothing in it). Its age does not count: that is
     * looked at when someone opens it, or the whole world would be made again every few hours. Any thread.
     */
    boolean made(String world, int tx, int tz) {
        String key = key(world, tx, tz);
        if (nothing.contains(key)) return true;
        return !stale.contains(key) && fresh(world, root.resolve(world).resolve(tx + "_" + tz + ".bin"), false);
    }

    /** Told that no chunk here is finished, as read from the world's files. */
    void foundNothing(String world, int tx, int tz) {
        String key = key(world, tx, tz);
        nothing.add(key);
        // One finished since the start may not be in the files yet.
        if (newLand.getOrDefault(world, Set.of()).contains(at(tx, tz))) nothing.remove(key);
    }

    /** How many tiles and far views are being made right now. */
    int busy() {
        return making.size() + makingFar.size();
    }

    private Path farFile(World world, int tx, int tz) {
        return root.resolve(world.getName()).resolve(tx + "_" + tz + ".far" + FarBuilder.VERSION);
    }

    /** The tile's far view, made first if needed; completes with {@code null} if none of its chunks were generated. */
    CompletableFuture<Stored> getFar(World world, int tx, int tz) {
        String key = key(world.getName(), tx, tz);
        Path file = farFile(world, tx, tz);
        if (!staleFar.contains(key) && fresh(world.getName(), file, true)) return CompletableFuture.completedFuture(stored(file));
        if (empty(key, world.getName(), tx, tz)) return CompletableFuture.completedFuture(null);
        CompletableFuture<Stored> already = makingFar.get(key);
        if (already != null) return already;
        if (makingFar.size() >= MAX_MAKING) return CompletableFuture.failedFuture(new Busy());
        return makingFar.computeIfAbsent(key, k -> {
            staleFar.remove(k);
            CompletableFuture<Stored> f = copyChunks(world, tx, tz, false).thenApplyAsync(snaps -> {
                if (snaps == null) return null;
                TileSource source = seen(new Source(snaps, world), world);
                return write(file, new FarBuilder(world.getMinHeight()).build(tx, tz, source));
            }, workers);
            f.whenComplete((s, e) -> {
                if (e != null) staleFar.add(k);
                makingFar.remove(k);
                if (e != null && !(e.getCause() instanceof Busy)) plugin.getLogger().log(Level.WARNING, "Could not make far view " + k, e);
            });
            return f;
        });
    }

    /** Tiles of this world that hold a chunk in its region files or in memory (see {@link #at}). */
    void landKnown(String world, Set<Long> tiles) {
        land.put(world, Set.copyOf(tiles));
    }

    static long at(int tx, int tz) {
        return ((long) tx << 32) | (tz & 0xffffffffL);
    }

    /** True where nothing was ever generated, answered without asking the main thread. */
    private boolean empty(String key, String world, int tx, int tz) {
        if (nothing.contains(key)) return true;
        Set<Long> known = land.get(world);
        return known != null && !known.contains(at(tx, tz)) && !newLand.getOrDefault(world, Set.of()).contains(at(tx, tz));
    }

    /** Has every tile of this world made again, whatever its age. The old ones are shown to nobody any more. */
    void redo(String world) {
        redoBefore.put(world, System.currentTimeMillis());
        nothing.removeIf(k -> k.startsWith(world + "/"));
        copies.clear();
    }

    /** Tiles made since start. */
    int made() {
        return made.get();
    }

    /** Average time spent packing one tile, in ms. */
    double msEach() {
        int n = made.get();
        return n == 0 ? 0 : packNanos.get() / n / 100_000 / 10.0;
    }

    /** Tiles whose blocks changed since they were made. */
    int waiting() {
        return stale.size();
    }

    /** Size of all map tiles. Reads the folder, so not for the main thread. */
    long bytesOnDisk() {
        try (var files = Files.walk(root)) {
            return files.filter(Files::isRegularFile).mapToLong(f -> f.toFile().length()).sum();
        } catch (IOException | UncheckedIOException e) {
            return 0;
        }
    }

    private boolean fresh(String world, Path file, boolean young) {
        try {
            if (!Files.isRegularFile(file)) return false;
            Long redo = redoBefore.get(world);
            return (redo == null || Files.getLastModifiedTime(file).toMillis() > redo)
                    && (!young || maxAgeMs <= 0 || Files.getLastModifiedTime(file).toMillis() > System.currentTimeMillis() - maxAgeMs);
        } catch (IOException e) {
            return false;
        }
    }

    private static Stored stored(Path file) {
        try {
            return new Stored(file, "\"" + Files.getLastModifiedTime(file).toMillis() + "-" + Files.size(file) + "\"");
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static Stored write(Path file, byte[] bytes) {
        try {
            Files.createDirectories(file.getParent());
            Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
            Files.write(tmp, bytes);
            Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            return stored(file);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /**
     * Copies the tile's 2×2 chunks and then, if any of them was generated, the 8 chunks beside them (for the one-block
     * ring). Copying is on the main thread; chunks not in memory are read from disk in the background, and none is ever
     * generated. Slots: (cx + 1) + (cz + 1) * 4 for chunk offsets -1..2.
     */
    private CompletableFuture<ChunkSnapshot[]> copyChunks(World world, int tx, int tz, boolean ring) {
        ChunkSnapshot[] snaps = new ChunkSnapshot[16];
        Queue<Runnable> jobs = ring ? mainJobs : farJobs;
        return copySlots(world, tx, tz, OWN, snaps, jobs).thenCompose(v -> {
            for (int slot : OWN) {
                if (snaps[slot] != null) return ring ? copySlots(world, tx, tz, RING, snaps, jobs).thenApply(w -> snaps) : CompletableFuture.completedFuture(snaps);
            }
            nothing.add(key(world.getName(), tx, tz));
            return CompletableFuture.completedFuture(null);
        });
    }

    /** The tile's own chunks, and those beside them (corners are never needed). */
    private static final int[] OWN = {5, 6, 9, 10}, RING = {1, 2, 4, 7, 8, 11, 13, 14};

    /** Fills these slots; chunks that were never generated stay {@code null}. Completes on the main thread. */
    private CompletableFuture<Void> copySlots(World world, int tx, int tz, int[] slots, ChunkSnapshot[] snaps, Queue<Runnable> jobs) {
        CompletableFuture<Void> result = new CompletableFuture<>();
        queue(jobs, () -> {
            List<CompletableFuture<?>> waits = new ArrayList<>(slots.length);
            for (int slot : slots) {
                int cx = tx * 2 + (slot & 3) - 1, cz = tz * 2 + (slot >> 2) - 1;
                String ck = world.getName() + "/" + cx + "/" + cz;
                Copy c = copies.get(ck);
                if (c != null && c.time() > System.currentTimeMillis() - SNAPSHOT_MS) {
                    snaps[slot] = c.snapshot();
                } else if (world.isChunkLoaded(cx, cz)) {
                    snaps[slot] = copy(ck, world.getChunkAt(cx, cz));
                } else if (!empty(key(world.getName(), cx >> 1, cz >> 1), world.getName(), cx >> 1, cz >> 1)) {
                    // Not isChunkGenerated: that reads the disk on the main thread.
                    waits.add(world.getChunkAtAsync(cx, cz, false).thenAccept(chunk -> {
                        if (chunk != null) queue(jobs, () -> snaps[slot] = copy(ck, chunk));
                    }));
                }
            }
            if (waits.isEmpty()) {
                result.complete(null);
                return;
            }
            CompletableFuture.allOf(waits.toArray(CompletableFuture[]::new))
                    .whenComplete((v, e) -> queue(jobs, () -> {
                        if (e != null) result.completeExceptionally(e);
                        else result.complete(null);
                    }));
        });
        return result;
    }

    private ChunkSnapshot copy(String key, org.bukkit.Chunk chunk) {
        ChunkSnapshot snap = chunk.getChunkSnapshot(true, true, false);
        copies.put(key, new Copy(snap, System.currentTimeMillis()));
        if (copies.size() > 96) {
            var it = copies.entrySet().iterator();
            it.next();
            it.remove();
        }
        return snap;
    }

    private void queue(Queue<Runnable> jobs, Runnable job) {
        synchronized (mainJobs) {
            jobs.add(job);
        }
    }

    /** Runs queued chunk copies until this tick's time budget is used. */
    private void runMainJobs() {
        long end = System.nanoTime() + budgetNanos;
        do {
            Runnable job;
            synchronized (mainJobs) {
                // Take turns, so the quick far view and the tiles nearby both keep coming.
                farTurn = !farTurn;
                job = farTurn ? farJobs.poll() : mainJobs.poll();
                if (job == null) job = farTurn ? mainJobs.poll() : farJobs.poll();
            }
            if (job == null) return;
            try {
                job.run();
            } catch (RuntimeException e) {
                plugin.getLogger().log(Level.WARNING, "Chunk copy failed", e);
            }
        } while (System.nanoTime() < end);
    }

    /** The blocks to draw: as they are, or, in a world under a roof, as if the roof were taken off. */
    private static TileSource seen(Source blocks, World world) {
        if (!world.hasCeiling()) return blocks;
        int high = world.getLogicalHeight();
        return new Roofed(blocks, world.getMinHeight(), world.getMinHeight() + high - 1, world.getMinHeight() + high * 7 / 10);
    }

    private static final Kind AIR = new Kind("minecraft:air", 0, Kind.BOX, 0);

    /** Blocks of one tile and those around it, read from chunk copies. Worker threads. */
    private final class Source implements TileSource {
        private final ChunkSnapshot[] snaps;
        private final int minY, maxY;
        /** Open to the sky, but with no daylight worked out (the End): everything outside counts as lit. */
        private final boolean open;
        /** The End has neither nights nor dark places, so it needs no light of lamps. */
        private final boolean lamps;
        /** How far outside the tile is asked for. */
        private final int margin, width;
        private boolean unlit;
        /** Per chunk, {@link #filled}; 0 until asked for. */
        private final int[] used = new int[16];
        /**
         * Kinds already looked up, since the same blocks are asked for several times; {@link #AIR} where there is none.
         * One array per 16 layers, made when needed: a single big one makes Java clean up its memory far more often.
         */
        private final Kind[][] known;

        Source(ChunkSnapshot[] snaps, World world) {
            this.snaps = snaps;
            this.minY = world.getMinHeight();
            this.maxY = world.getMaxHeight();
            boolean roof = world.hasCeiling();
            this.open = !world.hasSkyLight() && !roof;
            this.lamps = world.hasSkyLight() || roof;
            this.margin = roof ? Roofed.REACH + 1 : 1;
            this.width = TileBuilder.SIZE + 2 * margin;
            this.known = new Kind[(maxY - minY + 15) / 16][];
        }

        private ChunkSnapshot at(int x, int z) {
            int cx = (x >> 4) + 1, cz = (z >> 4) + 1;
            return cx < 0 || cx > 3 || cz < 0 || cz > 3 ? null : snaps[cx + cz * 4];
        }

        /** True if some open sky over this tile had no daylight: the chunks' light was not worked out yet. */
        boolean unlit() {
            return unlit;
        }

        @Override
        public Kind kind(int x, int y, int z) {
            if (y < minY || y >= maxY) return null;
            int layer = y - minY;
            Kind[] part = known[layer >> 4];
            if (part == null) part = known[layer >> 4] = new Kind[width * width * 16];
            int i = ((layer & 15) * width + z + margin) * width + x + margin;
            Kind k = part[i];
            if (k == null) {
                ChunkSnapshot s = at(x, z);
                k = s == null ? null : kinds.of(s.getBlockData(x & 15, y, z & 15));
                part[i] = k == null ? AIR : k;
            }
            return k == AIR ? null : k;
        }

        @Override
        public int skyLight(int x, int y, int z) {
            ChunkSnapshot s = at(x, z);
            if (s == null || y < minY) return 0;
            if (y >= maxY || open) return 15;
            return s.getBlockSkyLight(x & 15, y, z & 15);
        }

        @Override
        public int blockLight(int x, int y, int z) {
            ChunkSnapshot s = lamps ? at(x, z) : null;
            return s == null || y < minY || y >= maxY ? 0 : s.getBlockEmittedLight(x & 15, y, z & 15);
        }

        @Override
        public int top(int x, int z) {
            ChunkSnapshot s = at(x, z);
            if (s == null) return Integer.MIN_VALUE;
            int y = s.getHighestBlockYAt(x & 15, z & 15);
            if (x >= 0 && x < 32 && z >= 0 && z < 32 && y + 1 < maxY && (x & 15) == 8 && (z & 15) == 8
                    && s.getBlockSkyLight(8, y + 1, 8) == 0) {
                unlit = true;
            }
            // The game's height stops at what one can stand on: grass, torches, heads and rails are above it.
            int cx = (x >> 4) + 1 + ((z >> 4) + 1) * 4;
            if (used[cx] == 0) used[cx] = filled(s);
            for (int high = minY + used[cx] * 16 - 1; high > y; high--) if (kind(x, high, z) != null) return high;
            return y;
        }

        /** How many 16-high sections, from the bottom, hold everything there is in this chunk. At least 1. */
        private int filled(ChunkSnapshot s) {
            int n = (maxY - minY) / 16;
            while (n > 1 && s.isSectionEmpty(n - 1)) n--;
            return n;
        }

        @Override
        public String biome(int x, int y, int z) {
            ChunkSnapshot s = at(x, z);
            return s == null ? "minecraft:plains" : s.getBiome(x & 15, y, z & 15).getKey().toString();
        }
    }

    /** Tiles from older plugin versions (other "v..." folders) are never read again: remove them in the background. */
    private void removeOldTiles(Path parent) {
        Thread t = new Thread(() -> {
            try (var dirs = Files.list(parent)) {
                for (Path dir : dirs.toList()) {
                    String n = dir.getFileName().toString();
                    if (!Files.isDirectory(dir) || dir.equals(root) || !n.matches("v\\d+s?")) continue;
                    // Plain tiles while the block pictures are being made: keep the ones with shapes for later.
                    if (kinds.tag().isEmpty() && n.equals("v" + TileBuilder.VERSION + "s")) continue;
                    try (var all = Files.walk(dir)) {
                        for (Path f : all.sorted(java.util.Comparator.reverseOrder()).toList()) Files.deleteIfExists(f);
                    }
                }
            } catch (IOException e) {
                plugin.getLogger().log(Level.FINE, "Could not remove old tiles", e);
            }
            // Far views of an older version, inside the current tiles.
            String current = ".far" + FarBuilder.VERSION;
            if (Files.isDirectory(root)) try (var all = Files.walk(root)) {
                for (Path f : all.toList()) {
                    String n = f.getFileName().toString();
                    if (n.matches(".*\\.far\\d+") && !n.endsWith(current)) Files.deleteIfExists(f);
                }
            } catch (IOException e) {
                plugin.getLogger().log(Level.FINE, "Could not remove old far views", e);
            }
        }, "FeatherMap-cleanup");
        t.setDaemon(true);
        t.start();
    }

    private Path staleFile() {
        return root.resolve("stale.txt");
    }

    private void loadStale() {
        try {
            if (Files.isRegularFile(staleFile())) {
                List<String> keys = Files.readAllLines(staleFile());
                stale.addAll(keys);
                staleFar.addAll(keys);
                saved = Set.copyOf(keys);
            }
        } catch (IOException e) {
            plugin.getLogger().log(Level.WARNING, "Could not read stale tiles; they may show old blocks", e);
        }
    }

    void close() {
        workers.shutdownNow();
        saveStale();
    }

    private Set<String> saved = Set.of();

    private synchronized void saveStale() {
        // Those being made count too: they are not finished yet.
        Set<String> all = new java.util.HashSet<>(stale);
        for (Set<String> more : List.of(staleFar, making.keySet(), makingFar.keySet())) all.addAll(more);
        if (all.equals(saved)) return;
        try {
            Files.createDirectories(root);
            Path tmp = staleFile().resolveSibling("stale.txt.tmp");
            Files.write(tmp, all);
            Files.move(tmp, staleFile(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            saved = all;
        } catch (IOException e) {
            plugin.getLogger().log(Level.WARNING, "Could not save stale tiles", e);
        }
    }
}
