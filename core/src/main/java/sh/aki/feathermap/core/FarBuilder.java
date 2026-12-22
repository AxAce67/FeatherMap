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
 * Packs the far view of one 32×32 tile. For each 2×2 blocks it keeps three layers, so it still reads like the place:
 * the ground (the highest of the four columns), the water surface over it if any (its depth gives the water's
 * colour), and the tree tops (leaves) floating above, with how thick they are. Small plants and tree trunks are
 * skipped. The browser draws it as simple terrain far away, and in place of a tile still loading. The format is
 * described in docs/設計.md.
 */
public final class FarBuilder {

    /** Blocks per sample along x and z. */
    public static final int STEP = 2;
    public static final int SAMPLES = TileBuilder.SIZE / STEP;
    public static final int VERSION = 5;
    /** Most leaf thickness sent; trees are rarely thicker, and the far view needs no more. */
    static final int MAX_CANOPY = 6;
    private static final byte[] MAGIC = {'S', 'K', 'F', '0' + VERSION};

    private final int minY;

    public FarBuilder(int minY) {
        this.minY = minY;
    }

    /**
     * One sample. {@code ground} is null where nothing was found. {@code water} is the surface y, or
     * {@link Integer#MIN_VALUE} if there is no water over the ground. {@code canopy} is null without leaves.
     */
    public record Sample(Kind ground, int groundY, String biome, int water, Kind canopy, int canopyY, int canopyThickness, int light) {}

    /** Every sample, z-major. */
    public List<Sample> samples(TileSource source) {
        List<Sample> out = new ArrayList<>(SAMPLES * SAMPLES);
        for (int sz = 0; sz < SAMPLES; sz++) {
            for (int sx = 0; sx < SAMPLES; sx++) {
                Kind ground = null, canopy = null;
                int groundY = Integer.MIN_VALUE, gx = 0, gz = 0, water = Integer.MIN_VALUE;
                int canopyY = Integer.MIN_VALUE, thick = 0, light = 0;
                for (int i = 0; i < STEP * STEP; i++) {
                    int x = sx * STEP + i % STEP, z = sz * STEP + i / STEP;
                    int surface = Integer.MIN_VALUE;
                    for (int y = source.top(x, z); y >= minY; y--) {
                        Kind k = source.kind(x, y, z);
                        if (k == null || k == Kind.HIDDEN) continue;
                        if (k.shape() == Kind.PLANT) {
                            // Kelp and seagrass stand in water, often up to the surface: the water starts here.
                            if (k.wet() && surface == Integer.MIN_VALUE) surface = y;
                            continue;
                        }
                        if (k.shape() == Kind.LEAVES) {
                            if (y > canopyY) {
                                int t = 1;
                                while (t < MAX_CANOPY && isLeaves(source.kind(x, y - t, z))) t++;
                                canopy = k;
                                canopyY = y;
                                thick = t;
                            }
                            continue;
                        }
                        if (trunk(k)) continue;
                        if (k.name().equals("minecraft:water")) {
                            if (surface == Integer.MIN_VALUE) surface = y;
                            continue;
                        }
                        if (k.wet() && surface == Integer.MIN_VALUE && isWater(source.kind(x, y + 1, z))) surface = y + 1;
                        light = Math.max(light, source.blockLight(x, Math.max(y, surface) + 1, z));
                        if (y > groundY) {
                            ground = k;
                            groundY = y;
                            gx = x;
                            gz = z;
                            water = surface;
                        }
                        break;
                    }
                }
                if (ground == null) {
                    out.add(new Sample(null, minY, "minecraft:plains", Integer.MIN_VALUE, null, 0, 0, 0));
                    continue;
                }
                if (canopyY <= groundY) canopy = null;
                out.add(new Sample(ground, groundY, source.biome(gx, groundY, gz), water,
                        canopy, canopy == null ? 0 : canopyY, canopy == null ? 0 : thick, light));
            }
        }
        return out;
    }

    private static boolean isLeaves(Kind k) {
        return k != null && k.shape() == Kind.LEAVES;
    }

    private static boolean isWater(Kind k) {
        return k != null && k.name().equals("minecraft:water");
    }

    /** Tree trunks: skipped, so forests show the ground under their leaves. */
    private static boolean trunk(Kind k) {
        String n = k.name();
        return n.endsWith("_log") || n.endsWith("_wood") || n.endsWith("_stem") || n.endsWith("_hyphae")
                || n.equals("minecraft:mangrove_roots");
    }

    public byte[] build(int tileX, int tileZ, TileSource source) {
        List<Sample> samples = samples(source);
        Map<String, Integer> kindIndex = new HashMap<>(), biomeIndex = new HashMap<>();
        List<Kind> kinds = new ArrayList<>();
        List<String> biomes = new ArrayList<>();
        for (Sample s : samples) {
            if (s.ground() == null) continue;
            for (Kind k : new Kind[] {s.ground(), s.canopy()}) {
                if (k == null) continue;
                kindIndex.computeIfAbsent(k.name(), n -> {
                    kinds.add(k);
                    return kinds.size() - 1;
                });
            }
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
            }
            TileBuilder.varint(out, biomes.size());
            for (String b : biomes) out.writeUTF(b);
            for (Sample s : samples) {
                if (s.ground() == null) {
                    out.writeByte(0);
                    continue;
                }
                TileBuilder.varint(out, kindIndex.get(s.ground().name()) + 1);
                TileBuilder.varint(out, s.groundY() - minY);
                TileBuilder.varint(out, biomeIndex.get(s.biome()));
                TileBuilder.varint(out, s.water() == Integer.MIN_VALUE ? 0 : s.water() - s.groundY());
                if (s.canopy() == null) {
                    out.writeByte(0);
                } else {
                    TileBuilder.varint(out, kindIndex.get(s.canopy().name()) + 1);
                    TileBuilder.varint(out, s.canopyY() - s.groundY());
                    TileBuilder.varint(out, s.canopyThickness());
                }
            }
            // Last, so that the many zeros lie together and take no room.
            for (Sample s : samples) out.writeByte(s.light());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return bytes.toByteArray();
    }
}
