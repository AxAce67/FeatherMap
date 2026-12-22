package sh.aki.feathermap.core;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.util.List;
import java.util.zip.GZIPInputStream;
import org.junit.jupiter.api.Test;

class TileBuilderTest {

    static final Kind STONE = new Kind("minecraft:stone", 0x707070, Kind.BOX, 16);
    static final Kind WATER = new Kind("minecraft:water", 0x3f76e4, Kind.CLEAR, 16);
    static final Kind LEAVES = new Kind("minecraft:oak_leaves", 0x48b518, Kind.LEAVES, 16);

    /** Stone up to a height per column, optional water up to sea level, optional leaves floating above. Nothing outside. */
    record Terrain(int[] ground, int sea, int leavesAt) implements TileSource {
        static boolean inside(int x, int z) {
            return x >= 0 && x < 32 && z >= 0 && z < 32;
        }

        @Override
        public Kind kind(int x, int y, int z) {
            if (!inside(x, z)) return null;
            int g = ground[z * 32 + x];
            if (y <= g) return STONE;
            if (y <= sea) return WATER;
            if (y == leavesAt) return LEAVES;
            return null;
        }

        @Override
        public int top(int x, int z) {
            if (!inside(x, z)) return Integer.MIN_VALUE;
            return Math.max(Math.max(ground[z * 32 + x], sea), leavesAt);
        }

        @Override
        public String biome(int x, int y, int z) {
            return x < 16 ? "minecraft:plains" : "minecraft:ocean";
        }
    }

    static int[] flat(int h) {
        int[] g = new int[32 * 32];
        java.util.Arrays.fill(g, h);
        return g;
    }

    @Test
    void flatGroundKeepsOnlyTheTopInTheMiddle() {
        var cols = new TileBuilder(-64).columns(new Terrain(flat(70), -100, -100));
        assertEquals(List.of(new TileBuilder.Run(70, 1, STONE)), cols.get(10 * 32 + 10).runs());
        // Edge columns go a little deeper, for the unknown neighbour.
        assertEquals(List.of(new TileBuilder.Run(70, 1 + TileBuilder.EDGE_DEPTH, STONE)), cols.get(10 * 32).runs());
    }

    @Test
    void edgesNextToKnownGroundAreJudgedLikeTheMiddle() {
        // Flat stone at 70 everywhere, also outside the tile, with a lit ravine just outside the west edge.
        TileSource ground = new TileSource() {
            @Override
            public Kind kind(int x, int y, int z) {
                if (x == -1) return y <= 40 ? STONE : null;
                return y <= 70 ? STONE : null;
            }

            @Override
            public int top(int x, int z) {
                return x == -1 ? 40 : 70;
            }

            @Override
            public String biome(int x, int y, int z) {
                return "minecraft:plains";
            }

            @Override
            public int skyLight(int x, int y, int z) {
                return y > 70 || (x == -1 && y > 40) ? 15 : 0;
            }
        };
        var cols = new TileBuilder(-64).columns(ground);
        // The east edge has known ground beside it: only the top block.
        assertEquals(List.of(new TileBuilder.Run(70, 1, STONE)), cols.get(10 * 32 + 31).runs());
        // The west edge is the ravine wall, all the way down.
        assertEquals(List.of(new TileBuilder.Run(70, 31, STONE)), cols.get(10 * 32).runs());
    }

    @Test
    void cliffFaceReachesTheLowNeighbour() {
        int[] g = flat(60);
        g[10 * 32 + 10] = 80;
        var cols = new TileBuilder(-64).columns(new Terrain(g, -100, -100));
        assertEquals(List.of(new TileBuilder.Run(80, 21, STONE)), cols.get(10 * 32 + 10).runs());
    }

    @Test
    void waterAndLeavesAreSeenThrough() {
        var cols = new TileBuilder(-64).columns(new Terrain(flat(50), 62, 90));
        assertEquals(List.of(
                new TileBuilder.Run(90, 1, LEAVES),
                new TileBuilder.Run(62, 12, WATER),
                new TileBuilder.Run(50, 1, STONE)), cols.get(5 * 32 + 5).runs());
    }

    @Test
    void airUnderALedgeIsKnownDownToTheNeighbour() {
        // A grass ledge at 72 over open air; the next column down to 59.
        TileSource ledge = new TileSource() {
            @Override
            public Kind kind(int x, int y, int z) {
                if (x == 10 && z == 10) return y == 72 ? STONE : y <= 50 ? STONE : null;
                return y <= 59 ? STONE : null;
            }

            @Override
            public int top(int x, int z) {
                return x == 10 && z == 10 ? 72 : 59;
            }

            @Override
            public String biome(int x, int y, int z) {
                return "minecraft:plains";
            }
        };
        var col = new TileBuilder(-64).columns(ledge).get(10 * 32 + 10);
        assertEquals(List.of(new TileBuilder.Run(72, 1, STONE)), col.runs());
        assertEquals(59, col.bottom());
    }

    @Test
    void wallsUnderARoofShowWhereDaylightReaches() {
        // Column (10,10): roof at 72, solid 60..71 except a lit pocket at 65 next door (x = 11), ground at 59.
        TileSource roof = new TileSource() {
            @Override
            public Kind kind(int x, int y, int z) {
                if (x == 11 && z == 10) return y <= 59 || y == 72 ? STONE : null;
                return y <= 72 ? STONE : null;
            }

            @Override
            public int top(int x, int z) {
                return 72;
            }

            @Override
            public String biome(int x, int y, int z) {
                return "minecraft:plains";
            }

            @Override
            public int skyLight(int x, int y, int z) {
                return x == 11 && z == 10 && y == 65 ? 12 : y > 72 ? 15 : 0;
            }
        };
        var col = new TileBuilder(-64).columns(roof).get(10 * 32 + 10);
        assertEquals(List.of(
                new TileBuilder.Run(72, 1, STONE),
                new TileBuilder.Run(71, 6, Kind.HIDDEN),
                new TileBuilder.Run(65, 1, STONE)), col.runs());
        assertEquals(65, col.bottom());
    }

    @Test
    void emptyColumnsStayEmpty() {
        var cols = new TileBuilder(-64).columns(new Terrain(flat(-100), -100, -100));
        assertTrue(cols.stream().allMatch(c -> c.runs().isEmpty()));
    }

    @Test
    void packedTileReadsBack() throws IOException {
        byte[] packed = new TileBuilder(-64).build(3, -2, new Terrain(flat(50), 62, -100));
        try (var in = new DataInputStream(new GZIPInputStream(new ByteArrayInputStream(packed)))) {
            assertArrayEquals(new byte[] {'S', 'K', 'A', '7'}, in.readNBytes(4));
            assertEquals(3, in.readInt());
            assertEquals(-2, in.readInt());
            assertEquals(-64, in.readShort());
            assertEquals(2, in.readByte());
            assertEquals("minecraft:water", in.readUTF());
            assertEquals("", in.readUTF());
            in.readNBytes(6);
            assertEquals("minecraft:stone", in.readUTF());
            assertEquals("", in.readUTF());
            in.readNBytes(5);
            assertEquals(1, in.readByte()); // full
            assertEquals(2, in.readByte());
            assertEquals("minecraft:plains", in.readUTF());
            assertEquals("minecraft:ocean", in.readUTF());
            assertEquals(0, in.readByte()); // first column: plains
        }
        assertTrue(packed.length < 1000, "flat sea tile should be tiny, was " + packed.length);
    }

    /** Flat ground with a lamp's light: 3 above the middle, 2 over that; and a tower two blocks east of it. */
    @Test
    void lightIsSentBesideAndAboveWhatIsSeen() {
        int[] ground = flat(70);
        ground[10 * 32 + 11] = 75;
        TileSource t = new TileSource() {
            final TileSource land = new Terrain(ground, -100, -100);

            @Override
            public Kind kind(int x, int y, int z) {
                return land.kind(x, y, z);
            }

            @Override
            public int top(int x, int z) {
                return land.top(x, z);
            }

            @Override
            public String biome(int x, int y, int z) {
                return land.biome(x, y, z);
            }

            @Override
            public int blockLight(int x, int y, int z) {
                return x != 10 || z != 10 ? 0 : y == 71 || y == 72 ? 3 : y == 76 ? 2 : y == 77 ? 1 : 0;
            }
        };
        var cols = new TileBuilder(-64).columns(t);
        // Up to one above the tower beside it, and no farther.
        assertEquals(List.of(new TileBuilder.Glow(76, 1, 2), new TileBuilder.Glow(72, 2, 3)), cols.get(10 * 32 + 10).glows());
        assertEquals(List.of(), cols.get(10 * 32 + 9).glows());
        assertEquals(3, new FarBuilder(-64).samples(t).get(5 * 16 + 5 - 0).light());
    }
}
