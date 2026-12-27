package top.sparkpixel.hgw.game.rule;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Resource block table: which block yields what when mined and how long it takes to respawn (Rules §1 "Mining map resources", §6.2).
 * Pure data; blocks and drops are represented by vanilla material names.
 * <p>
 * The rules only specify relative respawn speeds (emerald fast, diamond medium, heavy core slow); the concrete seconds are configurable defaults.
 * Heavy core and wind charge have no corresponding vanilla ore, so {@code ANCIENT_DEBRIS} and {@code AMETHYST_BLOCK} are used as mining nodes by default and can be changed by admins.
 */
public final class ResourceTable {

    /**
     * @param block          Block material name
     * @param drop           Drop material name
     * @param amount         Amount produced each time
     * @param respawnSeconds How long until it respawns after being mined (seconds)
     * @param currency       The match currency type if the drop is a match currency, otherwise null
     */
    public record Resource(String block, String drop, int amount, int respawnSeconds, Currency currency) {
    }

    /** Default respawn seconds */
    public static final int RESPAWN_DEFAULT = 45;
    public static final int RESPAWN_EMERALD = 20;
    public static final int RESPAWN_DIAMOND = 35;
    public static final int RESPAWN_HEAVY_CORE = 60;
    public static final int RESPAWN_WIND = 30;

    private final Map<String, Resource> byBlock;

    private ResourceTable(Map<String, Resource> byBlock) {
        this.byBlock = Map.copyOf(byBlock);
    }

    public static ResourceTable defaults() {
        return withOverrides(Map.of(), RESPAWN_DEFAULT);
    }

    /**
     * Applies admin overrides on top of the default table.
     *
     * @param overrides              Block material name → "drop material name[:amount[:respawn seconds]]"; an empty string removes that block from the resource table
     * @param defaultRespawnSeconds  Seconds used for entries without an explicit respawn time (arena config game.resource-respawn)
     */
    public static ResourceTable withOverrides(Map<String, String> overrides, int defaultRespawnSeconds) {
        int base = defaultRespawnSeconds > 0 ? defaultRespawnSeconds : RESPAWN_DEFAULT;
        Map<String, Resource> table = new LinkedHashMap<>();
        put(table, "COAL", 3, base, "COAL_ORE", "DEEPSLATE_COAL_ORE");
        put(table, "IRON_INGOT", 2, base, "IRON_ORE", "DEEPSLATE_IRON_ORE");
        put(table, "COPPER_INGOT", 2, base, "COPPER_ORE", "DEEPSLATE_COPPER_ORE");
        put(table, "GOLD_INGOT", 2, base, "GOLD_ORE", "DEEPSLATE_GOLD_ORE", "NETHER_GOLD_ORE");
        put(table, "LAPIS_LAZULI", 4, base, "LAPIS_ORE", "DEEPSLATE_LAPIS_ORE");
        put(table, "IRON_INGOT", 6, base, "RAW_IRON_BLOCK");
        put(table, "COPPER_INGOT", 6, base, "RAW_COPPER_BLOCK");
        put(table, "GOLD_INGOT", 6, base, "RAW_GOLD_BLOCK");
        // Storage blocks are mineable as well (9 items each)
        put(table, "COAL", 9, base, "COAL_BLOCK");
        put(table, "IRON_INGOT", 9, base, "IRON_BLOCK");
        put(table, "COPPER_INGOT", 9, base, "COPPER_BLOCK");
        put(table, "GOLD_INGOT", 9, base, "GOLD_BLOCK");
        put(table, "LAPIS_LAZULI", 9, base, "LAPIS_BLOCK");
        put(table, "OAK_LOG", 2, base, "OAK_LOG", "SPRUCE_LOG", "BIRCH_LOG", "JUNGLE_LOG", "ACACIA_LOG",
                "DARK_OAK_LOG", "MANGROVE_LOG", "CHERRY_LOG", "PALE_OAK_LOG");
        // Match resources from Rules §6.1: emerald respawns fast, diamond medium, heavy core slow, wind charge at wind mining nodes
        put(table, "EMERALD", 1, RESPAWN_EMERALD, "EMERALD_ORE", "DEEPSLATE_EMERALD_ORE", "EMERALD_BLOCK");
        put(table, "DIAMOND", 1, RESPAWN_DIAMOND, "DIAMOND_ORE", "DEEPSLATE_DIAMOND_ORE", "DIAMOND_BLOCK");
        put(table, "HEAVY_CORE", 1, RESPAWN_HEAVY_CORE, "ANCIENT_DEBRIS");
        put(table, "WIND_CHARGE", 2, RESPAWN_WIND, "AMETHYST_BLOCK");
        if (overrides != null) {
            overrides.forEach((block, spec) -> {
                String key = normalize(block);
                if (spec == null || spec.isBlank()) {
                    table.remove(key);
                    return;
                }
                String[] parts = spec.split(":");
                String drop = parts[0].trim();
                if (drop.isEmpty()) {
                    table.remove(key);
                    return;
                }
                int amount = parts.length > 1 ? parseInt(parts[1], 1) : 1;
                Resource existing = table.get(key);
                int respawn = parts.length > 2 ? parseInt(parts[2], 0) : 0;
                if (respawn <= 0) {
                    respawn = existing == null ? base : existing.respawnSeconds();
                }
                table.put(key, new Resource(key, normalize(drop), Math.max(1, amount), respawn, currencyOf(drop)));
            });
        }
        return new ResourceTable(table);
    }

    private static void put(Map<String, Resource> table, String drop, int amount, int respawn, String... blocks) {
        for (String block : blocks) {
            String key = normalize(block);
            table.put(key, new Resource(key, normalize(drop), amount, respawn, currencyOf(drop)));
        }
    }

    private static String normalize(String material) {
        return material == null ? "" : material.trim().toUpperCase(Locale.ROOT);
    }

    private static int parseInt(String raw, int fallback) {
        try {
            return Integer.parseInt(raw.trim());
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    /** Whether the drop is a match currency (template shards can only be obtained from crates and kills, not from map resources) */
    private static Currency currencyOf(String drop) {
        for (Currency currency : Currency.values()) {
            if (currency != Currency.TEMPLATE_SHARD && currency.material().equals(normalize(drop))) {
                return currency;
            }
        }
        return null;
    }

    /** Looks up a resource by block material name; returns null if the block is not a resource block */
    public Resource ofBlock(String material) {
        return material == null ? null : byBlock.get(normalize(material));
    }

    public boolean isResource(String material) {
        return ofBlock(material) != null;
    }

    /** Material names of all resource blocks (uppercase) */
    public List<String> blocks() {
        return byBlock.keySet().stream().toList();
    }
}
