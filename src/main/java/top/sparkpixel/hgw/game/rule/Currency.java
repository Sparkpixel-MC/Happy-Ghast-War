package top.sparkpixel.hgw.game.rule;

import java.util.Locale;

/**
 * In-match currency (Rules §6.1). Pure logic: only currency codes and vanilla material names appear here; no Bukkit dependency.
 * <p>
 * Correspondence with Bukkit (material names verified against paper-api 1.21.11):
 * Emerald {@code EMERALD}, diamond {@code DIAMOND}, heavy core {@code HEAVY_CORE}, wind charge {@code WIND_CHARGE},
 * netherite ingot {@code NETHERITE_INGOT}; the template shard has no vanilla item and is represented by an {@code AMETHYST_SHARD} with a plugin tag.
 */
public enum Currency {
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
