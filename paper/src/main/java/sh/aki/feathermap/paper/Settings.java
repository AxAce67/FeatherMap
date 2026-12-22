package sh.aki.feathermap.paper;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.channels.OverlappingFileLockException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.logging.Level;
import java.util.logging.Logger;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;

/** The parts of config.yml that are lists with names of the owner's choice, and where files are kept. */
final class Settings {

    /** One server or world of the lists; empty text where nothing is set. */
    record Entry(String name, String address, boolean hidden) {}

    private Settings() {}

    /** The entries under this name, in the order they are written. Names may contain dots, as world names can. */
    static Map<String, Entry> entries(String yaml, String section) throws InvalidConfigurationException {
        YamlConfiguration c = new YamlConfiguration();
        c.options().pathSeparator('\0');
        c.loadFromString(yaml);
        Map<String, Entry> out = new LinkedHashMap<>();
        ConfigurationSection all = c.getConfigurationSection(section);
        if (all == null) return out;
        for (String key : all.getKeys(false)) {
            ConfigurationSection e = all.getConfigurationSection(key);
            out.put(key, e == null ? new Entry("", "", false)
                    : new Entry(e.getString("name", "").strip(), e.getString("address", "").strip(), e.getBoolean("hidden", false)));
        }
        return out;
    }

    /** The folder from the settings, made if missing; {@code usual} when none is set or it cannot be used. */
    static Path folder(String set, Path usual, Logger log) {
        if (set == null || set.isBlank()) return usual;
        try {
            Path p = Path.of(set.strip()).toAbsolutePath().normalize();
            Files.createDirectories(p);
            if (Files.isWritable(p)) return p;
            log.severe("Cannot write to " + p + "; using " + usual);
        } catch (IOException | InvalidPathException e) {
            log.log(Level.SEVERE, "Cannot use the folder " + set + "; using " + usual, e);
        }
        return usual;
    }

    /** Takes a folder for this server, since two servers writing tiles into one would mix their maps; {@code null} if taken. */
    static FileLock take(Path folder) throws IOException {
        Files.createDirectories(folder);
        FileChannel ch = FileChannel.open(folder.resolve("in-use.lock"), StandardOpenOption.CREATE, StandardOpenOption.WRITE);
        FileLock lock = null;
        try {
            lock = ch.tryLock();
        } catch (OverlappingFileLockException e) {
            // held by this very server
        } finally {
            if (lock == null) ch.close();
        }
        return lock;
    }
}
