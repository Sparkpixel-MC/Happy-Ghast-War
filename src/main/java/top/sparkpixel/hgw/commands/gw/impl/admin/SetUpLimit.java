package top.sparkpixel.hgw.commands.gw.impl.admin;

import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import top.sparkpixel.hgw.HappyGhastWar;
import top.sparkpixel.hgw.commands.gw.GWCommand;
import top.sparkpixel.hgw.game.rule.TemplateType;
import top.sparkpixel.hgw.util.Text;

import java.util.List;
import java.util.stream.Stream;

/**
 * /gw admin setuplimit <template> <amount> (Rules §16): per-team purchase limit for each template type, 0 = unlimited.
 * Written to shop.template-limits in config.yml and effective immediately.
 */
public class SetUpLimit extends GWCommand {

    public SetUpLimit(){
        super("setuplimit");
    }

    @Override
    public void evaluate(HappyGhastWar ghastWar, Player player, String s, List<String> params) {
        evaluate(ghastWar, (CommandSender) player, s, params);
    }

    @Override
    public void evaluate(HappyGhastWar ghastWar, CommandSender sender, String s, List<String> params) {
        if (params.size() < 2) {
            Text.send(sender, "<red>用法：/gw admin setuplimit <模板> <数量>（0 = 不限制）");
            return;
        }
        TemplateType type = TemplateType.byId(params.get(0));
        if (type == null) {
            Text.send(sender, "<red>未知的模板：" + params.get(0) + "。可用："
                    + String.join(", ", Stream.of(TemplateType.values()).map(TemplateType::id).toList()));
            return;
        }
        int limit;
        try {
            limit = Math.max(0, Integer.parseInt(params.get(1)));
        } catch (NumberFormatException e) {
            Text.send(sender, ghastWar.getLanguage(sender instanceof Player player ? player : null)
                    .getContent("commands.missRequireData"));
            return;
        }
        ghastWar.updateRuleConfig(config -> config.set("shop.template-limits." + type.id(), limit));
        Text.send(sender, "<green>已把每队 " + type.id() + " 模板的购买上限设为 <yellow>"
                + (limit == 0 ? "不限制" : String.valueOf(limit)) + "<green>，已写入 config.yml 并立即生效。");
    }

    @Override
    public void complete(HappyGhastWar plugin, CommandSender sender, String alias, List<String> params, List<String> suggestions) {
        if (params.size() <= 1) {
            GWCommand.suggestByParameter(Stream.of(TemplateType.values()).map(TemplateType::id), suggestions,
                    params.isEmpty() ? null : params.getFirst());
        }
    }
}
