package top.sparkpixel.hgw.game.economy;

import net.kyori.adventure.text.Component;
import top.sparkpixel.hgw.game.rule.Cost;
import top.sparkpixel.hgw.game.rule.Currency;
import top.sparkpixel.hgw.game.rule.TemplateType;
import top.sparkpixel.hgw.game.rule.UniqueItem;
import top.sparkpixel.hgw.game.rule.UpgradeRoutes;
import top.sparkpixel.hgw.util.Language;
import top.sparkpixel.hgw.util.Text;

import java.util.ArrayList;
import java.util.List;

/**
 * Text facade for the rule system: keys under {@code rules.*} in the language pack plus a little concatenation logic.
 * All methods return MiniMessage text or Adventure components, rendered in the player's language.
 */
public final class RuleText {

    private RuleText() {
    }

    /** Read {@code rules.<key>} and replace {0}…{n} with the arguments */
    public static String raw(Language language, String key, String... args) {
        String text = language.getContent("rules." + key);
        return replace(text, args);
    }

    public static Component line(Language language, String key, String... args) {
        return Text.mm(raw(language, key, args));
    }

    /** List key {@code rules.<key>}; returns an empty list when missing */
    public static List<Component> lines(Language language, String key) {
        List<Component> components = new ArrayList<>();
        for (String line : language.getTranslatedList("rules." + key)) {
            components.add(Text.mm(line));
        }
        return components;
    }

    public static String replace(String text, String... args) {
        String result = text;
        for (int i = 0; i < args.length; i++) {
            result = result.replace("{" + i + "}", args[i] == null ? "" : args[i]);
        }
        return result;
    }

    /** Currency name, e.g. "Emerald" */
    public static Component currencyName(Language language, Currency currency) {
        return line(language, "currency." + currency.key());
    }

    public static String currencyRaw(Language language, Currency currency) {
        return raw(language, "currency." + currency.key());
    }

    /** Material list in rule notation, e.g. "8 Emerald + 2 Diamond"; empty cost shows "-" */
    public static Component cost(Language language, Cost cost) {
        if (cost == null || cost.isEmpty()) {
            return Component.text("-");
        }
        StringBuilder builder = new StringBuilder();
        List<String> parts = new ArrayList<>();
        for (var entry : cost.entries()) {
            parts.add(entry.getValue() + " " + currencyRaw(language, entry.getKey()));
        }
        builder.append(String.join("<gray> + ", parts));
        return Text.mm(builder.toString());
    }

    public static Component templateName(Language language, TemplateType type) {
        if (type == null) {
            return Component.text("-");
        }
        return line(language, "template." + type.id() + ".name");
    }

    public static Component uniqueName(Language language, UniqueItem item) {
        return line(language, "unique." + item.id() + ".name");
    }

    /** Rule §8.4 stage names: T0 base, T1 Upgrade I … T7 Upgrade VII */
    public static Component tier(Language language, int tier) {
        String label = language.getContent("rules.tier.t" + Math.max(0, Math.min(7, tier)));
        return Text.mm(raw(language, "tier.label", String.valueOf(tier), label));
    }

    /** Level number (Roman numerals), used for result descriptions like "Sharpness III" */
    public static String roman(int level) {
        return UpgradeRoutes.roman(level);
    }

    /** Whether a language key exists (used to decide whether the language pack needs updating) */
    public static boolean has(Language language, String key) {
        return language.getRawContent("rules." + key) != null;
    }
}
