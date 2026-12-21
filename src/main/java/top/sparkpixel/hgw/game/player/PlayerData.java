package top.sparkpixel.hgw.game.player;

import top.sparkpixel.hgw.game.team.Team;
import org.bukkit.entity.Player;

/**
 * Per-match player data: created with the match and discarded with it (a new one is created every time an arena starts), never reused across matches.
 */
public class PlayerData {
    private int kills;
    private int deaths;
    /** Current killstreak (reset on death) */
    private int streak;
    /** Highest killstreak this match */
    private int bestStreak;
    private final Player player;
    private final Team team;

    public PlayerData(Player player,Team team){
        this.player = player;
        this.team = team;
        this.kills = 0;
    }

    public Team getTeam() {
        return team;
    }

    public Player getPlayer() {
        return player;
    }

    public int getKills() {
        return kills;
    }

    public void setKills(int kills) {
        this.kills = kills;
    }

    public void addKill(int kills){
        this.kills = this.kills + kills;
        this.streak += 1;
        if (this.streak > this.bestStreak) {
            this.bestStreak = this.streak;
        }
    }

    public int getDeaths() {
        return deaths;
    }

    public void addDeath() {
        this.deaths += 1;
        this.streak = 0;
    }

    public int getStreak() {
        return streak;
    }

    public int getBestStreak() {
        return bestStreak;
    }
}
