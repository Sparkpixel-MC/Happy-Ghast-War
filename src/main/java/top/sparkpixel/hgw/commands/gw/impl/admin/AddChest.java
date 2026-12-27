package top.sparkpixel.hgw.commands.gw.impl.admin;

import top.sparkpixel.hgw.HappyGhastWar;
import top.sparkpixel.hgw.arena.Arena;
import top.sparkpixel.hgw.arena.ArenaConfig;
import top.sparkpixel.hgw.commands.gw.GWCommand;
import top.sparkpixel.hgw.util.Text;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import top.sparkpixel.hgw.game.rule.CrateLoot.CrateTier;

import java.util.Locale;

import java.util.List;

public class AddChest extends GWCommand {
    public AddChest(){
        super("addchest");
    }

    public void evaluate(HappyGhastWar ghastWar, Player player, String s, List<String> params) {
        World world = player.getWorld();
        if (!HappyGhastWar.arenas.containsKey(world.getName())){
            Text.send(player, HappyGhastWar.language.getContent("commands.gameNotFound"));
            return;
        }

        Arena arena = HappyGhastWar.arenas.get(world.getName());
        ArenaConfig arenaConfig = arena.getArenaConfig();

        Block block = player.getTargetBlockExact(5);
        if (block == null){
            Text.send(player, HappyGhastWar.language.getContent("commands.target-empty"));
            return;
        }
        if (block.getType() != Material.CHEST){
            Text.send(player, HappyGhastWar.language.getContent("commands.type-not-chest"));
            return;
        }

        // Rule §7.2: crates come in normal / rare / center tiers; "team" registers a shared team chest block;
        // no argument = default tier (config.yml crates.default-tier)
        String tier = params.isEmpty() ? null : params.getFirst();
        boolean team = tier != null && (tier.equalsIgnoreCase("team") || tier.equals("队伍箱"));
        CrateTier parsed = team || tier == null ? null : CrateTier.byId(tier);
        if (tier != null && !team && parsed == null) {
            Text.send(player, "<red>未知的箱子类型：" + tier + "。可用：normal（普通）/ rare（稀有）/ center（中心）/ team（队伍箱）");
            return;
        }
        arenaConfig.addChest(block.getLocation(), team ? "team" : (parsed == null ? null : parsed.name().toLowerCase(Locale.ROOT)));

        Text.send(player, HappyGhastWar.language.getContent("commands.setSuccess"));
    }
}
