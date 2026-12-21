package top.sparkpixel.hgw.commands.gw.impl;

import top.sparkpixel.hgw.HappyGhastWar;
import top.sparkpixel.hgw.arena.Arena;
import top.sparkpixel.hgw.commands.gw.GWCommand;
import top.sparkpixel.hgw.schedule.JoinService;
import top.sparkpixel.hgw.util.SoundUtil;
import top.sparkpixel.hgw.util.Text;
import org.bukkit.Sound;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.util.List;
import java.util.stream.Stream;

/**
 * /hgw join [arena name]: auto-selects when no argument is given (waiting-world mode = assign a waiting world; legacy = the joinable arena with the most players).
 * All capacity/enabled/config checks happen in {@link JoinService} and {@link Arena#addPlayer(Player)}.
 */
public class Join extends GWCommand {
    public Join(){
        super("join", true);
    }

    public void evaluate(HappyGhastWar ghastWar, Player player, String s, List<String> params) {
        JoinService joinService = ghastWar.getJoinService();
        if (!params.isEmpty()){
            // Fix: the condition was previously reversed (it rejected when selection was allowed). Only reject joins with an argument when this node server does not allow players to choose an arena.
            boolean bungee = ghastWar.getConfig().getBoolean("bungee.enable",false);
            boolean canSelect = ghastWar.getConfig().getBoolean("bungee.can-select-game", true);
            if (bungee && !canSelect){
                Text.send(player, ghastWar.getLanguage(player).getContent("commands.cant-select-game"));
                return;
            }
        }
        JoinService.Result result = params.isEmpty() ? joinService.join(player)
                : joinService.joinArena(player, params.getFirst());
        if (result == JoinService.Result.JOINED){
            SoundUtil.play(player, "arena-join", Sound.ENTITY_PLAYER_LEVELUP, 1.0f, 1.0f);
        }
    }

    @Override
    public void complete(HappyGhastWar happyGhastWar, CommandSender sender, String alias, List<String> params, List<String> suggestions) {
        if (params.size() <= 1) {
            Stream<String> names = HappyGhastWar.getArenas().values().stream().filter(Arena::isEnable).map(Arena::getWorldName);
            suggestByParameter(names, suggestions, params.isEmpty() ? null : params.getFirst());
        }
    }
}
