package sh.aki.feathermap.api;

import java.util.List;
import java.util.Objects;

/** A named piece of land, drawn as a wall around it. Never changes: each method gives a new one. */
public final class Area {

    /** A corner of the outline. */
    public record Point(double x, double z) {}

    private final String world, label, text;
    private final List<Point> outline;
    private final int bottom, top, color;

    private Area(String world, List<Point> outline, int bottom, int top, String label, int color, String text) {
        this.world = world;
        this.outline = outline;
        this.bottom = bottom;
        this.top = top;
        this.label = label;
        this.color = color;
        this.text = text;
    }

    /**
     * @param outline the corners in order, at least three; the last is joined to the first
     * @param bottom  height of the wall's foot
     * @param top     height of its upper edge
     */
    public static Area of(String world, List<Point> outline, int bottom, int top, String label) {
        if (outline.size() < 3) throw new IllegalArgumentException("an area needs at least 3 corners");
        for (Point p : outline) {
            if (!Double.isFinite(p.x()) || !Double.isFinite(p.z())) throw new IllegalArgumentException("not a place: " + p);
        }
        return new Area(Objects.requireNonNull(world, "world"), List.copyOf(outline), Math.min(bottom, top), Math.max(bottom, top),
                Objects.requireNonNull(label, "label"), 0x8e63ce, "");
    }

    /** A box between two opposite blocks, both of them inside. */
    public static Area box(String world, int x1, int z1, int x2, int z2, int bottom, int top, String label) {
        double x0 = Math.min(x1, x2), z0 = Math.min(z1, z2), x3 = Math.max(x1, x2) + 1.0, z3 = Math.max(z1, z2) + 1.0;
        return of(world, List.of(new Point(x0, z0), new Point(x3, z0), new Point(x3, z3), new Point(x0, z3)), bottom, top, label);
    }

    /** @param rgb such as {@code 0x8e63ce} */
    public Area color(int rgb) {
        return new Area(world, outline, bottom, top, label, rgb & 0xffffff, text);
    }

    /** @param text plain text shown when the area is opened; may have several lines */
    public Area text(String text) {
        return new Area(world, outline, bottom, top, label, color, Objects.requireNonNull(text, "text"));
    }

    public String world() {
        return world;
    }

    public List<Point> outline() {
        return outline;
    }

    public int bottom() {
        return bottom;
    }

    public int top() {
        return top;
    }

    public String label() {
        return label;
    }

    public int color() {
        return color;
    }

    public String text() {
        return text;
    }
}
