package top.sparkpixel.hgw.events.game;

import top.sparkpixel.hgw.HappyGhastWar;
import top.sparkpixel.hgw.arena.Arena;
import top.sparkpixel.hgw.arena.ArenaConfig;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerMoveEvent;

/**
 * Protection for the waiting area inside the arena world in legacy mode: leave by clicking "Return to Lobby", no damage, and pull back to the waiting point when falling out of the world.
 * <p>
 * Leaving always goes through {@code JoinService.leave} (the only implementation of returning to the lobby is there too), so party and return-to-lobby logic is no longer assembled here.
 * Protection for dedicated waiting worlds is in {@code WaitingRoomListener}.
 */
public class Waiting implements Listener {

    private final HappyGhastWar ghastWar;

    public Waiting(HappyGhastWar happyGhastWar){
        this.ghastWar = happyGhastWar;
    }

    private boolean inWaitingArea(Player player) {
        if (ghastWar.isWaitingMode()) {
            return false;
        }
        Arena arena = HappyGhastWar.arenas.get(player.getWorld().getName());
        return arena != null && arena.isEnable()
                && (arena.status == Arena.GameStatus.WAIT || arena.status == Arena.GameStatus.COUNTING);
    }

    @EventHandler
    public void clickInv(InventoryClickEvent e){
        if (e.getClickedInventory() == null) return;
        if (!(e.getWhoClicked() instanceof Player player)) return;
        if (!inWaitingArea(player)) return;
        if (arenaStatus(player) != Arena.GameStatus.WAIT) return;
        e.setCancelled(true);
        if (e.getCurrentItem() != null && e.getCurrentItem().getType() == Material.RED_BED){
            ghastWar.getJoinService().leave(player);
        }
    }

    @EventHandler
    public void clickbed(PlayerInteractEvent e){
        Player player = e.getPlayer();
        if (!inWaitingArea(player)) return;
        if (arenaStatus(player) != Arena.GameStatus.WAIT) return;
        e.setCancelled(true);
        if (e.hasItem() && e.getItem() != null && e.getItem().getType() == Material.RED_BED){
            ghastWar.getJoinService().leave(player);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void damage(EntityDamageEvent e){
        if (!(e.getEntity() instanceof Player player)) return;
        if (!inWaitingArea(player)) return;
        e.setCancelled(true);
    }

    @EventHandler
    public void move(PlayerMoveEvent e){
        Player player = e.getPlayer();
        if (!inWaitingArea(player)) return;
        if (player.getLocation().getY() > -100) return;
        ArenaConfig arenaConfig = HappyGhastWar.arenas.get(player.getWorld().getName()).getArenaConfig();
        player.teleport(arenaConfig.getWait());
    }

    private Arena.GameStatus arenaStatus(Player player) {
        Arena arena = HappyGhastWar.arenas.get(player.getWorld().getName());
        return arena == null ? null : arena.status;
    }
}
