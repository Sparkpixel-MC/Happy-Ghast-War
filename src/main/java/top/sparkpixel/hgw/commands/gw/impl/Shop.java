package top.sparkpixel.hgw.commands.gw.impl;

import org.bukkit.entity.Player;
import top.sparkpixel.hgw.HappyGhastWar;
import top.sparkpixel.hgw.arena.Arena;
import top.sparkpixel.hgw.commands.gw.GWCommand;

import java.util.List;

/**
 * /gw shop: open the core shop (rule §7). Waiting and countdown phases are preview-only (rule §3.1 "shop preview").
 */
public class Shop extends GWCommand {

    public Shop(){
        super("shop", true);
    }

    @Override
    public void evaluate(HappyGhastWar ghastWar, Player player, String s, List<String> params) {
        Arena arena = ghastWar.getJoinService().arenaOf(player);
        if (arena == null || !arena.isEnable() || !arena.isInGame(player)) {
            ghastWar.getArenaSelector().openSelector(player);
            return;
        }
        arena.getSystems().shop().open(player);
    }
}
