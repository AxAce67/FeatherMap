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
 * Packs the far view of one 32×32 tile: for each 2×2 blocks, only the highest block you would see from above and
 * its height. The browser draws it as simple terrain far away, and in place of a tile still loading. Small grass and
 * flowers are skipped; leaves, water and snow count. The format is described in docs/設計.md.
 */
public final class FarBuilder {

    /** Blocks per sample along x and z. */
    public static final int STEP = 2;
    public static final int SAMPLES = TileBuilder.SIZE / STEP;
    public static final int VERSION = 1;
    private static final byte[] MAGIC = {'S', 'K', 'F', '0' + VERSION};

    private final int minY;

    public FarBuilder(int minY) {
        this.minY = minY;
    }

    /** One sample: the kind on top (null if nothing), its height, and the biome there. */
    public record Sample(Kind kind, int top, String biome) {}

    /** Every sample, z-major. */
    public List<Sample> samples(TileSource source) {
        List<Sample> out = new ArrayList<>(SAMPLES * SAMPLES);
        for (int sz = 0; sz < SAMPLES; sz++) {
            for (int sx = 0; sx < SAMPLES; sx++) {
                Kind best = null;
                int bestY = Integer.MIN_VALUE, bx = sx * STEP, bz = sz * STEP;
                for (int i = 0; i < STEP * STEP; i++) {
                    int x = sx * STEP + i % STEP, z = sz * STEP + i / STEP;
                    int top = source.top(x, z);
                    for (int y = top; y >= minY && y > bestY; y--) {
                        Kind k = source.kind(x, y, z);
                        if (k == null || k.shape() == Kind.PLANT || k == Kind.HIDDEN) continue;
                        best = k;
                        bestY = y;
                        bx = x;
                        bz = z;
                        break;
                    }
                }
                out.add(best == null ? new Sample(null, minY, "minecraft:plains")
                        : new Sample(best, bestY, source.biome(bx, bestY, bz)));
            }
        }
        return out;
    }

    public byte[] build(int tileX, int tileZ, TileSource source) {
        List<Sample> samples = samples(source);
        Map<String, Integer> kindIndex = new HashMap<>(), biomeIndex = new HashMap<>();
        List<Kind> kinds = new ArrayList<>();
        List<String> biomes = new ArrayList<>();
        for (Sample s : samples) {
            if (s.kind() == null) continue;
            kindIndex.computeIfAbsent(s.kind().name(), n -> {
                kinds.add(s.kind());
                return kinds.size() - 1;
            });
            biomeIndex.computeIfAbsent(s.biome(), b -> {
                biomes.add(b);
                return biomes.size() - 1;
            });
        }
        ByteArrayOutputStream bytes = new ByteArrayOutputStream(1024);
        try (DataOutputStream out = new DataOutputStream(new GZIPOutputStream(bytes))) {
            out.write(MAGIC);
            out.writeInt(tileX);
            out.writeInt(tileZ);
            out.writeShort(minY);
            TileBuilder.varint(out, kinds.size());
            for (Kind k : kinds) {
                out.writeUTF(k.name());
                out.writeByte(k.rgb() >> 16);
                out.writeByte(k.rgb() >> 8);
                out.writeByte(k.rgb());
                out.writeByte(k.shape());
                out.writeByte(k.height());
            }
            TileBuilder.varint(out, biomes.size());
            for (String b : biomes) out.writeUTF(b);
            for (Sample s : samples) {
                if (s.kind() == null) {
                    out.writeByte(0);
                    continue;
                }
                TileBuilder.varint(out, kindIndex.get(s.kind().name()) + 1);
                TileBuilder.varint(out, s.top() - minY);
                TileBuilder.varint(out, biomeIndex.get(s.biome()));
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return bytes.toByteArray();
    }
}
