package sh.aki.feathermap.paper;

import java.net.InetSocketAddress;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.stream.Stream;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.JoinConfiguration;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.event.HoverEvent;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.entity.Player;
import sh.aki.feathermap.api.Icon;

/** /map for players (the link, hiding, markers) and /feathermap for the server's owner. */
final class MapCommand implements TabExecutor {

    private final FeatherMapPlugin plugin;

    MapCommand(FeatherMapPlugin plugin) {
        this.plugin = plugin;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (command.getName().equals("feathermap")) admin(sender, args);
        else map(sender, args);
        return true;
    }

    // ---- /map ----

    private void map(CommandSender sender, String[] args) {
        String sub = args.length == 0 ? "" : args[0].toLowerCase(Locale.ROOT);
        switch (sub) {
            case "" -> link(sender);
            case "hide", "show" -> visible(sender, sub.equals("show"));
            case "marker" -> marker(sender, args);
            default -> {
                Lang.send(sender, "map.usage");
                if (sender.hasPermission("feathermap.marker")) sender.sendMessage(usageMarker(sender));
            }
        }
    }

    private void link(CommandSender sender) {
        Player player = sender instanceof Player p ? p : null;
        String address = address(player);
        if (address == null) {
            Lang.send(sender, "map.no-address");
            return;
        }
        String url = address;
        if (player != null && !plugin.shown().hidden(player.getWorld().getName())) {
            Location l = player.getLocation();
            String world = URLEncoder.encode(l.getWorld().getName(), StandardCharsets.UTF_8).replace("+", "%20");
            String id = plugin.getConfig().getString("web.server-id", "").strip();
            url += "#" + (id.matches("[A-Za-z0-9_-]+") ? id + "/" : "") + world + ":" + l.getBlockX() + "," + l.getBlockZ() + ",80,0,45";
        }
        Component link = player == null ? Component.text(url) : Lang.get(sender, "map.link")
                .clickEvent(ClickEvent.openUrl(url)).hoverEvent(HoverEvent.showText(Component.text(url)));
        Lang.send(sender, "map.open", link);
    }

    /** The page's address: the one in the settings, or else the name this player used to join, with the page's port. */
    private String address(Player player) {
        String set = plugin.getConfig().getString("web.address", "").trim();
        if (!set.isEmpty()) {
            // "map.example.com" is https as a link; one with a port is most likely the page itself, which is http.
            if (!set.matches("(?i)https?://.*")) set = (set.matches("[^/]*:\\d+(/.*)?") ? "http://" : "https://") + set;
            return set.endsWith("/") ? set : set + "/";
        }
        InetSocketAddress joined = player == null ? null : player.getVirtualHost();
        if (joined == null) return null;
        String host = joined.getHostString().replaceAll("\0.*|\\.$", "");
        if (!host.matches("[A-Za-z0-9._:-]+")) return null;
        return "http://" + (host.contains(":") ? "[" + host + "]" : host) + ":" + plugin.getConfig().getInt("web.port", 8190) + "/";
    }

    private void visible(CommandSender sender, boolean show) {
        if (!(sender instanceof Player player)) {
            Lang.send(sender, "error.player-only");
        } else if (!player.hasPermission("feathermap.hide")) {
            Lang.send(sender, "error.permission");
        } else if (!plugin.getConfig().getBoolean("show-players", true)) {
            Lang.send(sender, "map.players-off");
        } else {
            plugin.live().show(player, show);
            Lang.send(sender, show ? "map.shown" : "map.hidden");
        }
    }

    private void marker(CommandSender sender, String[] args) {
        if (!sender.hasPermission("feathermap.marker")) {
            Lang.send(sender, "error.permission");
            return;
        }
        Pins pins = plugin.pins();
        String sub = args.length < 2 ? "" : args[1].toLowerCase(Locale.ROOT);
        String name = args.length < 3 ? "" : String.join(" ", Arrays.copyOfRange(args, 2, args.length)).strip();
        if (sub.equals("list")) {
            if (pins.all().isEmpty()) {
                Lang.send(sender, "marker.none");
                return;
            }
            Lang.send(sender, "marker.list", pins.all().size());
            for (Pins.Pin p : pins.all()) {
                Lang.send(sender, "marker.one", p.name(), p.world(), p.x(), p.y(), p.z(), Lang.get(sender, "marker.look")
                        .clickEvent(ClickEvent.runCommand("/map marker look " + p.name())));
            }
        } else if (sub.equals("add") && !name.isEmpty()) {
            if (!(sender instanceof Player player)) Lang.send(sender, "error.player-only");
            else if (name.length() > Pins.MAX_NAME) Lang.send(sender, "marker.long", Pins.MAX_NAME);
            else if (pins.find(name) != null) Lang.send(sender, "marker.exists", name);
            else {
                Pins.Pin p = pins.add(name, player.getLocation());
                Lang.send(sender, "marker.added", p.name(), p.x(), p.y(), p.z());
                looks(sender, p);
            }
        } else if (sub.equals("look") && !name.isEmpty()) {
            Pins.Pin p = pins.find(name);
            if (p == null) Lang.send(sender, "marker.missing", name);
            else looks(sender, p);
        } else if ((sub.equals("icon") || sub.equals("color")) && args.length > 3) {
            Pins.Pin p = pins.find(String.join(" ", Arrays.copyOfRange(args, 3, args.length)).strip());
            Icon icon = Pins.icon(args[2]);
            Integer color = Pins.color(args[2]);
            if (p == null) {
                Lang.send(sender, "marker.missing", String.join(" ", Arrays.copyOfRange(args, 3, args.length)).strip());
            } else if (sub.equals("icon") ? icon == null : color == null) {
                Lang.send(sender, sub.equals("icon") ? "marker.no-icon" : "marker.no-color", args[2]);
                looks(sender, p);
            } else {
                Pins.Pin now = sub.equals("icon") ? p.look(icon, p.color()) : p.look(p.icon(), color);
                pins.change(p, now);
                Lang.send(sender, "marker.changed", now.name(), iconName(sender, now));
            }
        } else if (sub.equals("remove") && !name.isEmpty()) {
            Pins.Pin p = pins.find(name);
            if (p == null) {
                Lang.send(sender, "marker.missing", name);
                return;
            }
            pins.remove(p);
            Lang.send(sender, "marker.removed", p.name());
        } else {
            sender.sendMessage(usageMarker(sender));
        }
    }

    /** The icon's name in the marker's colour. */
    private static Component iconName(CommandSender to, Pins.Pin p) {
        return Lang.get(to, "icon." + p.icon().name().toLowerCase(Locale.ROOT)).color(TextColor.color(p.color()));
    }

    /** Every icon and colour, to be clicked. */
    private static void looks(CommandSender to, Pins.Pin p) {
        List<Component> icons = new ArrayList<>(), colors = new ArrayList<>();
        for (Icon i : Icon.values()) {
            String id = i.name().toLowerCase(Locale.ROOT);
            icons.add(choice(Lang.get(to, "icon." + id), i == p.icon(), "/map marker icon " + id + " " + p.name()));
        }
        Pins.COLORS.forEach((id, rgb) -> colors.add(choice(Lang.get(to, "color." + id).color(TextColor.color(rgb)), rgb == p.color(),
                "/map marker color " + id + " " + p.name())));
        Lang.send(to, "marker.icons", Component.join(JoinConfiguration.separator(Component.space()), icons));
        Lang.send(to, "marker.colors", Component.join(JoinConfiguration.separator(Component.space()), colors));
    }

    private static Component choice(Component text, boolean now, String command) {
        return text.decoration(TextDecoration.UNDERLINED, !now).decoration(TextDecoration.BOLD, now)
                .clickEvent(ClickEvent.runCommand(command)).hoverEvent(HoverEvent.showText(Component.text(command)));
    }

    private static Component usageMarker(CommandSender to) {
        return Lang.get(to, "map.usage-marker");
    }

    // ---- /feathermap ----

    private void admin(CommandSender sender, String[] args) {
        switch (args.length == 0 ? "status" : args[0].toLowerCase(Locale.ROOT)) {
            case "status" -> status(sender);
            case "reload" -> Lang.send(sender, !plugin.readable() ? "admin.reload-broken" : plugin.restart() ? "admin.reloaded" : "admin.reload-failed");
            case "pause", "resume" -> {
                if (plugin.premaker() == null) {
                    Lang.send(sender, "admin.ahead-off");
                    return;
                }
                boolean pause = args[0].equalsIgnoreCase("pause");
                plugin.pause(pause);
                Lang.send(sender, pause ? "admin.paused" : "admin.resumed");
            }
            case "render" -> {
                List<World> worlds = plugin.shown().list();
                if (args.length > 1) {
                    World w = Bukkit.getWorld(args[1]);
                    if (w == null || plugin.shown().hidden(w.getName())) {
                        Lang.send(sender, "admin.no-world", args[1]);
                        return;
                    }
                    worlds = List.of(w);
                }
                for (World w : worlds) plugin.tiles().redo(w.getName());
                if (plugin.premaker() != null) plugin.premaker().again();
                Lang.send(sender, "admin.render", String.join(", ", worlds.stream().map(World::getName).toList()));
            }
            default -> Lang.send(sender, "admin.usage");
        }
    }

    private void status(CommandSender sender) {
        int port = plugin.getConfig().getInt("web.port", 8190);
        Lang.send(sender, "admin.status", plugin.getPluginMeta().getVersion(), port);
        if (!plugin.serving()) Lang.send(sender, "admin.status-off", port);
        Tiles tiles = plugin.tiles();
        Lang.send(sender, "admin.tiles", tiles.made(), tiles.msEach(), tiles.waiting());
        Premaker ahead = plugin.premaker();
        if (ahead == null) Lang.send(sender, "admin.ahead-off");
        else if (ahead.paused()) Lang.send(sender, "admin.ahead-paused");
        else Lang.send(sender, "admin.ahead", ahead.left());
        plugin.others().state().thenAccept(all -> all.forEach((name, up) -> Lang.send(sender, up ? "admin.server-up" : "admin.server-down", name)));
        // Adding up many small files takes a moment, so not on the main thread.
        Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
            double mb = Math.round(tiles.bytesOnDisk() / 1e5) / 10.0;
            Lang.send(sender, "admin.disk", mb);
        });
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String label, String[] args) {
        List<String> options = new ArrayList<>();
        if (command.getName().equals("feathermap")) {
            if (args.length == 1) options.addAll(List.of("status", "reload", "render", "pause", "resume"));
            else if (args.length == 2 && args[0].equalsIgnoreCase("render")) plugin.shown().list().forEach(w -> options.add(w.getName()));
        } else if (args.length == 1) {
            if (sender.hasPermission("feathermap.hide")) options.addAll(List.of("hide", "show"));
            if (sender.hasPermission("feathermap.marker")) options.add("marker");
        } else if (args[0].equalsIgnoreCase("marker") && sender.hasPermission("feathermap.marker")) {
            if (args.length == 2) options.addAll(List.of("add", "remove", "list", "look", "icon", "color"));
            else if (args.length == 3 && args[1].equalsIgnoreCase("icon")) for (Icon i : Icon.values()) options.add(i.name().toLowerCase(Locale.ROOT));
            else if (args.length == 3 && args[1].equalsIgnoreCase("color")) options.addAll(Pins.COLORS.keySet());
            else if (args.length == 4 && (args[1].equalsIgnoreCase("icon") || args[1].equalsIgnoreCase("color"))
                    || args.length == 3 && (args[1].equalsIgnoreCase("remove") || args[1].equalsIgnoreCase("look"))) plugin.pins().all().forEach(p -> options.add(p.name()));
        }
        String typed = args[args.length - 1].toLowerCase(Locale.ROOT);
        Stream<String> fit = options.stream().filter(o -> o.toLowerCase(Locale.ROOT).startsWith(typed));
        return fit.toList();
    }
}
