package top.sparkpixel.hgw.schedule;

import org.bukkit.GameMode;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.FoodLevelChangeEvent;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import top.sparkpixel.hgw.HappyGhastWar;

/**
 * Player protection inside the waiting world: no damage, no building, no dropping, void fallback, and bed exit.
 * Registered only when waiting-world mode is enabled.
 */
public final class WaitingRoomListener implements Listener {

    private final HappyGhastWar plugin;

    public WaitingRoomListener(HappyGhastWar plugin) {
        this.plugin = plugin;
    }

    private boolean inWaitingRoom(Player player) {
        return plugin.getWaitingRoomManager().getRoom(player) != null;
    }

    /** Build/admin mode: players in creative or spectator mode are exempt from the waiting area's block protection restrictions */
    private static boolean bypass(Player player) {
        GameMode mode = player.getGameMode();
        return mode == GameMode.CREATIVE || mode == GameMode.SPECTATOR;
    }

    @EventHandler(ignoreCancelled = true)
    public void damage(EntityDamageEvent e) {
        if (e.getEntity() instanceof Player player && inWaitingRoom(player)) {
            e.setCancelled(true);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void hunger(FoodLevelChangeEvent e) {
        if (e.getEntity() instanceof Player player && inWaitingRoom(player)) {
            e.setCancelled(true);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void breakBlock(BlockBreakEvent e) {
        if (inWaitingRoom(e.getPlayer()) && !bypass(e.getPlayer())) {
            e.setCancelled(true);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void placeBlock(BlockPlaceEvent e) {
        if (inWaitingRoom(e.getPlayer()) && !bypass(e.getPlayer())) {
            e.setCancelled(true);
        }
    }

    @EventHandler
    public void drop(PlayerDropItemEvent e) {
        if (inWaitingRoom(e.getPlayer())) {
            e.setCancelled(true);
        }
    }

    @EventHandler
    public void clickBed(InventoryClickEvent e) {
        if (!(e.getWhoClicked() instanceof Player player) || !inWaitingRoom(player)) {
            return;
        }
        if (e.getCurrentItem() != null && e.getCurrentItem().getType() == Material.RED_BED) {
            e.setCancelled(true);
            plugin.getWaitingRoomManager().leave(player);
        } else if (e.getClickedInventory() != null && e.getClickedInventory() == e.getView().getTopInventory()
                && e.getView().getTopInventory() != e.getView().getBottomInventory()) {
            // Do not allow any GUI to be opened in the waiting world (vanilla interactions are already cancelled; this is a fallback)
            e.setCancelled(true);
        }
    }

    @EventHandler
    public void interact(PlayerInteractEvent e) {
        Player player = e.getPlayer();
        if (!inWaitingRoom(player)) {
            return;
        }
        if (e.getItem() != null && e.getItem().getType() == Material.RED_BED) {
            e.setCancelled(true);
            plugin.getWaitingRoomManager().leave(player);
            return;
        }
        if (bypass(player)) {
            return;
        }
        e.setCancelled(true);
    }

    @EventHandler
    public void move(PlayerMoveEvent e) {
        Player player = e.getPlayer();
        if (!inWaitingRoom(player)) {
            return;
        }
        if (player.getLocation().getY() > -50) {
            return;
        }
        plugin.getWaitingRoomManager().recall(player);
    }

    @EventHandler
    public void quit(PlayerQuitEvent e) {
        plugin.getWaitingRoomManager().handleQuit(e.getPlayer());
    }

    @EventHandler
    public void changedWorld(PlayerChangedWorldEvent e) {
        if (plugin.getWaitingRoomManager().isWaitingWorld(e.getFrom().getName())) {
            plugin.getWaitingRoomManager().handleWorldExit(e.getPlayer());
        }
    }
}
