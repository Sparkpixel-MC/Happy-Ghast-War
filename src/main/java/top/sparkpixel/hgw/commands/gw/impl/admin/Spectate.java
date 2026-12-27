package top.sparkpixel.hgw.commands.gw.impl.admin;

import top.sparkpixel.hgw.HappyGhastWar;
import top.sparkpixel.hgw.arena.Arena;
import top.sparkpixel.hgw.commands.gw.GWCommand;
import top.sparkpixel.hgw.util.Text;
import org.bukkit.entity.Player;

import java.util.List;
import java.util.Locale;

/**
 * /gw admin spectate [arena]: an admin joins a running match as an invisible spectator with the in-game scoreboard/HUD.
 * Use /gw leave to exit.
 */
public class Spectate extends GWCommand {
    public Spectate() {
        super("spectate");
    }

    @Override
    public void evaluate(HappyGhastWar plugin, Player player, String s, List<String> params) {
        Arena arena;
        if (!params.isEmpty()) {
            arena = Admin.requireArena(plugin, player, params.getFirst());
        } else {
            arena = HappyGhastWar.getArenas().get(player.getWorld().getName());
            if (arena == null) {
                arena = plugin.getJoinService().arenaOf(player);
            }
            if (arena == null) {
                arena = Admin.requireArena(plugin, player, null);
            }
        }
        if (arena == null) {
            return;
        }
        if (!arena.enterAdminSpectator(player)) {
            Text.send(player, plugin.getLanguage(player).getContent("rules.spectator.admin-fail"));
        }
    }

    @Override
    public void complete(HappyGhastWar plugin, org.bukkit.command.CommandSender sender, String alias, List<String> params, List<String> suggestions) {
        if (params.size() <= 1) {
            suggestByParameter(HappyGhastWar.getArenas().keySet().stream(), suggestions,
                    params.isEmpty() ? null : params.getFirst().toLowerCase(Locale.ROOT));
        }
    }
}
