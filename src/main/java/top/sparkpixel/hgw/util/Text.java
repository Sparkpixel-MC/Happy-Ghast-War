package top.sparkpixel.hgw.util;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import net.kyori.adventure.title.Title;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import org.bukkit.command.CommandSender;

import java.util.Map;

/**
 * Unified MiniMessage text facade.
 * <p>
 * Language packs and in-code text all use MiniMessage tags (e.g. {@code <green>Hello}),
 * and legacy {@code &x} / {@code §x} color codes are automatically converted to the corresponding tags before deserialization,
 * so old language packs display correctly without being forcibly updated.
 * <p>
 * Conversion via {@link #legacy(String)} is only performed when interacting with legacy APIs that only accept legacy '§' strings
 * (Bukkit scoreboard, TAB, sendTitle, etc.).
 */
public final class Text {

    private static final MiniMessage MM = MiniMessage.miniMessage();
    private static final LegacyComponentSerializer LEGACY = LegacyComponentSerializer.legacySection();

    /** Legacy color code -> MiniMessage tag (lowercase only, matching Bukkit translateAlternateColorCodes behavior) */
    private static final Map<Character, String> LEGACY_TAGS = Map.ofEntries(
            Map.entry('0', "<black>"),
            Map.entry('1', "<dark_blue>"),
            Map.entry('2', "<dark_green>"),
            Map.entry('3', "<dark_aqua>"),
            Map.entry('4', "<dark_red>"),
            Map.entry('5', "<dark_purple>"),
            Map.entry('6', "<gold>"),
            Map.entry('7', "<gray>"),
            Map.entry('8', "<dark_gray>"),
            Map.entry('9', "<blue>"),
            Map.entry('a', "<green>"),
            Map.entry('b', "<aqua>"),
            Map.entry('c', "<red>"),
            Map.entry('d', "<light_purple>"),
            Map.entry('e', "<yellow>"),
            Map.entry('f', "<white>"),
            Map.entry('k', "<obfuscated>"),
            Map.entry('l', "<bold>"),
            Map.entry('m', "<strikethrough>"),
            Map.entry('n', "<underlined>"),
            Map.entry('o', "<italic>"),
            Map.entry('r', "<reset>")
    );

    private Text() {
    }

    /**
     * Deserializes MiniMessage text into a component.
     * Legacy {@code &x} / {@code §x} color codes are automatically converted to tags; empty string/null returns an empty component.
     */
    public static Component mm(String raw) {
        if (raw == null || raw.isEmpty()) {
            return Component.empty();
        }
        return MM.deserialize(legacyToTag(raw));
    }

    /**
     * Deserializes and converts to a legacy '§' string.
     * For legacy APIs such as scoreboard/TAB/sendTitle only; new code should not pass its result to sendMessage.
     */
    public static String legacy(String raw) {
        return LEGACY.serialize(mm(raw));
    }

    /** Sends a message to a player/console as a MiniMessage component (automatically compatible with legacy color codes) */
    public static void send(CommandSender sender, String raw) {
        if (sender == null || raw == null || raw.isEmpty()) {
            return;
        }
        sender.sendMessage(mm(raw));
    }

    /** Displays a title / subtitle (MiniMessage text; replaces the deprecated Player#sendTitle(String,String)) */
    public static void title(org.bukkit.entity.Player player, String title, String subtitle) {
        player.showTitle(Title.title(mm(title), mm(subtitle)));
    }

    /** Converts a component to plain text (used for comparing display names; replaces the deprecated ItemMeta#getDisplayName()) */
    public static String plain(Component component) {
        return PlainTextComponentSerializer.plainText().serialize(component == null ? Component.empty() : component);
    }

    /** Sends an already-built component directly (used for text with placeholder substitution) */
    public static void send(CommandSender sender, Component component) {
        if (sender != null && component != null) {
            sender.sendMessage(component);
        }
    }

    /** Replaces legacy {@code &x} / {@code §x} color codes in the string with MiniMessage tags */
    public static String legacyToTag(String raw) {
        if (raw == null || raw.isEmpty()) {
            return raw;
        }
        StringBuilder sb = new StringBuilder(raw.length() + 16);
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            if ((c == '&' || c == '§') && i + 1 < raw.length()) {
                String tag = LEGACY_TAGS.get(raw.charAt(i + 1));
                if (tag != null) {
                    sb.append(tag);
                    i++;
                    continue;
                }
            }
            sb.append(c);
        }
        return sb.toString();
    }
}
