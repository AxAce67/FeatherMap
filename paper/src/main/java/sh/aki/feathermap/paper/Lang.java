package sh.aki.feathermap.paper;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.Properties;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.event.HoverEvent;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.minimessage.tag.Tag;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

/** Chat messages in English and Japanese (lang/*.properties, MiniMessage), in each player's own language. */
final class Lang {

    private static final Map<String, Properties> TABLES = Map.of("en", read("en"), "ja", read("ja"));

    private Lang() {}

    static Properties read(String lang) {
        Properties p = new Properties();
        try (InputStream in = Lang.class.getResourceAsStream("/lang/" + lang + ".properties")) {
            p.load(new InputStreamReader(java.util.Objects.requireNonNull(in), StandardCharsets.UTF_8));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return p;
    }

    /** The message for this reader. {@code {0}} is replaced by the first argument, which cannot add tags of its own. */
    static Component get(CommandSender to, String key, Object... args) {
        Properties table = TABLES.get(to instanceof Player p && p.locale().getLanguage().equals("ja") ? "ja" : "en");
        return render(to instanceof Player, table.getProperty("chat.run"), table.getProperty("chat.fill"), table.getProperty(key, key), args);
    }

    static void send(CommandSender to, String key, Object... args) {
        to.sendMessage(get(to, key, args));
    }

    static Component render(String template, Object... args) {
        return render(true, "", "", template, args);
    }

    /**
     * Besides MiniMessage's own tags, messages use these, so that all of them look the same:
     * <ul>
     * <li>{@code <ok>}, {@code <warn>}, {@code <no>} and {@code <info>} start a message with a mark: done, look out,
     * not possible, for your information. {@code <row>} indents a line under a heading.
     * <li>{@code <cmd:'/map'>} is a command that runs when clicked; {@code <suggest:'/map marker look ':'/map marker look Home'>}
     * goes into the chat box, with the second argument as what is shown.
     * <li>{@code <button:'/map hide':'Hide'>} and {@code <fill:'/map marker add ':'Add'>} do the same as buttons; a
     * third argument is shown when the pointer rests on them.
     * <li>{@code <link:'https://...':'Label'>} is a button that opens a page; the address is shown on it.
     * </ul>
     * The console cannot click and may lack the marks, so it gets coloured text and the commands themselves.
     */
    private static Component render(boolean player, String runHint, String fillHint, String template, Object... args) {
        TagResolver.Builder tags = TagResolver.builder();
        for (int i = 0; i < args.length; i++) {
            String tag = "arg" + i;
            template = template.replace("{" + i + "}", "<" + tag + ">");
            tags.resolver(args[i] instanceof Component c
                    ? Placeholder.component(tag, c)
                    : Placeholder.unparsed(tag, String.valueOf(args[i])));
        }
        mark(tags, player, "ok", "✔ ", NamedTextColor.GREEN);
        mark(tags, player, "warn", "⚠ ", NamedTextColor.YELLOW);
        mark(tags, player, "no", "✖ ", NamedTextColor.RED);
        mark(tags, player, "info", "● ", NamedTextColor.GRAY);
        tags.resolver(TagResolver.resolver("row", Tag.selfClosingInserting(Component.text("  "))));
        command(tags, player, "cmd", true, false, runHint, args);
        command(tags, player, "suggest", false, false, fillHint, args);
        command(tags, player, "button", true, true, runHint, args);
        command(tags, player, "fill", false, true, fillHint, args);
        tags.resolver(TagResolver.resolver("link", (given, ctx) -> {
            String url = fill(given.popOr("link needs an address").value(), args);
            String label = given.hasNext() ? fill(given.pop().value(), args) : url;
            return Tag.selfClosingInserting(player
                    ? Component.text("[" + label + "]", NamedTextColor.AQUA).clickEvent(ClickEvent.openUrl(url))
                            .hoverEvent(HoverEvent.showText(Component.text(url, NamedTextColor.GRAY)))
                    : Component.text(url, NamedTextColor.YELLOW));
        }));
        return MiniMessage.miniMessage().deserialize(template, tags.build());
    }

    private static void mark(TagResolver.Builder tags, boolean player, String name, String mark, TextColor color) {
        tags.resolver(TagResolver.resolver(name, player
                ? Tag.inserting(Component.text().color(NamedTextColor.WHITE).append(Component.text(mark, color)).build())
                : Tag.styling(color)));
    }

    private static void command(TagResolver.Builder tags, boolean player, String name, boolean run, boolean button,
                                String hint, Object... args) {
        tags.resolver(TagResolver.resolver(name, (given, ctx) -> {
            String command = fill(given.popOr(name + " needs a command").value(), args);
            String label = given.hasNext() ? fill(given.pop().value(), args) : command.strip();
            String hover = given.hasNext() ? fill(given.pop().value(), args) : hint;
            if (!player) {
                return Tag.selfClosingInserting(Component.text(button ? "(" + command.strip() + ")" : label, NamedTextColor.YELLOW));
            }
            return Tag.selfClosingInserting(Component.text(button ? "[" + label + "]" : label,
                            button ? NamedTextColor.AQUA : NamedTextColor.YELLOW)
                    .clickEvent(run ? ClickEvent.runCommand(command) : ClickEvent.suggestCommand(command))
                    .hoverEvent(HoverEvent.showText(Component.text(hover, NamedTextColor.GRAY))));
        }));
    }

    /** Arguments inside a tag's own arguments, which MiniMessage leaves alone. */
    private static String fill(String s, Object... args) {
        for (int i = 0; i < args.length; i++) {
            s = s.replace("<arg" + i + ">", String.valueOf(args[i]));
        }
        return s;
    }
}
