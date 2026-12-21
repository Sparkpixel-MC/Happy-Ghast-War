package top.sparkpixel.hgw.commands.gw.impl.admin;

import top.sparkpixel.hgw.HappyGhastWar;
import top.sparkpixel.hgw.arena.Arena;
import top.sparkpixel.hgw.commands.gw.GWCommand;
import top.sparkpixel.hgw.util.Text;
import org.bukkit.entity.Player;

import java.util.List;

/**
 * /gw admin resetgame [arena] - forcibly reset an arena's match (terminate the match, send players away, close and reload the world).
 */
public class ResetGame extends GWCommand {

    public ResetGame(){
        super("resetgame", true, "reset");
    }

    @Override
    public void evaluate(HappyGhastWar ghastWar, Player player, String s, List<String> params) {
        Arena arena;
        if (params.isEmpty()) {
            arena = HappyGhastWar.arenas.get(player.getWorld().getName());
            if (arena == null) {
                Text.send(player, "<red>你不在任何竞技场中");
                return;
            }
        } else {
            arena = Admin.requireArena(ghastWar, player, params.getFirst());
            if (arena == null) {
                return;
            }
        }
        Text.send(player, "<yellow>场地 " + arena.getName() + " 正在重置...");
        arena.forceReset();
    }
}
