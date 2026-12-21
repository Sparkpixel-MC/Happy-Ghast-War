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

public class GhastSkillTrigger implements Listener {

    private final HappyGhastWar ghastWar;

    public GhastSkillTrigger(HappyGhastWar ghastWar) {
        this.ghastWar = ghastWar;
    }

    @EventHandler
    public void onGhastInteract(PlayerInteractAtEntityEvent e) {
        if (!(e.getRightClicked() instanceof HappyGhast)) return;
        if (!HappyGhastWar.arenas.containsKey(e.getRightClicked().getWorld().getName())) return;
        // Only sneak+right-click triggers the skill; plain right-click displays status via GhastSkillStatusListener
        if (!e.getPlayer().isSneaking()) return;

        Player player = e.getPlayer();
        HappyGhast ghast = (HappyGhast) e.getRightClicked();
        Arena arena = HappyGhastWar.arenas.get(ghast.getWorld().getName());

        // Check whether the player is the ghast's rider (a member of this team)
        // Note: team.getGhasts() stores GameGhast wrapper objects, so unwrap the entity first before comparing
        GameGhast targetGhast = arena.getGhasts().get(ghast);
        if (targetGhast != null && arena.getPlayerTeam(player) != null
                && arena.getPlayerTeam(player).getGhasts().contains(targetGhast)) {
            // Trigger the skill
            triggerGhastSkill(arena, ghast, player);
            e.setCancelled(true);
        }
    }

    /**
     * Trigger the ghast skill
     */
    private void triggerGhastSkill(Arena arena, HappyGhast ghast, Player player) {
        GameGhast gameGhast = null;
        for (GameGhast g : arena.getGhasts().values()) {
            if (g.getHappyGhast().equals(ghast)) {
                gameGhast = g;
                break;
            }
        }

        if (gameGhast == null) return;

        // Use the skill
        gameGhast.useSkill(player);

        // Show cooldown info
        String cooldownInfo = gameGhast.getSkillCooldownInfo();
        Text.send(player, "<gold>技能状态: " + cooldownInfo);
    }
}