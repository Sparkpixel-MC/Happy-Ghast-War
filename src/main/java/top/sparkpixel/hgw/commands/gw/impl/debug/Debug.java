package top.sparkpixel.hgw.commands.gw.impl.debug;

import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import top.sparkpixel.hgw.HappyGhastWar;
import top.sparkpixel.hgw.arena.Arena;
import top.sparkpixel.hgw.commands.gw.GWCommand;
import top.sparkpixel.hgw.commands.gw.impl.admin.Admin;
import top.sparkpixel.hgw.game.team.Team;
import top.sparkpixel.hgw.util.Text;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.io.IOException;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Stream;

/**
 * /hgw debug - admin debug command
 * <ul>
 *   <li>/hgw debug info [arena] - print internal arena state (stage/state machine/teams/ghasts/resource point count); from the console, an arena argument is required unless there is only one arena</li>
 *   <li>/hgw debug start - (player) skip waiting and start the countdown immediately</li>
 * </ul>
 */
public class Debug extends GWCommand {
    private static final List<GWCommand> COMMANDS = ImmutableList.of(new DebugInfo(), new DebugStart());
    private final Map<String, GWCommand> commands;

    public Debug(){
        super("debug");

        ImmutableMap.Builder<String, GWCommand> commands = ImmutableMap.builder();

        for (GWCommand command : COMMANDS) {
            command.getCommands().forEach((label) -> commands.put(label, command));
        }

        this.commands = commands.build();
    }

    @Override
    public void evaluate(HappyGhastWar happyGhastWar, Player commandSender, String s, List<String> params) throws IOException {
        dispatch(happyGhastWar, commandSender, params);
    }

    @Override
    public void evaluate(HappyGhastWar happyGhastWar, CommandSender sender, String s, List<String> params) {
        dispatch(happyGhastWar, sender, params);
    }

    private void dispatch(HappyGhastWar happyGhastWar, CommandSender commandSender, List<String> params) {
        if (params.isEmpty()) {
            Text.send(commandSender, "<gold>/hgw debug info <gray>- 打印场地内部状态");
            Text.send(commandSender, "<gold>/hgw debug start <gray>- 跳过等待立刻开始倒计时");
        } else {
            String search = params.getFirst().toLowerCase(Locale.ROOT);
            GWCommand target = this.commands.get(search);
            if (target == null) {
                Text.send(commandSender, "<red>Unknown command <gray>debug " + search);
            } else {
                String permission = target.getPermission();
                if (permission != null && !permission.isEmpty() && !commandSender.hasPermission(permission)) {
                    Text.send(commandSender, "<red>You do not have permission to do this!");
                } else if (!(commandSender instanceof Player) && target.isPlayerSender()) {
                    Text.send(commandSender, happyGhastWar.getLanguage(null).getContent("commands.need-player"));
                } else if (commandSender instanceof Player player) {
                    try {
                        target.evaluate(happyGhastWar, player, search, params.subList(1, params.size()));
                    } catch (IOException e) {
                        Text.send(commandSender, "<red>debug " + search + " 执行失败: " + e.getMessage());
                        happyGhastWar.getLogger().warning("debug " + search + " failed: " + e.getMessage());
                    }
                } else {
                    target.evaluate(happyGhastWar, commandSender, search, params.subList(1, params.size()));
                }
            }
        }
    }

    @Override
    public void complete(HappyGhastWar plugin, CommandSender sender, String alias, List<String> params, List<String> suggestions) {
        if (params.size() <= 1) {
            Stream<String> targets = filterByPermission(sender, this.commands.values().stream()).map(GWCommand::getCommands).flatMap(Collection::stream);
            suggestByParameter(targets, suggestions, params.isEmpty() ? null : params.getFirst());
        }
    }

    static {
        COMMANDS.forEach((command) -> command.setPermission("gw.debug." + command.getCommand()));
    }

    /** /hgw debug info */
    private static class DebugInfo extends GWCommand {
        DebugInfo() {
            super("info");
        }

        @Override
        public void evaluate(HappyGhastWar happyGhastWar, Player player, String s, List<String> params) {
            evaluate(happyGhastWar, (CommandSender) player, s, params);
        }

        @Override
        public void evaluate(HappyGhastWar happyGhastWar, CommandSender sender, String s, List<String> params) {
            Arena arena;
            if (!params.isEmpty()) {
                arena = Admin.requireArena(happyGhastWar, sender, params.getFirst());
            } else if (sender instanceof Player player) {
                arena = HappyGhastWar.arenas.get(player.getWorld().getName());
                if (arena == null) {
                    Text.send(sender, "<red>你不在任何竞技场世界");
                    return;
                }
            } else {
                arena = Admin.requireArena(happyGhastWar, sender, null);
            }
            if (arena == null) {
                return;
            }
            StringBuilder sb = new StringBuilder();
            sb.append("<gold>=== Debug: ").append(arena.getName()).append(" ===\n");
            sb.append("<yellow>世界: <white>").append(arena.getWorldName())
                    .append(arena.isWorldOpen() ? " (已加载)" : " (未加载)").append("\n");
            sb.append("<yellow>状态: <white>").append(arena.status).append("  <yellow>阶段: <white>").append(arena.stage)
                    .append("  <yellow>阶段剩余: <white>").append(arena.bossBarTime).append("\n");
            sb.append("<yellow>对局ID: <white>").append(arena.getGameId().isEmpty() ? "-" : arena.getGameId())
                    .append("  <yellow>经过: <white>").append(arena.getElapsedSeconds()).append("s\n");
            sb.append("<yellow>玩家: <white>").append(arena.getPlayers().size())
                    .append("  <yellow>队伍: <white>").append(arena.getTeams().size())
                    .append("  <yellow>乐魂: <white>").append(arena.getGhasts().size()).append("\n");
            sb.append("<yellow>资源点: <white>").append(arena.getResources().size())
                    .append("  <yellow>空投: <white>").append(arena.getActiveAirdrops().size())
                    .append("  <yellow>局内任务: <white>").append(arena.getTasks().activeCount()).append("\n");
            sb.append("<yellow>缩圈: <white>").append(arena.circleShrinker == null ? "未启动" : arena.circleShrinker.getStatus()).append("\n");
            for (Team team : arena.getTeams()) {
                sb.append(team.getTeams().getColor()).append("[").append(team.getTeams().getDisplayName()).append("]")
                        .append("<white> 玩家x").append(team.getSize()).append(" 乐魂x").append(team.getGhastSize())
                        .append(" 复活:").append(team.isCanRespawn()).append(" 存活:").append(team.isAlive()).append("\n");
            }
            Text.send(sender, sb.toString());
        }
    }

    /** /hgw debug start */
    private static class DebugStart extends GWCommand {
        DebugStart() {
            super("start", true);
        }

        @Override
        public void evaluate(HappyGhastWar happyGhastWar, Player player, String s, List<String> params) {
            Arena arena = HappyGhastWar.arenas.get(player.getWorld().getName());
            if (arena == null) {
                Text.send(player, "<red>你不在任何竞技场世界");
                return;
            }
            if (arena.status != Arena.GameStatus.WAIT && arena.status != Arena.GameStatus.COUNTING) {
                Text.send(player, "<red>游戏已经开始，无法跳过等待");
                return;
            }
            if (arena.getPlayers().isEmpty()) {
                Text.send(player, "<red>场地内没有玩家，先 /hgw join 加入");
                return;
            }
            // While a countdown is running, the old task must be cancelled before switching back to WAIT, otherwise the old countdown task is overwritten and left orphaned
            if (arena.status == Arena.GameStatus.COUNTING && arena.countTask != null){
                arena.countTask.cancel();
                arena.countTask = null;
            }
            arena.status = Arena.GameStatus.WAIT;
            Text.send(player, "<green>已跳过等待，倒计时即将开始（如人数不足仍无法开始）");
        }
    }
}
