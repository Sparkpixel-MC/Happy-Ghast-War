package top.sparkpixel.hgw.commands.gw.impl;

import top.sparkpixel.hgw.HappyGhastWar;
import top.sparkpixel.hgw.arena.Arena;
import top.sparkpixel.hgw.commands.gw.GWCommand;
import top.sparkpixel.hgw.game.economy.RuleText;
import top.sparkpixel.hgw.util.Language;
import top.sparkpixel.hgw.util.Text;
import org.bukkit.entity.Player;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * {@code /gw stats}: show this match's stats while in a match; otherwise show server-wide lifetime records (an operational feature outside rule 14-8).
 * Lifetime records come from Redis (shared across game servers) and require {@code stats.redis.enabled=true}.
 */
public class Stats extends GWCommand {

    public Stats(){
        super("stats", true, "statistic");
    }

    @Override
    public void evaluate(HappyGhastWar plugin, Player player, String s, List<String> params) {
        Arena arena = findArena(player);
        if (arena != null && arena.getPlayers().contains(player)) {
            arena.getStatistics().showPlayerStats(player);
            return;
        }
        Language language = plugin.getLanguage(player);
        if (!plugin.getConfig().getBoolean("stats.redis.enabled", false)) {
            Text.send(player, RuleText.line(language, "lifetime.unavailable"));
            return;
        }
        String target = params.isEmpty() ? player.getName() : String.join(" ", params);
        plugin.stats().resolveName(target, uuid -> showLifetime(plugin, player, language, target, uuid));
    }

    private static void showLifetime(HappyGhastWar plugin, Player player, Language language, String target, UUID uuid) {
        if (uuid == null) {
            Text.send(player, RuleText.line(language, "lifetime.none", target));
            return;
        }
        plugin.stats().loadLifetime(uuid, totals -> {
            if (totals == null) {
                Text.send(player, RuleText.line(language, "lifetime.unavailable"));
                return;
            }
            String games = number(totals, "games");
            if ("0".equals(games)) {
                Text.send(player, RuleText.line(language, "lifetime.none", target));
                return;
            }
            long kills = Long.parseLong(number(totals, "kills"));
            long deaths = Long.parseLong(number(totals, "deaths"));
            String kd = String.format(Locale.ROOT, "%.2f", deaths == 0 ? (double) kills : kills / (double) deaths);
            Text.send(player, RuleText.line(language, "lifetime.title", target));
            Text.send(player, RuleText.line(language, "lifetime.games", games, number(totals, "wins")));
            Text.send(player, RuleText.line(language, "lifetime.kd", String.valueOf(kills), String.valueOf(deaths), kd));
            Text.send(player, RuleText.line(language, "lifetime.damage", number(totals, "ghast_damage")));
            Text.send(player, RuleText.line(language, "lifetime.misc", number(totals, "resources_mined"),
                    number(totals, "upgrades"), number(totals, "airdrops"), number(totals, "ghast_rides")));
            Text.send(player, RuleText.line(language, "lifetime.time", String.valueOf(Long.parseLong(number(totals, "play_time_seconds")) / 60)));
        });
    }

    private static String number(Map<String, String> totals, String field) {
        try {
            return String.valueOf(Long.parseLong(totals.getOrDefault(field, "0")));
        } catch (NumberFormatException e) {
            return "0";
        }
    }

    @Override
    public void complete(HappyGhastWar plugin, org.bukkit.command.CommandSender sender, String alias, List<String> params, List<String> suggestions) {
        if (params.size() == 1) {
            suggestByParameter(org.bukkit.Bukkit.getOnlinePlayers().stream().map(Player::getName), suggestions, params.getFirst());
        }
    }

    static Arena findArena(Player player) {
        HappyGhastWar plugin = HappyGhastWar.getInstance();
        Arena arena = plugin.arena(player.getWorld().getName());
        if (arena != null) {
            return arena;
        }
        for (Arena other : plugin.arenasView().values()) {
            if (other.getPlayers().contains(player)) {
                return other;
            }
        }
        return null;
    }
}
