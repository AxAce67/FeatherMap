package sh.aki.feathermap.paper;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Properties;
import java.util.TreeSet;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.junit.jupiter.api.Test;

class LangTest {

    private static TreeSet<String> args(String text) {
        return Pattern.compile("\\{\\d}").matcher(text).results().map(r -> r.group()).collect(Collectors.toCollection(TreeSet::new));
    }

    /** The console shows a command it cannot click, and no marks that its font may lack. */
    @Test
    void buttonsCarryTheirCommand() {
        Component c = Lang.render("<ok>Done {0} <button:'/x go {0}':'Go'>", 3);
        assertEquals("✔ Done 3 [Go]", PlainTextComponentSerializer.plainText().serialize(c));
        assertTrue(c.toString().contains("/x go 3"), c.toString());
    }

    @Test
    void everyMessageParses() {
        Pattern left = Pattern.compile("<(/?(ok|warn|no|info|row|cmd|suggest|button|fill|gray|white|green|red|yellow|aqua|b|newline)\\b|arg)|\\{\\d");
        for (String lang : List.of("en", "ja")) {
            Properties p = Lang.read(lang);
            for (String key : p.stringPropertyNames()) {
                String text = PlainTextComponentSerializer.plainText().serialize(Lang.render(p.getProperty(key), 0, 1, 2, 3, 4, 5));
                assertTrue(!left.matcher(text).find(), lang + " " + key + ": " + text);
            }
        }
    }

    @Test
    void bothLanguagesSayTheSameThings() {
        Properties en = Lang.read("en"), ja = Lang.read("ja");
        assertEquals(new TreeSet<>(en.stringPropertyNames()), new TreeSet<>(ja.stringPropertyNames()));
        for (String key : en.stringPropertyNames()) assertEquals(args(en.getProperty(key)), args(ja.getProperty(key)), key);
    }

    @Test
    void everyMessageInTheCommandsExists() throws IOException {
        Properties en = Lang.read("en");
        String code = Files.readString(Path.of("src/main/java/sh/aki/feathermap/paper/MapCommand.java"));
        Pattern.compile("\"((?:map|marker|admin|error)\\.[a-z-]+)\"").matcher(code).results()
                .forEach(m -> assertTrue(en.containsKey(m.group(1)), m.group(1)));
    }
}
