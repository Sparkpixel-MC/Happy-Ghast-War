package top.sparkpixel.hgw.game.rule;

import java.util.Locale;

/**
 * In-match currency (Rules §6.1). Pure logic: only currency codes and vanilla material names appear here; no Bukkit dependency.
 * <p>
 * The core trade currencies follow the legacy pricing: wood ({@code OAK_LOG}), coal ({@code COAL}) and iron ({@code IRON_INGOT}).
 * Additional currencies: emerald, diamond, heavy core, wind charge, netherite ingot; the template shard has no vanilla item
 * and is represented by an {@code AMETHYST_SHARD} with a plugin tag.
 */
public enum Currency {
    /** Core trade resource: wood (oak log) */
    WOOD("W"),
    /** Core trade resource: coal */
    COAL("C"),
    /** Core trade resource: iron ingot */
    IRON("I"),
    EMERALD("E"),
    DIAMOND("D"),
    HEAVY_CORE("HC"),
    WIND_CHARGE("WC"),
    TEMPLATE_SHARD("TS"),
    NETHERITE("NA");

    private final String code;

    Currency(String code) {
        this.code = code;
    }

    /** Code used in price expressions, e.g. {@code 8E+2D} */
    public String code() {
        return code;
    }

    /** Language key suffix, e.g. {@code economy.currency.emerald} */
    public String key() {
        return name().toLowerCase(Locale.ROOT);
    }

    /**
     * Whether this counts as a resource under rule 13.1 "50% resource drops".
     * The rules list template shards separately as "50% template shard drops", and netherite ingot is a material upgrade ingredient rather than a resource.
     */
    public boolean isResource() {
        return this != TEMPLATE_SHARD && this != NETHERITE;
    }

    /** Vanilla material name of the item form */
    public String material() {
        return switch (this) {
            case WOOD -> "OAK_LOG";
            case COAL -> "COAL";
            case IRON -> "IRON_INGOT";
            case EMERALD -> "EMERALD";
            case DIAMOND -> "DIAMOND";
            case HEAVY_CORE -> "HEAVY_CORE";
            case WIND_CHARGE -> "WIND_CHARGE";
            case TEMPLATE_SHARD -> "AMETHYST_SHARD";
            case NETHERITE -> "NETHERITE_INGOT";
        };
    }

    /** Parse by code (case-insensitive) */
    public static Currency byCode(String code) {
        if (code == null) {
            return null;
        }
        String normalized = code.trim().toUpperCase(Locale.ROOT);
        for (Currency currency : values()) {
            if (currency.code.equals(normalized)) {
                return currency;
            }
        }
        return null;
    }
}
