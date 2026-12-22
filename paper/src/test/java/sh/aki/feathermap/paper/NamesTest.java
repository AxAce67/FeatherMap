package sh.aki.feathermap.paper;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

class NamesTest {

    @Test
    void keepsOnlyBlocksAndBiomes() {
        var all = JsonParser.parseString("""
                {"block.minecraft.stone": "石", "block.minecraft.bed.no_sleep": "x", "biome.minecraft.plains": "平原", "item.minecraft.stick": "棒"}
                """).getAsJsonObject();
        assertEquals("{\"blocks\":{\"minecraft:stone\":\"石\"},\"biomes\":{\"minecraft:plains\":\"平原\"}}", Assets.pickNames(all).toString());
    }
}
