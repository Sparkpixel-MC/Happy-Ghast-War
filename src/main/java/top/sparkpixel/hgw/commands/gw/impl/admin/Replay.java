package top.sparkpixel.hgw.commands.gw.impl.admin;

import top.sparkpixel.hgw.HappyGhastWar;
import top.sparkpixel.hgw.commands.gw.GWCommand;
import top.sparkpixel.hgw.game.economy.RuleText;
import top.sparkpixel.hgw.game.replay.ReplayService;
import top.sparkpixel.hgw.util.Text;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.util.List;
import java.util.stream.Stream;

/**
 * {@code /gw admin replay}: list recorded matches; {@code /gw admin replay <match ID>} plays one back in an idle arena;
 * {@code /gw admin replay stop} ends viewing (rule 14-8 "admins can replay matches").
 * Playback requires entering the arena world, so it can only be run by a player.
 */
public class Replay extends GWCommand {

    public Replay() {
        super("replay");
    }

    @Override
    public void evaluate(HappyGhastWar plugin, Player player, String s, List<String> params) {
        ReplayService replay = plugin.replay();
        if (replay == null || !replay.isEnabled()) {
            Text.send(player, RuleText.line(plugin.getLanguage(player), "replay.disabled"));
            return;
        }
        if (params.isEmpty()) {
            replay.list(player);
            return;
        }
        String first = params.getFirst();
        if (first.equalsIgnoreCase("stop") || first.equalsIgnoreCase("list")) {
            if (first.equalsIgnoreCase("stop")) {
                replay.stop(player);
            } else {
                replay.list(player);
            }
            return;
        }
        replay.open(player, String.join(" ", params));
    }

    @Override
    public void evaluate(HappyGhastWar plugin, CommandSender sender, String s, List<String> params) {
        if (sender instanceof Player player) {
            evaluate(plugin, player, s, params);
            return;
        }
        Text.send(sender, RuleText.line(plugin.getLanguage(null), "replay.player-only"));
    }

    @Override
    public void complete(HappyGhastWar plugin, CommandSender sender, String alias, List<String> params, List<String> suggestions) {
        if (params.size() == 1) {
            ReplayService replay = plugin.replay();
            Stream<String> options = replay == null ? Stream.of("list", "stop")
                    : Stream.concat(Stream.of("list", "stop"), replay.ids().stream().limit(20));
            suggestByParameter(options, suggestions, params.getFirst());
        }
    }
}
