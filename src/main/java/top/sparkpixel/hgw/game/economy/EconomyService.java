package top.sparkpixel.hgw.game.economy;

import net.kyori.adventure.text.Component;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import top.sparkpixel.hgw.HappyGhastWar;
import top.sparkpixel.hgw.game.item.HgwItems;
import top.sparkpixel.hgw.game.rule.Cost;
import top.sparkpixel.hgw.game.rule.Currency;
import top.sparkpixel.hgw.util.Language;
import top.sparkpixel.hgw.util.Text;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/**
 * Counting and settlement of in-match currency (Rules §6). Pure inventory operations: emerald / diamond / heavy core / wind charge / netherite ingot are vanilla items,
 * while template shards are amethyst shards with a plugin tag. All methods are called on the main thread.
 */
public final class EconomyService {

    private final HappyGhastWar plugin;

    public EconomyService(HappyGhastWar plugin) {
        this.plugin = plugin;
    }

    private RuleConfig rules() {
        return plugin.ruleConfig();
    }

    /** Amount of each currency in the inventory (including armor slots and off-hand) */
    public Map<Currency, Integer> wallet(Player player) {
        return wallet(player.getInventory());
    }

    public Map<Currency, Integer> wallet(PlayerInventory inventory) {
        Map<Currency, Integer> wallet = new EnumMap<>(Currency.class);
        for (Currency currency : Currency.values()) {
            wallet.put(currency, 0);
        }
        ItemStack[] contents = inventory.getContents();
        for (ItemStack item : contents) {
            if (item == null || item.getType().isAir()) {
                continue;
            }
            if (HgwItems.isShard(item)) {
                wallet.merge(Currency.TEMPLATE_SHARD, item.getAmount(), Integer::sum);
                continue;
            }
            Currency currency = currencyOf(item);
            if (currency != null) {
                wallet.merge(currency, item.getAmount(), Integer::sum);
            }
        }
        return wallet;
    }

    /** Which currency an item is (template shards are identified by their tag; untagged amethyst shards do not count) */
    public static Currency currencyOf(ItemStack item) {
        if (item == null || item.getType().isAir()) {
            return null;
        }
        if (HgwItems.isShard(item)) {
            return Currency.TEMPLATE_SHARD;
        }
        String material = item.getType().name();
        for (Currency currency : Currency.values()) {
            if (currency != Currency.TEMPLATE_SHARD && currency.material().equals(material)) {
                return currency;
            }
        }
        return null;
    }

    /** Currency corresponding to a shop / loot payload (vanilla material name); returns null if it is not a currency */
    public static Currency payloadCurrency(String material) {
        if (material == null) {
            return null;
        }
        String upper = material.toUpperCase(java.util.Locale.ROOT);
        // The template shard payload uses the vanilla amethyst shard material name
        if (Currency.TEMPLATE_SHARD.material().equals(upper)) {
            return Currency.TEMPLATE_SHARD;
        }
        for (Currency currency : Currency.values()) {
            if (currency != Currency.TEMPLATE_SHARD && currency.material().equals(upper)) {
                return currency;
            }
        }
        return null;
    }

    public boolean canAfford(Player player, Cost cost) {
        return cost.isAffordable(wallet(player)::get);
    }

    /**
     * Deduct materials: validate everything first, then deduct; nothing is deducted if any item is insufficient.
     *
     * @return whether the deduction succeeded
     */
    public boolean take(Player player, Cost cost) {
        if (cost.isEmpty()) {
            return true;
        }
        PlayerInventory inventory = player.getInventory();
        if (!cost.isAffordable(wallet(inventory)::get)) {
            return false;
        }
        for (Map.Entry<Currency, Integer> entry : cost.entries()) {
            remove(inventory, entry.getKey(), entry.getValue());
        }
        return true;
    }

    private void remove(PlayerInventory inventory, Currency currency, int amount) {
        int remaining = amount;
        ItemStack[] contents = inventory.getContents();
        for (int i = 0; i < contents.length && remaining > 0; i++) {
            ItemStack item = contents[i];
            if (item == null || currencyOf(item) != currency) {
                continue;
            }
            int take = Math.min(remaining, item.getAmount());
            remaining -= take;
            if (take >= item.getAmount()) {
                inventory.setItem(i, null);
            } else {
                item.setAmount(item.getAmount() - take);
            }
        }
    }

    /**
     * Give currency (any part that does not fit in the inventory is dropped at the player's feet, so it is not lost).
     */
    public void give(Player player, Currency currency, int amount) {
        if (amount <= 0) {
            return;
        }
        int remaining = amount;
        Language language = plugin.getLanguage(player);
        while (remaining > 0) {
            int stackSize = Math.min(64, remaining);
            Map<Integer, ItemStack> leftover = player.getInventory().addItem(item(currency, stackSize, language));
            int delivered = stackSize;
            for (ItemStack stack : leftover.values()) {
                delivered -= stack.getAmount();
            }
            remaining -= delivered;
            if (delivered == 0) {
                // Inventory is full: drop the remainder on the ground
                break;
            }
        }
        if (remaining > 0) {
            player.getWorld().dropItemNaturally(player.getLocation(), item(currency, remaining, language));
        }
    }

    public void give(Player player, Cost cost) {
        for (Map.Entry<Currency, Integer> entry : cost.entries()) {
            give(player, entry.getKey(), entry.getValue());
        }
    }

    /** Item form of a currency: template shards carry a tag and name; the rest are vanilla items */
    public ItemStack item(Currency currency, int amount, Language language) {
        if (currency == Currency.TEMPLATE_SHARD) {
            return HgwItems.shard(amount, RuleText.currencyName(language, currency), RuleText.lines(language, "shard.lore"));
        }
        return new ItemStack(org.bukkit.Material.matchMaterial(currency.material()), Math.max(1, amount));
    }

    /** Personal carry limit (Rules §7.2): whether adding addAmount would exceed the limit */
    public boolean withinCarryLimit(Player player, Currency currency, int addAmount) {
        int limit = rules().carryLimit(currency);
        if (limit <= 0) {
            return true;
        }
        return wallet(player).getOrDefault(currency, 0) + Math.max(0, addAmount) <= limit;
    }

    /** Text for the shortfall when materials are insufficient (e.g. "1 Heavy Core + 2 Diamond"); returns null when sufficient */
    public Component missing(Player player, Cost cost) {
        Map<Currency, Integer> missing = cost.missing(wallet(player)::get);
        if (missing.isEmpty()) {
            return null;
        }
        return RuleText.cost(plugin.getLanguage(player), Cost.of(missing));
    }

    /** Utility: join several strings into components */
    public static List<Component> join(List<String> raw) {
        List<Component> components = new ArrayList<>();
        for (String line : raw) {
            components.add(Text.mm(line));
        }
        return components;
    }
}
