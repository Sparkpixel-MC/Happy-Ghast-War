package top.sparkpixel.hgw.events.ghast;

import top.sparkpixel.hgw.HappyGhastWar;
import top.sparkpixel.hgw.arena.Arena;
import top.sparkpixel.hgw.game.economy.RuleText;
import top.sparkpixel.hgw.game.team.Team;
import top.sparkpixel.hgw.ghast.GameGhast;
import top.sparkpixel.hgw.util.Text;
import org.bukkit.Bukkit;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.HappyGhast;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDeathEvent;

import java.util.ArrayList;
import java.util.List;

/**
 * Happy Ghast death (Rules §13.3): the team loses one Happy Ghast, and is eliminated immediately if all are lost; the broadcast range for the death message is configurable
 * (the rule says "server-wide broadcast", default is server-wide; with {@code game.ghast-death-broadcast: ARENA} it is sent only to players in this match).
 * The harness and experience on the Happy Ghast do not drop (rule 10.2).
 */
public class GhastDeath implements Listener {

    private final HappyGhastWar ghastWar;

    public GhastDeath(HappyGhastWar ghastWar){
        this.ghastWar = ghastWar;
    }

    @EventHandler
    public void death(EntityDeathEvent e){
        if (e.getEntity() == null || e.getEntity().getType() != EntityType.HAPPY_GHAST) return;
        HappyGhast entity = (HappyGhast) e.getEntity();

        Arena arena = ghastWar.arena(entity.getWorld().getName());
        if (arena == null) return;
        // Only handle Happy Ghasts registered to this match; other stray happy ghasts in the arena are unrelated to the match
        GameGhast ghast = arena.getGhasts().get(entity);
        if (ghast == null) return;

        // Rule 10.2: harnesses cannot drop; the Happy Ghast itself also grants no experience
        e.getDrops().clear();
        e.setDroppedExp(0);
        // Happy Ghast destroyed: harness effects disappear and the binding slot is released
        arena.getSystems().harness().onGhastRemoved(ghast);

        Player killer = entity.getKiller();
        Team killerTeam = killer == null ? null : arena.getPlayerTeam(killer);
        String killerColor = killerTeam == null ? "" : killerTeam.getTeams().getColor();
        String killerName = killer == null ? "" : killer.getName();
        int armorLevel = ghast.getArmorLevel();

        // Copy before iterating: elimination checks update teams and the scoreboard
        List<Team> affectedTeams = new ArrayList<>();
        for (Team team : new ArrayList<>(arena.getTeams())) {
            if (!team.getGhasts().contains(ghast)) {
                continue;
            }
            affectedTeams.add(team);
            broadcast(arena, team.getTeams().getColor(), team.getTeams().getDisplayName(), killerColor, killerName, armorLevel);
        }

        // Must remove the ghast reference from the team before checking for total ghast loss; otherwise checkGhast sees a non-empty list and returns immediately.
        arena.removeGhast(ghast);
        ghast.unregister();
        for (Team team : affectedTeams) {
            // Go through the arena's unified check: all ghasts lost → cannot respawn and eliminated immediately (Rules 2.2 / 13.3)
            arena.checkGhast(team, arena);
        }
        arena.checkWin();
        arena.refreshHud();
    }

    /** Per Rules 13.3, "server-wide broadcast on Happy Ghast death"; each player receives it in their own language */
    private void broadcast(Arena arena, String teamColor, String teamName, String killerColor, String killerName,
                           int armorLevel) {
        boolean serverWide = ghastWar.ruleConfig().isGhastDeathServerBroadcast();
        for (Player player : Bukkit.getOnlinePlayers()) {
            if (!serverWide && !arena.isInGame(player) && !arena.isSpectator(player)) {
                continue;
            }
            String message = ghastWar.getLanguage(player).getContent("game.ghast-kill-chat")
                    .replace("{0}", teamColor)
                    .replace("{1}", teamName)
                    .replace("{2}", killerColor)
                    .replace("{3}", killerName);
            Text.send(player, message);
            if (armorLevel > 0) {
                Text.send(player, RuleText.raw(ghastWar.getLanguage(player), "ghast.armor-level",
                        String.valueOf(armorLevel)));
            }
        }
    }
}
