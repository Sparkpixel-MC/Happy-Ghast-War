package top.sparkpixel.hgw.game.rule;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;

/**
 * Death drop rules (Rules §13.1). Pure logic: the input is an abstract description of each inventory slot, and the output is two groups: "kept" / "dropped".
 * <ul>
 *   <li>Resources drop 50% (emerald / diamond / heavy core / wind charge, aggregated by currency then rounded down);</li>
 *   <li>Normal equipment drops 1 random piece of equipment (weapons, armor, tools not bound to an upgrade route);</li>
 *   <li>Equipment bound to an upgrade template does not drop;</li>
 *   <li>Unique items drop;</li>
 *   <li>Template shards drop 50%.</li>
 * </ul>
 */
public final class DropRules {

    /** Item attribute tag */
    public enum Tag {
        /** Equipment bound to an upgrade route */
        BOUND,
        /** Unique item */
        UNIQUE,
        /** Normal equipment (unbound) */
        NORMAL_EQUIPMENT
    }

    /**
     * One inventory slot.
     *
     * @param material Vanilla material name (only used for passing back)
     * @param amount   Quantity
     * @param tags     Attribute tags
     * @param resource If this slot is a resource-type currency, its currency type; otherwise null
     * @param shard    Whether this is a template shard
     */
    public record Stack(String material, int amount, Set<Tag> tags, Currency resource, boolean shard) {
        public Stack {
            tags = tags == null ? Set.of() : Set.copyOf(tags);
        }
    }

    /**
     * @param resourceRate          Resource drop fraction (rule 0.5)
     * @param shardRate             Template shard drop fraction (rule 0.5)
     * @param normalEquipmentCount  Number of normal equipment items to drop (rule 1)
     */
    public record Settings(double resourceRate, double shardRate, int normalEquipmentCount) {
        public static Settings defaults() {
            return new Settings(0.5, 0.5, 1);
        }

        public Settings {
            resourceRate = clamp01(resourceRate);
            shardRate = clamp01(shardRate);
            normalEquipmentCount = Math.max(0, normalEquipmentCount);
        }

        private static double clamp01(double value) {
            return Math.max(0, Math.min(1, value));
        }
    }

    /**
     * @param kept     Items kept in the inventory (amounts of resources and shards after proportional reduction)
     * @param dropped  Items that should drop at the death location
     * @param equipped Index in the input list of the normal equipment item randomly selected to drop; -1 if none
     */
    public record Outcome(List<Stack> kept, List<Stack> dropped, int equipped) {
    }

    private DropRules() {
    }

    public static Outcome resolve(List<Stack> inventory, Random random, Settings settings) {
        Settings opts = settings == null ? Settings.defaults() : settings;
        Random rng = random == null ? new Random() : random;
        List<Stack> kept = new ArrayList<>();
        List<Stack> dropped = new ArrayList<>();

        // 1) Resources and shards: aggregate by currency, then drop proportionally (rounded down)
        Map<Currency, Integer> resourceTotals = new EnumMap<>(Currency.class);
        int shardTotal = 0;
        for (Stack stack : inventory) {
            if (stack.resource() != null) {
                resourceTotals.merge(stack.resource(), stack.amount(), Integer::sum);
            } else if (stack.shard()) {
                shardTotal += stack.amount();
            }
        }
        for (Map.Entry<Currency, Integer> entry : resourceTotals.entrySet()) {
            int total = entry.getValue();
            int lost = (int) Math.floor(total * opts.resourceRate());
            if (total - lost > 0) {
                kept.add(new Stack(entry.getKey().material(), total - lost, Set.of(), entry.getKey(), false));
            }
            if (lost > 0) {
                dropped.add(new Stack(entry.getKey().material(), lost, Set.of(), entry.getKey(), false));
            }
        }
        int shardLost = (int) Math.floor(shardTotal * opts.shardRate());
        if (shardTotal - shardLost > 0) {
            kept.add(new Stack(Currency.TEMPLATE_SHARD.material(), shardTotal - shardLost, Set.of(), null, true));
        }
        if (shardLost > 0) {
            dropped.add(new Stack(Currency.TEMPLATE_SHARD.material(), shardLost, Set.of(), null, true));
        }

        // 2) Normal equipment: randomly select N items
        List<Integer> candidates = new ArrayList<>();
        for (int i = 0; i < inventory.size(); i++) {
            Stack stack = inventory.get(i);
            if (stack.tags().contains(Tag.NORMAL_EQUIPMENT) && !stack.tags().contains(Tag.BOUND)
                    && !stack.tags().contains(Tag.UNIQUE)) {
                candidates.add(i);
            }
        }
        int equipped = -1;
        Set<Integer> chosen = new java.util.HashSet<>();
        for (int pick = 0; pick < opts.normalEquipmentCount() && !candidates.isEmpty(); pick++) {
            int index = candidates.remove(rng.nextInt(candidates.size()));
            chosen.add(index);
            if (equipped < 0) {
                equipped = index;
            }
        }

        // 3) Remaining items
        for (int i = 0; i < inventory.size(); i++) {
            Stack stack = inventory.get(i);
            if (stack.resource() != null || stack.shard()) {
                continue;
            }
            if (chosen.contains(i) || stack.tags().contains(Tag.UNIQUE)) {
                dropped.add(stack);
            } else {
                kept.add(stack);
            }
        }
        return new Outcome(List.copyOf(kept), List.copyOf(dropped), equipped);
    }

    /** Tags an inventory slot should have (used by the Bukkit adapter layer to construct input) */
    public static Set<Tag> tags(boolean bound, boolean unique, boolean normalEquipment) {
        Set<Tag> tags = EnumSet.noneOf(Tag.class);
        if (bound) {
            tags.add(Tag.BOUND);
        }
        if (unique) {
            tags.add(Tag.UNIQUE);
        }
        if (normalEquipment) {
            tags.add(Tag.NORMAL_EQUIPMENT);
        }
        return tags;
    }
}
