package sh.aki.feathermap.api;

import java.util.Objects;
import org.bukkit.Location;

/** A named place. Never changes: each method gives a new one. */
public final class Marker {

    private final String world, label, text;
    private final int x, y, z, color;
    private final Icon icon;

    private Marker(String world, int x, int y, int z, String label, Icon icon, int color, String text) {
        this.world = world;
        this.x = x;
        this.y = y;
        this.z = z;
        this.label = label;
        this.icon = icon;
        this.color = color;
        this.text = text;
    }

    /** @param label the name shown on the map and found by the search */
    public static Marker at(Location where, String label) {
        return at(where.getWorld().getName(), where.getBlockX(), where.getBlockY(), where.getBlockZ(), label);
    }

    public static Marker at(String world, int x, int y, int z, String label) {
        return new Marker(Objects.requireNonNull(world, "world"), x, y, z, Objects.requireNonNull(label, "label"), Icon.PIN, 0xd93025, "");
    }

    public Marker icon(Icon icon) {
        return new Marker(world, x, y, z, label, Objects.requireNonNull(icon, "icon"), color, text);
    }

    /** @param rgb such as {@code 0x2e7d32} */
    public Marker color(int rgb) {
        return new Marker(world, x, y, z, label, icon, rgb & 0xffffff, text);
    }

    /** @param text plain text shown when the marker is opened; may have several lines */
    public Marker text(String text) {
        return new Marker(world, x, y, z, label, icon, color, Objects.requireNonNull(text, "text"));
    }

    public String world() {
        return world;
    }

    public int x() {
        return x;
    }

    public int y() {
        return y;
    }

    public int z() {
        return z;
    }

    public String label() {
        return label;
    }

    public Icon icon() {
        return icon;
    }

    public int color() {
        return color;
    }

    public String text() {
        return text;
    }
}
