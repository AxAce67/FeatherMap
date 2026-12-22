package sh.aki.feathermap.paper;

import java.io.ByteArrayInputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;
import java.util.zip.GZIPInputStream;
import java.util.zip.InflaterInputStream;

/**
 * Tells from a world's region files how far chunks were generated. Asking the server would load the unfinished chunks
 * around the explored land and have it save them all again. Keeps one file open; not for the main thread.
 */
final class Regions implements AutoCloseable {

    /** The steps before "full"; anything else, as from older versions, counts as not known. */
    private static final Set<String> BEFORE_FULL = Set.of("empty", "structure_starts", "structure_references", "biomes", "noise", "surface",
            "carvers", "liquid_carvers", "features", "initialize_light", "light", "spawn", "heightmaps");
    /** A text tag named "Status"; the length of its text follows. */
    private static final byte[] TAG = "\u0008\u0000\u0006Status".getBytes(StandardCharsets.ISO_8859_1);

    private final Path folder;
    private Path open;
    private RandomAccessFile file;

    Regions(Path folder) {
        this.folder = folder;
    }

    /** True only if every saved chunk of this tile is certainly unfinished, so there is nothing to draw. */
    boolean unfinished(int tx, int tz) {
        try {
            Path p = folder.resolve("r." + (tx >> 4) + "." + (tz >> 4) + ".mca");
            if (!p.equals(open)) {
                close();
                if (!Files.isRegularFile(p)) return false;
                file = new RandomAccessFile(p.toFile(), "r");
                open = p;
            }
            for (int i = 0; i < 4; i++) {
                int slot = ((tx * 2 + (i & 1)) & 31) + ((tz * 2 + (i >> 1)) & 31) * 32;
                file.seek(slot * 4L);
                int place = file.readInt();
                if (place == 0) continue;
                file.seek((place >>> 8) * 4096L);
                int length = file.readInt() - 1, packing = file.readUnsignedByte();
                if (length <= 0 || length > (place & 255) * 4096) return false;
                byte[] body = new byte[length];
                file.readFully(body);
                String status = status(body, packing);
                if (status == null || !BEFORE_FULL.contains(status)) return false;
            }
            return true;
        } catch (IOException e) {
            return false; // being written just now, or damaged: the usual way finds out
        }
    }

    /** How far this chunk is, without "minecraft:"; {@code null} if that cannot be told. */
    static String status(byte[] body, int packing) throws IOException {
        InputStream raw = new ByteArrayInputStream(body);
        try (InputStream in = packing == 1 ? new GZIPInputStream(raw) : packing == 2 ? new InflaterInputStream(raw) : packing == 3 ? raw : null) {
            if (in == null) return null;
            byte[] buffer = new byte[8192];
            int hit = 0;
            for (int n; (n = in.read(buffer)) > 0; ) {
                for (int i = 0; i < n; i++) {
                    // The tag's first byte appears nowhere else in it, so a miss starts over at this byte.
                    hit = buffer[i] == TAG[hit] ? hit + 1 : buffer[i] == TAG[0] ? 1 : 0;
                    if (hit < TAG.length) continue;
                    byte[] rest = new byte[2 + 64];
                    int have = Math.min(n - i - 1, rest.length);
                    System.arraycopy(buffer, i + 1, rest, 0, have);
                    have += in.readNBytes(rest, have, rest.length - have);
                    int length = (rest[0] & 255) << 8 | rest[1] & 255;
                    if (length > have - 2) return null;
                    String text = new String(rest, 2, length, StandardCharsets.UTF_8);
                    return text.startsWith("minecraft:") ? text.substring(10) : text;
                }
            }
            return null;
        } catch (EOFException e) {
            return null;
        }
    }

    @Override
    public void close() throws IOException {
        if (file != null) file.close();
        file = null;
        open = null;
    }
}
