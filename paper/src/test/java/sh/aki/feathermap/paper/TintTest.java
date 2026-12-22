package sh.aki.feathermap.paper;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

import org.junit.jupiter.api.Test;

class TintTest {

    @Test
    void pinkAndPaleLeavesKeepTheirOwnColour() {
        assertEquals(0, Assets.tint("cherry_leaves"));
        assertEquals(0, Assets.tint("pale_oak_leaves"));
        assertNotEquals(0, Assets.tint("oak_leaves"));
        assertNotEquals(0, Assets.tint("grass_block"));
    }
}
