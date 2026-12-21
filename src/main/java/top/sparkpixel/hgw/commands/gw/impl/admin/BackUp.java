package top.sparkpixel.hgw.commands.gw.impl.admin;

import top.sparkpixel.hgw.HappyGhastWar;
import top.sparkpixel.hgw.arena.Arena;
import top.sparkpixel.hgw.commands.gw.GWCommand;
import top.sparkpixel.hgw.util.Text;
import org.bukkit.entity.Player;

import java.util.List;

/**
 * /gw admin backup &lt;arena&gt; (Rules §16).
 * <p>
 * Semantics fix (audit H-06): previously it copied an anvil directory that does not exist in a Slime world, which always failed yet reported success.
 * It now means "publish the arena's current world as a template" — this is the **only** operation during runtime that writes to template files,
 * so the arena must be disabled and have no players/match, to avoid publishing a dirty in-progress world.
 */
public class BackUp extends GWCommand {
    public BackUp(){
        super("backup");
    }

    public void evaluate(HappyGhastWar ghastWar, Player player, String s, List<String> params) {
        if (params.isEmpty()){
            Text.send(player, ghastWar.getLanguage(player).getContent("commands.missRequireData"));
            return;
        }
        Arena arena = Admin.requireArena(ghastWar, player, params.getFirst());
        if (arena == null) {
            return;
        }
        boolean ok = arena.backupWorld();
        Text.send(player, ok
                ? "<green>场地 " + arena.getName() + " 的当前世界已发布为模板。"
                : "<red>发布失败：请先 /gw admin disable 该场地，并确保场地内没有玩家且世界已加载。");
    }
}
