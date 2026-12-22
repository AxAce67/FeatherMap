package sh.aki.feathermap.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

class RoofedTest {

    static final Kind ROCK = new Kind("minecraft:netherrack", 0x702020, Kind.BOX, 16);

    /** Rock from 0 to 127 with an opening over the ground at 40 where x < 16, and something built on the roof. */
    private static final TileSource NETHER = new TileSource() {
        @Override
        public Kind kind(int x, int y, int z) {
            if (y == 135) return ROCK;
            if (y > 127 || y < 0) return null;
            // Under a ledge at 60 the opening goes on, up to x = 19.
            return x < 16 && y > 40 && y < 100 || x < 20 && y > 40 && y < 60 ? null : ROCK;
        }

        @Override
        public int top(int x, int z) {
            return 135;
        }

        @Override
        public String biome(int x, int y, int z) {
            return "minecraft:nether_wastes";
        }
    };

    @Test
    void theRoofAndWhatStandsOnItAreTakenOff() {
        assertEquals(40, new Roofed(NETHER, 0, 127, 90).top(5, 5));
    }

    @Test
    void solidRockIsCutInsteadOfLeavingAHole() {
        assertEquals(90, new Roofed(NETHER, 0, 127, 90).top(25, 5));
    }

    @Test
    void thinGapsInTheRoofAreNotPlaces() {
        TileSource gap = new TileSource() {
            @Override
            public Kind kind(int x, int y, int z) {
                return y > 127 || y < 0 || y == 120 || y == 119 || y > 30 && y < 50 ? null : ROCK;
            }

            @Override
            public int top(int x, int z) {
                return 127;
            }

            @Override
            public String biome(int x, int y, int z) {
                return "minecraft:nether_wastes";
            }
        };
        assertEquals(30, new Roofed(gap, 0, 127, 90).top(5, 5));
    }

    @Test
    void lightGoesInUnderLedges() {
        // Air at 41..59 for x 16..19, under rock.
        Roofed r = new Roofed(NETHER, 0, 127, 90);
        assertEquals(59 - 19, r.top(17, 5));
        assertTrue(r.skyLight(17, 50, 5) > 0);
        assertEquals(0, r.skyLight(25, 50, 5));
        // The wall of the opening goes all the way down, with no hole.
        assertEquals(List.of(new TileBuilder.Run(90, 51, ROCK)), new TileBuilder(0).columns(r).get(5 * 32 + 20).runs());
    }

    @Test
    void floatingIslandsAreSeenFromBelow() {
        TileSource end = new TileSource() {
            @Override
            public Kind kind(int x, int y, int z) {
                return x > 8 && x < 20 && z > 8 && z < 20 && y > 40 && y <= 60 ? ROCK : null;
            }

            @Override
            public int top(int x, int z) {
                return x > 8 && x < 20 && z > 8 && z < 20 ? 60 : -1;
            }

            @Override
            public String biome(int x, int y, int z) {
                return "minecraft:the_end";
            }

            @Override
            public int skyLight(int x, int y, int z) {
                return 15;
            }
        };
        var side = new TileBuilder(0).columns(end).get(12 * 32 + 9);
        assertEquals(List.of(new TileBuilder.Run(60, 20, ROCK)), side.runs());
        assertEquals(0, side.bottom());
        assertEquals(List.of(new TileBuilder.Run(60, 1, ROCK), new TileBuilder.Run(59, 18, Kind.HIDDEN), new TileBuilder.Run(41, 1, ROCK)),
                new TileBuilder(0).columns(end).get(14 * 32 + 14).runs());
    }
}
