package sh.aki.feathermap.core;

/**
 * The blocks of one tile, read from chunk copies. Coordinates are inside the tile, x and z from 0 to 31, and also the
 * ring one block around it (-1 and 32), so edges can be judged like the middle.
 */
public interface TileSource {

    /** The kind at this spot, or {@code null} for air (and for chunks that were never generated or are out of reach). */
    Kind kind(int x, int y, int z);

    /** The highest y that may hold a block in this column; below {@link TileBuilder#minY} if the column is empty. */
    int top(int x, int z);

    /** The biome at this height in the column, such as "minecraft:plains"; grass, leaves and water take its colours. */
    String biome(int x, int y, int z);

    /** Daylight at this spot, 0 (dark) to 15. Blocks next to lit air are seen from outside: ravines, overhangs. */
    default int skyLight(int x, int y, int z) {
        return 0;
    }

    /** Light from torches, lamps and the like at this spot, 0 to 15; shown at night. */
    default int blockLight(int x, int y, int z) {
        return 0;
    }
}
