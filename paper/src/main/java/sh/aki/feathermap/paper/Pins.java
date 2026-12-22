package sh.aki.feathermap.paper;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.logging.Level;
import java.util.logging.Logger;
import org.bukkit.Location;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;
import sh.aki.feathermap.api.Icon;

/** Named places put on the map with /map marker, kept in pins.yml. Changed on the main thread, read from any. */
final class Pins {

    record Pin(String name, String world, int x, int y, int z, Icon icon, int color) {
        Pin look(Icon icon, int color) {
            return new Pin(name, world, x, y, z, icon, color);
        }
    }

    /** The colours that have a name in the command; any other is written as #rrggbb. All dark enough for a white picture. */
    static final Map<String, Integer> COLORS = colors();
    static final int RED = 0xd93025;

    private static Map<String, Integer> colors() {
        Map<String, Integer> m = new LinkedHashMap<>();
        m.put("red", RED);
        m.put("orange", 0xe8710a);
        m.put("yellow", 0xd99e00);
        m.put("green", 0x2e7d32);
        m.put("aqua", 0x00838f);
        m.put("blue", 0x1a73e8);
        m.put("purple", 0x8e4ec6);
        m.put("pink", 0xd01884);
        m.put("brown", 0x8d5a3b);
        m.put("gray", 0x5f6368);
        return Collections.unmodifiableMap(m);
    }

    /** {@code null} if there is no such icon. */
    static Icon icon(String name) {
        for (Icon i : Icon.values()) if (i.name().equalsIgnoreCase(name)) return i;
        return null;
    }

    /** A colour by name or as #rrggbb, or {@code null}. */
    static Integer color(String text) {
        Integer named = COLORS.get(text.toLowerCase(Locale.ROOT));
        return named != null ? named : text.matches("#[0-9a-fA-F]{6}") ? (Integer) Integer.parseInt(text.substring(1), 16) : null;
    }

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
                Icon icon = m.get("icon") instanceof String s ? icon(s) : null;
                Integer color = m.get("color") instanceof String s ? color(s) : null;
                read.add(new Pin(name, world, x.intValue(), y.intValue(), z.intValue(), icon == null ? Icon.PIN : icon, color == null ? RED : color));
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
        Pin pin = new Pin(name, at.getWorld().getName(), at.getBlockX(), at.getBlockY(), at.getBlockZ(), Icon.PIN, RED);
        List<Pin> next = new ArrayList<>(pins);
        next.add(pin);
        save(next);
        return pin;
    }

    void change(Pin old, Pin now) {
        save(pins.stream().map(p -> p == old ? now : p).toList());
    }

    void remove(Pin pin) {
        List<Pin> next = new ArrayList<>(pins);
        next.remove(pin);
        save(next);
    }

    private void save(List<Pin> next) {
        pins = List.copyOf(next);
        YamlConfiguration y = new YamlConfiguration();
        y.set("pins", next.stream().map(p -> Map.of("name", p.name(), "world", p.world(), "x", p.x(), "y", p.y(), "z", p.z(),
                "icon", p.icon().name().toLowerCase(Locale.ROOT), "color", String.format("#%06x", p.color()))).toList());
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
                    .append(",\"z\":").append(p.z()).append(",\"icon\":").append(Live.quote(p.icon().name().toLowerCase(Locale.ROOT)))
                    .append(",\"rgb\":").append(p.color()).append('}');
        }
        return b.append(']').toString();
    }
}
