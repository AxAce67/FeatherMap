package sh.aki.feathermap.paper;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.Properties;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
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
        String text = TABLES.get(to instanceof Player p && p.locale().getLanguage().equals("ja") ? "ja" : "en").getProperty(key, key);
        TagResolver.Builder values = TagResolver.builder();
        for (int i = 0; i < args.length; i++) {
            text = text.replace("{" + i + "}", "<arg" + i + ">");
            values.resolver(args[i] instanceof Component c ? Placeholder.component("arg" + i, c) : Placeholder.unparsed("arg" + i, String.valueOf(args[i])));
        }
        return MiniMessage.miniMessage().deserialize(text, values.build());
    }

    static void send(CommandSender to, String key, Object... args) {
        to.sendMessage(get(to, key, args));
    }
}
