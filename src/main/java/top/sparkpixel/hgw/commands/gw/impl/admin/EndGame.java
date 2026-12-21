package top.sparkpixel.hgw.commands.gw.impl.admin;

import top.sparkpixel.hgw.HappyGhastWar;
import top.sparkpixel.hgw.arena.Arena;
import top.sparkpixel.hgw.commands.gw.GWCommand;
import top.sparkpixel.hgw.util.Text;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.util.List;

/**
 * /gw admin endgame [arena] [team]: admin declares the match over (rules 2.1-3 / 2.3-4).
 * If a team is specified, that team is declared the winner (adjudication after a timeout draw); otherwise, if exactly one team is not eliminated it is declared the winner, and otherwise it is recorded as a draw.
 */
public class EndGame extends GWCommand {

    public EndGame(){
        super("endgame", true);
    }

    @Override
    public void evaluate(HappyGhastWar ghastWar, Player player, String s, List<String> params) {
        Arena arena = params.isEmpty()
                ? HappyGhastWar.arenas.get(player.getWorld().getName())
                : Admin.requireArena(ghastWar, player, params.getFirst());
        if (arena == null) {
            Text.send(player, "<red>你不在任何竞技场中");
            return;
        }
        report(player, arena, run(arena, params.size() > 1 ? params.get(1) : null));
    }

    /** Perform the decision: returns 0 = ended, 1 = no match in progress, 2 = team does not exist */
    static int run(Arena arena, String team) {
        Arena.Teams decided = null;
        if (team != null && !team.isBlank()) {
            try {
                decided = Arena.Teams.valueOf(team.trim().toUpperCase(java.util.Locale.ROOT));
            } catch (IllegalArgumentException e) {
                return 2;
            }
        }
        return arena.adminEndGame(decided);
    }

    static void report(CommandSender sender, Arena arena, int result) {
        switch (result) {
            case 0 -> Text.send(sender, "<green>场地 " + arena.getName() + " 的对局已判定结束。");
            case 2 -> Text.send(sender, "<red>本局没有这支队伍。可用队伍：" + arena.getTeams().stream()
                    .map(team -> team.getTeams().name()).toList());
            default -> Text.send(sender, "<red>场地 " + arena.getName() + " 当前没有进行中的对局。");
        }
    }
}
