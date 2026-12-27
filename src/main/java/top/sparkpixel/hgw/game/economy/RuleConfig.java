package top.sparkpixel.hgw.game.economy;

import org.bukkit.Material;
import top.sparkpixel.hgw.HappyGhastWar;
import top.sparkpixel.hgw.game.rule.Cost;
import top.sparkpixel.hgw.game.rule.CrateLoot;
import top.sparkpixel.hgw.game.rule.Currency;
import top.sparkpixel.hgw.game.rule.DropRules;
import top.sparkpixel.hgw.game.rule.ResourceTable;
import top.sparkpixel.hgw.game.rule.ShopCatalog;
import top.sparkpixel.hgw.game.rule.TemplateLimits;
import top.sparkpixel.hgw.game.rule.TemplateType;
import top.sparkpixel.hgw.game.rule.UniqueItem;
import top.sparkpixel.hgw.game.rule.UpgradeRoutes;

import java.util.EnumMap;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * All configurable options of the rules system (the economy / shop / crates / unique-items / resources / build / join / game sections of config.yml).
 * <p>
 * This class only does "read config + validate + convert to plain logic objects"; it contains no gameplay. Invalid entries fall back to the rule defaults with a warning in the log,
 * and never cause plugin startup to fail. {@code /gw admin reload} re-reads them.
 */
public final class RuleConfig {

    /** Per-team starting supplies (Rules §6.3: 1 shared supply crate key or 1 random basic template shard) */
    public enum TeamStarter {
        KEY,
        SHARD,
        NONE;

        public static TeamStarter of(String raw) {
            if (raw == null) {
                return KEY;
            }
            return switch (raw.trim().toUpperCase(Locale.ROOT)) {
                case "SHARD" -> SHARD;
                case "NONE", "OFF" -> NONE;
                default -> KEY;
            };
        }
    }

    /** Behavior when joining the arena during an ongoing match (Audit H-33) */
    public enum MidgameJoin {
        /** Teleport to the waiting point and wait for the next match (legacy behavior) */
        WAIT,
        /** Spectate in spectator mode (Rules 2.2) */
        SPECTATE,
        /** Deny the join */
        DENY;

        public static MidgameJoin of(String raw) {
            if (raw == null) {
                return WAIT;
            }
            return switch (raw.trim().toUpperCase(Locale.ROOT)) {
                case "SPECTATE" -> SPECTATE;
                case "DENY" -> DENY;
                default -> WAIT;
            };
        }
    }

    private final HappyGhastWar plugin;

    private ShopCatalog shop = ShopCatalog.build(null, false);
    private TemplateLimits templateLimits = TemplateLimits.defaults();
    private UpgradeRoutes.Options forgeOptions = UpgradeRoutes.Options.defaults();
    private boolean crossbowTemplate;
    private boolean legacyExtras;
    private Map<String, Cost> extraPrices = Map.of();

    private CrateLoot.Settings crateSettings = CrateLoot.Settings.defaults();
    private int crateRefreshSeconds = 90;
    private String crateDefaultTier = CrateLoot.CrateTier.NORMAL.name();

    private DropRules.Settings dropSettings = DropRules.Settings.defaults();
    private Map<Currency, Integer> carryLimits = Map.of();
    private boolean netherite = true;
    private TeamStarter teamStarter = TeamStarter.KEY;

    private boolean uniqueItemsEnabled = true;
    private Set<UniqueItem> enabledUniques = EnumSet.allOf(UniqueItem.class);
    private Map<UniqueItem, Integer> uniqueCooldowns = defaultCooldowns();
    private int uniqueCarryLimit = 1;
    private double uniqueKillRewardChance = 0.05;
    private double killShardChance = 0.15;

    private ResourceTable resources = ResourceTable.defaults();
    private boolean respawnOutsideCircle;

    private int ghastSpawnProtectionRadius = 3;
    private int spawnGuardRadius = 5;
    private boolean clearOutsideAfterShrink = true;
    private int outsideGraceSeconds = 30;
    private Set<Material> bannedBlocks = defaultBannedBlocks();
    private Set<Material> destructibleWhitelist = defaultWhitelist();
    private int maxEntitiesPerChunk = 40;

    private MidgameJoin midgameJoin = MidgameJoin.DENY;
    private boolean ghastDeathServerBroadcast = true;
    private boolean ghastSkillsEnabled = true;
    private boolean ghastAttackSkills = true;
    private Cost nitroBoostPrice = Cost.parse("3E");
    private int nitroBoostDurationSeconds = 10;
    private int nitroBoostCooldownSeconds = 30;
    private double nitroBoostSpeedMultiplier = 1.8;
    private int respawnDelaySeconds = 3;

    public RuleConfig(HappyGhastWar plugin) {
        this.plugin = plugin;
    }

    public synchronized void reload() {
        var config = plugin.getConfig();

        // ---- economy (Rules §6, §13.1; see §9 for the upgrade options)
        this.netherite = config.getBoolean("economy.netherite", true);
        String bowSecondary = config.getString("economy.bow-secondary", UpgradeRoutes.Options.BOW_INFINITY);
        int efficiencyMax = clamp(config.getInt("economy.efficiency-max-tier", 7), 1, 7);
        this.forgeOptions = new UpgradeRoutes.Options(netherite, bowSecondary, efficiencyMax);
        this.teamStarter = TeamStarter.of(config.getString("economy.team-starter", "KEY"));
        this.dropSettings = new DropRules.Settings(
                config.getDouble("economy.death-drops.resource-rate", 0.5),
                config.getDouble("economy.death-drops.shard-rate", 0.5),
                Math.max(0, config.getInt("economy.death-drops.normal-equipment", 1)));
        Map<Currency, Integer> limits = new EnumMap<>(Currency.class);
        var carrySection = config.getConfigurationSection("economy.carry-limits");
        for (Currency currency : Currency.values()) {
            int limit = carrySection == null ? 0 : Math.max(0, carrySection.getInt(currency.key(), 0));
            if (limit > 0) {
                limits.put(currency, limit);
            }
        }
        this.carryLimits = Map.copyOf(limits);

        // ---- unique-items (must be read before crates: the center crate's drop pool depends on the toggle)
        this.uniqueItemsEnabled = config.getBoolean("unique-items.enabled", true);
        Set<UniqueItem> uniques = EnumSet.noneOf(UniqueItem.class);
        Map<UniqueItem, Integer> cooldowns = new EnumMap<>(UniqueItem.class);
        for (UniqueItem item : UniqueItem.values()) {
            // Legacy items outside the rules (core cannon) are disabled by default; rule items are enabled by default
            if (config.getBoolean("unique-items.items." + item.id() + ".enabled", !item.isLegacy())) {
                uniques.add(item);
            }
            cooldowns.put(item, Math.max(0, config.getInt("unique-items.items." + item.id() + ".cooldown-seconds",
                    defaultCooldown(item))));
        }
        this.enabledUniques = uniques;
        this.uniqueCooldowns = cooldowns;
        this.uniqueCarryLimit = Math.max(1, config.getInt("unique-items.carry-limit", 1));
        this.uniqueKillRewardChance = clamp01(config.getDouble("unique-items.kill-reward-chance", 0.05));
        this.killShardChance = clamp01(config.getDouble("economy.kill-shard-chance", 0.15));

        // ---- shop (Rules §7.1, §8.5, §16 settemplateprice / setuplimit)
        this.crossbowTemplate = config.getBoolean("shop.crossbow-template", false);
        this.legacyExtras = config.getBoolean("shop.legacy-extras", false);
        Map<String, Cost> overrides = new LinkedHashMap<>();
        var prices = config.getConfigurationSection("shop.prices");
        if (prices != null) {
            for (String id : prices.getKeys(false)) {
                Cost cost = parseCost("shop.prices." + id, prices.getString(id));
                if (cost != null) {
                    overrides.put(id, cost);
                }
            }
        }
        var templatePrices = config.getConfigurationSection("shop.template-prices");
        if (templatePrices != null) {
            for (String id : templatePrices.getKeys(false)) {
                TemplateType type = TemplateType.byId(id);
                if (type == null) {
                    warn("shop.template-prices." + id + ": unknown template id, ignored");
                    continue;
                }
                Cost cost = parseCost("shop.template-prices." + id, templatePrices.getString(id));
                if (cost != null) {
                    overrides.put(ShopCatalog.TEMPLATE_ITEM_PREFIX + type.id(), cost);
                }
            }
        }
        this.shop = ShopCatalog.build(overrides::get, crossbowTemplate);

        Map<TemplateType, Integer> limitsByType = new EnumMap<>(TemplateType.class);
        var limitSection = config.getConfigurationSection("shop.template-limits");
        for (TemplateType type : TemplateType.values()) {
            if (limitSection != null && limitSection.isInt(type.id())) {
                limitsByType.put(type, limitSection.getInt(type.id()));
            }
        }
        this.templateLimits = new TemplateLimits(limitsByType);

        Map<String, Cost> extras = new LinkedHashMap<>();
        var extraSection = config.getConfigurationSection("shop.extra-prices");
        if (extraSection != null) {
            for (String id : extraSection.getKeys(false)) {
                Cost cost = parseCost("shop.extra-prices." + id, extraSection.getString(id));
                if (cost != null) {
                    extras.put(id, cost);
                }
            }
        }
        this.extraPrices = Map.copyOf(extras);

        // ---- crates (Rules §7.2; §11.1 center crate rare drops)
        List<TemplateType> enabledTemplates = shop.byCategory(ShopCatalog.Category.TEMPLATE).stream()
                .map(item -> TemplateType.byId(item.payload()))
                .filter(type -> type != null && type.isRuleTemplate())
                .toList();
        List<String> enabledUniqueIds = UniqueItem.ruleItems().stream()
                .filter(this::isUniqueEnabled)
                .map(UniqueItem::id)
                .toList();
        this.crateSettings = new CrateLoot.Settings(
                clamp01(config.getDouble("crates.center-unique-chance", 0.10)),
                enabledTemplates,
                enabledUniqueIds);
        this.crateRefreshSeconds = Math.max(0, config.getInt("crates.refresh-seconds", 90));
        CrateLoot.CrateTier tier = CrateLoot.CrateTier.byId(config.getString("crates.default-tier", "NORMAL"));
        this.crateDefaultTier = (tier == null ? CrateLoot.CrateTier.NORMAL : tier).name();

        // ---- resources (Rules §6.2 respawn speed; §4.2 no additional ore respawning)
        Map<String, String> resourceOverrides = new LinkedHashMap<>();
        var resourcesSection = config.getConfigurationSection("resources.overrides");
        if (resourcesSection != null) {
            for (String block : resourcesSection.getKeys(false)) {
                resourceOverrides.put(block, resourcesSection.getString(block, ""));
            }
        }
        this.resources = ResourceTable.withOverrides(resourceOverrides, ResourceTable.RESPAWN_DEFAULT);
        this.respawnOutsideCircle = config.getBoolean("resources.respawn-outside-circle", false);

        // ---- build (Rules §12)
        this.ghastSpawnProtectionRadius = Math.max(0, config.getInt("build.ghast-spawn-protection-radius", 3));
        this.spawnGuardRadius = Math.max(0, config.getInt("build.spawn-guard-radius", 5));
        this.clearOutsideAfterShrink = config.getBoolean("build.clear-outside-after-shrink", true);
        this.outsideGraceSeconds = Math.max(0, config.getInt("build.outside-grace-seconds", 30));
        this.bannedBlocks = materials("build.banned-blocks", defaultBannedBlocks());
        this.destructibleWhitelist = materials("build.destructible-whitelist", defaultWhitelist());
        this.maxEntitiesPerChunk = Math.max(0, config.getInt("build.max-entities-per-chunk", 40));

        // ---- join / game
        this.midgameJoin = MidgameJoin.of(config.getString("join.midgame", "DENY"));
        this.ghastDeathServerBroadcast = !"ARENA".equalsIgnoreCase(config.getString("game.ghast-death-broadcast", "SERVER"));
        this.respawnDelaySeconds = Math.max(0, config.getInt("game.respawn-delay-seconds", 3));

        // ---- ghast skills (Rules 10.2: the harness only enhances mobility; fireballs / explosions are legacy gameplay outside the rules and keep the old behavior by default)
        this.ghastSkillsEnabled = config.getBoolean("ghast.skills.enabled", true);
        this.ghastAttackSkills = config.getBoolean("ghast.skills.attack-skills", true);
        Cost nitroPrice = parseCost("ghast.nitro-boost.price", config.getString("ghast.nitro-boost.price", "3E"));
        this.nitroBoostPrice = nitroPrice == null ? Cost.parse("3E") : nitroPrice;
        this.nitroBoostDurationSeconds = Math.max(1, config.getInt("ghast.nitro-boost.duration-seconds", 10));
        this.nitroBoostCooldownSeconds = Math.max(0, config.getInt("ghast.nitro-boost.cooldown-seconds", 30));
        this.nitroBoostSpeedMultiplier = Math.max(1.0, config.getDouble("ghast.nitro-boost.speed-multiplier", 1.8));
    }

    private Cost parseCost(String path, String raw) {
        if (raw == null) {
            return null;
        }
        try {
            Cost cost = Cost.parse(raw);
            if (cost.isEmpty()) {
                warn(path + ": empty cost, ignored");
                return null;
            }
            return cost;
        } catch (IllegalArgumentException e) {
            warn(path + ": " + e.getMessage() + " (using the rule default)");
            return null;
        }
    }

    private Set<Material> materials(String path, Set<Material> fallback) {
        List<String> names = plugin.getConfig().getStringList(path);
        if (names == null || names.isEmpty()) {
            return fallback;
        }
        Set<Material> result = EnumSet.noneOf(Material.class);
        for (String name : names) {
            Material material = Material.matchMaterial(name);
            if (material == null) {
                warn(path + ": unknown material " + name + ", ignored");
            } else {
                result.add(material);
            }
        }
        return result;
    }

    private void warn(String message) {
        plugin.getLogger().warning("[rules] " + message);
    }

    private static int clamp(int value, int min, int max) {
        return Math.max(min, Math.min(max, value));
    }

    private static double clamp01(double value) {
        return Math.max(0, Math.min(1, value));
    }

    /** Cooldowns from Rules §11: catapult 20s, teleport hook 15s; heavy crossbow keeps the legacy 4s */
    public static int defaultCooldown(UniqueItem item) {
        return switch (item) {
            case CATAPULT -> 20;
            case TELEPORT_HOOK -> 15;
            case HEAVY_CROSSBOW -> 4;
            default -> 0;
        };
    }

    private static Map<UniqueItem, Integer> defaultCooldowns() {
        Map<UniqueItem, Integer> map = new EnumMap<>(UniqueItem.class);
        for (UniqueItem item : UniqueItem.values()) {
            map.put(item, defaultCooldown(item));
        }
        return map;
    }

    /** Lag-prevention blacklist (Rules §12: redstone, high-frequency pistons, infinite entities). Admins can replace it wholesale in build.banned-blocks */
    public static Set<Material> defaultBannedBlocks() {
        Set<Material> banned = EnumSet.noneOf(Material.class);
        for (Material material : Material.values()) {
            String name = material.name();
            if (name.startsWith("LEGACY_")) {
                continue;
            }
            boolean redstone = name.startsWith("REDSTONE_") || name.equals("REDSTONE")
                    || name.equals("SCULK_SENSOR") || name.equals("CALIBRATED_SCULK_SENSOR")
                    || name.equals("REPEATER") || name.equals("COMPARATOR") || name.equals("OBSERVER")
                    || name.equals("TARGET") || name.equals("DAYLIGHT_DETECTOR") || name.equals("LEVER")
                    || name.equals("TRIPWIRE") || name.equals("TRIPWIRE_HOOK") || name.endsWith("_BUTTON")
                    || name.endsWith("_PRESSURE_PLATE") || name.equals("PISTON") || name.equals("STICKY_PISTON")
                    || name.equals("PISTON_HEAD") || name.equals("MOVING_PISTON");
            boolean machine = name.equals("HOPPER") || name.equals("DISPENSER") || name.equals("DROPPER")
                    || name.equals("CRAFTER") || name.equals("LECTERN") || name.equals("NOTE_BLOCK")
                    || name.equals("JUKEBOX") || name.equals("LIGHTNING_ROD");
            boolean entitySpam = name.equals("TNT") || name.endsWith("_MINECART") || name.endsWith("_RAIL")
                    || name.equals("SPAWNER") || name.equals("TRIAL_SPAWNER");
            boolean destructive = name.contains("COMMAND_BLOCK") || name.equals("BEACON")
                    || name.equals("RESPAWN_ANCHOR") || name.equals("END_GATEWAY")
                    || (name.startsWith("IRON_") && name.endsWith("_DOOR"));
            if (redstone || machine || entitySpam || destructive) {
                banned.add(material);
            }
        }
        return banned;
    }

    /** Whitelist of destructible map blocks (Rules §12 "destructible block whitelist"): common bridging / cover materials */
    public static Set<Material> defaultWhitelist() {
        Set<Material> list = EnumSet.noneOf(Material.class);
        for (Material material : Material.values()) {
            String name = material.name();
            if (name.startsWith("LEGACY_") || !material.isBlock()) {
                continue;
            }
            boolean soft = name.endsWith("_WOOL") || name.endsWith("_PLANKS") || name.equals("GLASS")
                    || name.endsWith("_STAINED_GLASS") || name.equals("GLASS_PANE")
                    || name.endsWith("_STAINED_GLASS_PANE") || name.equals("TINTED_GLASS")
                    || name.endsWith("_FENCE") || name.endsWith("_FENCE_GATE") || name.endsWith("_DOOR")
                    || name.endsWith("_TRAPDOOR") || name.equals("LADDER") || name.equals("SCAFFOLDING")
                    || name.endsWith("_STAIRS") || name.endsWith("_SLAB");
            boolean ground = name.equals("COBBLESTONE") || name.equals("MOSSY_COBBLESTONE")
                    || name.equals("STONE_BRICKS") || name.equals("CRACKED_STONE_BRICKS")
                    || name.equals("MOSSY_STONE_BRICKS") || name.equals("SMOOTH_STONE") || name.equals("DIRT")
                    || name.equals("GRASS_BLOCK") || name.equals("SAND") || name.equals("GRAVEL")
                    || name.equals("SNOW_BLOCK") || name.endsWith("_CONCRETE_POWDER") || name.endsWith("_LEAVES");
            if (soft || ground) {
                list.add(material);
            }
        }
        return list;
    }

    // ---------------------------------------------------------------- accessors

    public ShopCatalog shop() {
        return shop;
    }

    public TemplateLimits templateLimits() {
        return templateLimits;
    }

    public UpgradeRoutes.Options forgeOptions() {
        return forgeOptions;
    }

    public boolean isCrossbowTemplate() {
        return crossbowTemplate;
    }

    public boolean isLegacyExtras() {
        return legacyExtras;
    }

    public Map<String, Cost> extraPrices() {
        return extraPrices;
    }

    public CrateLoot.Settings crateSettings() {
        return crateSettings;
    }

    public int crateRefreshSeconds() {
        return crateRefreshSeconds;
    }

    public String crateDefaultTier() {
        return crateDefaultTier;
    }

    public DropRules.Settings dropSettings() {
        return dropSettings;
    }

    /** Per-player carry limit (0 = unlimited); Rules §7.2 "must not be brought back to spawn and stockpiled infinitely" */
    public int carryLimit(Currency currency) {
        return currency == null ? 0 : carryLimits.getOrDefault(currency, 0);
    }

    public boolean isNetherite() {
        return netherite;
    }

    public TeamStarter teamStarter() {
        return teamStarter;
    }

    public boolean isUniqueItemsEnabled() {
        return uniqueItemsEnabled;
    }

    public boolean isUniqueEnabled(UniqueItem item) {
        return uniqueItemsEnabled && item != null && enabledUniques.contains(item);
    }

    public int uniqueCooldownSeconds(UniqueItem item) {
        return uniqueCooldowns.getOrDefault(item, 0);
    }

    public int uniqueCarryLimit() {
        return uniqueCarryLimit;
    }

    public double uniqueKillRewardChance() {
        return uniqueKillRewardChance;
    }

    /** Probability of receiving a template shard from a kill reward (Rules 6.1 "template shard: kill reward"; the rules give no value, default 0.15, configurable) */
    public double killShardChance() {
        return killShardChance;
    }

    public ResourceTable resources() {
        return resources;
    }

    public boolean isRespawnOutsideCircle() {
        return respawnOutsideCircle;
    }

    public int ghastSpawnProtectionRadius() {
        return ghastSpawnProtectionRadius;
    }

    public int spawnGuardRadius() {
        return spawnGuardRadius;
    }

    public boolean isClearOutsideAfterShrink() {
        return clearOutsideAfterShrink;
    }

    public int outsideGraceSeconds() {
        return outsideGraceSeconds;
    }

    public Set<Material> bannedBlocks() {
        return bannedBlocks;
    }

    public Set<Material> destructibleWhitelist() {
        return destructibleWhitelist;
    }

    public int maxEntitiesPerChunk() {
        return maxEntitiesPerChunk;
    }

    public MidgameJoin midgameJoin() {
        return midgameJoin;
    }

    public boolean isGhastDeathServerBroadcast() {
        return ghastDeathServerBroadcast;
    }

    public int respawnDelaySeconds() {
        return respawnDelaySeconds;
    }

    /** Whether ghasts still have skills (when false, riding triggers no skills) */
    public boolean isGhastSkillsEnabled() {
        return ghastSkillsEnabled;
    }

    /** Whether to keep fireball bursts / explosion blasts (when false, only the speed boost and shield remain) */
    public boolean isGhastAttackSkills() {
        return ghastAttackSkills;
    }

    /** Nitro Boost price (purchased from the ghast shop) */
    public Cost nitroBoostPrice() {
        return nitroBoostPrice;
    }

    /** Nitro Boost duration in seconds (time limit of one activation) */
    public int nitroBoostDurationSeconds() {
        return nitroBoostDurationSeconds;
    }

    /** Nitro Boost cooldown in seconds after an activation ends */
    public int nitroBoostCooldownSeconds() {
        return nitroBoostCooldownSeconds;
    }

    /** Nitro Boost movement speed multiplier */
    public double nitroBoostSpeedMultiplier() {
        return nitroBoostSpeedMultiplier;
    }
}
