package sh.aki.feathermap.paper;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;
import java.util.TreeSet;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

class LangTest {

    private static TreeSet<String> args(String text) {
        return Pattern.compile("\\{\\d}").matcher(text).results().map(r -> r.group()).collect(Collectors.toCollection(TreeSet::new));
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
