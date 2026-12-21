package top.sparkpixel.hgw.commands.gw.impl.admin;

import top.sparkpixel.hgw.HappyGhastWar;
import top.sparkpixel.hgw.commands.gw.GWCommand;
import top.sparkpixel.hgw.util.Text;
import org.bukkit.entity.Player;

import java.util.List;

/**
 * /gw admin reload: reload configuration (rule §16). Does not affect matches in progress.
 */
public class Reload extends GWCommand {

    public Reload(){
        super("reload", true);
    }

    @Override
    public void evaluate(HappyGhastWar ghastWar, Player player, String s, List<String> params) {
        ghastWar.reloadAll();
        Text.send(player, "<green>配置已重载（语言 / HUD / 等待世界设置）。");
    }
}
