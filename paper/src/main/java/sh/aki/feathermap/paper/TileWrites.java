package sh.aki.feathermap.paper;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.HashMap;
import java.util.Map;

/** Render and write bytes off the lock. Only the final rename is serialized with invalidation. */
final class TileWrites {
    private final Map<String, Long> worlds = new HashMap<>();
    private long next;

    synchronized long generation(String world) {
        return worlds.computeIfAbsent(world, name -> ++next);
    }

    synchronized void invalidate(String world) {
        worlds.remove(world);
    }

    synchronized void reset() {
        worlds.clear();
    }

    synchronized void check(String world, long generation) {
        if (generation(world) != generation) throw new Tiles.Busy();
    }

    void publish(String world, long generation, Path file, byte[] bytes) throws IOException {
        publish(world, generation, file, bytes, () -> true);
    }

    void publish(String world, long generation, Path file, byte[] bytes,
                 java.util.function.BooleanSupplier current) throws IOException {
        Files.createDirectories(file.getParent());
        Path temp = Files.createTempFile(file.getParent(), file.getFileName().toString(), ".tmp");
        try {
            Files.write(temp, bytes);
            synchronized (this) {
                check(world, generation);
                if (!current.getAsBoolean()) return;
                Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            }
        } finally {
            Files.deleteIfExists(temp);
        }
    }
}
