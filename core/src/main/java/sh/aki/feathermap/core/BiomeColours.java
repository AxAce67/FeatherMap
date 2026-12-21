package sh.aki.feathermap.core;

import java.util.Map;

/**
 * Grass, leaf and water colours per biome, as the game works them out: a spot on the game's colour maps picked by the
 * biome's temperature and rainfall, with fixed colours for a few biomes. Biomes it does not know (from data packs)
 * get plains colours.
 */
public final class BiomeColours {

    /** Colours of one biome, as 0xRRGGBB. */
    public record Colours(int grass, int foliage, int water) {}

    private record Climate(float temperature, float downfall, int water, int grass, int foliage, boolean darkForest) {
        Climate(float temperature, float downfall) {
            this(temperature, downfall, 0x3f76e4, -1, -1, false);
        }

        Climate(float temperature, float downfall, int water) {
            this(temperature, downfall, water, -1, -1, false);
        }
    }

    private static final Climate PLAINS = new Climate(0.8f, 0.4f);
    private static final Climate BADLANDS = new Climate(2.0f, 0.0f, 0x3f76e4, 0x90814d, 0x9e814d, false);

    private static final Map<String, Climate> CLIMATES = Map.ofEntries(
            Map.entry("plains", PLAINS),
            Map.entry("sunflower_plains", PLAINS),
            Map.entry("snowy_plains", new Climate(0.0f, 0.5f)),
            Map.entry("ice_spikes", new Climate(0.0f, 0.5f)),
            Map.entry("desert", new Climate(2.0f, 0.0f)),
            Map.entry("swamp", new Climate(0.8f, 0.9f, 0x617b64, 0x6a7039, 0x6a7039, false)),
            Map.entry("mangrove_swamp", new Climate(0.8f, 0.9f, 0x3a7a6a, 0x6a7039, 0x8db127, false)),
            Map.entry("forest", new Climate(0.7f, 0.8f)),
            Map.entry("flower_forest", new Climate(0.7f, 0.8f)),
            Map.entry("birch_forest", new Climate(0.6f, 0.6f)),
            Map.entry("old_growth_birch_forest", new Climate(0.6f, 0.6f)),
            Map.entry("dark_forest", new Climate(0.7f, 0.8f, 0x3f76e4, -1, -1, true)),
            Map.entry("pale_garden", new Climate(0.7f, 0.8f, 0x76889d, 0x778272, 0x878d76, false)),
            Map.entry("old_growth_pine_taiga", new Climate(0.3f, 0.8f)),
            Map.entry("old_growth_spruce_taiga", new Climate(0.25f, 0.8f)),
            Map.entry("taiga", new Climate(0.25f, 0.8f)),
            Map.entry("snowy_taiga", new Climate(-0.5f, 0.4f, 0x3d57d6)),
            Map.entry("savanna", new Climate(2.0f, 0.0f)),
            Map.entry("savanna_plateau", new Climate(2.0f, 0.0f)),
            Map.entry("windswept_savanna", new Climate(2.0f, 0.0f)),
            Map.entry("windswept_hills", new Climate(0.2f, 0.3f)),
            Map.entry("windswept_gravelly_hills", new Climate(0.2f, 0.3f)),
            Map.entry("windswept_forest", new Climate(0.2f, 0.3f)),
            Map.entry("jungle", new Climate(0.95f, 0.9f)),
            Map.entry("sparse_jungle", new Climate(0.95f, 0.8f)),
            Map.entry("bamboo_jungle", new Climate(0.95f, 0.9f)),
            Map.entry("badlands", BADLANDS),
            Map.entry("eroded_badlands", BADLANDS),
            Map.entry("wooded_badlands", BADLANDS),
            Map.entry("meadow", new Climate(0.5f, 0.8f, 0x0e4ecf)),
            Map.entry("cherry_grove", new Climate(0.5f, 0.8f, 0x5db7ef, 0xb6db61, 0xb6db61, false)),
            Map.entry("grove", new Climate(-0.2f, 0.8f)),
            Map.entry("snowy_slopes", new Climate(-0.3f, 0.9f)),
            Map.entry("frozen_peaks", new Climate(-0.7f, 0.9f)),
            Map.entry("jagged_peaks", new Climate(-0.7f, 0.9f)),
            Map.entry("stony_peaks", new Climate(1.0f, 0.3f)),
            Map.entry("river", new Climate(0.5f, 0.5f)),
            Map.entry("frozen_river", new Climate(0.0f, 0.5f, 0x3938c9)),
            Map.entry("beach", new Climate(0.8f, 0.4f)),
            Map.entry("snowy_beach", new Climate(0.05f, 0.3f, 0x3d57d6)),
            Map.entry("stony_shore", new Climate(0.2f, 0.3f)),
            Map.entry("warm_ocean", new Climate(0.5f, 0.5f, 0x43d5ee)),
            Map.entry("lukewarm_ocean", new Climate(0.5f, 0.5f, 0x45adf2)),
            Map.entry("deep_lukewarm_ocean", new Climate(0.5f, 0.5f, 0x45adf2)),
            Map.entry("ocean", new Climate(0.5f, 0.5f)),
            Map.entry("deep_ocean", new Climate(0.5f, 0.5f)),
            Map.entry("cold_ocean", new Climate(0.5f, 0.5f, 0x3d57d6)),
            Map.entry("deep_cold_ocean", new Climate(0.5f, 0.5f, 0x3d57d6)),
            Map.entry("frozen_ocean", new Climate(0.0f, 0.5f, 0x3938c9)),
            Map.entry("deep_frozen_ocean", new Climate(0.5f, 0.5f, 0x3938c9)),
            Map.entry("mushroom_fields", new Climate(0.9f, 1.0f)),
            Map.entry("dripstone_caves", new Climate(0.8f, 0.4f)),
            Map.entry("lush_caves", new Climate(0.5f, 0.5f)),
            Map.entry("deep_dark", new Climate(0.8f, 0.4f)),
            Map.entry("nether_wastes", new Climate(2.0f, 0.0f)),
            Map.entry("soul_sand_valley", new Climate(2.0f, 0.0f)),
            Map.entry("crimson_forest", new Climate(2.0f, 0.0f)),
            Map.entry("warped_forest", new Climate(2.0f, 0.0f)),
            Map.entry("basalt_deltas", new Climate(2.0f, 0.0f)),
            Map.entry("the_end", new Climate(0.5f, 0.5f)),
            Map.entry("end_highlands", new Climate(0.5f, 0.5f)),
            Map.entry("end_midlands", new Climate(0.5f, 0.5f)),
            Map.entry("small_end_islands", new Climate(0.5f, 0.5f)),
            Map.entry("end_barrens", new Climate(0.5f, 0.5f)),
            Map.entry("the_void", new Climate(0.5f, 0.5f)));

    private final int[] grassMap;
    private final int[] foliageMap;

    /** The game's two 256×256 colour maps (colormap/grass.png and colormap/foliage.png), as 0xRRGGBB, row by row. */
    public BiomeColours(int[] grassMap, int[] foliageMap) {
        if (grassMap.length != 256 * 256 || foliageMap.length != 256 * 256) throw new IllegalArgumentException("maps must be 256x256");
        this.grassMap = grassMap;
        this.foliageMap = foliageMap;
    }

    /** Colours for a biome id such as "minecraft:plains". */
    public Colours of(String biome) {
        String path = biome.startsWith("minecraft:") ? biome.substring(10) : "";
        Climate c = CLIMATES.getOrDefault(path, PLAINS);
        int grass = c.grass() >= 0 ? c.grass() : look(grassMap, c);
        if (c.darkForest()) grass = ((grass & 0xfefefe) + 0x28340a) >> 1;
        int foliage = c.foliage() >= 0 ? c.foliage() : look(foliageMap, c);
        return new Colours(grass, foliage, c.water());
    }

    /** The colour map spot the game uses: x from temperature, y from rainfall times temperature. */
    private static int look(int[] map, Climate c) {
        double t = Math.clamp(c.temperature(), 0, 1);
        double d = Math.clamp(c.downfall(), 0, 1) * t;
        int x = (int) ((1 - t) * 255);
        int y = (int) ((1 - d) * 255);
        return map[y * 256 + x] & 0xffffff;
    }
}
