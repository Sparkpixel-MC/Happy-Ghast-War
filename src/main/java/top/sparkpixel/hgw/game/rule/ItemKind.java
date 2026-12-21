package top.sparkpixel.hgw.game.rule;

import java.util.Locale;

/**
 * Categories of upgradeable gear (rule §8.2 "targets"). Recognises vanilla material names only and does not depend on Bukkit.
 * <p>
 * The iron spear and mace are both 1.21.11 vanilla items ({@code IRON_SPEAR}, {@code MACE}); no other items need to be renamed to stand in for them.
 */
public enum ItemKind {
    SWORD,
    AXE,
    SPEAR,
    BOW,
    CROSSBOW,
    PICKAXE,
    MACE,
    HELMET,
    CHESTPLATE,
    LEGGINGS,
    BOOTS,
    HARNESS,
    OTHER;

    /** Determine the category from the vanilla material name; returns {@link #OTHER} if it is not upgradeable gear */
    public static ItemKind ofMaterial(String material) {
        if (material == null) {
            return OTHER;
        }
        String name = material.toUpperCase(Locale.ROOT);
        if (name.equals("BOW")) {
            return BOW;
        }
        if (name.equals("CROSSBOW")) {
            return CROSSBOW;
        }
        if (name.equals("MACE")) {
            return MACE;
        }
        if (name.endsWith("_HARNESS")) {
            return HARNESS;
        }
        if (name.equals("TURTLE_HELMET") || name.endsWith("_HELMET")) {
            return HELMET;
        }
        if (name.endsWith("_CHESTPLATE")) {
            return CHESTPLATE;
        }
        if (name.endsWith("_LEGGINGS")) {
            return LEGGINGS;
        }
        if (name.endsWith("_BOOTS")) {
            return BOOTS;
        }
        if (name.endsWith("_SWORD")) {
            return SWORD;
        }
        if (name.endsWith("_AXE")) {
            return AXE;
        }
        if (name.endsWith("_SPEAR")) {
            return SPEAR;
        }
        if (name.endsWith("_PICKAXE")) {
            return PICKAXE;
        }
        return OTHER;
    }

    public boolean isArmor() {
        return this == HELMET || this == CHESTPLATE || this == LEGGINGS || this == BOOTS;
    }

    /** The "sword / axe / spear" of rule §9.2 */
    public boolean isMelee() {
        return this == SWORD || this == AXE || this == SPEAR;
    }

    /** Whether it accepts a given template (rule §8.5: each piece of gear can bind only one main upgrade route) */
    public boolean accepts(TemplateType template) {
        if (template == null) {
            return false;
        }
        return switch (template) {
            case PROTECTION -> isArmor();
            case SHARPNESS -> isMelee();
            case ARCHERY -> this == BOW;
            case EFFICIENCY -> this == PICKAXE;
            case MAUL, WIND_BURST -> this == MACE;
            case HARNESS -> this == HARNESS;
            case CROSSBOW -> this == CROSSBOW;
        };
    }

    /** Material tier (the "material upgrade to netherite" in the rules) */
    public enum Metal {
        OTHER, IRON, DIAMOND, NETHERITE;

        public static Metal of(String material) {
            if (material == null) {
                return OTHER;
            }
            String name = material.toUpperCase(Locale.ROOT);
            if (name.startsWith("NETHERITE_")) {
                return NETHERITE;
            }
            if (name.startsWith("DIAMOND_")) {
                return DIAMOND;
            }
            if (name.startsWith("IRON_")) {
                return IRON;
            }
            return OTHER;
        }

        /** Material name of another metal in the same category; returns null if this category has no variant in that metal */
        public String convert(String material, Metal target) {
            Metal current = of(material);
            if (material == null || current == OTHER || current == target) {
                return null;
            }
            String prefix = switch (current) {
                case IRON -> "IRON_";
                case DIAMOND -> "DIAMOND_";
                case NETHERITE -> "NETHERITE_";
                default -> null;
            };
            String targetPrefix = switch (target) {
                case IRON -> "IRON_";
                case DIAMOND -> "DIAMOND_";
                case NETHERITE -> "NETHERITE_";
                default -> null;
            };
            if (prefix == null || targetPrefix == null) {
                return null;
            }
            String name = material.toUpperCase(Locale.ROOT);
            if (!name.startsWith(prefix)) {
                return null;
            }
            return targetPrefix + name.substring(prefix.length());
        }
    }
}
