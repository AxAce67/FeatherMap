package sh.aki.skyatlas.core;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.GZIPOutputStream;

/**
 * Packs one 32×32 tile: only the blocks that can be seen from outside, as runs per column, then gzip.
 * The format is described in docs/設計.md.
 *
 * <p>A column keeps everything from its top down to the first block that hides what is below it, and further down to
 * the lowest neighbouring column inside the tile, so cliff faces are complete. Below that, it keeps blocks that touch
 * air reached by daylight (ravines, overhangs, cave mouths); solid ground in between is sent as {@link Kind#HIDDEN}.
 * Dark caves are left out. Columns on the tile's edge go a few blocks deeper because their outer neighbour is unknown.
 */
public final class TileBuilder {

    public static final int SIZE = 32;
    /** Extra depth for columns on the tile's edge. */
    static final int EDGE_DEPTH = 6;
    /** Bump when the format changes; old tiles on disk are then made again. */
    public static final int VERSION = 4;
    private static final byte[] MAGIC = {'S', 'K', 'A', '0' + VERSION};

    private final int minY;

    public TileBuilder(int minY) {
        this.minY = minY;
    }

    public int minY() {
        return minY;
    }

    /** One run of the same kind, from {@code top} down {@code length} blocks. */
    public record Run(int top, int length, Kind kind) {}

    /**
     * One column: its runs, top first, and how far down it was read. Between the runs it is air; below {@code bottom}
     * nothing is known (the browser treats it as solid ground).
     */
    public record Column(int bottom, List<Run> runs) {
        static final Column EMPTY = new Column(Integer.MIN_VALUE, List.of());
    }

    /** Every column, z-major. */
    public List<Column> columns(TileSource source) {
        int[] top = new int[SIZE * SIZE];
        int[] floor = new int[SIZE * SIZE];
        for (int z = 0; z < SIZE; z++) {
            for (int x = 0; x < SIZE; x++) {
                int i = z * SIZE + x;
                top[i] = source.top(x, z);
                floor[i] = surface(source, x, z, top[i]);
            }
        }
        List<Column> out = new ArrayList<>(SIZE * SIZE);
        for (int z = 0; z < SIZE; z++) {
            for (int x = 0; x < SIZE; x++) {
                int i = z * SIZE + x;
                if (top[i] < minY) {
                    out.add(Column.EMPTY);
                    continue;
                }
                int bottom = floor[i];
                if (x > 0) bottom = Math.min(bottom, floor[i - 1]);
                if (x < SIZE - 1) bottom = Math.min(bottom, floor[i + 1]);
                if (z > 0) bottom = Math.min(bottom, floor[i - SIZE]);
                if (z < SIZE - 1) bottom = Math.min(bottom, floor[i + SIZE]);
                if (x == 0 || z == 0 || x == SIZE - 1 || z == SIZE - 1) bottom = Math.min(bottom, floor[i] - EDGE_DEPTH);
                bottom = Math.max(bottom, minY);
                // Deeper blocks that daylight reaches from the side.
                int lit = bottom;
                for (int y = bottom - 1; y >= minY; y--) {
                    if (source.kind(x, y, z) != null && touchesDaylight(source, x, y, z)) lit = y;
                }
                List<Run> runs = runs(source, x, z, top[i], bottom, lit);
                out.add(runs.isEmpty() ? Column.EMPTY : new Column(lit, runs));
            }
        }
        return out;
    }

    /** The y of the first block from the top that hides what is below, or minY. */
    private int surface(TileSource source, int x, int z, int top) {
        for (int y = top; y >= minY; y--) {
            Kind k = source.kind(x, y, z);
            if (k != null && k.hidesBelow()) return y;
        }
        return minY;
    }

    /** True if any neighbour inside the tile is open (air, water, leaves...) and lit by daylight. */
    private static boolean touchesDaylight(TileSource source, int x, int y, int z) {
        return open(source, x, y + 1, z) || open(source, x, y - 1, z)
                || (x > 0 && open(source, x - 1, y, z)) || (x < SIZE - 1 && open(source, x + 1, y, z))
                || (z > 0 && open(source, x, y, z - 1)) || (z < SIZE - 1 && open(source, x, y, z + 1));
    }

    private static boolean open(TileSource source, int x, int y, int z) {
        if (source.skyLight(x, y, z) == 0) return false;
        Kind k = source.kind(x, y, z);
        return k == null || !k.hidesBelow();
    }

    /** Runs from top down to {@code lit}; below {@code bottom}, blocks not next to daylight are sent as hidden ground. */
    private static List<Run> runs(TileSource source, int x, int z, int top, int bottom, int lit) {
        List<Run> runs = new ArrayList<>(4);
        Kind current = null;
        int start = 0;
        for (int y = top; y >= lit; y--) {
            Kind k = source.kind(x, y, z);
            if (k != null && y < bottom && !touchesDaylight(source, x, y, z)) k = Kind.HIDDEN;
            if (k != current) {
                if (current != null) runs.add(new Run(start, start - y, current));
                current = k;
                start = y;
            }
        }
        if (current != null) runs.add(new Run(start, start - lit + 1, current));
        return runs;
    }

    /** The whole tile, packed and gzipped. */
    public byte[] build(int tileX, int tileZ, TileSource source) {
        List<Column> columns = columns(source);
        Map<String, Integer> biomeIndex = new HashMap<>();
        List<String> biomes = new ArrayList<>();
        int[] columnBiome = new int[SIZE * SIZE];
        for (int i = 0; i < columns.size(); i++) {
            List<Run> column = columns.get(i).runs();
            int y = column.isEmpty() ? minY : column.get(0).top();
            String b = column.isEmpty() ? "minecraft:plains" : source.biome(i % SIZE, y, i / SIZE);
            columnBiome[i] = biomeIndex.computeIfAbsent(b, k -> {
                biomes.add(k);
                return biomes.size() - 1;
            });
        }
        Map<Kind, Integer> index = new HashMap<>();
        List<Kind> palette = new ArrayList<>();
        for (Column column : columns) {
            for (Run r : column.runs()) {
                index.computeIfAbsent(r.kind(), k -> {
                    palette.add(k);
                    return palette.size() - 1;
                });
            }
        }
        ByteArrayOutputStream bytes = new ByteArrayOutputStream(4096);
        try (DataOutputStream out = new DataOutputStream(new GZIPOutputStream(bytes))) {
            out.write(MAGIC);
            out.writeInt(tileX);
            out.writeInt(tileZ);
            out.writeShort(minY);
            varint(out, palette.size());
            for (Kind k : palette) {
                out.writeUTF(k.name());
                out.writeByte(k.rgb() >> 16);
                out.writeByte(k.rgb() >> 8);
                out.writeByte(k.rgb());
                out.writeByte(k.shape());
                out.writeByte(k.height());
            }
            varint(out, biomes.size());
            for (String b : biomes) out.writeUTF(b);
            for (int i = 0; i < columns.size(); i++) {
                List<Run> column = columns.get(i).runs();
                varint(out, columnBiome[i]);
                varint(out, column.size());
                if (!column.isEmpty()) varint(out, column.get(0).top() - columns.get(i).bottom());
                for (Run r : column) {
                    varint(out, r.top() - minY);
                    varint(out, r.length());
                    varint(out, index.get(r.kind()));
                }
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return bytes.toByteArray();
    }

    static void varint(DataOutputStream out, int value) throws IOException {
        while ((value & ~0x7F) != 0) {
            out.writeByte((value & 0x7F) | 0x80);
            value >>>= 7;
        }
        out.writeByte(value);
    }
}
