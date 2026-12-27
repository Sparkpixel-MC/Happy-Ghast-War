package top.sparkpixel.hgw.game.rule;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;

/**
 * Core shop item catalog (Rules §7.1). Pure data: items are described by a string id and a vanilla material name; the Bukkit adapter layer creates the actual items.
 * <p>
 * The rules only give prices for equipment, materials, and templates; unique item prices are not specified in the rules (only "shop purchase"),
 * so configurable defaults are provided here. All prices can be overridden under {@code shop.prices.<id>} in config.yml
 * (template item ids carry the {@link #TEMPLATE_ITEM_PREFIX} prefix); template prices can also be adjusted via
 * {@code /gw admin settemplateprice}.
 */
public final class ShopCatalog {

    public enum Category {
        /** Base equipment */
        EQUIPMENT,
        /** Materials */
        MATERIAL,
        /** Upgrade templates */
        TEMPLATE,
        /** Unique items (Rules §11) */
        UNIQUE,
        /** Legacy extra items outside the rules, not sold by default */
        EXTRA
    }

    /**
     * One item.
     *
     * @param id       Stable identifier (used when overriding the price in configuration)
     * @param category Category
     * @param payload  For EQUIPMENT/MATERIAL, the vanilla material name; for TEMPLATE, the template id; for UNIQUE, the unique item id
     * @param price    Price
     */
    public record ShopItem(String id, Category category, String payload, Cost price) {
    }

    /** Default items from Rules §7.1; the order is the display order in the shop */
    public static List<ShopItem> ruleDefaults() {
        List<ShopItem> items = new ArrayList<>();
        // Core pricing follows the legacy material economy: W = wood (OAK_LOG), C = coal, I = iron ingot
        items.add(new ShopItem("iron_sword", Category.EQUIPMENT, "IRON_SWORD", Cost.parse("5I")));
        items.add(new ShopItem("iron_axe", Category.EQUIPMENT, "IRON_AXE", Cost.parse("5I")));
        items.add(new ShopItem("iron_spear", Category.EQUIPMENT, "IRON_SPEAR", Cost.parse("5I")));
        items.add(new ShopItem("bow", Category.EQUIPMENT, "BOW", Cost.parse("5W")));
        items.add(new ShopItem("crossbow", Category.EQUIPMENT, "CROSSBOW", Cost.parse("5I+5W")));
        items.add(new ShopItem("iron_pickaxe", Category.EQUIPMENT, "IRON_PICKAXE", Cost.parse("5I")));
        items.add(new ShopItem("iron_helmet", Category.EQUIPMENT, "IRON_HELMET", Cost.parse("3I")));
        items.add(new ShopItem("iron_chestplate", Category.EQUIPMENT, "IRON_CHESTPLATE", Cost.parse("5I")));
        items.add(new ShopItem("iron_leggings", Category.EQUIPMENT, "IRON_LEGGINGS", Cost.parse("4I")));
        items.add(new ShopItem("iron_boots", Category.EQUIPMENT, "IRON_BOOTS", Cost.parse("3I")));
        items.add(new ShopItem("mace", Category.EQUIPMENT, "MACE", Cost.parse("10I+15C")));

        items.add(new ShopItem("diamond", Category.MATERIAL, "DIAMOND", Cost.parse("8I+8C")));
        items.add(new ShopItem("heavy_core", Category.MATERIAL, "HEAVY_CORE", Cost.parse("15I+15C+10W")));
        items.add(new ShopItem("wind_charge", Category.MATERIAL, "WIND_CHARGE", Cost.parse("10W+10C")));
        items.add(new ShopItem("netherite_ingot", Category.MATERIAL, "NETHERITE_INGOT", Cost.parse("15I+15C+15W")));
        items.add(new ShopItem("template_shard", Category.MATERIAL, "AMETHYST_SHARD", Cost.parse("5W+5C+5I")));
        // Arrow bundle (16 arrows per purchase): bows / crossbows need ammunition
        items.add(new ShopItem("arrow", Category.MATERIAL, "ARROW", Cost.parse("1W")));

        // Templates and unique items can mix in modest amounts of emerald / diamond (they also drop from refreshing supply crates)
        items.add(new ShopItem("template_protection", Category.TEMPLATE, "protection", Cost.parse("4E+10I")));
        items.add(new ShopItem("template_sharpness", Category.TEMPLATE, "sharpness", Cost.parse("4E+10I")));
        items.add(new ShopItem("template_archery", Category.TEMPLATE, "archery", Cost.parse("3E+10W")));
        items.add(new ShopItem("template_efficiency", Category.TEMPLATE, "efficiency", Cost.parse("3E+8I+10W")));
        items.add(new ShopItem("template_maul", Category.TEMPLATE, "maul", Cost.parse("6E+1D+14I")));
        items.add(new ShopItem("template_wind_burst", Category.TEMPLATE, "wind_burst", Cost.parse("5E+1D+10W")));
        items.add(new ShopItem("template_harness", Category.TEMPLATE, "harness", Cost.parse("5E+1D+10W")));
        // Rules §9.6: the Crossbow Template is disabled by default
        items.add(new ShopItem("template_crossbow", Category.TEMPLATE, "crossbow", Cost.parse("4E+10I")));

        // Unique items: modest emerald / diamond prices with legacy wood / coal / iron
        items.add(new ShopItem("teleport_hook", Category.UNIQUE, "teleport_hook", Cost.parse("1D+5I+20W")));
        items.add(new ShopItem("catapult", Category.UNIQUE, "catapult", Cost.parse("5E+15I+10W")));
        items.add(new ShopItem("rapid_crossbow", Category.UNIQUE, "rapid_crossbow", Cost.parse("1D+15I+10W")));
        items.add(new ShopItem("heavy_crossbow", Category.UNIQUE, "heavy_crossbow", Cost.parse("1D+15I+10W")));
        return items;
    }

    /** Prefix for template item ids, avoiding collisions with equipment of the same name (e.g. "crossbow" and "Crossbow Template") */
    public static final String TEMPLATE_ITEM_PREFIX = "template_";

    private final Map<String, ShopItem> items;

    private ShopCatalog(Map<String, ShopItem> items) {
        this.items = Collections.unmodifiableMap(items);
    }

    /**
     * Build the item catalog.
     *
     * @param priceOverride Returns an override price by id (returning null keeps the default)
     * @param crossbow      Whether to enable the Crossbow Template
     */
    public static ShopCatalog build(Function<String, Cost> priceOverride, boolean crossbow) {
        Map<String, ShopItem> map = new LinkedHashMap<>();
        for (ShopItem item : ruleDefaults()) {
            if (item.category() == Category.TEMPLATE && item.payload().equals("crossbow") && !crossbow) {
                continue;
            }
            Cost override = priceOverride == null ? null : priceOverride.apply(item.id());
            map.put(item.id(), override == null ? item : new ShopItem(item.id(), item.category(), item.payload(), override));
        }
        return new ShopCatalog(map);
    }

    /** All items, preserving display order */
    public List<ShopItem> items() {
        return List.copyOf(items.values());
    }

    public Optional<ShopItem> find(String id) {
        return Optional.ofNullable(items.get(id));
    }

    /** Items in a category, preserving display order */
    public List<ShopItem> byCategory(Category category) {
        List<ShopItem> result = new ArrayList<>();
        for (ShopItem item : items.values()) {
            if (item.category() == category) {
                result.add(item);
            }
        }
        return List.copyOf(result);
    }

    /** Find the corresponding item for a template type */
    public Optional<ShopItem> templateItem(TemplateType type) {
        if (type == null) {
            return Optional.empty();
        }
        return find(TEMPLATE_ITEM_PREFIX + type.id()).filter(item -> item.category() == Category.TEMPLATE);
    }
}
