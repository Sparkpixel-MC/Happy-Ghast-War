package top.sparkpixel.hgw.game.team;

import top.sparkpixel.hgw.arena.Arena;
import top.sparkpixel.hgw.ghast.GameGhast;
import org.bukkit.entity.Interaction;
import org.bukkit.entity.Player;
import org.bukkit.scoreboard.Scoreboard;
import top.sparkpixel.hgw.util.Text;

import java.util.ArrayList;
import java.util.List;

public class Team {

    private List<Player> players = new ArrayList<>();

    private List<GameGhast> ghasts = new ArrayList<>();
    private final Arena.Teams teams;
    private final org.bukkit.scoreboard.Team team;
    private final Scoreboard scoreboard;
    private boolean canRespawn;
    private boolean isAlive;
    private boolean unregistered = false;

    public Team(Arena.Teams teams, Scoreboard scoreboard){
        this.teams = teams;
        this.scoreboard = scoreboard;
        // Defensive: if the previous match was not cleaned up properly, a same-named team may linger and make registerNewTeam throw
        // "Team name 'xx' is already in use", so remove it first before registering
        org.bukkit.scoreboard.Team existing = scoreboard.getTeam(teams.getDisplayName());
        if (existing != null) {
            try {
                existing.unregister();
            } catch (IllegalStateException ignored) {
                // Already removed
            }
        }
        this.team = scoreboard.registerNewTeam(teams.getDisplayName());
        this.team.color(teams.getNamedColor());
        this.team.setOption(org.bukkit.scoreboard.Team.Option.COLLISION_RULE, org.bukkit.scoreboard.Team.OptionStatus.FOR_OTHER_TEAMS);
        this.team.setAllowFriendlyFire(false);
        team.prefix(Text.mm(teams.getColor()+"["+teams.getDisplayName()+"]"));
        this.canRespawn = true;
        this.isAlive = true;
    }

    public GameGhast getGhastByInteraction(Interaction interaction){
        for (GameGhast ghast : ghasts){
            if (ghast.getInteraction().equals(interaction)){
                return ghast;
            }
        }
        return null;
    }

    public boolean isAlive() {
        return isAlive;
    }

    public void setAlive(boolean alive) {
        isAlive = alive;
    }

    public void addPlayer(Player player){
        players.add(player);
        team.addPlayer(player);
    }

    public void removePlayer(Player player){
        players.remove(player);
        team.removePlayer(player);
    }

    public Arena.Teams getTeams() {
        return teams;
    }

    public List<Player> getPlayers() {
        return players;
    }

    public int getSize(){
        return players.size();
    }

    public void addGhast(GameGhast ghast){
        ghasts.add(ghast);
        team.addEntry(ghast.getHappyGhast().getUniqueId().toString());
    }

    public void removeGhast(GameGhast ghast){
        ghasts.remove(ghast);
        team.removeEntry(ghast.getHappyGhast().getUniqueId().toString());
    }

    public List<GameGhast> getGhasts() {
        return ghasts;
    }

    public int getGhastSize(){
        return ghasts.size();
    }

    public org.bukkit.scoreboard.Team getTeam() {
        return team;
    }

    public Scoreboard getScoreboard() {
        return scoreboard;
    }

    public void unRegister(){
        // Idempotent: Arena.init and forceReset may each call this for the same team,
        // Bukkit Team.unregister() throws IllegalStateException for an already-removed team
        if (unregistered) {
            return;
        }
        unregistered = true;
        try {
            team.unregister();
        } catch (IllegalStateException ignored) {
            // Already removed
        }
        players.clear();
        ghasts.clear();
    }

    public boolean isCanRespawn() {
        return canRespawn;
    }

    public void setCanRespawn(boolean canRespawn) {
        this.canRespawn = canRespawn;
    }
}
