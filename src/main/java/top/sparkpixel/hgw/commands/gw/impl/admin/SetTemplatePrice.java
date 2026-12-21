package top.sparkpixel.hgw.commands.gw.impl.admin;

import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import top.sparkpixel.hgw.HappyGhastWar;
import top.sparkpixel.hgw.commands.gw.GWCommand;
import top.sparkpixel.hgw.game.rule.Cost;
import top.sparkpixel.hgw.game.rule.TemplateType;
import top.sparkpixel.hgw.util.Text;

import java.util.List;
import java.util.stream.Stream;

/**
 * /gw admin settemplateprice <template> <price> (Rules §16).
 * Prices use the rule notation, e.g. {@code 10E}, {@code 14E+2D}. Written to shop.template-prices in config.yml and effective immediately.
 */
public class SetTemplatePrice extends GWCommand {

    public SetTemplatePrice(){
        super("settemplateprice", "templateprice");
    }

    @Override
    public void evaluate(HappyGhastWar ghastWar, Player player, String s, List<String> params) {
        evaluate(ghastWar, (CommandSender) player, s, params);
    }

    @Override
    public void evaluate(HappyGhastWar ghastWar, CommandSender sender, String s, List<String> params) {
        if (params.size() < 2) {
            Text.send(sender, "<red>用法：/gw admin settemplateprice <模板> <价格>，例如 settemplateprice protection 10E");
            return;
        }
        TemplateType type = TemplateType.byId(params.get(0));
        if (type == null) {
            Text.send(sender, "<red>未知的模板：" + params.get(0) + "。可用："
                    + String.join(", ", Stream.of(TemplateType.values()).map(TemplateType::id).toList()));
            return;
        }
        Cost price;
        try {
            price = Cost.parse(params.get(1));
        } catch (IllegalArgumentException e) {
            Text.send(sender, "<red>无法识别的价格：" + params.get(1) + "（写成 10E、14E+2D 这样的形式）");
            return;
        }
        ghastWar.updateRuleConfig(config -> config.set("shop.template-prices." + type.id(), price.format()));
        Text.send(sender, "<green>已把 " + type.id() + " 模板的价格设为 <yellow>" + price.format()
                + "<green>，已写入 config.yml 并立即生效。");
    }

    @Override
    public void complete(HappyGhastWar plugin, CommandSender sender, String alias, List<String> params, List<String> suggestions) {
        if (params.size() <= 1) {
            GWCommand.suggestByParameter(Stream.of(TemplateType.values()).map(TemplateType::id), suggestions,
                    params.isEmpty() ? null : params.getFirst());
        }
    }
}
