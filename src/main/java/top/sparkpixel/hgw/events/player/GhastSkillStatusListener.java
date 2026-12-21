package top.sparkpixel.hgw.events.player;

import top.sparkpixel.hgw.HappyGhastWar;
import top.sparkpixel.hgw.arena.Arena;
import top.sparkpixel.hgw.ghast.GameGhast;
import top.sparkpixel.hgw.util.Text;
import org.bukkit.entity.HappyGhast;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerInteractAtEntityEvent;

public class GhastSkillStatusListener implements Listener {

    private final HappyGhastWar ghastWar;

    public GhastSkillStatusListener(HappyGhastWar ghastWar) {
        this.ghastWar = ghastWar;
    }

    @EventHandler
    public void onGhastInteract(PlayerInteractAtEntityEvent e) {
        if (!(e.getRightClicked() instanceof HappyGhast)) return;
        if (!HappyGhastWar.arenas.containsKey(e.getRightClicked().getWorld().getName())) return;
        // Sneak+right-click triggers the skill via GhastSkillTrigger; this only handles plain right-click (display status)
        if (e.getPlayer().isSneaking()) return;

        Player player = e.getPlayer();
        HappyGhast ghast = (HappyGhast) e.getRightClicked();
        Arena arena = HappyGhastWar.arenas.get(ghast.getWorld().getName());

        // Check whether the player is the ghast's rider (a member of this team)
        // Note: team.getGhasts() stores GameGhast wrapper objects, so unwrap the entity first before comparing
        GameGhast targetGhast = arena.getGhasts().get(ghast);
        if (targetGhast != null && arena.getPlayerTeam(player) != null
                && arena.getPlayerTeam(player).getGhasts().contains(targetGhast)) {
            // Display skill status
            showSkillStatus(arena, ghast, player);
            e.setCancelled(true);
        }
    }

    /**
     * Display skill status
     */
    private void showSkillStatus(Arena arena, HappyGhast ghast, Player player) {
        GameGhast gameGhast = null;
        for (GameGhast g : arena.getGhasts().values()) {
            if (g.getHappyGhast().equals(ghast)) {
                gameGhast = g;
                break;
            }
        }

        if (gameGhast == null) return;

        // Get skill status
        String skillStatus = gameGhast.getSkillCooldownInfo();

        // Send skill status message
        Text.send(player, "<gold>=== 乐魂技能状态 ===");
        Text.send(player, "<yellow>技能: " + skillStatus);
        Text.send(player, "<yellow>护甲: " + gameGhast.getArmorUpgradeInfo());
        Text.send(player, "<gray>潜行+右键点击乐魂使用技能");
    }
}