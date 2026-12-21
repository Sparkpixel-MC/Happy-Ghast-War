package top.sparkpixel.hgw.commands.gw.impl;

import top.sparkpixel.hgw.HappyGhastWar;
import top.sparkpixel.hgw.commands.gw.GWCommand;
import top.sparkpixel.hgw.util.Text;
import org.bukkit.entity.Player;

import java.util.List;

/**
 * /hgw gui: open the arena selection menu. Join actions inside the menu all go through JoinService.
 * Fix: previously in bungee mode opening was rejected when "game selection allowed" was set (the condition was reversed).
 */
public class GUI extends GWCommand {

    public GUI(){
        super("gui", true);
    }

    @Override
    public void evaluate(HappyGhastWar ghastWar, Player player, String s, List<String> params) {
        boolean bungee = ghastWar.getConfig().getBoolean("bungee.enable", false);
        boolean canSelect = ghastWar.getConfig().getBoolean("bungee.can-select-game", true);
        if (bungee && !canSelect) {
            Text.send(player, HappyGhastWar.language.getContent("commands.cant-select-game"));
            return;
        }
        ghastWar.getArenaSelector().openSelector(player);
    }
}
