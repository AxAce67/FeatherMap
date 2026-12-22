package sh.aki.feathermap.core;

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
 * Dark caves are left out.
 *
 * <p>The source also answers for the ring one block outside the tile, so edges are judged like the middle. Where that
 * ring was never generated, edge columns go a few blocks deeper instead.
 */
public final class TileBuilder {

    public static final int SIZE = 32;
    /** Extra depth for columns on the tile's edge. */
    static final int EDGE_DEPTH = 6;
    /** Bump when the format changes; old tiles on disk are then made again. */
    public static final int VERSION = 7;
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
    public record Column(int bottom, List<Run> runs, List<Glow> glows) {
        static final Column EMPTY = new Column(Integer.MIN_VALUE, List.of(), List.of());
    }

    /** The same light (1 to 15) from {@code top} down {@code length} blocks. */
    public record Glow(int top, int length, int light) {}

    private static final int RING = SIZE + 2;

    /** Every column, z-major. */
    public List<Column> columns(TileSource source) {
        // Tops and floors for the tile and the ring around it; index (z + 1) * RING + (x + 1).
        int[] top = new int[RING * RING];
        int[] floor = new int[RING * RING];
        int[] dawn = new int[RING * RING]; // the lowest spot daylight reaches
        for (int z = -1; z <= SIZE; z++) {
            for (int x = -1; x <= SIZE; x++) {
                int i = (z + 1) * RING + x + 1;
                top[i] = source.top(x, z);
                floor[i] = top[i] < minY ? Integer.MAX_VALUE : surface(source, x, z, top[i]);
                dawn[i] = lowestDaylight(source, x, z, top[i]);
            }
        }
        List<Column> out = new ArrayList<>(SIZE * SIZE);
        for (int z = 0; z < SIZE; z++) {
            for (int x = 0; x < SIZE; x++) {
                int i = (z + 1) * RING + x + 1;
                if (top[i] < minY) {
                    out.add(Column.EMPTY);
                    continue;
                }
                int bottom = floor[i], high = top[i];
                boolean unknownSide = false;
                for (int n : new int[] {i - 1, i + 1, i - RING, i + RING}) {
                    if (floor[n] == Integer.MAX_VALUE) unknownSide = true;
                    else bottom = Math.min(bottom, floor[n]);
                    high = Math.max(high, top[n]);
                }
                if (unknownSide) bottom = Math.min(bottom, floor[i] - EDGE_DEPTH);
                bottom = Math.max(bottom, minY);
                // Deeper blocks that daylight reaches from the side.
                int lit = bottom;
                // None lies lower than daylight itself does here or beside, so the dark ground is not even looked at.
                int deepest = Math.min(dawn[i] - 1, Math.min(Math.min(dawn[i - 1], dawn[i + 1]), Math.min(dawn[i - RING], dawn[i + RING])));
                for (int y = bottom - 1; y >= Math.max(minY, deepest); y--) {
                    if (touchesDaylight(source, x, y, z) && source.kind(x, y, z) != null) lit = y;
                }
                // Nothing but lit air under it: a floating island, seen from below too.
                if (lit > minY && open(source, x, lit - 1, z)) lit = minY;
                List<Run> runs = runs(source, x, z, top[i], bottom, lit);
                out.add(runs.isEmpty() ? Column.EMPTY : new Column(lit, runs, glows(source, x, z, high + 1, lit)));
            }
        }
        return out;
    }

    /** The light in this column, as far up as the walls beside it go, since they take their light from here. */
    private static List<Glow> glows(TileSource source, int x, int z, int top, int bottom) {
        List<Glow> out = List.of();
        int current = 0, start = 0;
        for (int y = top; y >= bottom - 1; y--) {
            int light = y < bottom ? 0 : source.blockLight(x, y, z);
            if (light == current) continue;
            if (current > 0) {
                if (out.isEmpty()) out = new ArrayList<>(4);
                out.add(new Glow(start, start - y, current));
            }
            current = light;
            start = y;
        }
        return out;
    }

    private int lowestDaylight(TileSource source, int x, int z, int top) {
        for (int y = minY; y <= top; y++) if (source.skyLight(x, y, z) > 0) return y;
        return Integer.MAX_VALUE;
    }

    /** The y of the first block from the top that hides what is below, or minY. */
    private int surface(TileSource source, int x, int z, int top) {
        for (int y = top; y >= minY; y--) {
            Kind k = source.kind(x, y, z);
            if (k != null && k.hidesBelow()) return y;
        }
        return minY;
    }

    /** True if any neighbour is open (air, water, leaves...) and lit by daylight. */
    private static boolean touchesDaylight(TileSource source, int x, int y, int z) {
        return open(source, x, y + 1, z) || open(source, x, y - 1, z)
                || open(source, x - 1, y, z) || open(source, x + 1, y, z)
                || open(source, x, y, z - 1) || open(source, x, y, z + 1);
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
                out.writeUTF(k.state());
                out.writeByte(k.rgb() >> 16);
                out.writeByte(k.rgb() >> 8);
                out.writeByte(k.rgb());
                out.writeByte(k.shape());
                out.writeByte(k.height());
                out.writeByte((k.full() ? 1 : 0) | (k.wet() ? 2 : 0));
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
            boolean glowing = columns.stream().anyMatch(c -> !c.glows().isEmpty());
            out.writeByte(glowing ? 1 : 0);
            if (glowing) {
                for (Column column : columns) {
                    varint(out, column.glows().size());
                    for (Glow g : column.glows()) {
                        varint(out, g.top() - minY);
                        varint(out, g.length());
                        out.writeByte(g.light());
                    }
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
