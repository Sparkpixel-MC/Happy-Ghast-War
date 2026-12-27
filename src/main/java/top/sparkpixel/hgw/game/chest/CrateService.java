package top.sparkpixel.hgw.game.chest;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.block.Block;
import org.bukkit.block.Container;
import org.bukkit.Sound;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.inventory.InventoryOpenEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.scheduler.BukkitTask;
import top.sparkpixel.hgw.HappyGhastWar;
import top.sparkpixel.hgw.arena.Arena;
import top.sparkpixel.hgw.arena.ArenaConfig;
import top.sparkpixel.hgw.game.economy.RuleText;
import top.sparkpixel.hgw.game.item.HgwItems;
import top.sparkpixel.hgw.game.rule.CrateLoot;
import top.sparkpixel.hgw.game.rule.CrateLoot.CrateTier;
import top.sparkpixel.hgw.game.rule.CrateLoot.Loot;
import top.sparkpixel.hgw.game.rule.Currency;
import top.sparkpixel.hgw.game.rule.TemplateType;
import top.sparkpixel.hgw.game.rule.UniqueItem;
import top.sparkpixel.hgw.util.Language;
import top.sparkpixel.hgw.util.SoundUtil;
import top.sparkpixel.hgw.util.Text;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Supply crates (Rules §7.2). Crates registered in an arena with {@code /gw admin addchest [normal|rare|center]},
 * filled according to their tier at match start, then refreshed every {@code crates.refresh-seconds}.
 * <p>
 * The "public supply crate key" each team receives at match start can be right-clicked on any supply crate: it immediately refills that crate using rare crate loot.
 */
public final class CrateService implements Listener {

    private final HappyGhastWar plugin;
    private final Arena arena;
    /** Supply crate block → tier (preserves registration order) */
    private final Map<Location, CrateTier> crates = new LinkedHashMap<>();
    private BukkitTask refreshTask;

    public CrateService(HappyGhastWar plugin, Arena arena) {
        this.plugin = plugin;
        this.arena = arena;
        Bukkit.getPluginManager().registerEvents(this, plugin);
    }

    public void unregister() {
        HandlerList.unregisterAll(this);
        stop();
    }

    /** Match start: load registered crates, fill them, and start the scheduled refresh */
    public void start() {
        stop();
        crates.clear();
        CrateTier defaultTier = CrateLoot.CrateTier.byId(plugin.ruleConfig().crateDefaultTier());
        List<Location> teamChestBlocks = new ArrayList<>();
        for (ArenaConfig.ChestEntry entry : arena.getArenaConfig().getChestEntries()) {
            Location location = entry.location();
            // Team chests (tier "team") are handled by TeamChest, not filled as supply crates
            if ("team".equalsIgnoreCase(entry.tier())) {
                if (location != null && location.getWorld() != null && location.getWorld().equals(arena.getWorld())) {
                    teamChestBlocks.add(location.toBlockLocation());
                }
                continue;
            }
            CrateTier tier = entry.tier() == null ? defaultTier : CrateLoot.CrateTier.byId(entry.tier());
            if (location == null || location.getWorld() == null || tier == null) {
                continue;
            }
            if (location.getWorld().equals(arena.getWorld())) {
                crates.put(location.toBlockLocation(), tier);
            }
        }
        arena.teamChest.setBlockLocations(teamChestBlocks);
        if (crates.isEmpty()) {
            return;
        }
        fillAll();
        int seconds = plugin.ruleConfig().crateRefreshSeconds();
        if (seconds > 0) {
            refreshTask = arena.getTasks().runTaskTimer(this::fillAll, seconds * 20L, seconds * 20L);
        }
    }

    /** Match end: stop refreshing (crate contents are discarded when the world unloads; the next match restores from the template) */
    public void stop() {
        if (refreshTask != null) {
            arena.getTasks().cancel(refreshTask);
            refreshTask = null;
        }
    }

    public int crateCount() {
        return crates.size();
    }

    public int refreshTaskCount() {
        return refreshTask != null && !refreshTask.isCancelled() ? 1 : 0;
    }

    /** Refresh all supply crates */
    public void fillAll() {
        crates.forEach((location, tier) -> fill(location, tier));
    }

    /** Clear a supply crate and refill it according to its tier; returns whether it succeeded */
    public boolean fill(Location location, CrateTier tier) {
        if (arena.getWorld() == null || !location.getWorld().equals(arena.getWorld())) {
            return false;
        }
        Block block = location.getBlock();
        if (!(block.getState() instanceof Container container)) {
            plugin.getLogger().warning("[crates] registered crate at " + location + " is not a container ("
                    + block.getType() + "); skipped");
            return false;
        }
        Inventory inventory = container.getInventory();
        inventory.clear();
        Language language = plugin.getLanguage(null);
        List<ItemStack> stacks = new ArrayList<>();
        for (Loot loot : CrateLoot.roll(tier, ThreadLocalRandom.current(), plugin.ruleConfig().crateSettings())) {
            stacks.addAll(toItems(loot, language));
        }
        // Scatter the stacks over random slots so the crate looks full and items are not lined up together
        java.util.Random random = ThreadLocalRandom.current();
        java.util.Collections.shuffle(stacks, random);
        List<Integer> slots = new ArrayList<>();
        for (int i = 0; i < inventory.getSize(); i++) {
            slots.add(i);
        }
        java.util.Collections.shuffle(slots, random);
        int slotIndex = 0;
        for (ItemStack stack : stacks) {
            while (slotIndex < slots.size()) {
                int slot = slots.get(slotIndex++);
                ItemStack existing = inventory.getItem(slot);
                if (existing == null || existing.getType().isAir()) {
                    inventory.setItem(slot, stack);
                    break;
                }
            }
        }
        return true;
    }

    /** Items produced from one loot entry (amounts above the stack limit are split into multiple stacks) */
    private List<ItemStack> toItems(Loot loot, Language language) {
        List<ItemStack> stacks = new ArrayList<>();
        switch (loot.kind()) {
            case CURRENCY -> {
                Currency currency = Currency.valueOf(loot.id());
                int remaining = loot.amount();
                while (remaining > 0) {
                    int size = Math.min(64, remaining);
                    stacks.add(plugin.economy().item(currency, size, language));
                    remaining -= size;
                }
            }
            case TEMPLATE -> {
                TemplateType type = TemplateType.byId(loot.id());
                if (type != null) {
                    stacks.add(HgwItems.template(type, RuleText.templateName(language, type),
                            RuleText.lines(language, "template." + type.id() + ".lore")));
                }
            }
            case UNIQUE -> {
                UniqueItem item = UniqueItem.byId(loot.id());
                if (item != null && plugin.ruleConfig().isUniqueEnabled(item)) {
                    stacks.add(plugin.uniques().create(item, language));
                }
            }
            case ITEM -> {
                org.bukkit.Material material = org.bukkit.Material.matchMaterial(loot.id());
                if (material != null && !material.isAir()) {
                    int remaining = loot.amount();
                    while (remaining > 0) {
                        int size = Math.min(Math.max(1, material.getMaxStackSize()), remaining);
                        stacks.add(new ItemStack(material, size));
                        remaining -= size;
                    }
                }
            }
        }
        return stacks;
    }

    /** Crates are filled at match start using the server default language; when a player opens one, replace the name and lore of template shards with that player's language */
    @EventHandler
    public void onOpen(InventoryOpenEvent event) {
        Inventory top = event.getView().getTopInventory();
        Location location = top.getLocation();
        if (location == null || !crates.containsKey(location) || !(event.getPlayer() instanceof Player player)) {
            return;
        }
        Language language = plugin.getLanguage(player);
        for (ItemStack item : top.getContents()) {
            if (item == null || !HgwItems.isShard(item)) {
                continue;
            }
            org.bukkit.inventory.meta.ItemMeta meta = item.getItemMeta();
            meta.displayName(RuleText.currencyName(language, Currency.TEMPLATE_SHARD));
            meta.lore(RuleText.lines(language, "shard.lore"));
            item.setItemMeta(meta);
        }
    }

    /** Key: right-click a supply crate to immediately refill it as a rare crate */
    @EventHandler
    public void onKeyUse(PlayerInteractEvent event) {
        if (event.getHand() != EquipmentSlot.HAND || event.getAction() != Action.RIGHT_CLICK_BLOCK || !event.hasBlock()) {
            return;
        }
        Player player = event.getPlayer();
        if (arena.getStatus() != Arena.GameStatus.PLAYING || !arena.isInGame(player)) {
            return;
        }
        ItemStack hand = player.getInventory().getItemInMainHand();
        if (!HgwItems.isCrateKey(hand)) {
            return;
        }
        Location key = event.getClickedBlock().getLocation().toBlockLocation();
        if (!crates.containsKey(key)) {
            Text.send(player, RuleText.raw(plugin.getLanguage(player), "crate.key-wrong-block"));
            event.setCancelled(true);
            return;
        }
        fill(key, CrateTier.RARE);
        hand.setAmount(hand.getAmount() - 1);
        SoundUtil.play(player, "airdrop-open", Sound.ENTITY_ITEM_PICKUP, 1, 1);
        Text.send(player, RuleText.raw(plugin.getLanguage(player), "crate.key-used"));
        // Do not cancel the event: the crate opens as usual and the player immediately sees the new contents
    }
}
