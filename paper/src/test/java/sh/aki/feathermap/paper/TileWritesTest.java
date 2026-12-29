package sh.aki.feathermap.paper;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

class TileWritesTest {
    @Test
    void oldJobsCannotReplaceNewTerrain(@TempDir Path dir) throws Exception {
        var writes = new TileWrites();
        var file = dir.resolve("tile.far");
        long old = writes.generation("resource");
        writes.invalidate("resource");
        long fresh = writes.generation("resource");
        writes.publish("resource", fresh, file, new byte[]{2});
        assertThrows(Tiles.Busy.class, () -> writes.publish("resource", old, file, new byte[]{1}));
        writes.reset();
        assertThrows(Tiles.Busy.class, () -> writes.publish("resource", fresh, file, new byte[]{3}));
        assertArrayEquals(new byte[]{2}, Files.readAllBytes(file));
    }

    @Test
    void simultaneousFarViewsPublishWholeFiles(@TempDir Path dir) throws Exception {
        var writes = new TileWrites();
        Path file = dir.resolve("tile.far");
        long generation = writes.generation("world");
        try (var pool = Executors.newFixedThreadPool(4)) {
            var tasks = new java.util.ArrayList<java.util.concurrent.Future<?>>();
            for (int i = 1; i <= 40; i++) {
                byte[] bytes = new byte[16384];
                java.util.Arrays.fill(bytes, (byte) i);
                tasks.add(pool.submit(() -> {
                    writes.publish("world", generation, file, bytes);
                    byte[] data = Files.readAllBytes(file);
                    assertEquals(bytes.length, data.length);
                    for (byte b : data) assertEquals(data[0], b);
                    return null;
                }));
            }
            for (var task : tasks) task.get();
        }
        try (var files = Files.list(dir)) { assertEquals(1, files.count()); }
    }

    @Test
    void invalidatedDetailCannotReplaceNewerFarView(@TempDir Path dir) throws Exception {
        var writes = new TileWrites();
        long generation = writes.generation("world");
        Path file = dir.resolve("tile.far");
        writes.publish("world", generation, file, new byte[]{2});
        writes.publish("world", generation, file, new byte[]{1}, () -> false);
        assertArrayEquals(new byte[]{2}, Files.readAllBytes(file));
        try (var files = Files.list(dir)) { assertEquals(1, files.count()); }
    }
}
