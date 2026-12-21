package top.sparkpixel.hgw.game.economy;

import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityPickupItemEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.inventory.ItemStack;
import top.sparkpixel.hgw.HappyGhastWar;
import top.sparkpixel.hgw.arena.Arena;
import top.sparkpixel.hgw.game.item.HgwItems;
import top.sparkpixel.hgw.game.result.ResultGUI;
import top.sparkpixel.hgw.game.rule.Currency;
import top.sparkpixel.hgw.game.rule.UniqueItem;
import top.sparkpixel.hgw.util.Text;

/**
 * Item flow restrictions:
 * <ul>
 *   <li>Rule 8.3-5: equipment bound to an upgrade route cannot be placed into any container (team chest, public chest, dispenser, etc.);</li>
 *   <li>Rule 7.2: resources and template shards have personal carry limits; excess cannot be picked up;</li>
 *   <li>Rule 11.2: the carry limit for unique items also applies to picking up from the ground;</li>
 *   <li>The result GUI is read-only.</li>
 * </ul>
 */
public final class TradeListener implements Listener {

    private final HappyGhastWar plugin;

    public TradeListener(HappyGhastWar plugin) {
        this.plugin = plugin;
    }

    /** The arena where the player is currently in a match; otherwise null */
    private Arena activeArena(Player player) {
        Arena arena = plugin.getJoinService().arenaOf(player);
        return arena != null && arena.isEnable() && arena.getStatus() == Arena.GameStatus.PLAYING
                && arena.isInGame(player) ? arena : null;
    }

    @EventHandler
    public void onClick(InventoryClickEvent event) {
        if (!(event.getWhoClicked() instanceof Player player)) {
            return;
        }
        var top = event.getView().getTopInventory();
        if (ResultGUI.isResultInventory(top)) {
            event.setCancelled(true);
            return;
        }
        if (top.getType() == InventoryType.PLAYER || event.getClickedInventory() == null) {
            return;
        }
        boolean clickedTop = event.getClickedInventory() == top;
        boolean cursorBound = HgwItems.isBound(event.getCursor());
        boolean currentBound = HgwItems.isBound(event.getCurrentItem());
        // Inserting into a container (cursor or number-key / off-hand swap), or shift-clicking from one's own inventory into a container
        // Number-key / hotbar swap: the event only gives the hotbar slot index, so the item must be fetched from the player's inventory
        int button = event.getHotbarButton();
        boolean hotbarBound = button >= 0 && HgwItems.isBound(player.getInventory().getItem(button));
        boolean intoContainer = (clickedTop && (cursorBound || currentBound || hotbarBound))
                || (!clickedTop && currentBound && event.isShiftClick());
        if (intoContainer) {
            event.setCancelled(true);
            Text.send(player, RuleText.raw(plugin.getLanguage(player), "trade.blocked-chest"));
        }
    }

    @EventHandler
    public void onDrag(InventoryDragEvent event) {
        if (!(event.getWhoClicked() instanceof Player player)) {
            return;
        }
        var top = event.getView().getTopInventory();
        if (top.getType() == InventoryType.PLAYER) {
            return;
        }
        boolean touchesTop = event.getRawSlots().stream().anyMatch(slot -> slot < top.getSize());
        boolean carriesBound = event.getNewItems().values().stream().anyMatch(HgwItems::isBound);
        if (touchesTop && carriesBound) {
            event.setCancelled(true);
            Text.send(player, RuleText.raw(plugin.getLanguage(player), "trade.blocked-chest"));
        }
    }

    /** Carry limit: excess currency and unique items will not be picked up */
    @EventHandler(ignoreCancelled = true)
    public void onPickup(EntityPickupItemEvent event) {
        if (!(event.getEntity() instanceof Player player)) {
            return;
        }
        Arena arena = activeArena(player);
        if (arena == null) {
            return;
        }
        ItemStack stack = event.getItem().getItemStack();
        UniqueItem unique = HgwItems.unique(stack);
        if (unique != null) {
            int limit = plugin.ruleConfig().uniqueCarryLimit();
            if (plugin.uniques().carried(player) + stack.getAmount() > limit) {
                event.setCancelled(true);
                Text.send(player, RuleText.raw(plugin.getLanguage(player), "unique.carry", String.valueOf(limit)));
            }
            return;
        }
        Currency currency = EconomyService.currencyOf(stack);
        if (currency == null) {
            return;
        }
        int limit = plugin.ruleConfig().carryLimit(currency);
        if (limit > 0 && plugin.economy().wallet(player).getOrDefault(currency, 0) + stack.getAmount() > limit) {
            event.setCancelled(true);
            Text.send(player, RuleText.raw(plugin.getLanguage(player), "shop.carry-reached",
                    RuleText.currencyRaw(plugin.getLanguage(player), currency), String.valueOf(limit)));
        }
    }
}
