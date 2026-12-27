package top.sparkpixel.hgw.game.item;

import net.kyori.adventure.text.Component;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.Plugin;
import top.sparkpixel.hgw.game.rule.TemplateType;
import top.sparkpixel.hgw.game.rule.UniqueItem;
import top.sparkpixel.hgw.game.rule.UpgradeRoutes;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * Unified tagging and identification of special in-match items (Rules §7–§11).
 * <p>
 * Templates, template shards, unique items, equipment with a bound upgrade route, and crate keys are all identified
 * via persistent data on the item, no longer relying on the display name (audit H-39: renaming or changing language does not break functionality).
 * <p>
 * List of tags (namespace {@code hgw}):
 * <ul>
 *   <li>{@code kind}: {@code template} / {@code shard} / {@code unique} / {@code crate_key}</li>
 *   <li>{@code template}: template id; {@code unique}: unique item id</li>
 *   <li>{@code route} / {@code tier}: bound primary upgrade route and current stage</li>
 *   <li>{@code line_<route>}: current stage of each mace line</li>
 *   <li>{@code owner}: UUID of the player who first applied the template (for record only)</li>
 * </ul>
 */
public final class HgwItems {

    public static final String KIND = "kind";
    public static final String KIND_TEMPLATE = "template";
    public static final String KIND_SHARD = "shard";
    public static final String KIND_UNIQUE = "unique";
    public static final String KIND_CRATE_KEY = "crate_key";

    public static final String TEMPLATE = "template";
    public static final String UNIQUE = "unique";
    public static final String ROUTE = "route";
    public static final String TIER = "tier";
    public static final String LINE_PREFIX = "line_";
    public static final String OWNER = "owner";

    private static Plugin plugin;

    private HgwItems() {
    }

    public static void init(Plugin owner) {
        plugin = owner;
    }

    public static NamespacedKey key(String name) {
        return new NamespacedKey(plugin, name);
    }

    private static String getString(ItemStack item, String name) {
        ItemMeta meta = meta(item);
        return meta == null ? null : meta.getPersistentDataContainer().get(key(name), PersistentDataType.STRING);
    }

    private static Integer getInt(ItemStack item, String name) {
        ItemMeta meta = meta(item);
        return meta == null ? null : meta.getPersistentDataContainer().get(key(name), PersistentDataType.INTEGER);
    }

    private static ItemMeta meta(ItemStack item) {
        return item == null || item.getType().isAir() ? null : item.getItemMeta();
    }

    private static void putString(ItemStack item, String name, String value) {
        item.editMeta(meta -> meta.getPersistentDataContainer().set(key(name), PersistentDataType.STRING, value));
    }

    private static void putInt(ItemStack item, String name, int value) {
        item.editMeta(meta -> meta.getPersistentDataContainer().set(key(name), PersistentDataType.INTEGER, value));
    }

    // ---------------------------------------------------------------- Appearance

    /** Set the Adventure display name and lore (does not go through legacy color codes) */
    public static void name(ItemStack item, Component displayName, List<Component> lore) {
        item.editMeta(meta -> {
            meta.displayName(displayName);
            if (lore != null) {
                meta.lore(lore);
            }
        });
    }

    // ---------------------------------------------------------------- Templates

    public static ItemStack template(TemplateType type, Component displayName, List<Component> lore) {
        if (type == null) {
            return new ItemStack(Material.PAPER);
        }
        Material material = Material.matchMaterial(type.material());
        if (material == null || material.isAir()) {
            // Should not happen in theory: material names have been verified against 1.21.11. Keep a visible fallback to avoid handing out an empty item
            material = Material.PAPER;
        }
        ItemStack item = new ItemStack(material);
        putString(item, KIND, KIND_TEMPLATE);
        putString(item, TEMPLATE, type.id());
        name(item, displayName, lore);
        return item;
    }

    public static TemplateType templateType(ItemStack item) {
        if (item == null || !KIND_TEMPLATE.equals(getString(item, KIND))) {
            return null;
        }
        return TemplateType.byId(getString(item, TEMPLATE));
    }

    // ---------------------------------------------------------------- Template shards

    public static ItemStack shard(int amount, Component displayName, List<Component> lore) {
        ItemStack item = new ItemStack(Material.AMETHYST_SHARD, Math.max(1, amount));
        putString(item, KIND, KIND_SHARD);
        name(item, displayName, lore);
        return item;
    }

    public static boolean isShard(ItemStack item) {
        return item != null && KIND_SHARD.equals(getString(item, KIND));
    }

    // ---------------------------------------------------------------- Unique items

    public static ItemStack unique(UniqueItem type, Component displayName, List<Component> lore) {
        ItemStack item = new ItemStack(Material.matchMaterial(type.material()));
        putString(item, KIND, KIND_UNIQUE);
        putString(item, UNIQUE, type.id());
        name(item, displayName, lore);
        return item;
    }

    public static UniqueItem unique(ItemStack item) {
        if (item == null || !KIND_UNIQUE.equals(getString(item, KIND))) {
            return null;
        }
        return UniqueItem.byId(getString(item, UNIQUE));
    }

    // ---------------------------------------------------------------- Crate keys

    public static ItemStack crateKey(Component displayName, List<Component> lore) {
        ItemStack item = new ItemStack(Material.TRIAL_KEY);
        putString(item, KIND, KIND_CRATE_KEY);
        name(item, displayName, lore);
        return item;
    }

    public static boolean isCrateKey(ItemStack item) {
        return item != null && KIND_CRATE_KEY.equals(getString(item, KIND));
    }

    // ---------------------------------------------------------------- Bound equipment

    public static boolean isBound(ItemStack item) {
        return route(item) != null;
    }

    /** Primary upgrade route id; returns null if unbound */
    public static String route(ItemStack item) {
        return getString(item, ROUTE);
    }

    public static UpgradeRoutes.Route routeEnum(ItemStack item) {
        return UpgradeRoutes.Route.byId(route(item));
    }

    public static int tier(ItemStack item) {
        Integer tier = getInt(item, TIER);
        return tier == null ? 0 : tier;
    }

    /** Current stage of one mace line (0 = not started) */
    public static int lineTier(ItemStack item, UpgradeRoutes.Route line) {
        Integer tier = getInt(item, LINE_PREFIX + line.id());
        return tier == null ? 0 : tier;
    }

    public static String owner(ItemStack item) {
        return getString(item, OWNER);
    }

    public static boolean isOwnedBy(ItemStack item, UUID player) {
        return player != null && player.toString().equals(owner(item));
    }

    /**
     * Write (or advance) the binding state.
     *
     * @param mainRoute primary route; for the mace it is {@code MAUL_UNLOCK} (unlock) or {@code MAUL_WIND_UNLOCK} (wind burst unlock); pass null when advancing a single line
     * @param newTier   new stage of the primary route; pass -1 to leave unchanged
     * @param line      the mace line advanced this time; pass null for non-mace lines
     * @param lineTier  new stage of that line
     * @param binder    player applying the template for the first time; pass null on subsequent upgrades to keep the original record
     */
    public static void bind(ItemStack item, UpgradeRoutes.Route mainRoute, int newTier,
                            UpgradeRoutes.Route line, int lineTier, UUID binder) {
        if (binder != null) {
            putString(item, OWNER, binder.toString());
        }
        if (mainRoute != null) {
            putString(item, ROUTE, mainRoute.id());
        }
        if (newTier >= 0) {
            putInt(item, TIER, newTier);
        }
        if (line != null) {
            putInt(item, LINE_PREFIX + line.id(), lineTier);
        }
    }

    /** Whether the mace has unlocked its upgrade tree (rule §9.5) */
    public static boolean isMaceUnlocked(ItemStack item) {
        return UpgradeRoutes.Route.MAUL_UNLOCK == routeEnum(item) && tier(item) >= 1;
    }

    /** Whether the mace has bound the wind burst template (see rule §9.5) */
    public static boolean isWindBurstUnlocked(ItemStack item) {
        return getInt(item, "wind_unlock") != null;
    }

    public static void markWindBurstUnlocked(ItemStack item) {
        putInt(item, "wind_unlock", 1);
    }

    // ---------------------------------------------------------------- Enchantments

    private static final java.util.Map<String, Enchantment> ENCHANTS = Map.ofEntries(
            Map.entry("protection", Enchantment.PROTECTION),
            Map.entry("sharpness", Enchantment.SHARPNESS),
            Map.entry("power", Enchantment.POWER),
            Map.entry("infinity", Enchantment.INFINITY),
            Map.entry("unbreaking", Enchantment.UNBREAKING),
            Map.entry("efficiency", Enchantment.EFFICIENCY),
            Map.entry("quick_charge", Enchantment.QUICK_CHARGE),
            Map.entry("piercing", Enchantment.PIERCING),
            Map.entry("density", Enchantment.DENSITY),
            Map.entry("breach", Enchantment.BREACH),
            Map.entry("wind_burst", Enchantment.WIND_BURST));

    /** Enchantment id from the rule table → vanilla enchantment constant */
    public static Enchantment enchantment(String id) {
        return id == null ? null : ENCHANTS.get(id.toLowerCase(Locale.ROOT));
    }

    /** Write the route step's resulting enchantments onto the item (writes the final level, even above the vanilla limit) */
    public static void applyEnchants(ItemStack item, List<UpgradeRoutes.Enchant> enchants) {
        item.editMeta(meta -> {
            PersistentDataContainer pdc = meta.getPersistentDataContainer();
            for (UpgradeRoutes.Enchant enchant : enchants) {
                Enchantment constant = enchantment(enchant.id());
                if (constant == null) {
                    continue;
                }
                meta.addEnchant(constant, enchant.level(), true);
                // Record the enchantments written by this route so later steps overwrite only these and leave other player-applied enchantments untouched
                pdc.set(key("ench_" + enchant.id()), PersistentDataType.INTEGER, enchant.level());
            }
        });
    }

    /** Whether the item carries the specified PDC string tag */
    public static boolean hasFlag(ItemStack item, String name, String value) {
        return value != null && value.equals(getString(item, name));
    }
}
