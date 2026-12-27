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
 * /gw admin edit &lt;arena&gt;: re-enter an existing arena for editing.
 * Disables the arena, opens its world from the template, teleports the admin to the center in creative mode and allows building.
 * Finish with /gw admin endedit [arena] (publishes the template and re-enables the arena).
 */
public class Edit extends GWCommand {

    public Edit() {
        super("edit");
    }

    @Override
    public void evaluate(HappyGhastWar ghastWar, Player player, String s, List<String> params) {
        if (params.isEmpty()) {
            Text.send(player, ghastWar.getLanguage(player).getContent("commands.missRequireData"));
            Text.send(player, "<yellow>用法：/gw admin edit <场地>");
            return;
        }
        Arena arena = Admin.requireArena(ghastWar, player, params.getFirst());
        if (arena == null) {
            return;
        }
        arena.enterEdit(player).whenComplete((ok, ex) -> {
            if (ex != null) {
                Text.send(player, "<red>进入编辑模式失败: " + ex.getMessage());
                return;
            }
            if (ok) {
                Text.send(player, "<green>已进入场地 <yellow>" + arena.getName() + " <green>的编辑模式：已自动禁用、世界已打开、创造模式可自由搭建。");
                Text.send(player, "<gray>编辑完成后执行 <yellow>/gw admin endedit " + arena.getWorldName()
                        + " <gray>保存模板并重新启用场地。");
            } else {
                Text.send(player, "<red>无法进入编辑模式：场地正在对局/有玩家在场地内，或世界打开失败。");
            }
        });
    }

    @Override
    public void complete(HappyGhastWar plugin, CommandSender sender, String alias, List<String> params, List<String> suggestions) {
        if (params.size() <= 1) {
            suggestByParameter(HappyGhastWar.getArenas().keySet().stream(), suggestions,
                    params.isEmpty() ? null : params.getFirst().toLowerCase(Locale.ROOT));
        }
    }
}
