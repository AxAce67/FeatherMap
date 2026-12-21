package sh.aki.skyatlas.paper;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayDeque;
import java.util.ArrayList;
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
import sh.aki.skyatlas.core.Kind;
import sh.aki.skyatlas.core.TileBuilder;
import sh.aki.skyatlas.core.TileSource;

/**
 * Makes tiles when they are first looked at and keeps them on disk. A tile whose blocks changed is marked stale and
 * made again the next time someone looks at it. The main thread only copies chunks, a little each tick; packing runs
 * on its own threads.
 */
final class Tiles {

    /** A tile on disk, with a tag that changes whenever the file does. */
    record Stored(Path file, String tag) {}

    private final Plugin plugin;
    private final Path root;
    private final Kinds kinds = new Kinds();
    private final ExecutorService workers;
    private final long budgetNanos;
    private final Set<String> stale = ConcurrentHashMap.newKeySet();
    private final Map<String, CompletableFuture<Stored>> making = new ConcurrentHashMap<>();
    private final Queue<Runnable> mainJobs = new ArrayDeque<>();
    private final AtomicInteger made = new AtomicInteger();
    private final AtomicLong packNanos = new AtomicLong();

    Tiles(Plugin plugin, Path root, int threads, double msPerTick) {
        this.plugin = plugin;
        this.root = root.resolve("v" + TileBuilder.VERSION);
        this.budgetNanos = (long) (msPerTick * 1_000_000);
        AtomicInteger n = new AtomicInteger();
        this.workers = Executors.newFixedThreadPool(threads, r -> {
            Thread t = new Thread(r, "SkyAtlas-tiles-" + n.incrementAndGet());
            t.setDaemon(true);
            t.setPriority(Thread.MIN_PRIORITY);
            return t;
        });
        loadStale();
        Bukkit.getScheduler().runTaskTimer(plugin, this::runMainJobs, 1, 1);
    }

    static String key(String world, int tx, int tz) {
        return world + "/" + tx + "/" + tz;
    }

    /** Marks the tile holding this block as stale. Cheap: safe to call from busy block events. */
    void touch(World world, int blockX, int blockZ) {
        stale.add(key(world.getName(), blockX >> 5, blockZ >> 5));
    }

    /** The tile, made first if needed; completes with {@code null} if none of its chunks were ever generated. */
    CompletableFuture<Stored> get(World world, int tx, int tz) {
        String key = key(world.getName(), tx, tz);
        Path file = root.resolve(world.getName()).resolve(tx + "_" + tz + ".bin");
        if (!stale.contains(key) && Files.isRegularFile(file)) return CompletableFuture.completedFuture(stored(file));
        return making.computeIfAbsent(key, k -> {
            stale.remove(k);
            CompletableFuture<Stored> f = copyChunks(world, tx, tz).thenApplyAsync(snaps -> {
                if (snaps == null) return null;
                long start = System.nanoTime();
                byte[] bytes = new TileBuilder(world.getMinHeight()).build(tx, tz, source(snaps, world.getMinHeight(), world.getMaxHeight()));
                packNanos.addAndGet(System.nanoTime() - start);
                made.incrementAndGet();
                return write(file, bytes);
            }, workers);
            f.whenComplete((s, e) -> {
                making.remove(k);
                if (e != null) plugin.getLogger().log(Level.WARNING, "Could not make tile " + k, e);
            });
            return f;
        });
    }

    /** Tiles made since start, and the average time spent packing one, in ms. */
    String stats() {
        int n = made.get();
        return n + " tiles, " + (n == 0 ? 0 : packNanos.get() / n / 1000 / 1000.0) + " ms each, " + stale.size() + " stale";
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

    /** Copies the tile's 2×2 chunks on the main thread, loading generated ones from disk without generating any. */
    private CompletableFuture<ChunkSnapshot[]> copyChunks(World world, int tx, int tz) {
        CompletableFuture<ChunkSnapshot[]> result = new CompletableFuture<>();
        queue(() -> {
            ChunkSnapshot[] snaps = new ChunkSnapshot[4];
            List<CompletableFuture<?>> waits = new ArrayList<>(4);
            boolean any = false;
            for (int i = 0; i < 4; i++) {
                int cx = tx * 2 + (i & 1), cz = tz * 2 + (i >> 1), slot = i;
                if (!world.isChunkGenerated(cx, cz)) continue;
                any = true;
                if (world.isChunkLoaded(cx, cz)) {
                    snaps[slot] = world.getChunkAt(cx, cz).getChunkSnapshot(true, true, false);
                } else {
                    waits.add(world.getChunkAtAsync(cx, cz, false).thenAccept(c -> {
                        if (c != null) queue(() -> snaps[slot] = c.getChunkSnapshot(true, true, false));
                    }));
                }
            }
            if (!any) {
                result.complete(null);
                return;
            }
            CompletableFuture.allOf(waits.toArray(CompletableFuture[]::new))
                    .whenComplete((v, e) -> queue(() -> {
                        if (e != null) result.completeExceptionally(e);
                        else result.complete(snaps);
                    }));
        });
        return result;
    }

    private void queue(Runnable job) {
        synchronized (mainJobs) {
            mainJobs.add(job);
        }
    }

    /** Runs queued chunk copies until this tick's time budget is used. */
    private void runMainJobs() {
        long end = System.nanoTime() + budgetNanos;
        do {
            Runnable job;
            synchronized (mainJobs) {
                job = mainJobs.poll();
            }
            if (job == null) return;
            try {
                job.run();
            } catch (RuntimeException e) {
                plugin.getLogger().log(Level.WARNING, "Chunk copy failed", e);
            }
        } while (System.nanoTime() < end);
    }

    private TileSource source(ChunkSnapshot[] snaps, int minY, int maxY) {
        return new TileSource() {
            @Override
            public Kind kind(int x, int y, int z) {
                ChunkSnapshot s = snaps[(x >> 4) | ((z >> 4) << 1)];
                if (s == null || y < minY || y >= maxY) return null;
                return kinds.of(s.getBlockData(x & 15, y, z & 15));
            }

            @Override
            public int skyLight(int x, int y, int z) {
                ChunkSnapshot s = snaps[(x >> 4) | ((z >> 4) << 1)];
                if (s == null || y < minY) return 0;
                if (y >= maxY) return 15;
                return s.getBlockSkyLight(x & 15, y, z & 15);
            }

            @Override
            public int top(int x, int z) {
                ChunkSnapshot s = snaps[(x >> 4) | ((z >> 4) << 1)];
                return s == null ? Integer.MIN_VALUE : s.getHighestBlockYAt(x & 15, z & 15);
            }

            @Override
            public String biome(int x, int y, int z) {
                ChunkSnapshot s = snaps[(x >> 4) | ((z >> 4) << 1)];
                return s == null ? "minecraft:plains" : s.getBiome(x & 15, y, z & 15).getKey().toString();
            }
        };
    }

    private Path staleFile() {
        return root.resolve("stale.txt");
    }

    private void loadStale() {
        try {
            if (Files.isRegularFile(staleFile())) stale.addAll(Files.readAllLines(staleFile()));
        } catch (IOException e) {
            plugin.getLogger().log(Level.WARNING, "Could not read stale tiles; they may show old blocks", e);
        }
    }

    void close() {
        workers.shutdownNow();
        try {
            Files.createDirectories(root);
            Files.write(staleFile(), new ArrayList<>(stale));
        } catch (IOException e) {
            plugin.getLogger().log(Level.WARNING, "Could not save stale tiles", e);
        }
    }
}
