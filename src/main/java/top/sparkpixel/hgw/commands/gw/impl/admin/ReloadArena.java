package top.sparkpixel.hgw.commands.gw.impl.admin;

import top.sparkpixel.hgw.HappyGhastWar;
import top.sparkpixel.hgw.commands.gw.GWCommand;
import top.sparkpixel.hgw.util.Text;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.util.List;
import java.util.Locale;

/**
 * /gw admin reloadarena [arena]: re-read arena yml files from disk (all arenas when no argument is given).
 * Manual edits to plugins/HappyGhastWar/arenas/&lt;world&gt;.yml are picked up without restarting the server.
 */
public class ReloadArena extends GWCommand {

    public ReloadArena() {
        super("reloadarena", "reloadarenas");
    }

    @Override
    public void evaluate(HappyGhastWar ghastWar, Player player, String s, List<String> params) {
        String target = params.isEmpty() ? null : params.getFirst();
        List<String> reloaded;
        try {
            reloaded = ghastWar.reloadArenaConfigs(target);
        } catch (RuntimeException e) {
            Text.send(player, "<red>场地配置重载失败: " + e.getMessage());
            return;
        }
        if (reloaded.isEmpty()) {
            Text.send(player, "<red>找不到场地 " + target + "。可用：" + String.join(", ", HappyGhastWar.getArenas().keySet()));
            return;
        }
        Text.send(player, "<green>已从磁盘重载场地配置: <yellow>" + String.join(", ", reloaded));
    }

    @Override
    public void complete(HappyGhastWar plugin, CommandSender sender, String alias, List<String> params, List<String> suggestions) {
        if (params.size() <= 1) {
            suggestByParameter(HappyGhastWar.getArenas().keySet().stream(), suggestions,
                    params.isEmpty() ? null : params.getFirst().toLowerCase(Locale.ROOT));
        }
    }
}
