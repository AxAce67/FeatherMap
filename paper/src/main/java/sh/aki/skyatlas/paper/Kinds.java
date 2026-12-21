package sh.aki.skyatlas.paper;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.bukkit.Material;
import org.bukkit.Tag;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.type.Slab;
import org.bukkit.block.data.type.Snow;
import sh.aki.skyatlas.core.Kind;

/** Turns a block state into what the map draws: its colour from the game's own map colours, and a rough shape. */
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

    /** The kind for this state, or {@code null} for anything the map leaves out (air, barriers, light). */
    Kind of(BlockData data) {
        Material m = data.getMaterial();
        if (m.isAir() || m == Material.BARRIER || m == Material.LIGHT || m == Material.STRUCTURE_VOID) return null;
        return cache.computeIfAbsent(data, Kinds::make);
    }

    private static Kind make(BlockData data) {
        Material m = data.getMaterial();
        String name = m.getKey().toString();
        int rgb = COLOURS.getOrDefault(m, data.getMapColor().asRGB());
        if (m == Material.WATER || m == Material.BUBBLE_COLUMN) return new Kind("minecraft:water", rgb, Kind.CLEAR, 16);
        if (m == Material.LAVA) return new Kind(name, rgb, Kind.BOX, 16);
        if (Tag.LEAVES.isTagged(m)) return new Kind(name, rgb, Kind.LEAVES, 16);
        if (m == Material.ICE || m == Material.FROSTED_ICE || m == Material.SLIME_BLOCK || m == Material.HONEY_BLOCK
                || name.contains("glass")) {
            return new Kind(name, rgb, Kind.CLEAR, 16);
        }
        if (data instanceof Slab slab) {
            return new Kind(name, rgb, Kind.BOX, slab.getType() == Slab.Type.BOTTOM ? 8 : 16);
        }
        if (data instanceof Snow snow) return new Kind(name, rgb, Kind.BOX, Math.min(16, snow.getLayers() * 2));
        if (Tag.WOOL_CARPETS.isTagged(m) || m == Material.MOSS_CARPET || m == Material.PALE_MOSS_CARPET
                || m == Material.LILY_PAD || Tag.PRESSURE_PLATES.isTagged(m)) {
            return new Kind(name, rgb, Kind.BOX, 1);
        }
        if (!m.isSolid() && !m.isOccluding()) return new Kind(name, rgb, Kind.PLANT, 16);
        return new Kind(name, rgb, Kind.BOX, 16);
    }
}
