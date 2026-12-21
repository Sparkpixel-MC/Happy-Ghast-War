package top.sparkpixel.hgw.commands.gw.impl.admin;

import top.sparkpixel.hgw.HappyGhastWar;
import top.sparkpixel.hgw.arena.Arena;
import top.sparkpixel.hgw.arena.ArenaConfig;
import top.sparkpixel.hgw.commands.gw.GWCommand;
import top.sparkpixel.hgw.util.Text;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;

import java.util.List;
import java.util.Locale;

/**
 * /gw admin addzone <resource type> - set the block you are looking at as a neutral resource point center (10-block radius).
 * Resources in a neutral zone respawn twice as fast as in normal areas, and mining there is broadcast to the whole map (improvement suggestion 3.1).
 * Resource type (used for display): iron / copper / coal / wood
 */
public class AddZone extends GWCommand {

    private static final List<String> TYPES = List.of("iron", "copper", "coal", "wood");

    public AddZone(){
        super("addzone");
    }

    @Override
    public void evaluate(HappyGhastWar ghastWar, Player player, String s, List<String> params) {
        if (!HappyGhastWar.arenas.containsKey(player.getWorld().getName())){
            Text.send(player, ghastWar.getLanguage(player).getContent("commands.gameNotFound"));
            return;
        }

        if (params.isEmpty()){
            Text.send(player, "<red>用法: /gw admin addzone <iron|copper|coal|wood>");
            return;
        }
        String type = params.getFirst().toLowerCase(Locale.ROOT);
        if (!TYPES.contains(type)) {
            Text.send(player, "<red>资源类型必须是 iron / copper / coal / wood");
            return;
        }

        Arena arena = HappyGhastWar.arenas.get(player.getWorld().getName());
        ArenaConfig arenaConfig = arena.getArenaConfig();

        Block block = player.getTargetBlockExact(6);
        if (block == null){
            Text.send(player, ghastWar.getLanguage(player).getContent("commands.target-empty"));
            return;
        }

        arenaConfig.addNeutralZone(block.getLocation(), type);
        Text.send(player, ghastWar.getLanguage(player).getContent("commands.setSuccess")
                + " <gray>(中立区: " + type + " @ " + block.getX() + "," + block.getY() + "," + block.getZ() + ")");
    }

    @Override
    public void complete(HappyGhastWar happyGhastWar, org.bukkit.command.CommandSender sender, String alias, List<String> params, List<String> suggestions) {
        if (params.size() <= 1) {
            suggestByParameter(TYPES.stream(), suggestions, params.isEmpty() ? null : params.getFirst());
        }
    }
}
