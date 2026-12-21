package sh.aki.skyatlas.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class FarBuilderTest {

    static final Kind GRASS = new Kind("minecraft:short_grass", 0x6a9e2f, Kind.PLANT, 16);
    static final Kind LOG = new Kind("minecraft:oak_log", 0x6b5130, Kind.BOX, 16);

    @Test
    void takesTheHighestGroundOfEachTwoByTwo() {
        int[] g = TileBuilderTest.flat(60);
        g[0] = 64; // one high column in the first sample
        var samples = new FarBuilder(-64).samples(new TileBuilderTest.Terrain(g, -100, -100));
        assertEquals(16 * 16, samples.size());
        assertEquals(64, samples.get(0).groundY());
        assertEquals(60, samples.get(1).groundY());
        assertEquals(TileBuilderTest.STONE, samples.get(1).ground());
        assertNull(samples.get(1).canopy());
        assertEquals(Integer.MIN_VALUE, samples.get(1).water());
    }

    @Test
    void waterKeepsTheBottomAndTheSurface() {
        var s = new FarBuilder(-64).samples(new TileBuilderTest.Terrain(TileBuilderTest.flat(50), 62, -100)).get(5);
        assertEquals(TileBuilderTest.STONE, s.ground());
        assertEquals(50, s.groundY());
        assertEquals(62, s.water());
    }

    @Test
    void treesFloatAboveTheGroundAndSmallPlantsAreSkipped() {
        // Grass at 70 on stone; a tree in column (0,0): trunk 70..74, leaves 75..77.
        TileSource meadow = new TileSource() {
            @Override
            public Kind kind(int x, int y, int z) {
                if (x == 0 && z == 0) {
                    if (y >= 75 && y <= 77) return TileBuilderTest.LEAVES;
                    if (y >= 70 && y <= 74) return LOG;
                }
                return y == 70 ? GRASS : y < 70 ? TileBuilderTest.STONE : null;
            }

            @Override
            public int top(int x, int z) {
                return x == 0 && z == 0 ? 77 : 70;
            }

            @Override
            public String biome(int x, int y, int z) {
                return "minecraft:plains";
            }
        };
        var s = new FarBuilder(-64).samples(meadow).get(0);
        assertEquals(69, s.groundY());
        assertEquals(TileBuilderTest.STONE, s.ground());
        assertEquals(TileBuilderTest.LEAVES, s.canopy());
        assertEquals(77, s.canopyY());
        assertEquals(3, s.canopyThickness());
    }

    @Test
    void emptyGroundStaysEmptyAndPacksSmall() {
        var samples = new FarBuilder(-64).samples(new TileBuilderTest.Terrain(TileBuilderTest.flat(-100), -100, -100));
        assertNull(samples.get(0).ground());
        byte[] packed = new FarBuilder(-64).build(0, 0, new TileBuilderTest.Terrain(TileBuilderTest.flat(60), 62, -100));
        assertTrue(packed.length < 300, "far tile should be tiny, was " + packed.length);
    }
}
