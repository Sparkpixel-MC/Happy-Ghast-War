package top.sparkpixel.hgw.game.stats;

import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import top.sparkpixel.hgw.stats.GameResult;
import top.sparkpixel.hgw.util.Text;

import java.util.AbstractMap;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Game statistics system (independent per match, reset at match start).
 * <p>
 * Besides in-memory counters, it generates a {@link GameResult} at match end to be persisted by StatsService.
 * Data for players who leave mid-match is kept until settlement (only marked as left early) and is no longer lost on disconnect.
 */
public class GameStatistics {

    private final top.sparkpixel.hgw.HappyGhastWar ghastWar;
    private final Map<UUID, PlayerStats> playerStats = new HashMap<>();
    private final Map<UUID, Long> joinTimes = new HashMap<>();
    private final Map<UUID, String> playerTeams = new HashMap<>();
    private final Set<UUID> leftEarly = new HashSet<>();
    private String gameId = "";
    private long startTs;

    public GameStatistics(top.sparkpixel.hgw.HappyGhastWar ghastWar) {
        this.ghastWar = ghastWar;
    }

    /**
     * Player statistics
     */
    public static class PlayerStats {
        private int kills;
        private int deaths;
        private int ghastRides;
        private int airdropsCollected;
        private int resourcesMined;
        private int upgradesPerformed;
        /** Number of upgrade templates applied to equipment (settlement display item in rule 3.5) */
        private int templatesUsed;
        private double ghastDamage;
        private long playTime;

        public PlayerStats() {
            this.kills = 0;
            this.deaths = 0;
            this.ghastRides = 0;
            this.airdropsCollected = 0;
            this.resourcesMined = 0;
            this.upgradesPerformed = 0;
            this.templatesUsed = 0;
            this.ghastDamage = 0;
            this.playTime = 0;
        }

        public int getKills() {
            return kills;
        }

        public void addKill() {
            this.kills++;
        }

        public int getDeaths() {
            return deaths;
        }

        public void addDeath() {
            this.deaths++;
        }

        public int getGhastRides() {
            return ghastRides;
        }

        public void addGhastRide() {
            this.ghastRides++;
        }

        public int getAirdropsCollected() {
            return airdropsCollected;
        }

        public void addAirdropCollected() {
            this.airdropsCollected++;
        }

        public int getResourcesMined() {
            return resourcesMined;
        }

        public void addResourceMined() {
            this.resourcesMined++;
        }

        public int getUpgradesPerformed() {
            return upgradesPerformed;
        }

        public void addUpgradePerformed() {
            this.upgradesPerformed++;
        }

        /** Number of upgrade templates applied to equipment this match */
        public int getTemplatesUsed() {
            return templatesUsed;
        }

        public void addTemplateUsed() {
            this.templatesUsed++;
        }

        /** Cumulative damage dealt to enemy Ghasts */
        public double getGhastDamage() {
            return ghastDamage;
        }

        public void addGhastDamage(double damage) {
            this.ghastDamage += Math.max(0, damage);
        }

        public long getPlayTime() {
            return playTime;
        }

        public void addPlayTime(long minutes) {
            this.playTime += minutes;
        }

        public double getKDRatio() {
            if (deaths == 0) return kills;
            return (double) kills / deaths;
        }
    }

    /** Match ID (written to the statistics record at settlement) */
    public String getGameId() {
        return gameId;
    }

    public long getStartTs() {
        return startTs;
    }

    /** Start a match: reset counters and record the match ID and start time */
    public void beginGame(String gameId, long startTs) {
        playerStats.clear();
        joinTimes.clear();
        playerTeams.clear();
        leftEarly.clear();
        this.gameId = gameId == null || gameId.isBlank() ? "unknown" : gameId;
        this.startTs = startTs > 0 ? startTs : System.currentTimeMillis();
    }

    /**
     * Get a player's statistics
     */
    public PlayerStats getPlayerStats(Player player) {
        UUID uuid = player.getUniqueId();
        return playerStats.computeIfAbsent(uuid, k -> new PlayerStats());
    }

    /** Record the team a player belongs to (used to determine win/loss at settlement) */
    public void recordTeam(Player player, String teamId) {
        playerTeams.put(player.getUniqueId(), teamId);
    }

    public String getTeamOf(Player player) {
        return playerTeams.get(player.getUniqueId());
    }

    /** Start tracking a player at match start (records join time to compute play duration) */
    public void startTracking(Player player) {
        joinTimes.put(player.getUniqueId(), System.currentTimeMillis());
        ghastWar.getPlayerNameCache().put(player.getUniqueId(), player.getName());
        getPlayerStats(player);
        leftEarly.remove(player.getUniqueId());
    }

    /** Stop tracking a player (settles play duration; statistics are kept until match settlement) */
    public void stopTracking(Player player) {
        UUID uuid = player.getUniqueId();
        Long join = joinTimes.remove(uuid);
        if (join != null) {
            long minutes = Math.max(0, (System.currentTimeMillis() - join) / 60000);
            getPlayerStats(player).addPlayTime(minutes);
        }
    }

    /** Player left before the match ended: keep their data and mark it */
    public void markLeftEarly(Player player) {
        stopTracking(player);
        leftEarly.add(player.getUniqueId());
    }

    public boolean hasLeftEarly(Player player) {
        return leftEarly.contains(player.getUniqueId());
    }

    /**
     * Record a kill
     */
    public void recordKill(Player killer) {
        PlayerStats stats = getPlayerStats(killer);
        stats.addKill();
    }

    /**
     * Record a death
     */
    public void recordDeath(Player victim) {
        PlayerStats stats = getPlayerStats(victim);
        stats.addDeath();
    }

    /**
     * Record a Ghast ride
     */
    public void recordGhastRide(Player player) {
        PlayerStats stats = getPlayerStats(player);
        stats.addGhastRide();
    }

    /**
     * Record an airdrop collection
     */
    public void recordAirdropCollected(Player player) {
        PlayerStats stats = getPlayerStats(player);
        stats.addAirdropCollected();
    }

    /**
     * Record a resource mined
     */
    public void recordResourceMined(Player player) {
        PlayerStats stats = getPlayerStats(player);
        stats.addResourceMined();
    }

    /**
     * Record an upgrade
     */
    public void recordUpgradePerformed(Player player) {
        PlayerStats stats = getPlayerStats(player);
        stats.addUpgradePerformed();
    }

    /** Record one template application (first binding at the forge / first harness binding) */
    public void recordTemplateUsed(Player player) {
        getPlayerStats(player).addTemplateUsed();
    }

    /** Statistics of all online players, sorted by overall performance (used by the settlement screen) */
    public List<Map.Entry<Player, PlayerStats>> getAllStats() {
        List<Map.Entry<Player, PlayerStats>> list = new ArrayList<>();
        for (Map.Entry<UUID, PlayerStats> entry : playerStats.entrySet()) {
            Player player = Bukkit.getPlayer(entry.getKey());
            if (player != null && player.isOnline()) {
                list.add(new AbstractMap.SimpleEntry<>(player, entry.getValue()));
            }
        }
        sortForDisplay(list);
        return list;
    }

    /** Record damage dealt to Ghasts (settlement display item in rule 3.5) */
    public void recordGhastDamage(Player player, double damage) {
        PlayerStats stats = getPlayerStats(player);
        stats.addGhastDamage(damage);
    }

    /**
     * Record play time
     */
    public void recordPlayTime(Player player, long minutes) {
        PlayerStats stats = getPlayerStats(player);
        stats.addPlayTime(minutes);
    }

    /**
     * Take the top n online players' statistics by overall performance (kills > mining > upgrades > airdrops)
     */
    public List<Map.Entry<Player, PlayerStats>> getTopStats(int n) {
        List<Map.Entry<Player, PlayerStats>> list = new ArrayList<>();
        for (Map.Entry<UUID, PlayerStats> entry : playerStats.entrySet()) {
            Player player = Bukkit.getPlayer(entry.getKey());
            if (player != null && player.isOnline()) {
                list.add(new AbstractMap.SimpleEntry<>(player, entry.getValue()));
            }
        }
        sortForDisplay(list);
        return list.subList(0, Math.min(n, list.size()));
    }

    private static void sortForDisplay(List<Map.Entry<Player, PlayerStats>> list) {
        list.sort((a, b) -> {
            PlayerStats sa = a.getValue();
            PlayerStats sb = b.getValue();
            int byKills = Integer.compare(sb.getKills(), sa.getKills());
            if (byKills != 0) return byKills;
            int byMine = Integer.compare(sb.getResourcesMined(), sa.getResourcesMined());
            if (byMine != 0) return byMine;
            int byUpgrade = Integer.compare(sb.getUpgradesPerformed(), sa.getUpgradesPerformed());
            if (byUpgrade != 0) return byUpgrade;
            return Integer.compare(sb.getAirdropsCollected(), sa.getAirdropsCollected());
        });
    }

    /**
     * Build the statistics record for a match.
     *
     * @param server          server name
     * @param map             arena name
     * @param winnerTeam      winner team ID; null for a draw / no winner
     * @param eliminatedTeams teams eliminated before the end
     * @param endReason       end reason
     * @param override        when non-null (ABORTED), the whole match and all players uniformly use this win/loss value
     */
    public GameResult buildResult(String server, String map, String winnerTeam, Set<String> eliminatedTeams,
                                  String endReason, GameResult.Outcome override) {
        long endTs = System.currentTimeMillis();
        List<GameResult.PlayerLine> lines = new ArrayList<>(playerStats.size());
        for (Map.Entry<UUID, PlayerStats> entry : playerStats.entrySet()) {
            UUID uuid = entry.getKey();
            PlayerStats s = entry.getValue();
            String team = playerTeams.getOrDefault(uuid, "");
            Player online = Bukkit.getPlayer(uuid);
            String name = online != null ? online.getName() : ghastWar.getPlayerNameCache().getOrDefault(uuid, "");
            GameResult.Outcome outcome;
            if (override != null) {
                outcome = override;
            } else if (winnerTeam == null) {
                outcome = GameResult.Outcome.DRAW;
            } else if (!team.isBlank() && team.equals(winnerTeam)) {
                outcome = GameResult.Outcome.WIN;
            } else if (leftEarly.contains(uuid)) {
                outcome = GameResult.Outcome.QUIT;
            } else if (!team.isBlank() && eliminatedTeams.contains(team)) {
                outcome = GameResult.Outcome.ELIMINATED;
            } else {
                outcome = GameResult.Outcome.LOSE;
            }
            lines.add(new GameResult.PlayerLine(
                    uuid, name == null ? "" : name, team,
                    s.getKills(), s.getDeaths(), s.getGhastDamage(), s.getResourcesMined(), s.getUpgradesPerformed(),
                    s.getAirdropsCollected(), s.getGhastRides(), s.getPlayTime() * 60, outcome));
        }
        GameResult.Outcome gameOutcome;
        if (override != null) {
            gameOutcome = override;
        } else {
            gameOutcome = winnerTeam == null ? GameResult.Outcome.DRAW : GameResult.Outcome.WIN;
        }
        return new GameResult(gameId, server, map, startTs, endTs, winnerTeam, gameOutcome,
                endReason == null ? "" : endReason, lines);
    }

    /**
     * Build an MVP title summary for the specified player (Master Miner / God of War / Ghast Guardian),
     * returning an empty string when there is no data to display.
     */
    public String buildMvpSummary(Player viewer, List<Map.Entry<Player, PlayerStats>> statTop) {
        if (statTop.isEmpty()) return "";

        StringBuilder sb = new StringBuilder();
        sb.append("<gold>—— 本场统计亮点 ——\n");

        Player bestMiner = null;
        Player bestKiller = null;
        Player bestUpgrader = null;
        int maxMined = 0;
        int maxKills = 0;
        int maxUpgrades = 0;
        double maxGhastDamage = 0;
        Player bestGhastDamage = null;
        for (Map.Entry<Player, PlayerStats> entry : statTop) {
            PlayerStats s = entry.getValue();
            if (s.getResourcesMined() > maxMined) {
                maxMined = s.getResourcesMined();
                bestMiner = entry.getKey();
            }
            if (s.getKills() > maxKills) {
                maxKills = s.getKills();
                bestKiller = entry.getKey();
            }
            if (s.getUpgradesPerformed() > maxUpgrades) {
                maxUpgrades = s.getUpgradesPerformed();
                bestUpgrader = entry.getKey();
            }
            if (s.getGhastDamage() > maxGhastDamage) {
                maxGhastDamage = s.getGhastDamage();
                bestGhastDamage = entry.getKey();
            }
        }

        if (bestKiller != null && maxKills > 0) {
            sb.append("<red>⚔ 战神: ").append("<white>").append(bestKiller.getName())
                    .append("<gray>").append(" (").append(maxKills).append(" 击杀)\n");
        }
        if (bestMiner != null && maxMined > 0) {
            sb.append("<aqua>⛏ 矿工大师: ").append("<white>").append(bestMiner.getName())
                    .append("<gray>").append(" (采集 ").append(maxMined).append(" 次)\n");
        }
        if (bestGhastDamage != null && maxGhastDamage > 0) {
            sb.append("<gold>⚔ 乐魂伤害: ").append("<white>").append(bestGhastDamage.getName())
                    .append("<gray>").append(" (").append((int) maxGhastDamage).append(" 点)\n");
        }
        if (bestUpgrader != null && maxUpgrades > 0) {
            sb.append("<light_purple>🛡 乐魂守护者: ").append("<white>").append(bestUpgrader.getName())
                    .append("<gray>").append(" (升级 ").append(maxUpgrades).append(" 次)");
        }

        return sb.toString();
    }

    /**
     * Show a player's statistics
     */
    public void showPlayerStats(Player player) {
        PlayerStats stats = getPlayerStats(player);

        StringBuilder statsMessage = new StringBuilder();
        statsMessage.append("<gold>=== 个人游戏统计 ===\n");
        statsMessage.append("<yellow>击杀数: ").append("<white>").append(stats.getKills()).append("\n");
        statsMessage.append("<yellow>死亡数: ").append("<white>").append(stats.getDeaths()).append("\n");
        statsMessage.append("<yellow>K/D 比率: ").append("<white>").append(String.format("%.2f", stats.getKDRatio())).append("\n");
        statsMessage.append("<yellow>乐魂伤害: ").append("<white>").append((int) stats.getGhastDamage()).append("\n");
        statsMessage.append("<yellow>骑乘乐魂数: ").append("<white>").append(stats.getGhastRides()).append("\n");
        statsMessage.append("<yellow>收集空投: ").append("<white>").append(stats.getAirdropsCollected()).append("\n");
        statsMessage.append("<yellow>开采资源: ").append("<white>").append(stats.getResourcesMined()).append("\n");
        statsMessage.append("<yellow>升级次数: ").append("<white>").append(stats.getUpgradesPerformed()).append("\n");
        statsMessage.append("<yellow>游戏时间: ").append("<white>").append(stats.getPlayTime()).append(" 分钟");

        Text.send(player, statsMessage.toString());
    }

    /**
     * Clear statistics data (called after the match ends and has been persisted)
     */
    public void cleanup() {
        playerStats.clear();
        joinTimes.clear();
        playerTeams.clear();
        leftEarly.clear();
        gameId = "";
        startTs = 0;
    }
}
