package sh.aki.skyatlas.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class FarBuilderTest {

    static final Kind GRASS = new Kind("minecraft:short_grass", 0x6a9e2f, Kind.PLANT, 16);

    @Test
    void takesTheHighestBlockOfEachTwoByTwo() {
        int[] g = TileBuilderTest.flat(60);
        g[0] = 64; // one high column in the first sample
        var samples = new FarBuilder(-64).samples(new TileBuilderTest.Terrain(g, -100, -100));
        assertEquals(16 * 16, samples.size());
        assertEquals(64, samples.get(0).top());
        assertEquals(60, samples.get(1).top());
        assertEquals(TileBuilderTest.STONE, samples.get(1).kind());
    }

    @Test
    void waterAndLeavesCountButSmallPlantsDoNot() {
        var sea = new FarBuilder(-64).samples(new TileBuilderTest.Terrain(TileBuilderTest.flat(50), 62, -100));
        assertEquals(62, sea.get(5).top());
        assertEquals(TileBuilderTest.WATER, sea.get(5).kind());

        TileSource meadow = new TileSource() {
            @Override
            public Kind kind(int x, int y, int z) {
                return y == 70 ? GRASS : y < 70 ? TileBuilderTest.STONE : null;
            }

            @Override
            public int top(int x, int z) {
                return 70;
            }

            @Override
            public String biome(int x, int y, int z) {
                return "minecraft:plains";
            }
        };
        var s = new FarBuilder(-64).samples(meadow).get(0);
        assertEquals(69, s.top());
        assertEquals(TileBuilderTest.STONE, s.kind());
    }

    @Test
    void emptyGroundStaysEmptyAndPacksSmall() {
        var samples = new FarBuilder(-64).samples(new TileBuilderTest.Terrain(TileBuilderTest.flat(-100), -100, -100));
        assertNull(samples.get(0).kind());
        byte[] packed = new FarBuilder(-64).build(0, 0, new TileBuilderTest.Terrain(TileBuilderTest.flat(60), 62, -100));
        assertTrue(packed.length < 300, "far tile should be tiny, was " + packed.length);
    }
}
