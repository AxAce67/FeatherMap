package sh.aki.feathermap.paper;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import com.google.gson.JsonParser;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.bukkit.World.Environment;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** What Minecraft 26.1 and later keep in another place or write in another way. */
class NewVersionsTest {

    @TempDir
    Path dir;

    private Path region(String in) throws IOException {
        return Files.createDirectories(dir.resolve(in).resolve("region"));
    }

    @Test
    void worldsKeepTheirRegionsInTheirOwnFolderUpTo1_21() throws IOException {
        Path normal = region("world"), nether = region("world_nether/DIM-1"), end = region("world_the_end/DIM1");
        assertEquals(normal, Premaker.regionFolder(dir.resolve("world"), Environment.NORMAL, "minecraft", "overworld"));
        assertEquals(nether, Premaker.regionFolder(dir.resolve("world_nether"), Environment.NETHER, "minecraft", "the_nether"));
        assertEquals(end, Premaker.regionFolder(dir.resolve("world_the_end"), Environment.THE_END, "minecraft", "the_end"));
    }

    @Test
    void worldsKeepTheirRegionsUnderDimensionsSince26_1() throws IOException {
        Path nether = region("world/dimensions/minecraft/the_nether");
        assertEquals(nether, Premaker.regionFolder(dir.resolve("world"), Environment.NETHER, "minecraft", "the_nether"));
        assertEquals(nether, Premaker.regionFolder(nether.getParent(), Environment.NETHER, "minecraft", "the_nether"));
    }

    @Test
    void aFolderThatIsNotFoundIsNotAnEmptyWorld() {
        assertNull(Premaker.regionFolder(dir.resolve("world"), Environment.NORMAL, "minecraft", "overworld"));
    }

    @Test
    void picturesAreNamedAsTextOrAsAnObject() {
        assertEquals("block/stone", Shapes.texture(JsonParser.parseString("\"block/stone\"")));
        assertEquals("block/glass", Shapes.texture(JsonParser.parseString("{\"sprite\": \"block/glass\", \"force_translucent\": true}")));
        assertNull(Shapes.texture(JsonParser.parseString("{\"other\": 1}")));
    }
}
