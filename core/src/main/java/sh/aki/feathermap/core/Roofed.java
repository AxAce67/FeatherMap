package sh.aki.feathermap.core;

import java.util.Arrays;

/**
 * A world under a roof (the Nether), seen as if the roof were taken off. Every column starts at the ground of the first
 * open space under the roof; where rock goes all the way down, it is cut at one height. As there is no daylight, what
 * counts as lit is what can be seen from above, and from there {@link #REACH} blocks sideways under ledges.
 */
public final class Roofed implements TileSource {

    /** How far light goes in under ledges, in blocks. The source must answer this far outside the tile, and one more. */
    public static final int REACH = 14;
    /** Openings lower than this are gaps in the roof, not places. */
    static final int LOWEST_ROOM = 3;
    private static final int MARGIN = REACH + 1, WIDTH = TileBuilder.SIZE + 2 * MARGIN;

    private final TileSource world;
    private final int minY, roof;
    private final int[] top = new int[WIDTH * WIDTH];
    /** Light per cell, up to {@link #REACH} + 1; made when first asked for. */
    private byte[] light;

    /** {@code roof}: the y of the roof's highest block; {@code cut}: where solid rock is cut. */
    public Roofed(TileSource world, int minY, int roof, int cut) {
        this.world = world;
        this.minY = minY;
        this.roof = roof;
        int[] high = new int[WIDTH * WIDTH];
        for (int z = -MARGIN; z < TileBuilder.SIZE + MARGIN; z++) {
            for (int x = -MARGIN; x < TileBuilder.SIZE + MARGIN; x++) {
                int i = index(x, z);
                top[i] = ground(x, z, cut, high, i);
            }
        }
        this.ceiling = high;
    }

    /** Per column, the y of the highest open cell over the ground; below the ground where there is none. */
    private final int[] ceiling;

    private static int index(int x, int z) {
        return (z + MARGIN) * WIDTH + x + MARGIN;
    }

    private int ground(int x, int z, int cut, int[] high, int i) {
        int y = Math.min(roof, world.top(x, z));
        if (y < minY) return Integer.MIN_VALUE;
        while (y >= minY) {
            while (y >= minY && world.kind(x, y, z) != null) y--;
            int open = y;
            while (y >= minY && world.kind(x, y, z) == null) y--;
            if (y >= minY && open - y >= LOWEST_ROOM) {
                high[i] = open;
                return y;
            }
        }
        high[i] = Integer.MIN_VALUE;
        return Math.min(cut, roof);
    }

    @Override
    public Kind kind(int x, int y, int z) {
        return world.kind(x, y, z);
    }

    @Override
    public int top(int x, int z) {
        return top[index(x, z)];
    }

    @Override
    public String biome(int x, int y, int z) {
        return world.biome(x, y, z);
    }

    @Override
    public int blockLight(int x, int y, int z) {
        return world.blockLight(x, y, z);
    }

    @Override
    public int skyLight(int x, int y, int z) {
        if (y > roof || y < minY) return 0;
        if (light == null) light = spread();
        return light[(y - minY) * WIDTH * WIDTH + index(x, z)];
    }

    private byte[] spread() {
        int layer = WIDTH * WIDTH;
        byte[] out = new byte[layer * (roof - minY + 1)];
        int[] edge = new int[1024], next = new int[1024];
        int count = 0;
        for (int i = 0; i < layer; i++) {
            for (int y = ceiling[i]; y > top[i] && top[i] != Integer.MIN_VALUE; y--) {
                int at = (y - minY) * layer + i;
                out[at] = REACH + 1;
                if (count == edge.length) edge = Arrays.copyOf(edge, count * 2);
                edge[count++] = at;
            }
        }
        for (int level = REACH; level > 0; level--) {
            int found = 0;
            for (int e = 0; e < count; e++) {
                int at = edge[e], y = at / layer, z = at % layer / WIDTH, x = at % WIDTH;
                for (int side = 0; side < 6; side++) {
                    int nx = x + (side == 0 ? 1 : side == 1 ? -1 : 0), nz = z + (side == 2 ? 1 : side == 3 ? -1 : 0);
                    int ny = y + (side == 4 ? 1 : side == 5 ? -1 : 0);
                    if (nx < 0 || nx >= WIDTH || nz < 0 || nz >= WIDTH || ny < 0 || ny > roof - minY) continue;
                    int n = ny * layer + nz * WIDTH + nx;
                    // Nothing over a column's own ground is drawn, so light need not go up there.
                    if (out[n] != 0 || ny + minY > top[nz * WIDTH + nx]) continue;
                    Kind k = world.kind(nx - MARGIN, ny + minY, nz - MARGIN);
                    if (k != null && k.hidesBelow()) continue;
                    out[n] = (byte) level;
                    if (found == next.length) next = Arrays.copyOf(next, found * 2);
                    next[found++] = n;
                }
            }
            int[] swap = edge;
            edge = next;
            next = swap;
            count = found;
        }
        return out;
    }
}
