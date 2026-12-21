package top.sparkpixel.hgw.commands.gw.impl;

import top.sparkpixel.hgw.HappyGhastWar;
import top.sparkpixel.hgw.commands.gw.GWCommand;
import top.sparkpixel.hgw.util.Text;
import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * /hgw selftest &lt;world | schedule --simulate | stats --dry-run | hud &lt;player&gt;&gt; - in-plugin self-tests.
 * <p>
 * Output is PASS / FAIL / INFO lines prefixed with {@code [HGW-SELFTEST]}; the world group opens an in-memory clone of a template and cleans it up when done,
 * while the other three groups do not modify any game data. The console can run all self-tests except hud (hud requires specifying an online player).
 */
public class SelfTest extends GWCommand {

    private static final String USAGE = "<gold>/hgw selftest <gray>&lt;world | schedule --simulate | stats --dry-run | hud <玩家> | rules&gt;";

    public SelfTest() {
        super("selftest", "diag");
        setPermission("gw.admin.selftest");
    }

    @Override
    public void evaluate(HappyGhastWar plugin, Player player, String s, List<String> params) {
        dispatch(plugin, player, params);
    }

    @Override
    public void evaluate(HappyGhastWar plugin, CommandSender sender, String s, List<String> params) {
        dispatch(plugin, sender, params);
    }

    private void dispatch(HappyGhastWar plugin, CommandSender sender, List<String> params) {
        if (plugin.getSelfTests() == null) {
            Text.send(sender, "[HGW-SELFTEST] FAIL  selftest-missing  自检模块未初始化");
            return;
        }
        List<String> params2 = new ArrayList<>();
        for (String param : params) {
            if (param != null && !param.isBlank()) {
                params2.add(param);
            }
        }
        if (params2.isEmpty()) {
            Text.send(sender, USAGE);
            return;
        }
        String suite = params2.getFirst().toLowerCase(Locale.ROOT);
        List<String> args = params2.subList(1, params2.size());
        try {
            plugin.getSelfTests().run(suite, args, result -> {
                for (String line : result.lines()) {
                    Text.send(sender, line);
                }
                Text.send(sender, (result.passed() ? "<green>" : "<red>") + "[HGW-SELFTEST] "
                        + result.suite() + " 整体结果: " + (result.passed() ? "PASS" : "FAIL"));
            });
        } catch (IllegalArgumentException e) {
            Text.send(sender, "<red>" + e.getMessage());
            Text.send(sender, USAGE);
        }
    }

    @Override
    public void complete(HappyGhastWar plugin, CommandSender sender, String alias, List<String> params, List<String> suggestions) {
        if (params.size() == 1) {
            suggestByParameter(java.util.stream.Stream.of("world", "schedule", "stats", "hud", "rules"), suggestions, params.getFirst());
        } else if (params.size() == 2 && params.getFirst().equalsIgnoreCase("hud")) {
            suggestByParameter(Bukkit.getOnlinePlayers().stream().map(Player::getName), suggestions, params.get(1));
        } else if (params.size() == 2 && (params.getFirst().equalsIgnoreCase("schedule") || params.getFirst().equalsIgnoreCase("stats"))) {
            String flag = params.getFirst().equalsIgnoreCase("schedule") ? "--simulate" : "--dry-run";
            suggestByParameter(java.util.stream.Stream.of(flag), suggestions, params.get(1));
        }
    }
}
