package top.sparkpixel.hgw.commands.gw.impl;

import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import top.sparkpixel.hgw.HappyGhastWar;
import top.sparkpixel.hgw.commands.gw.GWCommand;
import top.sparkpixel.hgw.game.economy.RuleText;
import top.sparkpixel.hgw.game.rule.Currency;
import top.sparkpixel.hgw.util.Text;

import java.util.List;

/**
 * /gw rules [page]: view a summary of the gameplay rules (rule §3.1 "rules can be viewed during the countdown"). The console can also run it.
 * Text lives in the language pack under {@code rules.page-N} and {@code rules.help.*}, rendered in the sender's language.
 */
public class Rules extends GWCommand {

    private static final int PAGES = 4;

    public Rules(){
        super("rules");
    }

    @Override
    public void evaluate(HappyGhastWar ghastWar, Player player, String s, List<String> params) {
        show(ghastWar, player, page(params));
    }

    @Override
    public void evaluate(HappyGhastWar ghastWar, CommandSender sender, String s, List<String> params) {
        show(ghastWar, sender, page(params));
    }

    private static int page(List<String> params) {
        if (params.isEmpty()) {
            return 1;
        }
        try {
            return Math.max(1, Math.min(PAGES, Integer.parseInt(params.getFirst())));
        } catch (NumberFormatException e) {
            return 1;
        }
    }

    private static void show(HappyGhastWar ghastWar, CommandSender sender, int page) {
        var language = ghastWar.getLanguage(sender instanceof Player player ? player : null);
        for (var line : RuleText.lines(language, "page-" + page)) {
            Text.send(sender, line);
        }
        if (page == 1) {
            // Currency cheat sheet: name (code)
            StringBuilder currencies = new StringBuilder("<gray>" + RuleText.raw(language, "help.currencies") + "<yellow> ");
            boolean first = true;
            for (Currency currency : Currency.values()) {
                if (!first) {
                    currencies.append("<dark_gray>, ");
                }
                currencies.append(RuleText.currencyRaw(language, currency))
                        .append(" <dark_gray>(").append(currency.code()).append(")");
                first = false;
            }
            Text.send(sender, currencies.toString());
        }
        Text.send(sender, RuleText.raw(language, "help.page-hint", String.valueOf(page)));
    }
}
