package top.sparkpixel.hgw.commands.gw.impl.admin;

import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import top.sparkpixel.hgw.HappyGhastWar;
import top.sparkpixel.hgw.arena.Arena;
import top.sparkpixel.hgw.commands.gw.GWCommand;
import top.sparkpixel.hgw.util.Text;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.io.IOException;
import java.util.*;
import java.util.stream.Stream;

/**
 * /hgw admin ...: players can run all subcommands; the console can run subcommands that do not depend on position
 * (reload / resetgame / endgame / enable / disable / backup, all taking the arena as a parameter).
 */
public class Admin extends GWCommand {
    private static final Set<String> CONSOLE_SUBCOMMANDS = Set.of("resetgame", "reset", "endgame", "enable", "disable",
            "backup", "freeze", "rollback", "settemplateprice", "setuplimit", "reloadarena", "reloadarenas");
    private static final List<GWCommand> COMMANDS = ImmutableList.of(new Create(), new SetSpawn(), new SetGhastSpawn(),
            new SetGhastAmount(), new SetWait(), new SetCenter(), new SetRadius(), new SetTargetRadius(), new BackUp(),
            new Disable(), new Enable(), new AddChest(), new RemoveChest(), new SetLobby(), new UpgradeGhastArmor(),
            new ResetGame(), new AddZone(), new RemoveZone(), new EndGame(), new Reload(), new Freeze(), new Rollback(),
            new SetTemplatePrice(), new SetUpLimit(), new Replay(), new Spectate(), new ReloadArena(),
            new Edit(), new EndEdit());
    private final Map<String, GWCommand> commands;

    public Admin(){
        // No longer restricted to player senders: the console goes through evaluate(plugin, CommandSender, ...)
        super("admin");

        ImmutableMap.Builder<String, GWCommand> commands = ImmutableMap.builder();

        for (GWCommand command : COMMANDS) {
            command.getCommands().forEach((label) -> commands.put(label, command));
        }

        this.commands = commands.build();
    }

    public void evaluate(HappyGhastWar happyGhastWar, Player commandSender, String s, List<String> params) throws IOException {
        if (params.isEmpty()) {
            for (String help : happyGhastWar.getLanguage(commandSender).getTranslatedList("commands.admin-list")){
                Text.send(commandSender, help);
            }
        } else {
            String search = params.getFirst().toLowerCase(Locale.ROOT);
            GWCommand target = this.commands.get(search);
            if (target == null) {
                Text.send(commandSender, "<red>Unknown command <gray>admin " + search);
            } else {
                String permission = target.getPermission();
                if (permission != null && !permission.isEmpty() && !commandSender.hasPermission(permission)) {
                    Text.send(commandSender, "<red>You do not have permission to do this!");
                } else {
                    target.evaluate(happyGhastWar, commandSender, search, params.subList(1, params.size()));
                }
            }
        }
    }

    @Override
    public void evaluate(HappyGhastWar plugin, CommandSender sender, String s, List<String> params) {
        if (params.isEmpty()) {
            for (String help : plugin.getLanguage(null).getTranslatedList("commands.admin-list-console")) {
                Text.send(sender, help);
            }
            return;
        }
        String search = params.getFirst().toLowerCase(Locale.ROOT);
        String arenaArg = params.size() > 1 ? params.get(1) : null;
        switch (search) {
            case "reload" -> {
                plugin.reloadAll();
                Text.send(sender, "<green>配置已重载（语言 / HUD / 等待世界设置）。");
            }
            case "reloadarena", "reloadarenas" -> {
                List<String> reloaded = plugin.reloadArenaConfigs(arenaArg);
                if (reloaded.isEmpty()) {
                    Text.send(sender, "<red>找不到场地 " + arenaArg + "。可用：" + String.join(", ", HappyGhastWar.getArenas().keySet()));
                } else {
                    Text.send(sender, "<green>已从磁盘重载场地配置: " + String.join(", ", reloaded));
                }
            }
            case "resetgame", "reset" -> {
                Arena arena = requireArena(plugin, sender, arenaArg);
                if (arena != null) {
                    arena.forceReset();
                    Text.send(sender, "<green>场地 " + arena.getName() + " 已提交重置。");
                }
            }
            case "endgame" -> {
                Arena arena = requireArena(plugin, sender, arenaArg);
                if (arena != null) {
                    EndGame.report(sender, arena, EndGame.run(arena, params.size() > 2 ? params.get(2) : null));
                }
            }
            // These subcommands support CommandSender themselves, so pass them straight through
            case "replay" -> {
                GWCommand target = commands.get("replay");
                if (target != null) {
                    target.evaluate(plugin, sender, "replay", params.subList(1, params.size()));
                }
            }
            case "freeze", "rollback", "settemplateprice", "setuplimit" -> {
                GWCommand target = commands.get(search);
                if (target != null) {
                    target.evaluate(plugin, sender, search, params.subList(1, params.size()));
                }
            }
            case "enable" -> setEnabled(plugin, sender, arenaArg, true);
            case "disable" -> setEnabled(plugin, sender, arenaArg, false);
            case "backup" -> {
                Arena arena = requireArena(plugin, sender, arenaArg);
                if (arena != null) {
                    boolean ok = arena.backupWorld();
                    Text.send(sender, ok
                            ? "<green>场地 " + arena.getName() + " 的当前世界已发布为模板。"
                            : "<red>发布失败：场地必须已禁用（/hgw admin disable）、没有玩家且世界已加载。");
                }
            }
            default -> Text.send(sender, "<red>该子命令需要玩家执行（依赖你的位置）。控制台可用："
                    + "<gray>reload | resetgame <场地> | endgame <场地> [队伍] | enable|disable <场地> | backup <场地>"
                    + " | freeze [on|off] <场地> | rollback <场地> | settemplateprice <模板> <价格> | setuplimit <模板> <数量>");
        }
    }

    private void setEnabled(HappyGhastWar plugin, CommandSender sender, String arenaArg, boolean enabled) {
        Arena arena = requireArena(plugin, sender, arenaArg);
        if (arena == null) {
            return;
        }
        arena.setEnable(enabled);
        Text.send(sender, "<green>场地 " + arena.getName() + " 已" + (enabled ? "启用" : "禁用") + "。");
    }

    /** Resolve an arena by world name or display name; when omitted, list all arenas (return it directly if there is only one) */
    public static Arena requireArena(HappyGhastWar plugin, CommandSender sender, String arg) {
        Map<String, Arena> arenas = HappyGhastWar.getArenas();
        if (arenas.isEmpty()) {
            Text.send(sender, "<red>当前没有已注册的场地。");
            return null;
        }
        if (arg == null || arg.isBlank()) {
            if (arenas.size() == 1) {
                return arenas.values().iterator().next();
            }
            Text.send(sender, "<red>请指定场地。可用：" + String.join(", ", arenas.keySet()));
            return null;
        }
        Arena byWorld = arenas.get(arg);
        if (byWorld != null) {
            return byWorld;
        }
        for (Arena arena : arenas.values()) {
            if (arena.getName() != null && arena.getName().equalsIgnoreCase(arg)) {
                return arena;
            }
        }
        Text.send(sender, "<red>找不到场地 " + arg + "。可用：" + String.join(", ", arenas.keySet()));
        return null;
    }

    public void complete(HappyGhastWar plugin, CommandSender sender, String alias, List<String> params, List<String> suggestions) {
        if (params.size() <= 1) {
            Stream<String> targets = filterByPermission(sender, this.commands.values().stream()).map(GWCommand::getCommands).flatMap(Collection::stream);
            suggestByParameter(targets, suggestions, params.isEmpty() ? null : params.getFirst());
        } else {
            String search = params.getFirst().toLowerCase(Locale.ROOT);
            GWCommand target = this.commands.get(search);
            if (target != null) {
                target.complete(plugin, sender, search, params.subList(1, params.size()), suggestions);
            }
            if (params.size() == 2 && CONSOLE_SUBCOMMANDS.contains(search)) {
                suggestByParameter(HappyGhastWar.getArenas().keySet().stream(), suggestions, params.get(1));
            }
        }
    }

    static {
        COMMANDS.forEach((command) -> command.setPermission("gw.admin." + command.getCommand()));
    }
}
