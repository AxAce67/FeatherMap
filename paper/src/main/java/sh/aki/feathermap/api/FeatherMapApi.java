package sh.aki.feathermap.api;

import org.bukkit.plugin.Plugin;

/**
 * Puts another plugin's places on the map. Get it once your plugin is enabled, with FeatherMap under
 * {@code softdepend} in your plugin.yml:
 *
 * <pre>{@code
 * FeatherMapApi map = Bukkit.getServicesManager().load(FeatherMapApi.class); // null without FeatherMap
 * MarkerGroup shops = map.group(this, "shops", "Shops");
 * shops.put("shop-1", Marker.at(location, "Bakery").icon(Icon.SHOP).color(0x2e7d32).text("Bread, cakes"));
 * }</pre>
 *
 * <p>Everything here may be called from any thread. Nothing is saved: put your markers again each time your plugin is
 * enabled. They are taken off when it is disabled, and stay when FeatherMap's settings are read again.
 */
public interface FeatherMapApi {

    /**
     * Your group of this id, made if there is none yet. Viewers can switch each group on and off by its name.
     *
     * @param id   letters, digits, - and _; only has to be unique within your plugin
     * @param name what viewers see; given again, it replaces the old name
     */
    MarkerGroup group(Plugin owner, String id, String name);
}
