package sh.aki.feathermap.paper;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.logging.Logger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import sh.aki.feathermap.api.Icon;

class PinsTest {

    @TempDir
    Path dir;

    private Pins open() {
        return new Pins(dir.resolve("pins.yml"), Logger.getAnonymousLogger());
    }

    @Test
    void markersFromBeforeIconsKeepTheirLookAndNewOnesAreKept() throws IOException {
        Files.writeString(dir.resolve("pins.yml"), "pins:\n- {name: 港, world: world, x: 1, y: 2, z: 3}\n");
        Pins pins = open();
        Pins.Pin port = pins.find("港");
        assertEquals(new Pins.Pin("港", "world", 1, 2, 3, Icon.PIN, Pins.RED), port);
        pins.change(port, port.look(Icon.BOAT, 0x00838f));
        assertEquals(new Pins.Pin("港", "world", 1, 2, 3, Icon.BOAT, 0x00838f), open().find("港"));
    }

    @Test
    void aBrokenFileIsPutAside() throws IOException {
        Files.writeString(dir.resolve("pins.yml"), "pins: [{name: 港\n: :");
        assertTrue(open().all().isEmpty());
        try (var files = Files.list(dir)) {
            assertTrue(files.anyMatch(f -> f.getFileName().toString().startsWith("pins.yml.broken-")));
        }
    }

    @Test
    void coloursByNameOrNumber() {
        assertEquals(0x2e7d32, Pins.color("Green"));
        assertEquals(0x12ab00, Pins.color("#12AB00"));
        assertNull(Pins.color("#12"));
        assertNull(Pins.icon("nothing"));
    }

    @Test
    void everyIconAndColourHasAName() {
        for (Icon i : Icon.values()) assertTrue(Lang.read("ja").containsKey("icon." + i.name().toLowerCase(Locale.ROOT)));
        for (String c : Pins.COLORS.keySet()) assertTrue(Lang.read("ja").containsKey("color." + c));
    }
}
