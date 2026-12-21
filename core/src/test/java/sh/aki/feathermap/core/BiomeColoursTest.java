package sh.aki.feathermap.core;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

class BiomeColoursTest {

    /** A colour map whose colour tells where it was read: red = x, green = y. */
    static int[] marked() {
        int[] map = new int[256 * 256];
        for (int y = 0; y < 256; y++) for (int x = 0; x < 256; x++) map[y * 256 + x] = (x << 16) | (y << 8);
        return map;
    }

    final BiomeColours colours = new BiomeColours(marked(), marked());

    @Test
    void plainsReadsTheMapAtItsClimate() {
        // temperature 0.8 (as a float, a hair under) → x = 50; rainfall 0.4 × 0.8 = 0.32 → y = 173
        var c = colours.of("minecraft:plains");
        assertEquals((50 << 16) | (173 << 8), c.grass());
        assertEquals(0x3f76e4, c.water());
    }

    @Test
    void hotDryBiomesSitInTheCorner() {
        assertEquals(255 << 8, colours.of("minecraft:desert").grass());
    }

    @Test
    void fixedColoursWin() {
        assertEquals(0x90814d, colours.of("minecraft:badlands").grass());
        assertEquals(0x43d5ee, colours.of("minecraft:warm_ocean").water());
    }

    @Test
    void unknownBiomesLookLikePlains() {
        assertEquals(colours.of("minecraft:plains"), colours.of("somepack:glowing_marsh"));
    }
}
