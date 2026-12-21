package top.sparkpixel.hgw.commands.gw.impl.admin;

import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import top.sparkpixel.hgw.HappyGhastWar;
import top.sparkpixel.hgw.arena.Arena;
import top.sparkpixel.hgw.commands.gw.GWCommand;
import top.sparkpixel.hgw.util.Text;

import java.util.List;

/**
 * /gw admin rollback <arena> (rule 14-8 "rollback"): terminate the current match and restore the arena world from the template.
 * <p>
 * Templates are read-only at runtime, so "rollback" means discarding the current world and re-reading from the template; the state restored is the template last
 * published by {@code /gw admin backup}. Aborted matches are recorded in statistics as an "admin reset".
 */
public class Rollback extends GWCommand {

    public Rollback(){
        super("rollback");
    }

    @Override
    public void evaluate(HappyGhastWar ghastWar, Player player, String s, List<String> params) {
        Arena arena = params.isEmpty() ? HappyGhastWar.arenas.get(player.getWorld().getName())
                : Admin.requireArena(ghastWar, player, params.getFirst());
        apply(ghastWar, player, arena);
    }

    @Override
    public void evaluate(HappyGhastWar ghastWar, CommandSender sender, String s, List<String> params) {
        apply(ghastWar, sender, Admin.requireArena(ghastWar, sender, params.isEmpty() ? null : params.getFirst()));
    }

    private static void apply(HappyGhastWar ghastWar, CommandSender sender, Arena arena) {
        if (arena == null) {
            Text.send(sender, "<red>请指定场地。可用：" + String.join(", ", HappyGhastWar.arenas.keySet()));
            return;
        }
        arena.forceReset();
        Text.send(sender, "<green>场地 " + arena.getName() + " 已回档到模板（当前对局已中止，玩家已送回大厅）。");
    }
}
