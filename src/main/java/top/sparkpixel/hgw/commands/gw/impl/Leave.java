package top.sparkpixel.hgw.commands.gw.impl;

import top.sparkpixel.hgw.HappyGhastWar;
import top.sparkpixel.hgw.commands.gw.GWCommand;
import top.sparkpixel.hgw.util.Text;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.util.List;

/**
 * /hgw leave: leave the current waiting world or match (always through {@code JoinService.leave}).
 */
public class Leave extends GWCommand {
    public Leave(){
        super("leave", true);
    }

    public void evaluate(HappyGhastWar ghastWar, Player player, String s, List<String> params) {
        ghastWar.getJoinService().leave(player);
    }

    @Override
    public void evaluate(HappyGhastWar plugin, CommandSender sender, String s, List<String> params) {
        Text.send(sender, plugin.getLanguage(null).getContent("commands.need-player"));
    }
}
