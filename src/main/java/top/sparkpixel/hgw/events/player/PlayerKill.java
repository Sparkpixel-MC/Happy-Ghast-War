package top.sparkpixel.hgw.events.player;

import top.sparkpixel.hgw.HappyGhastWar;
import top.sparkpixel.hgw.arena.Arena;
import top.sparkpixel.hgw.game.economy.RuleConfig;
import top.sparkpixel.hgw.game.economy.RuleText;
import top.sparkpixel.hgw.game.player.PlayerData;
import top.sparkpixel.hgw.game.rule.Currency;
import top.sparkpixel.hgw.game.rule.UniqueItem;
import top.sparkpixel.hgw.util.Language;
import top.sparkpixel.hgw.util.SoundUtil;
import top.sparkpixel.hgw.util.Text;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.PlayerDeathEvent;

import java.util.List;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Kill rewards and kill effects.
 * <p>
 * Death messages and respawn logic are handled by {@link PlayerDeath}, and stats persistence by {@code GameStatistics};
 * this listener does only three things: record kills, grant kill rewards, and announce kill streaks.
 * <p>
 * Kill rewards (Rules §11.1, §6.1): a chance to receive a unique item and a chance to receive a template shard; both chances are configurable.
 */
public class PlayerKill implements Listener {

    private final HappyGhastWar ghastWar;

    /** Kill streak announcement thresholds */
    private static final int[] STREAK_THRESHOLDS = {2, 3, 5, 8};

    public PlayerKill(HappyGhastWar ghastWar){
        this.ghastWar = ghastWar;
    }

    @EventHandler(ignoreCancelled = true)
    public void death(PlayerDeathEvent e){
        Arena arena = ghastWar.getJoinService().arenaOf(e.getEntity());
        if (arena == null || !arena.isEnable() || !arena.isRunning()) return;

        Player killer = e.getEntity().getKiller();
        Player victim = e.getEntity();

        if (killer == null || killer.getUniqueId().equals(victim.getUniqueId())) {
            return;
        }
        PlayerData data = arena.getPlayerDatas().get(killer);
        if (data == null) {
            return;
        }

        // Kills, streaks, and persistence are all recorded here (PlayerDeath only records deaths); each death event is counted only once
        data.addKill(1);
        if (arena.getStatistics() != null) {
            arena.getStatistics().recordKill(killer);
        }

        giveKillRewards(killer);

        // Kill sound and particle effects
        SoundUtil.play(killer, "player-kill", Sound.ENTITY_PLAYER_ATTACK_CRIT, 1.0f, 1.2f);
        killer.getWorld().spawnParticle(Particle.FLAME, killer.getLocation().add(0, 1, 0), 10, 0.5, 0.5, 0.5, 0);

        // Kill streak announcement (kills and stats are recorded uniformly by PlayerDeath; here we only read the streak value)
        announceStreak(arena, killer, data.getStreak());
    }

    /** Rules §11.1 / §6.1: kill rewards with a chance for a unique item and a template shard */
    private void giveKillRewards(Player killer) {
        RuleConfig rules = ghastWar.ruleConfig();
        ThreadLocalRandom random = ThreadLocalRandom.current();
        Language language = ghastWar.getLanguage(killer);
        if (random.nextDouble() < rules.uniqueKillRewardChance()) {
            List<UniqueItem> pool = UniqueItem.ruleItems().stream().filter(rules::isUniqueEnabled).toList();
            if (!pool.isEmpty() && ghastWar.uniques().hasRoom(killer)) {
                UniqueItem item = pool.get(random.nextInt(pool.size()));
                killer.getInventory().addItem(ghastWar.uniques().create(item, language));
                Text.send(killer, RuleText.line(language, "kill.unique-reward", "{item}").replaceText(config ->
                        config.matchLiteral("{item}").replacement(RuleText.uniqueName(language, item))));
            }
        }
        if (random.nextDouble() < rules.killShardChance()) {
            ghastWar.economy().give(killer, Currency.TEMPLATE_SHARD, 1);
            Text.send(killer, RuleText.raw(language, "kill.shard-reward"));
        }
    }

    private void announceStreak(Arena arena, Player killer, int streak) {
        String key = null;
        for (int threshold : STREAK_THRESHOLDS) {
            if (streak == threshold) {
                key = "game.kill-streak-" + threshold;
                break;
            }
        }
        if (key == null) return;

        var team = arena.getPlayerTeam(killer);
        String color = team == null ? "" : team.getTeams().getColor();

        for (Player player : arena.getPlayers()) {
            String message = ghastWar.getLanguage(player).getContent(key)
                    .replace("{0}", color)
                    .replace("{1}", killer.getName());
            Text.send(player, message);
        }
    }
}
