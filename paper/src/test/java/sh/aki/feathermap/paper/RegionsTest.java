package sh.aki.feathermap.paper;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.zip.DeflaterOutputStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class RegionsTest {

    /** A chunk as saved, with {@code before} bytes ahead of its status. */
    private static byte[] chunk(String status, int before) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (DeflaterOutputStream z = new DeflaterOutputStream(out)) {
            z.write(new byte[before]);
            z.write(8);
            if (status != null) z.write(("\u0008\u0000\u0006Status\u0000" + (char) status.length() + status).getBytes(StandardCharsets.ISO_8859_1));
        }
        return out.toByteArray();
    }

    /** A region file with these chunks in slots 0, 1, ... of its first row. */
    private static void region(Path file, byte[]... chunks) throws IOException {
        ByteBuffer b = ByteBuffer.allocate(4096 * (2 + chunks.length));
        for (int i = 0; i < chunks.length; i++) {
            if (chunks[i] == null) continue;
            b.putInt(i * 4, (2 + i) << 8 | 1);
            b.position(4096 * (2 + i)).putInt(chunks[i].length + 1).put((byte) 2).put(chunks[i]);
        }
        Files.write(file, b.array());
    }

    @Test
    void findsTheStatusWhereverItIs() throws IOException {
        for (int before : new int[] {0, 100, 8180, 8185, 8190, 8192, 50000}) assertEquals("full", Regions.status(chunk("minecraft:full", before), 2));
        assertNull(Regions.status(chunk(null, 10), 2));
        assertNull(Regions.status(new byte[] {1, 2, 3}, 4));
    }

    @Test
    void onlyCertainlyUnfinishedTilesAreLeftOut(@TempDir Path dir) throws IOException {
        byte[] carvers = chunk("minecraft:carvers", 5), full = chunk("minecraft:full", 5), odd = chunk("postprocessed", 5);
        region(dir.resolve("r.0.0.mca"), carvers, carvers, carvers, full, odd, null);
        region(dir.resolve("r.-1.0.mca"), full);
        try (Regions r = new Regions(dir)) {
            assertTrue(r.unfinished(0, 0));
            assertFalse(r.unfinished(1, 0));
            assertFalse(r.unfinished(2, 0));
            assertFalse(r.unfinished(-16, 0));
            assertFalse(r.unfinished(99, 99));
        }
    }
}
