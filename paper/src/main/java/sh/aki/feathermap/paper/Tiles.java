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
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.logging.Level;
import org.bukkit.Bukkit;
import org.bukkit.ChunkSnapshot;
import org.bukkit.World;
import org.bukkit.plugin.Plugin;
import sh.aki.feathermap.core.FarBuilder;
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
    /** How long to wait for chunks to be read from disk. */
    private static final int CHUNK_WAIT_S = 20;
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
    private final TileJobs<Stored> making;
    private final TileJobs<Stored> makingFar;
    /** Tile key -> when its blocks last changed, for pages that are open. */
    private final Map<String, Long> changes = new ConcurrentHashMap<>();
    private final Queue<Runnable> mainJobs = new ArrayDeque<>();
    /** Far views, taking turns with full tiles: they are cheap and show the whole area quickly. */
    private final Queue<Runnable> farJobs = new ArrayDeque<>();
    /** Tiles none of whose chunks were generated, so the answer is quick; dropped when a chunk there is made. */
    private boolean farTurn;
    private final Set<String> nothing = ConcurrentHashMap.newKeySet();
    /** Recent chunk copies, main thread only. */
    private final Map<String, Copy> copies = java.util.Collections.synchronizedMap(new LinkedHashMap<>(64, 0.75f, true));
    /** World -> tiles with land, once the region files were looked through; everything else is known to be empty. */
    private final Map<String, Set<Long>> land = new ConcurrentHashMap<>();
    /** World -> tiles where a chunk was made or changed since start: the region files may not have it yet. */
    private final Map<String, Set<Long>> newLand = new ConcurrentHashMap<>();
    /** World -> tiles made before this time are made again (/feathermap render). */
    private final Map<String, Long> redoBefore = new ConcurrentHashMap<>();
    /** World -> its id, once compared with the one its tiles were made of. */
    private final Map<String, UUID> ids = new ConcurrentHashMap<>();
    private final TileWrites writes = new TileWrites();
    private final long started = System.currentTimeMillis();
    private final AtomicInteger made = new AtomicInteger();
    private final AtomicLong packNanos = new AtomicLong();

    /**
     * @param kinds     turns blocks into what the map draws
     * @param maxAgeMin tiles older than this are made again when looked at (catches changes no event reports); 0 = never
     */
    Tiles(Plugin plugin, Path root, Kinds kinds, int threads, double msPerTick, int maxAgeMin) {
        this.plugin = plugin;
        making = new TileJobs<>(stale, MAX_MAKING, plugin.getLogger(), "tile");
        makingFar = new TileJobs<>(staleFar, MAX_MAKING, plugin.getLogger(), "far view");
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
        synchronized (writes) {
            changeKinds(next);
        }
    }

    private void changeKinds(Kinds next) {
        if (next.tag().equals(kinds.tag())) return;
        kinds = next;
        root = parent.resolve("v" + TileBuilder.VERSION + next.tag());
        stale.clear();
        staleFar.clear();
        nothing.clear();
        copies.clear();
        writes.reset();
        ids.clear(); // these tiles have notes of their own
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

    /** Whether open pages have to look at everything again: changes since then (ms) may have been forgotten, or all is made anew. */
    boolean forgotten(String world, long since) {
        return since > System.currentTimeMillis() || since <= Math.max(Math.max(started, redoBefore.getOrDefault(world, 0L)), System.currentTimeMillis() - CHANGES_MS);
    }

    // Repeating a boundary tile is harmless. A block may change after a poll in the very same millisecond.
    static boolean inWindow(long change, long since) {
        return change >= since;
    }

    /** Tiles of this world whose blocks changed at or after {@code since} (ms), as [x, z] pairs, for open pages. */
    List<int[]> changedSince(String world, long since) {
        long now = System.currentTimeMillis();
        changes.values().removeIf(t -> t < now - CHANGES_MS);
        List<int[]> out = new ArrayList<>();
        String prefix = world + "/";
        for (var e : changes.entrySet()) {
            if (!inWindow(e.getValue(), since) || !e.getKey().startsWith(prefix)) continue;
            String[] p = e.getKey().substring(prefix.length()).split("/");
            if (p.length != 2) continue; // a world whose name starts with this one's and a slash
            out.add(new int[] {Integer.parseInt(p[0]), Integer.parseInt(p[1])});
        }
        return out;
    }

    /** The tile, made first if needed; completes with {@code null} if none of its chunks were ever generated. */
    CompletableFuture<Stored> get(World world, int tx, int tz) {
        long generation = generation(world);
        String key = key(world.getName(), tx, tz);
        Path file = root.resolve(world.getName()).resolve(tx + "_" + tz + ".bin");
        if (making.cacheable(key) && fresh(world.getName(), file, true)) return CompletableFuture.completedFuture(stored(file));
        if (empty(key, world.getName(), tx, tz)) return CompletableFuture.completedFuture(null);
        return making.start(key, () -> copyChunks(world, tx, tz, true, generation).thenApplyAsync(snaps -> {
            if (snaps == null) return null;
            current(world);
            long start = System.nanoTime();
            ChunkBlocks blocks = new ChunkBlocks(snaps, world, kinds);
            TileSource source = blocks.seen(world);
            byte[] bytes = new TileBuilder(world.getMinHeight()).build(tx, tz, source);
            // The far view comes almost free from the same copies.
            // A newer far view may have been made since this detail job copied its chunks.
            try {
                writes.publish(world.getName(), generation, farFile(world, tx, tz),
                        new FarBuilder(world.getMinHeight()).build(tx, tz, source), () -> !stale.contains(key));
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
            packNanos.addAndGet(System.nanoTime() - start);
            made.incrementAndGet();
            if (world.hasSkyLight() && blocks.unlit()) {
                // Chunks just read from disk may not have their daylight worked out yet: make this tile again soon.
                Bukkit.getScheduler().runTaskLater(plugin, () -> stale.add(key), UNLIT_RETRY_MS / 50);
            }
            return write(world, generation, file, bytes);
        }, workers));
    }

    /**
     * Whether the tile is made and no change to it is known (or it has nothing in it). Its age does not count: that is
     * looked at when someone opens it, or the whole world would be made again every few hours. Any thread.
     */
    boolean made(String world, int tx, int tz) {
        String key = key(world, tx, tz);
        if (nothing.contains(key)) return true;
        return making.cacheable(key) && fresh(world, root.resolve(world).resolve(tx + "_" + tz + ".bin"), false);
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
        long generation = generation(world);
        String key = key(world.getName(), tx, tz);
        Path file = farFile(world, tx, tz);
        if (makingFar.cacheable(key) && fresh(world.getName(), file, true)) return CompletableFuture.completedFuture(stored(file));
        if (empty(key, world.getName(), tx, tz)) return CompletableFuture.completedFuture(null);
        return makingFar.start(key, () -> copyChunks(world, tx, tz, false, generation).thenApplyAsync(snaps -> {
            if (snaps == null) return null;
            current(world);
            TileSource source = new ChunkBlocks(snaps, world, kinds).seen(world);
            return write(world, generation, file, new FarBuilder(world.getMinHeight()).build(tx, tz, source));
        }, workers));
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
        synchronized (writes) {
            writes.invalidate(world);
            invalidate(world);
        }
    }

    private void invalidate(String world) {
        redoBefore.put(world, System.currentTimeMillis());
        keepNote(world);
        nothing.removeIf(k -> k.startsWith(world + "/"));
        copies.clear();
    }

    /**
     * Has everything made again when a world was replaced by a new one of the same name (as resource worlds are): the
     * tiles would go on showing the old land. Cheap after the first time. Any thread.
     */
    void know(World world) {
        String name = world.getName();
        UUID id = world.getUID();
        if (id.equals(ids.get(name))) return;
        synchronized (writes) {
            if (id.equals(ids.get(name))) return;
            String[] note = {};
            try {
                if (Files.isRegularFile(note(name))) note = Files.readString(note(name)).strip().split(" ");
                if (note.length == 2) redoBefore.merge(name, Long.parseLong(note[1]), Math::max);
            } catch (IOException | NumberFormatException e) {
                plugin.getLogger().log(Level.WARNING, "Could not read " + note(name), e);
            }
            UUID before = ids.put(name, id);
            if (before != null || note.length == 2 && !note[0].equals(id.toString())) {
                land.remove(name);
                newLand.remove(name);
                redo(name);
            } else {
                keepNote(name);
            }
        }
    }

    /** Fails when another world took this one's name meanwhile: its tiles must not be written over with the old land. */
    private void current(World world) {
        if (!world.getUID().equals(ids.get(world.getName()))) throw new Busy();
    }

    /** Which world the tiles are of, and which of them count as old: "id time". */
    private Path note(String world) {
        return root.resolve(world).resolve("world.txt");
    }

    private void keepNote(String world) {
        UUID id = ids.get(world);
        if (id == null) return;
        try {
            Files.createDirectories(note(world).getParent());
            Files.writeString(note(world), id + " " + redoBefore.getOrDefault(world, 0L));
        } catch (IOException e) {
            plugin.getLogger().log(Level.WARNING, "Could not write " + note(world), e);
        }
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

    private long generation(World world) {
        synchronized (writes) {
            if (!ids.containsKey(world.getName())) know(world);
            current(world);
            return writes.generation(world.getName());
        }
    }

    private Stored write(World world, long generation, Path file, byte[] bytes) {
        try {
            writes.publish(world.getName(), generation, file, bytes);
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
    private CompletableFuture<ChunkSnapshot[]> copyChunks(World world, int tx, int tz, boolean ring, long generation) {
        ChunkSnapshot[] snaps = new ChunkSnapshot[16];
        Queue<Runnable> jobs = ring ? mainJobs : farJobs;
        return copySlots(world, generation, tx, tz, OWN, snaps, jobs).thenCompose(v -> {
            for (int slot : OWN) {
                if (snaps[slot] != null) return ring ? copySlots(world, generation, tx, tz, RING, snaps, jobs).thenApply(w -> snaps) : CompletableFuture.completedFuture(snaps);
            }
            synchronized (writes) {
                writes.check(world.getName(), generation);
                nothing.add(key(world.getName(), tx, tz));
            }
            return CompletableFuture.completedFuture(null);
        });
    }

    /** The tile's own chunks, and those beside them (corners are never needed). */
    private static final int[] OWN = {5, 6, 9, 10}, RING = {1, 2, 4, 7, 8, 11, 13, 14};

    /** Fills these slots; chunks that were never generated stay {@code null}. Completes on the main thread. */
    private CompletableFuture<Void> copySlots(World world, long generation, int tx, int tz, int[] slots, ChunkSnapshot[] snaps, Queue<Runnable> jobs) {
        CompletableFuture<Void> result = new CompletableFuture<>();
        queue(jobs, () -> {
            try {
                writes.check(world.getName(), generation);
                copySlots(world, generation, tx, tz, slots, snaps, jobs, result);
            } catch (RuntimeException e) {
                result.completeExceptionally(e); // or the tile would count as being made for good
            }
        });
        return result;
    }

    private void copySlots(World world, long generation, int tx, int tz, int[] slots, ChunkSnapshot[] snaps, Queue<Runnable> jobs, CompletableFuture<Void> result) {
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
                    if (chunk != null) queue(jobs, () -> {
                        if (writes.generation(world.getName()) == generation) snaps[slot] = copy(ck, chunk);
                    });
                }));
            }
        }
        if (waits.isEmpty()) {
            result.complete(null);
            return;
        }
        // A world unloaded meanwhile never answers, and its tiles would count as being made for good.
        CompletableFuture.allOf(waits.toArray(CompletableFuture[]::new)).orTimeout(CHUNK_WAIT_S, TimeUnit.SECONDS)
                .whenComplete((v, e) -> queue(jobs, () -> {
                    if (e != null) result.completeExceptionally(e instanceof TimeoutException ? new Busy() : e);
                    else result.complete(null);
                }));
    }

    private ChunkSnapshot copy(String key, org.bukkit.Chunk chunk) {
        ChunkSnapshot snap = chunk.getChunkSnapshot(true, true, false);
        copies.put(key, new Copy(snap, System.currentTimeMillis()));
        synchronized (copies) {
            if (copies.size() > 96) {
                var it = copies.entrySet().iterator();
                it.next();
                it.remove();
            }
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
        for (Set<String> more : List.of(staleFar, making.keys(), makingFar.keys())) all.addAll(more);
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
