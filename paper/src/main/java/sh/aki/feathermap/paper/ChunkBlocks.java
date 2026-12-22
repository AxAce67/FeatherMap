package sh.aki.feathermap.paper;

import org.bukkit.ChunkSnapshot;
import org.bukkit.World;
import sh.aki.feathermap.core.Kind;
import sh.aki.feathermap.core.Roofed;
import sh.aki.feathermap.core.TileBuilder;
import sh.aki.feathermap.core.TileSource;

/** Blocks of one tile and those around it, read from chunk copies. Worker threads. */
final class ChunkBlocks implements TileSource {

    private static final Kind AIR = new Kind("minecraft:air", 0, Kind.BOX, 0);

    private final Kinds kinds;
    private final ChunkSnapshot[] snaps;
    private final int minY, maxY;
    /** Open to the sky, but with no daylight worked out (the End): everything outside counts as lit. */
    private final boolean open;
    /** The End has neither nights nor dark places, so it needs no light of lamps. */
    private final boolean lamps;
    /** How far outside the tile is asked for. */
    private final int margin, width;
    private boolean unlit;
    /** Per chunk, {@link #filled}; 0 until asked for. */
    private final int[] used = new int[16];
    /**
     * Kinds already looked up, since the same blocks are asked for several times; {@link #AIR} where there is none.
     * One array per 16 layers, made when needed: a single big one makes Java clean up its memory far more often.
     */
    private final Kind[][] known;

    ChunkBlocks(ChunkSnapshot[] snaps, World world, Kinds kinds) {
        this.kinds = kinds;
        this.snaps = snaps;
        this.minY = world.getMinHeight();
        this.maxY = world.getMaxHeight();
        boolean roof = world.hasCeiling();
        this.open = !world.hasSkyLight() && !roof;
        this.lamps = world.hasSkyLight() || roof;
        this.margin = roof ? Roofed.REACH + 1 : 1;
        this.width = TileBuilder.SIZE + 2 * margin;
        this.known = new Kind[(maxY - minY + 15) / 16][];
    }

    /** The blocks to draw: as they are, or, in a world under a roof, as if the roof were taken off. */
    TileSource seen(World world) {
        if (!world.hasCeiling()) return this;
        int high = world.getLogicalHeight();
        return new Roofed(this, world.getMinHeight(), world.getMinHeight() + high - 1, world.getMinHeight() + high * 7 / 10);
    }

    private ChunkSnapshot at(int x, int z) {
        int cx = (x >> 4) + 1, cz = (z >> 4) + 1;
        return cx < 0 || cx > 3 || cz < 0 || cz > 3 ? null : snaps[cx + cz * 4];
    }

    /** True if some open sky over this tile had no daylight: the chunks' light was not worked out yet. */
    boolean unlit() {
        return unlit;
    }

    @Override
    public Kind kind(int x, int y, int z) {
        if (y < minY || y >= maxY) return null;
        int layer = y - minY;
        Kind[] part = known[layer >> 4];
        if (part == null) part = known[layer >> 4] = new Kind[width * width * 16];
        int i = ((layer & 15) * width + z + margin) * width + x + margin;
        Kind k = part[i];
        if (k == null) {
            ChunkSnapshot s = at(x, z);
            k = s == null ? null : kinds.of(s.getBlockData(x & 15, y, z & 15));
            part[i] = k == null ? AIR : k;
        }
        return k == AIR ? null : k;
    }

    @Override
    public int skyLight(int x, int y, int z) {
        ChunkSnapshot s = at(x, z);
        if (s == null || y < minY) return 0;
        if (y >= maxY || open) return 15;
        return s.getBlockSkyLight(x & 15, y, z & 15);
    }

    @Override
    public int blockLight(int x, int y, int z) {
        ChunkSnapshot s = lamps ? at(x, z) : null;
        return s == null || y < minY || y >= maxY ? 0 : s.getBlockEmittedLight(x & 15, y, z & 15);
    }

    @Override
    public int top(int x, int z) {
        ChunkSnapshot s = at(x, z);
        if (s == null) return Integer.MIN_VALUE;
        int y = s.getHighestBlockYAt(x & 15, z & 15);
        if (x >= 0 && x < 32 && z >= 0 && z < 32 && y + 1 < maxY && (x & 15) == 8 && (z & 15) == 8
                && s.getBlockSkyLight(8, y + 1, 8) == 0) {
            unlit = true;
        }
        // The game's height stops at what one can stand on: grass, torches, heads and rails are above it.
        int cx = (x >> 4) + 1 + ((z >> 4) + 1) * 4;
        if (used[cx] == 0) used[cx] = filled(s);
        for (int high = minY + used[cx] * 16 - 1; high > y; high--) if (kind(x, high, z) != null) return high;
        return y;
    }

    /** How many 16-high sections, from the bottom, hold everything there is in this chunk. At least 1. */
    private int filled(ChunkSnapshot s) {
        int n = (maxY - minY) / 16;
        while (n > 1 && s.isSectionEmpty(n - 1)) n--;
        return n;
    }

    @Override
    public String biome(int x, int y, int z) {
        ChunkSnapshot s = at(x, z);
        return s == null ? "minecraft:plains" : s.getBiome(x & 15, y, z & 15).getKey().toString();
    }
}
