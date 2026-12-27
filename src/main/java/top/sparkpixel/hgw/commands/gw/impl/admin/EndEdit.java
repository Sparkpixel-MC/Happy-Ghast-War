package top.sparkpixel.hgw.commands.gw.impl.admin;

import top.sparkpixel.hgw.HappyGhastWar;
import top.sparkpixel.hgw.arena.Arena;
import top.sparkpixel.hgw.commands.gw.GWCommand;
import top.sparkpixel.hgw.util.Text;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.util.List;
import java.util.Locale;

/**
 * /gw admin endedit [arena]: finish editing. Publishes the current world as the template,
 * sends the admin back to the lobby and re-enables the arena.
 */
public class EndEdit extends GWCommand {

    public EndEdit() {
        super("endedit");
    }

    @Override
    public void evaluate(HappyGhastWar ghastWar, Player player, String s, List<String> params) {
        Arena arena;
        if (!params.isEmpty()) {
            arena = Admin.requireArena(ghastWar, player, params.getFirst());
            if (arena == null) {
                return;
            }
        } else {
            arena = HappyGhastWar.getArenas().get(player.getWorld().getName());
            if (arena == null) {
                arena = ghastWar.getJoinService().arenaOf(player);
            }
            if (arena == null) {
                Text.send(player, ghastWar.getLanguage(player).getContent("commands.missRequireData"));
                Text.send(player, "<yellow>用法：/gw admin endedit [场地]");
                return;
            }
        }
        if (!arena.isEditing()) {
            Text.send(player, "<red>场地 " + arena.getName() + " 当前不在编辑模式（请先 /gw admin edit " + arena.getWorldName() + "）。");
            return;
        }
        if (arena.finishEdit(player)) {
            Text.send(player, "<green>已保存模板并重新启用场地 <yellow>" + arena.getName() + "。");
        } else {
            Text.send(player, "<red>保存模板失败：请确认场地处于禁用状态、场地内没有对局玩家且世界已打开。");
        }
    }

    @Override
    public void complete(HappyGhastWar plugin, CommandSender sender, String alias, List<String> params, List<String> suggestions) {
        if (params.size() <= 1) {
            suggestByParameter(HappyGhastWar.getArenas().keySet().stream(), suggestions,
                    params.isEmpty() ? null : params.getFirst().toLowerCase(Locale.ROOT));
        }
    }
}
