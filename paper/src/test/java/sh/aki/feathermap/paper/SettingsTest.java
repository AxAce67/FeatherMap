package sh.aki.feathermap.paper;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.function.Function;
import org.junit.jupiter.api.Test;

class SettingsTest {

    private static Shown shown(String yaml) throws Exception {
        return new Shown(Settings.entries(yaml, "worlds"), false);
    }

    @Test
    void worldsFollowTheSettingsThenTheRest() throws Exception {
        Shown s = shown("worlds:\n  my.world:\n    name: Mine\n  nether:\n    hidden: true\n  world: {}\n");
        assertEquals(List.of("my.world", "world", "extra"), s.order(List.of("world", "nether", "extra", "my.world"), Function.identity()));
        assertEquals("Mine", s.name("my.world"));
        assertNull(s.name("world"));
        assertTrue(s.hidden("nether"));
    }

    @Test
    void aStarHidesWhatIsNotNamed() throws Exception {
        Shown s = shown("worlds:\n  world: {}\n  '*':\n    hidden: true\n");
        assertFalse(s.hidden("world"));
        assertTrue(s.hidden("secret"));
        assertEquals(List.of("world"), s.order(List.of("secret", "world"), Function.identity()));
    }

    @Test
    void nothingSetShowsEverything() throws Exception {
        assertFalse(shown("worlds: {}\n").hidden("world"));
        assertTrue(new Shown(shown("").worlds(), true).hidden("world"));
    }
}
