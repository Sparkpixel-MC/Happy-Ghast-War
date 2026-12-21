package top.sparkpixel.hgw.commands.gw.impl;

import top.sparkpixel.hgw.HappyGhastWar;
import top.sparkpixel.hgw.commands.gw.GWCommand;
import top.sparkpixel.hgw.util.Text;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.util.List;

/**
 * /hgw doctor - runtime health check (read-only).
 * <p>
 * This is the "diagnostic entry point that does not depend on chat" required by the task brief: run {@code console /hgw doctor} from the console,
 * and the output is OK / WARN / FAIL lines prefixed with {@code [HGW-DOCTOR]}, which can be pasted directly back to the development side for analysis.
 */
public class Doctor extends GWCommand {

    public Doctor() {
        super("doctor");
        setPermission("gw.admin.doctor");
    }

    @Override
    public void evaluate(HappyGhastWar plugin, Player player, String s, List<String> params) {
        evaluate(plugin, (CommandSender) player, s, params);
    }

    @Override
    public void evaluate(HappyGhastWar plugin, CommandSender sender, String s, List<String> params) {
        if (plugin.getDoctor() == null) {
            Text.send(sender, "[HGW-DOCTOR] FAIL  doctor-missing  诊断模块未初始化");
            return;
        }
        top.sparkpixel.hgw.diagnostics.Doctor.Report report = plugin.getDoctor().run();
        for (String line : report.render()) {
            Text.send(sender, line);
        }
    }
}
