package top.sparkpixel.hgw.game.economy;

import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.entity.Item;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import top.sparkpixel.hgw.HappyGhastWar;
import top.sparkpixel.hgw.arena.Arena;
import top.sparkpixel.hgw.game.item.HgwItems;
import top.sparkpixel.hgw.game.rule.Currency;
import top.sparkpixel.hgw.game.rule.DropRules;
import top.sparkpixel.hgw.game.rule.DropRules.Stack;
import top.sparkpixel.hgw.game.rule.ItemKind;
import top.sparkpixel.hgw.game.rule.UniqueItem;
import top.sparkpixel.hgw.util.Text;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Death drops (Rules §13.1). The world rule is "keep inventory on death"; what drops is decided here according to the rules:
 * <ul>
 *   <li>Resources drop at 50% (rounded down);</li>
 *   <li>Normal equipment drops 1 random piece of equipment (weapons / armor / tools / shields not bound to an upgrade route);</li>
 *   <li>Equipment bound to an upgrade template does not drop;</li>
 *   <li>Unique items drop;</li>
 *   <li>Template shards drop at 50%.</li>
 * </ul>
 * Drops appear at the death location and can be picked up by anyone within a short time (including the killer).
 */
public final class DeathDrops {

    /** How long after a dropped item lands it can be picked up (ticks) */
    private static final int PICKUP_DELAY_TICKS = 20;

    private DeathDrops() {
    }

    /**
     * Performs one death drop: removes the items that should drop from the inventory and drops them on the ground.
     *
     * @return Number of dropped item stacks
     */
    public static int apply(HappyGhastWar plugin, Arena arena, Player victim, Player killer) {
        List<ItemStack> slots = new ArrayList<>();
        int[] slotIndex = new int[41];
        List<Stack> stacks = new ArrayList<>();
        for (int i = 0; i <= 40; i++) {
            ItemStack item = victim.getInventory().getItem(i);
            if (item == null || item.getType().isAir()) {
                continue;
            }
            slotIndex[slots.size()] = i;
            stacks.add(describe(item));
            slots.add(item);
        }
        Random random = ThreadLocalRandom.current();
        DropRules.Outcome outcome = DropRules.resolve(stacks, random, plugin.ruleConfig().dropSettings());

        // 1) Resources and shards: deduct the aggregated amounts from the inventory
        for (Stack stack : outcome.dropped()) {
            if (stack.resource() == null && !stack.shard()) {
                continue;
            }
            int remaining = stack.amount();
            for (int i = 0; i <= 40 && remaining > 0; i++) {
                ItemStack item = victim.getInventory().getItem(i);
                Currency currency = EconomyService.currencyOf(item);
                boolean matches = stack.shard() ? currency == Currency.TEMPLATE_SHARD
                        : stack.resource() != null && currency == stack.resource();
                if (!matches) {
                    continue;
                }
                int take = Math.min(remaining, item.getAmount());
                remaining -= take;
                if (take >= item.getAmount()) {
                    victim.getInventory().setItem(i, null);
                } else {
                    item.setAmount(item.getAmount() - take);
                }
            }
        }

        // 2) Normal equipment and unique items: remove the whole item (located by the same slot as in the input list)
        Map<Stack, Integer> slotOf = new IdentityHashMap<>();
        for (int i = 0; i < stacks.size(); i++) {
            slotOf.put(stacks.get(i), slotIndex[i]);
        }
        List<ItemStack> dropped = new ArrayList<>();
        for (Stack stack : outcome.dropped()) {
            if (stack.resource() != null || stack.shard()) {
                dropped.add(materialize(plugin, stack));
                continue;
            }
            Integer slot = slotOf.get(stack);
            if (slot == null) {
                continue;
            }
            ItemStack item = victim.getInventory().getItem(slot);
            if (item == null || item.getType().isAir()) {
                continue;
            }
            dropped.add(item);
            victim.getInventory().setItem(slot, null);
        }

        // 3) Drop at the death location
        Location location = victim.getLocation();
        int count = 0;
        for (ItemStack stack : dropped) {
            if (stack.getAmount() <= 0) {
                continue;
            }
            Item entity = victim.getWorld().dropItem(location, stack);
            entity.setPickupDelay(PICKUP_DELAY_TICKS);
            count++;
        }
        if (count > 0 && killer != null && !killer.getUniqueId().equals(victim.getUniqueId())) {
            String names = dropped.stream()
                    .map(stack -> "x" + stack.getAmount() + " " + PlainTextComponentSerializer.plainText().serialize(
                            stack.effectiveName()))
                    .limit(6)
                    .reduce((a, b) -> a + ", " + b).orElse("");
            Text.send(killer, RuleText.raw(plugin.getLanguage(killer), "death.killer-drops", victim.getName(), names));
        }
        return count;
    }

    /** Translates one inventory slot's item into a description the drop rules can understand */
    private static Stack describe(ItemStack item) {
        Currency currency = EconomyService.currencyOf(item);
        UniqueItem unique = HgwItems.unique(item);
        boolean bound = HgwItems.isBound(item);
        ItemKind kind = ItemKind.ofMaterial(item.getType().name());
        boolean equipment = kind != ItemKind.OTHER || item.getType() == Material.SHIELD
                || item.getType().name().endsWith("_SHOVEL");
        return new Stack(item.getType().name(), item.getAmount(),
                DropRules.tags(bound, unique != null, equipment && !bound && unique == null), currency,
                currency == Currency.TEMPLATE_SHARD);
    }

    private static ItemStack materialize(HappyGhastWar plugin, Stack stack) {
        Currency currency = stack.resource() == null ? Currency.TEMPLATE_SHARD : stack.resource();
        return plugin.economy().item(currency, stack.amount(), plugin.getLanguage(null));
    }
}
