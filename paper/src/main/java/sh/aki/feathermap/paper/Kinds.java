package sh.aki.feathermap.paper;

import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import org.bukkit.Material;
import org.bukkit.Tag;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.Levelled;
import org.bukkit.block.data.Waterlogged;
import org.bukkit.block.data.type.Slab;
import org.bukkit.block.data.type.Snow;
import sh.aki.feathermap.core.Kind;

/**
 * Turns a block state into what the map draws: its colour from the game's own map colours, a rough shape, and the
 * parts of its state that pick the game's model (when the server has the game's block files).
 */
final class Kinds {

    /** Nicer colours for blocks whose map colour is too flat or too strong (plains tints for grass and leaves). */
    private static final Map<Material, Integer> COLOURS = Map.ofEntries(
            Map.entry(Material.WATER, 0x3f76e4),
            Map.entry(Material.BUBBLE_COLUMN, 0x3f76e4),
            Map.entry(Material.GRASS_BLOCK, 0x7fb238),
            Map.entry(Material.SHORT_GRASS, 0x6a9e2f),
            Map.entry(Material.TALL_GRASS, 0x6a9e2f),
            Map.entry(Material.FERN, 0x5e8f2a),
            Map.entry(Material.LARGE_FERN, 0x5e8f2a),
            Map.entry(Material.VINE, 0x4f8a24),
            Map.entry(Material.OAK_LEAVES, 0x4c8a26),
            Map.entry(Material.JUNGLE_LEAVES, 0x4c9a22),
            Map.entry(Material.ACACIA_LEAVES, 0x5e8a24),
            Map.entry(Material.DARK_OAK_LEAVES, 0x3f7a22),
            Map.entry(Material.MANGROVE_LEAVES, 0x5a8f2a),
            Map.entry(Material.BIRCH_LEAVES, 0x6a9046),
            Map.entry(Material.SPRUCE_LEAVES, 0x4a6a3a),
            Map.entry(Material.SEAGRASS, 0x3d7a2a),
            Map.entry(Material.TALL_SEAGRASS, 0x3d7a2a),
            Map.entry(Material.KELP, 0x4a7f2c),
            Map.entry(Material.KELP_PLANT, 0x4a7f2c),
            Map.entry(Material.LAVA, 0xe8701a));

    private final Map<BlockData, Kind> cache = new ConcurrentHashMap<>();
    /** Block id -> the state names its model depends on; {@code null} without the game's block files. */
    private final Map<String, Set<String>> props;

    Kinds(Map<String, Set<String>> props) {
        this.props = props;
    }

    /** Part of the tile folder name: tiles with states and without are kept apart. */
    String tag() {
        return props == null ? "" : "s";
    }

    /** The kind for this state, or {@code null} for anything the map leaves out (air, barriers, light). */
    Kind of(BlockData data) {
        Material m = data.getMaterial();
        if (m.isAir() || m == Material.BARRIER || m == Material.LIGHT || m == Material.STRUCTURE_VOID) return null;
        return cache.computeIfAbsent(data, this::make);
    }

    private Kind make(BlockData data) {
        Material m = data.getMaterial();
        String name = m.getKey().toString();
        int rgb = COLOURS.getOrDefault(m, data.getMapColor().asRGB());
        if (m == Material.WATER || m == Material.BUBBLE_COLUMN) {
            // Still and falling water fill the block (the browser lowers the top of the surface); flowing water is lower.
            int level = data instanceof Levelled l ? l.getLevel() : 0;
            int height = level == 0 || level >= 8 ? 16 : Math.round((8 - level) * 16 / 9f);
            return new Kind("minecraft:water", "", rgb, Kind.CLEAR, height, false, false);
        }
        String state = state(name, data);
        boolean wet = data instanceof Waterlogged w && w.isWaterlogged()
                || m == Material.SEAGRASS || m == Material.TALL_SEAGRASS || m == Material.KELP || m == Material.KELP_PLANT;
        if (m == Material.LAVA) return new Kind(name, "", rgb, Kind.BOX, 16, true, false);
        if (Tag.LEAVES.isTagged(m)) return new Kind(name, state, rgb, Kind.LEAVES, 16, false, wet);
        if (m == Material.ICE || m == Material.FROSTED_ICE || m == Material.SLIME_BLOCK || m == Material.HONEY_BLOCK
                || (name.contains("glass") && !name.contains("pane"))) {
            return new Kind(name, state, rgb, Kind.CLEAR, 16, false, wet);
        }
        if (data instanceof Slab slab) {
            boolean dbl = slab.getType() == Slab.Type.DOUBLE;
            return new Kind(name, state, rgb, Kind.BOX, slab.getType() == Slab.Type.BOTTOM ? 8 : 16, dbl, wet);
        }
        if (data instanceof Snow snow) {
            int h = Math.min(16, snow.getLayers() * 2);
            return new Kind(name, state, rgb, Kind.BOX, h, h == 16, false);
        }
        if (Tag.WOOL_CARPETS.isTagged(m) || m == Material.MOSS_CARPET || name.endsWith("pale_moss_carpet") // not on every version
                || m == Material.LILY_PAD || Tag.PRESSURE_PLATES.isTagged(m)) {
            return new Kind(name, state, rgb, Kind.BOX, 1, false, wet);
        }
        // Thin things the game calls solid, so that they are not big boxes where there are no shapes to draw.
        if (Tag.ALL_SIGNS.isTagged(m) || Tag.BANNERS.isTagged(m)) return new Kind(name, state, rgb, Kind.PLANT, 16, false, wet);
        if (Tag.BEDS.isTagged(m)) return new Kind(name, state, rgb, Kind.BOX, 9, false, wet);
        if (!m.isSolid() && !m.isOccluding()) return new Kind(name, state, rgb, Kind.PLANT, 16, false, wet);
        return new Kind(name, state, rgb, Kind.BOX, 16, m.isOccluding(), wet);
    }

    /** The state parts that change the block's model, like "facing=east,half=top"; empty when none do. */
    private String state(String name, BlockData data) {
        if (props == null) return "";
        Set<String> used = props.get(name);
        if (used == null || used.isEmpty()) return "";
        String all = data.getAsString();
        int open = all.indexOf('[');
        if (open < 0) return "";
        StringBuilder out = new StringBuilder();
        for (String pair : all.substring(open + 1, all.length() - 1).split(",")) {
            int eq = pair.indexOf('=');
            if (eq < 0 || !used.contains(pair.substring(0, eq))) continue;
            if (!out.isEmpty()) out.append(',');
            out.append(pair);
        }
        return out.toString();
    }
}
