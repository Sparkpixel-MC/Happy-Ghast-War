package top.sparkpixel.hgw.events.game;

import org.bukkit.Material;
import org.bukkit.entity.Interaction;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.EquipmentSlot;
import top.sparkpixel.hgw.HappyGhastWar;
import top.sparkpixel.hgw.arena.Arena;
import top.sparkpixel.hgw.ghast.GameGhast;

/**
 * Entry points:
 * <ul>
 *   <li>Right-click the ghast (its interaction entity) or a furnace on the map → core shop (rule §7);</li>
 *   <li>Right-click a forge → forge GUI (rule §8.3).</li>
 * </ul>
 * During the waiting and countdown phases only the shop preview is available (rule §3.1).
 */
public class ClickFurnaceEvent implements Listener {

    private final HappyGhastWar ghastWar;

    public ClickFurnaceEvent(HappyGhastWar ghastWar){
        this.ghastWar = ghastWar;
    }

    @EventHandler
    public void click(PlayerInteractEntityEvent e){
        Player player = e.getPlayer();
        Arena arena = ghastWar.arena(player.getWorld().getName());
        if (arena == null || !arena.isEnable()) return;
        if (arena.getStatus() != Arena.GameStatus.PLAYING) return;
        if (e.getRightClicked().getType() != org.bukkit.entity.EntityType.INTERACTION){
            return;
        }
        if (!arena.isInGame(player)) return;
        e.setCancelled(true);
        Interaction interaction = (Interaction) e.getRightClicked();
        GameGhast ghast = null;
        for (var team : arena.getTeams()) {
            GameGhast candidate = team.getGhastByInteraction(interaction);
            if (candidate != null) {
                ghast = candidate;
            }
        }
        arena.getSystems().shop().open(player, ghast);
    }

    @EventHandler
    public void clickAtBlock(PlayerInteractEvent e){
        Player player = e.getPlayer();
        Arena arena = ghastWar.arena(player.getWorld().getName());
        if (arena == null || !arena.isEnable()) return;
        // Both hands trigger once; only handle the main hand to avoid opening the GUI twice
        if (e.getHand() != EquipmentSlot.HAND) return;
        if (!e.hasBlock() || e.getClickedBlock() == null) return;
        if (!arena.isInGame(player)) return;
        Material type = e.getClickedBlock().getType();
        if (e.getAction() != Action.RIGHT_CLICK_BLOCK) return;

        if (type == Material.SMITHING_TABLE) {
            // The forge is only usable during a match; opening it outside a match would corrupt the map
            if (arena.getStatus() == Arena.GameStatus.PLAYING) {
                e.setCancelled(true);
                arena.getSystems().forge().open(player);
            }
            return;
        }
        if (type != Material.FURNACE && type != Material.BLAST_FURNACE) return;
        e.setCancelled(true);
        // Rule 4.3: the core shop remains usable after the circle shrinks; waiting / countdown phases are preview-only
        arena.getSystems().shop().open(player);
    }
}
