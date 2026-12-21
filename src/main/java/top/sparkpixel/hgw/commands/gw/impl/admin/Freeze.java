package top.sparkpixel.hgw.commands.gw.impl.admin;

import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import top.sparkpixel.hgw.HappyGhastWar;
import top.sparkpixel.hgw.arena.Arena;
import top.sparkpixel.hgw.commands.gw.GWCommand;
import top.sparkpixel.hgw.util.Text;

import java.util.List;

/**
 * /gw admin freeze [on|off] [arena] (rule 14-8 "freeze match").
 * While frozen: timer, border shrink, out-of-bounds damage, all damage in the arena, resource respawn, and harness regeneration are paused; players can still move and chat.
 */
public class Freeze extends GWCommand {

    public Freeze(){
        super("freeze");
    }

    @Override
    public void evaluate(HappyGhastWar ghastWar, Player player, String s, List<String> params) {
        Arena arena = params.isEmpty() || isSwitch(params.getFirst())
                ? HappyGhastWar.arenas.get(player.getWorld().getName())
                : Admin.requireArena(ghastWar, player, params.getFirst());
        apply(ghastWar, player, arena, params);
    }

    @Override
    public void evaluate(HappyGhastWar ghastWar, CommandSender sender, String s, List<String> params) {
        Arena arena = params.isEmpty() || isSwitch(params.getFirst())
                ? null : Admin.requireArena(ghastWar, sender, params.getFirst());
        if (arena == null && HappyGhastWar.arenas.size() == 1) {
            arena = HappyGhastWar.arenas.values().iterator().next();
        }
        apply(ghastWar, sender, arena, params);
    }

    private static boolean isSwitch(String raw) {
        return raw.equalsIgnoreCase("on") || raw.equalsIgnoreCase("off");
    }

    private static void apply(HappyGhastWar ghastWar, CommandSender sender, Arena arena, List<String> params) {
        if (arena == null) {
            Text.send(sender, "<red>请指定场地。可用：" + String.join(", ", HappyGhastWar.arenas.keySet()));
            return;
        }
        String mode = params.stream().filter(Freeze::isSwitch).findFirst().orElse(null);
        boolean target = mode == null ? !arena.isFrozen() : mode.equalsIgnoreCase("on");
        arena.setFrozen(target);
        Text.send(sender, (target ? "<yellow>场地 " : "<green>场地 ") + arena.getName()
                + (target ? " 已冻结（计时、缩圈与伤害暂停）。" : " 已解除冻结。"));
    }
}
