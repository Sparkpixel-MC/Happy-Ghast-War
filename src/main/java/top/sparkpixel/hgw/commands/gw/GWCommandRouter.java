package top.sparkpixel.hgw.commands.gw;

import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import top.sparkpixel.hgw.HappyGhastWar;
import top.sparkpixel.hgw.commands.gw.impl.*;
import top.sparkpixel.hgw.commands.gw.impl.admin.Admin;
import top.sparkpixel.hgw.commands.gw.impl.debug.Debug;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.entity.Player;
import top.sparkpixel.hgw.util.Text;
import org.jspecify.annotations.NonNull;

import java.io.IOException;
import java.util.*;
import java.util.stream.Stream;

/**
 * Subcommand router for /hgw (aliases /gw, /ghastwar).
 * <p>
 * Fix (audit §5): the console can run diagnostic and admin subcommands; subcommand exceptions are caught and reported uniformly, instead of throwing stack traces to Bukkit.
 */
public class GWCommandRouter implements CommandExecutor, TabExecutor {
    private static final List<GWCommand> COMMANDS = ImmutableList.of(
            new Join(), new Leave(), new GUI(), new Status(), new Stats(), new Admin(), new Debug(),
            new Doctor(), new SelfTest(), new Shop(), new Rules());
    private final HappyGhastWar plugin;
    private final Map<String, GWCommand> commands;

    public GWCommandRouter(HappyGhastWar plugin){
        this.plugin = plugin;
        ImmutableMap.Builder<String, GWCommand> commands = ImmutableMap.builder();

        for(GWCommand command : COMMANDS) {
            command.getCommands().forEach((label) -> commands.put(label, command));
        }

        this.commands = commands.build();
    }

    @Override
    public boolean onCommand(@NonNull CommandSender sender, @NonNull Command command, @NonNull String s, String[] args) {
        try {
            dispatch(sender, command, s, args);
        } catch (Exception e) {
            // Subcommand exceptions are only logged and reported, so Bukkit does not print a context-free "internal error"
            plugin.getLogger().severe("Command /" + s + " " + String.join(" ", args) + " by "
                    + sender.getName() + " failed: " + e.getMessage());
            e.printStackTrace();
            Text.send(sender, "<red>命令执行失败，详情已记录到后台日志。");
        }
        return true;
    }

    private void dispatch(CommandSender sender, Command command, String s, String[] args) throws IOException {
        if (args.length == 0 || args[0].equalsIgnoreCase("help")) {
            boolean hasAdmin = sender.hasPermission("gw.admin") || sender.hasPermission("happyghastwar.admin");
            for (String help : plugin.getLanguage(sender instanceof Player player ? player : null)
                    .getTranslatedList(hasAdmin ? "commands.main-list-admin" : "commands.main-list")) {
                Text.send(sender, help);
            }
            return;
        }
        String search = args[0].toLowerCase(Locale.ROOT);
        GWCommand target = this.commands.get(search);
        if (target == null) {
            Text.send(sender, "<red>Unknown command <gray>" + search);
            return;
        }
        String permission = target.getPermission();
        if (permission != null && !permission.isEmpty() && !sender.hasPermission(permission)) {
            Text.send(sender, "<red>You do not have permission to do this!");
            return;
        }
        List<String> params = Arrays.asList(Arrays.copyOfRange(args, 1, args.length));
        if (sender instanceof Player player) {
            target.evaluate(this.plugin, player, search, params);
        } else {
            if (target.isPlayerSender()) {
                Text.send(sender, plugin.getLanguage(null).getContent("commands.need-player"));
                return;
            }
            target.evaluate(this.plugin, sender, search, params);
        }
    }

    @Override
    public List<String> onTabComplete(@NonNull CommandSender sender, @NonNull Command command, @NonNull String s, String[] args) {
        List<String> suggestions = new ArrayList<>();
        try {
            if (args.length > 1) {
                GWCommand target = this.commands.get(args[0].toLowerCase(Locale.ROOT));
                if (target != null) {
                    target.complete(this.plugin, sender, args[0].toLowerCase(Locale.ROOT),
                            Arrays.asList(Arrays.copyOfRange(args, 1, args.length)), suggestions);
                }
            } else {
                Stream<String> targets = GWCommand.filterByPermission(sender, this.commands.values().stream())
                        .map(GWCommand::getCommand).map(Object::toString);
                GWCommand.suggestByParameter(targets, suggestions, args.length == 0 ? null : args[0]);
            }
        } catch (RuntimeException e) {
            plugin.getLogger().warning("Tab completion for /" + s + " failed: " + e.getMessage());
        }
        return suggestions;
    }
}
