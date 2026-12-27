package top.sparkpixel.hgw.game.rule;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * Crate loot (Rules §7.2) and template shard crafting (Rules §7.3). Pure logic; the random source is passed in by the caller for unit testing.
 */
public final class CrateLoot {

    /** The three crate tiers */
    public enum CrateTier {
        NORMAL,
        RARE,
        CENTER;

        public static CrateTier byId(String raw) {
            if (raw == null) {
                return null;
            }
            String value = raw.trim().toLowerCase(java.util.Locale.ROOT);
            return switch (value) {
                case "normal", "普通", "普通箱" -> NORMAL;
                case "rare", "稀有", "稀有箱" -> RARE;
                case "center", "centre", "中心", "中心箱" -> CENTER;
                default -> null;
            };
        }
    }

    public enum LootKind {
        CURRENCY,
        TEMPLATE,
        UNIQUE,
        /** Vanilla item; id is the Bukkit material name (e.g. COAL, OAK_LOG, GOLDEN_APPLE, DIAMOND_SWORD) */
        ITEM
    }

    /**
     * A single loot entry.
     *
     * @param kind    Kind
     * @param id      Currency name for CURRENCY ({@link Currency#name()}), template id for TEMPLATE, unique item id for UNIQUE, material name for ITEM
     * @param amount  Amount
     */
    public record Loot(LootKind kind, String id, int amount) {
    }

    /**
     * Crate settings.
     *
     * @param centerUniqueChance Probability that the center crate additionally drops a unique item (Rules §11.1 "center crate rare drops")
     * @param enabledTemplates   Pool for the center crate's "full random template" draw (if empty, the rules' 7 templates are used)
     * @param enabledUniques     Unique items that can drop (if empty, no unique items drop)
     */
    public record Settings(double centerUniqueChance, List<TemplateType> enabledTemplates, List<String> enabledUniques) {
        public static Settings defaults() {
            return new Settings(0.10, List.of(), List.of());
        }

        public Settings {
            if (centerUniqueChance < 0) {
                centerUniqueChance = 0;
            }
            if (centerUniqueChance > 1) {
                centerUniqueChance = 1;
            }
            enabledTemplates = enabledTemplates == null ? List.of() : List.copyOf(enabledTemplates);
            enabledUniques = enabledUniques == null ? List.of() : List.copyOf(enabledUniques);
        }
    }

    private CrateLoot() {
    }

    /** The three-tier loot table from Rules §7.2 */
    public static List<Loot> roll(CrateTier tier, Random random, Settings settings) {
        if (tier == null || random == null) {
            return List.of();
        }
        Settings opts = settings == null ? Settings.defaults() : settings;
        List<Loot> loot = new ArrayList<>();
        switch (tier) {
            case NORMAL -> {
                // Core trade resources (wood / coal / iron) plus everyday supplies; each entry becomes its own slot
                loot.add(currency(Currency.WOOD, between(random, 6, 10)));
                loot.add(currency(Currency.COAL, between(random, 6, 10)));
                loot.add(currency(Currency.IRON, between(random, 3, 6)));
                loot.add(currency(Currency.EMERALD, between(random, 2, 4)));
                loot.add(item("COOKED_BEEF", between(random, 4, 8)));
                loot.add(item("BREAD", between(random, 4, 8)));
                loot.add(item("TORCH", between(random, 8, 16)));
                loot.add(item("ARROW", between(random, 8, 16)));
                loot.add(item("COPPER_INGOT", between(random, 3, 6)));
                loot.add(item("GOLD_INGOT", between(random, 2, 4)));
                loot.add(item("BAKED_POTATO", between(random, 4, 8)));
                loot.add(item("STICK", between(random, 8, 16)));
                loot.add(item("LEATHER", between(random, 2, 5)));
                if (random.nextInt(100) < 40) {
                    loot.add(currency(Currency.DIAMOND, 1));
                }
                if (random.nextInt(100) < 25) {
                    loot.add(currency(Currency.WIND_CHARGE, between(random, 1, 2)));
                }
                if (random.nextInt(100) < 20) {
                    loot.add(item("GOLDEN_APPLE", 1));
                }
                if (random.nextInt(100) < 10) {
                    loot.add(item("DIAMOND_SWORD", 1));
                }
            }
            case RARE -> {
                loot.add(currency(Currency.WOOD, between(random, 10, 16)));
                loot.add(currency(Currency.COAL, between(random, 10, 16)));
                loot.add(currency(Currency.IRON, between(random, 6, 10)));
                loot.add(currency(Currency.EMERALD, between(random, 4, 8)));
                loot.add(item("GOLD_INGOT", between(random, 4, 8)));
                loot.add(item("COPPER_INGOT", between(random, 6, 12)));
                loot.add(item("REDSTONE", between(random, 8, 16)));
                loot.add(item("LAPIS_LAZULI", between(random, 6, 12)));
                loot.add(item("QUARTZ", between(random, 4, 8)));
                loot.add(item("COOKED_BEEF", between(random, 8, 12)));
                loot.add(item("BREAD", between(random, 4, 8)));
                loot.add(item("TORCH", between(random, 12, 24)));
                loot.add(item("ARROW", between(random, 12, 24)));
                loot.add(item("GOLDEN_APPLE", 1));
                if (random.nextInt(100) < 60) {
                    loot.add(currency(Currency.DIAMOND, between(random, 1, 2)));
                }
                if (random.nextInt(100) < 35) {
                    loot.add(currency(Currency.WIND_CHARGE, between(random, 1, 2)));
                }
                if (random.nextInt(100) < 25) {
                    loot.add(currency(Currency.HEAVY_CORE, 1));
                }
                if (random.nextInt(100) < 20) {
                    loot.add(currency(Currency.TEMPLATE_SHARD, 1));
                }
                if (random.nextInt(100) < 30) {
                    loot.add(item("DIAMOND_SWORD", 1));
                }
                if (random.nextInt(100) < 20) {
                    loot.add(item("DIAMOND_PICKAXE", 1));
                }
            }
            case CENTER -> {
                loot.add(currency(Currency.WOOD, between(random, 16, 24)));
                loot.add(currency(Currency.COAL, between(random, 16, 24)));
                loot.add(currency(Currency.IRON, between(random, 10, 16)));
                loot.add(currency(Currency.EMERALD, between(random, 6, 10)));
                loot.add(currency(Currency.DIAMOND, 2));
                loot.add(currency(Currency.WIND_CHARGE, between(random, 2, 3)));
                loot.add(currency(Currency.HEAVY_CORE, 1));
                loot.add(item("GOLD_BLOCK", between(random, 1, 2)));
                loot.add(item("GOLD_INGOT", between(random, 8, 12)));
                loot.add(item("GOLDEN_APPLE", 2));
                loot.add(item("DIAMOND_SWORD", 1));
                loot.add(item("ENCHANTED_GOLDEN_APPLE", 1));
                loot.add(item("COOKED_BEEF", between(random, 8, 12)));
                if (random.nextInt(100) < 50) {
                    loot.add(currency(Currency.TEMPLATE_SHARD, 1));
                }
                if (random.nextInt(100) < 20) {
                    List<TemplateType> pool = opts.enabledTemplates().isEmpty() ? ruleTemplates() : opts.enabledTemplates();
                    loot.add(new Loot(LootKind.TEMPLATE, pool.get(random.nextInt(pool.size())).id(), 1));
                }
                // Center crate rare drop of a unique item
                if (!opts.enabledUniques().isEmpty() && random.nextDouble() < opts.centerUniqueChance()) {
                    loot.add(new Loot(LootKind.UNIQUE, opts.enabledUniques().get(random.nextInt(opts.enabledUniques().size())), 1));
                }
            }
        }
        return loot;
    }

    /** Draw pool for Rules §7.2 "full random template": the 7 templates from the rules body */
    public static List<TemplateType> ruleTemplates() {
        List<TemplateType> pool = new ArrayList<>();
        for (TemplateType type : TemplateType.values()) {
            if (type.isRuleTemplate()) {
                pool.add(type);
            }
        }
        return pool;
    }

    /** Rules §7.3: 3 template shards craft 1 random basic template (protection / sharpness / archery / efficiency) */
    public static final int SHARDS_PER_TEMPLATE = 3;

    public static List<TemplateType> shardPool() {
        List<TemplateType> pool = new ArrayList<>();
        for (TemplateType type : TemplateType.values()) {
            if (type.isShardCraftable()) {
                pool.add(type);
            }
        }
        return pool;
    }

    /** The template drawn when crafting from shards */
    public static TemplateType rollShardTemplate(Random random) {
        List<TemplateType> pool = shardPool();
        return pool.get(random.nextInt(pool.size()));
    }

    private static Loot currency(Currency currency, int amount) {
        return new Loot(LootKind.CURRENCY, currency.name(), amount);
    }

    private static Loot item(String material, int amount) {
        return new Loot(LootKind.ITEM, material, amount);
    }

    private static int between(Random random, int min, int max) {
        return min + random.nextInt(max - min + 1);
    }
}
