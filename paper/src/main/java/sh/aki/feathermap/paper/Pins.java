package sh.aki.feathermap.paper;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.logging.Level;
import java.util.logging.Logger;
import org.bukkit.Location;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;

/** Named places put on the map with /map marker, kept in pins.yml. Changed on the main thread, read from any. */
final class Pins {

    record Pin(String name, String world, int x, int y, int z) {}

    static final int MAX_NAME = 32;

    private final Path file;
    private final Logger log;
    private volatile List<Pin> pins = List.of();

    Pins(Path file, Logger log) {
        this.file = file;
        this.log = log;
        List<Pin> read = new ArrayList<>();
        for (Map<?, ?> m : read().getMapList("pins")) {
            if (m.get("name") instanceof String name && m.get("world") instanceof String world && m.get("x") instanceof Number x
                    && m.get("y") instanceof Number y && m.get("z") instanceof Number z) {
                read.add(new Pin(name, world, x.intValue(), y.intValue(), z.intValue()));
            }
        }
        pins = List.copyOf(read);
    }

    private YamlConfiguration read() {
        YamlConfiguration y = new YamlConfiguration();
        if (!Files.isRegularFile(file)) return y;
        try {
            y.load(file.toFile());
        } catch (IOException | InvalidConfigurationException e) {
            // Put aside, or the next marker would be saved over all the others.
            Path aside = file.resolveSibling(file.getFileName() + ".broken-" + System.currentTimeMillis());
            log.log(Level.SEVERE, "Could not read the markers; the file is kept as " + aside.getFileName(), e);
            try {
                Files.move(file, aside);
            } catch (IOException again) {
                log.log(Level.SEVERE, "Could not rename " + file, again);
            }
        }
        return y;
    }

    List<Pin> all() {
        return pins;
    }

    Pin find(String name) {
        for (Pin p : pins) if (p.name().equalsIgnoreCase(name)) return p;
        return null;
    }

    Pin add(String name, Location at) {
        Pin pin = new Pin(name, at.getWorld().getName(), at.getBlockX(), at.getBlockY(), at.getBlockZ());
        List<Pin> next = new ArrayList<>(pins);
        next.add(pin);
        save(next);
        return pin;
    }

    void remove(Pin pin) {
        List<Pin> next = new ArrayList<>(pins);
        next.remove(pin);
        save(next);
    }

    private void save(List<Pin> next) {
        pins = List.copyOf(next);
        YamlConfiguration y = new YamlConfiguration();
        y.set("pins", next.stream().map(p -> Map.of("name", p.name(), "world", p.world(), "x", p.x(), "y", p.y(), "z", p.z())).toList());
        try {
            Files.createDirectories(file.toAbsolutePath().getParent());
            Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
            Files.writeString(tmp, y.saveToString());
            Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            log.log(Level.WARNING, "Could not save " + file, e);
        }
    }

    /** The pins of this world, or of every world on the map for {@code null}, as a JSON array. */
    String json(String world, Shown shown) {
        StringBuilder b = new StringBuilder("[");
        for (Pin p : pins) {
            if (shown.hidden(p.world()) || world != null && !p.world().equals(world)) continue;
            if (b.length() > 1) b.append(',');
            b.append("{\"label\":").append(Live.quote(p.name())).append(",\"world\":").append(Live.quote(p.world())).append(",\"x\":").append(p.x()).append(",\"y\":").append(p.y())
                    .append(",\"z\":").append(p.z()).append('}');
        }
        return b.append(']').toString();
    }
}
