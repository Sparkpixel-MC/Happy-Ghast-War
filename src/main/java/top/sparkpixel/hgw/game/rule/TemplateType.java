package top.sparkpixel.hgw.game.rule;

import java.util.Locale;

/**
 * Upgrade templates (Rules §8.2). There are 7 rule templates in total, plus the crossbow template that is disabled by default (optional design in rule §9.6).
 * <p>
 * Item appearance reuses the vanilla armor trim smithing templates (they look like "smithing templates"); the plugin's item tag distinguishes the types.
 */
public enum TemplateType {
    PROTECTION("protection", "SENDER_ARMOR_TRIM_SMITHING_TEMPLATE", true),
    SHARPNESS("sharpness", "VEX_ARMOR_TRIM_SMITHING_TEMPLATE", true),
    ARCHERY("archery", "COAST_ARMOR_TRIM_SMITHING_TEMPLATE", true),
    EFFICIENCY("efficiency", "RAISER_ARMOR_TRIM_SMITHING_TEMPLATE", true),
    MAUL("maul", "BOLT_ARMOR_TRIM_SMITHING_TEMPLATE", false),
    WIND_BURST("wind_burst", "FLOW_ARMOR_TRIM_SMITHING_TEMPLATE", false),
    HARNESS("harness", "TIDE_ARMOR_TRIM_SMITHING_TEMPLATE", false),
    /** Optional design from rule §9.6; not sold by default and not included in center crate rolls */
    CROSSBOW("crossbow", "DUNE_ARMOR_TRIM_SMITHING_TEMPLATE", false);

    private final String id;
    private final String material;
    private final boolean shardCraftable;

    TemplateType(String id, String material, boolean shardCraftable) {
        this.id = id;
        this.material = material;
        this.shardCraftable = shardCraftable;
    }

    /** Identifier used in config and language keys, e.g. {@code economy.template.protection} */
    public String id() {
        return id;
    }

    /** Vanilla material name for the item appearance */
    public String material() {
        return material;
    }

    /** Whether it can be crafted from template shards (rule §7.3: only the four basic templates can) */
    public boolean isShardCraftable() {
        return shardCraftable;
    }

    /** Whether it is one of the 7 templates defined by the rules */
    public boolean isRuleTemplate() {
        return this != CROSSBOW;
    }

    /** Resolve by id or Chinese name; returns null if unrecognized */
    public static TemplateType byId(String raw) {
        if (raw == null) {
            return null;
        }
        String value = raw.trim().toLowerCase(Locale.ROOT).replace(' ', '_');
        if (value.endsWith("_template")) {
            value = value.substring(0, value.length() - "_template".length());
        }
        for (TemplateType type : values()) {
            if (type.id.equals(value)) {
                return type;
            }
        }
        return switch (value) {
            case "保护", "保护模板" -> PROTECTION;
            case "锋利", "锋利模板" -> SHARPNESS;
            case "弓术", "弓术模板" -> ARCHERY;
            case "效率", "效率模板" -> EFFICIENCY;
            case "重锤", "重锤模板" -> MAUL;
            case "风爆", "风爆模板" -> WIND_BURST;
            case "挽具", "挽具模板" -> HARNESS;
            case "弩术", "弩术模板" -> CROSSBOW;
            default -> null;
        };
    }
}
