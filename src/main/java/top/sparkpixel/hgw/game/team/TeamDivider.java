package top.sparkpixel.hgw.game.team;

import top.sparkpixel.hgw.arena.Arena;
import top.sparkpixel.hgw.game.party.Party;
import top.sparkpixel.hgw.game.party.PartyManager;
import org.bukkit.entity.Player;
import org.bukkit.scoreboard.Scoreboard;

import java.util.*;

public class TeamDivider {

    public static List<Team> dividePlayers(List<Player> players, int numberOfTeams, int minPlayersPerTeam,
                                           Scoreboard scoreboard, PartyManager partyManager) {
        // Parameter validation
        if (players == null || players.isEmpty()) {
            throw new IllegalArgumentException("玩家列表不能为空");
        }

        if (numberOfTeams <= 0) {
            throw new IllegalArgumentException("队伍数量必须大于0");
        }

        if (minPlayersPerTeam <= 0) {
            throw new IllegalArgumentException("每队最少人数必须大于0");
        }

        int totalPlayers = players.size();
        int requiredPlayers = numberOfTeams * minPlayersPerTeam;

        if (totalPlayers < requiredPlayers) {
            throw new IllegalArgumentException(
                    String.format("玩家数量不足。需要至少%d个玩家（%d队 × %d人/队），但只有%d个玩家",
                            requiredPlayers, numberOfTeams, minPlayersPerTeam, totalPlayers)
            );
        }

        // Check whether the number of teams exceeds the available team colors
        Arena.Teams[] allTeams = Arena.Teams.values();
        if (numberOfTeams > allTeams.length) {
            throw new IllegalArgumentException(
                    String.format("队伍数量不能超过%d个（可用的队伍颜色数量）", allTeams.length)
            );
        }

        // Create teams
        List<Team> teams = new ArrayList<>();
        for (int i = 0; i < numberOfTeams; i++) {
            Arena.Teams teamColor = allTeams[i];
            Team team = new Team(teamColor, scoreboard);
            teams.add(team);
        }

        // 1. Group by party
        List<List<Player>> partyGroups = new ArrayList<>();
        Set<Player> processedPlayers = new HashSet<>();

        // Collect all parties
        if (partyManager != null) {
            for (Player player : players) {
                if (processedPlayers.contains(player)) continue;

                Party party = partyManager.getParty(player);
                if (party != null) {
                    List<Player> partyMembers = new ArrayList<>();
                    for (Player member : party.getOnlineMembers()) {
                        if (players.contains(member)) {
                            partyMembers.add(member);
                            processedPlayers.add(member);
                        }
                    }
                    if (!partyMembers.isEmpty()) {
                        partyGroups.add(partyMembers);
                    }
                }
            }
        }

        // Add ungrouped players
        for (Player player : players) {
            if (!processedPlayers.contains(player)) {
                partyGroups.add(Collections.singletonList(player));
            }
        }

        // Sort by size (largest first) so larger parties are assigned first
        partyGroups.sort((g1, g2) -> Integer.compare(g2.size(), g1.size()));

        // Ensure each team has at least minPlayersPerTeam players
        // Prioritize parties, keeping party members on the same team
        for (int round = 0; round < minPlayersPerTeam; round++) {
            for (int i = 0; i < numberOfTeams; i++) {
                if (partyGroups.isEmpty()) break;

                // Find a suitable party/player for this team
                List<Player> bestGroup = null;
                int bestGroupIndex = -1;

                for (int j = 0; j < partyGroups.size(); j++) {
                    List<Player> group = partyGroups.get(j);
                    if (!group.isEmpty()) {
                        // Check whether this team still has room
                        if (teams.get(i).getSize() + group.size() <= getMaxTeamSize(players.size(), numberOfTeams)) {
                            bestGroup = group;
                            bestGroupIndex = j;
                            break;
                        }
                    }
                }

                if (bestGroup != null) {
                    for (Player player : bestGroup) {
                        teams.get(i).addPlayer(player);
                    }
                    partyGroups.remove(bestGroupIndex);
                }
            }
        }

        // Assign remaining players
        if (!partyGroups.isEmpty()) {
            // Use a priority queue to balance team sizes
            PriorityQueue<Team> teamQueue = new PriorityQueue<>(
                    Comparator.comparingInt(Team::getSize)
            );
            teamQueue.addAll(teams);

            for (List<Player> group : partyGroups) {
                if (group.isEmpty()) continue;

                // Try to assign the whole party to the same team
                boolean groupAssigned = false;
                for (Team team : teams) {
                    if (team.getSize() + group.size() <= getMaxTeamSize(players.size(), numberOfTeams)) {
                        for (Player player : group) {
                            team.addPlayer(player);
                        }
                        groupAssigned = true;
                        break;
                    }
                }

                // If the group cannot be assigned as a whole, split it across different teams
                if (!groupAssigned) {
                    for (Player player : group) {
                        Team smallestTeam = teamQueue.poll();
                        if (smallestTeam != null) {
                            smallestTeam.addPlayer(player);
                            teamQueue.add(smallestTeam);
                        }
                    }
                }
            }
        }

        return teams;
    }

    private static int getMaxTeamSize(int totalPlayers, int numberOfTeams) {
        int base = totalPlayers / numberOfTeams;
        int remainder = totalPlayers % numberOfTeams;
        return remainder > 0 ? base + 1 : base;
    }

    public static boolean canStartCountdown(List<Player> players, int numberOfTeams, PartyManager partyManager) {
        int totalPlayers = players.size();

        // Total player count must be >= number of teams
        if (totalPlayers < numberOfTeams) {
            return false;
        }

        // If there is no party system, pass immediately
        if (partyManager == null) {
            return true;
        }

        // Count solo players
        int soloPlayers = 0;
        Set<Party> countedParties = new HashSet<>();

        for (Player player : players) {
            Party party = partyManager.getParty(player);
            if (party == null) {
                soloPlayers++;
            } else if (!countedParties.contains(party)) {
                countedParties.add(party);
            }
        }

        // If there are enough solo players, the countdown can start
        if (soloPlayers >= numberOfTeams) {
            return true;
        }

        // If there are no solo players, only parties
        if (soloPlayers == 0) {
            // Check whether there are multiple parties
            return countedParties.size() >= Math.min(2, numberOfTeams);
        }

        return true;
    }

    /**
     * Divide the player list into the specified number of teams
     * @param players Player list
     * @param numberOfTeams Number of teams
     * @param minPlayersPerTeam Minimum players per team
     * @return List of divided teams
     * @throws IllegalArgumentException If the arguments are invalid
     */
    public static List<Team> dividePlayers(List<Player> players, int numberOfTeams, int minPlayersPerTeam, Scoreboard scoreboard) {
        // Parameter validation
        if (players == null || players.isEmpty()) {
            throw new IllegalArgumentException("玩家列表不能为空");
        }

        if (numberOfTeams <= 0) {
            throw new IllegalArgumentException("队伍数量必须大于0");
        }

        if (minPlayersPerTeam <= 0) {
            throw new IllegalArgumentException("每队最少人数必须大于0");
        }

        int totalPlayers = players.size();
        int requiredPlayers = numberOfTeams * minPlayersPerTeam;

        if (totalPlayers < requiredPlayers) {
            throw new IllegalArgumentException(
                    String.format("玩家数量不足。需要至少%d个玩家（%d队 × %d人/队），但只有%d个玩家",
                            requiredPlayers, numberOfTeams, minPlayersPerTeam, totalPlayers)
            );
        }

        // Check whether the number of teams exceeds the available team colors
        Arena.Teams[] allTeams = Arena.Teams.values();
        if (numberOfTeams > allTeams.length) {
            throw new IllegalArgumentException(
                    String.format("队伍数量不能超过%d个（可用的队伍颜色数量）", allTeams.length)
            );
        }

        // Shuffle the player list to ensure random assignment
        List<Player> shuffledPlayers = new ArrayList<>(players);
        Collections.shuffle(shuffledPlayers);

        // Create teams
        List<Team> teams = new ArrayList<>();
        for (int i = 0; i < numberOfTeams; i++) {
            Arena.Teams teamColor = allTeams[i];
            Team team = new Team(teamColor,scoreboard);
            teams.add(team);
        }

        // Ensure each team has at least minPlayersPerTeam players
        for (int round = 0; round < minPlayersPerTeam; round++) {
            for (int i = 0; i < numberOfTeams; i++) {
                if (!shuffledPlayers.isEmpty()) {
                    Player player = shuffledPlayers.remove(0);
                    teams.get(i).addPlayer(player);
                }
            }
        }

        // Assign remaining players
        if (!shuffledPlayers.isEmpty()) {
            // Calculate how many additional players each team can receive
            int remainingPlayers = shuffledPlayers.size();
            int baseExtraPlayers = remainingPlayers / numberOfTeams;
            int extraTeams = remainingPlayers % numberOfTeams; // Some teams will receive one extra player

            // First assign the base number of extra players to each team
            for (int i = 0; i < numberOfTeams; i++) {
                int extraForThisTeam = baseExtraPlayers;
                if (i < extraTeams) {
                    extraForThisTeam++; // The first extraTeams teams receive one extra player
                }

                for (int j = 0; j < extraForThisTeam && !shuffledPlayers.isEmpty(); j++) {
                    Player player = shuffledPlayers.remove(0);
                    teams.get(i).addPlayer(player);
                }
            }
        }

        return teams;
    }

    /**
     * Distribute players evenly (try to keep team sizes equal)
     * @param players Player list
     * @param numberOfTeams Number of teams
     * @return List of divided teams
     */
    public static List<Team> dividePlayersBalanced(List<Player> players, int numberOfTeams, Scoreboard scoreboard) {
        return dividePlayers(players, numberOfTeams, 0, scoreboard);
    }

    /**
     * Automatically calculate the number of teams from the player count and desired team size
     * @param players Player list
     * @param targetTeamSize Desired team size
     * @return List of divided teams
     */
    public static List<Team> autoDividePlayers(List<Player> players, int targetTeamSize, Scoreboard scoreboard) {
        if (players == null || players.isEmpty()) {
            throw new IllegalArgumentException("玩家列表不能为空");
        }

        if (targetTeamSize <= 0) {
            throw new IllegalArgumentException("期望的队伍大小必须大于0");
        }

        int totalPlayers = players.size();
        int numberOfTeams = (int) Math.ceil((double) totalPlayers / targetTeamSize);

        // Ensure the maximum number of teams is not exceeded
        Arena.Teams[] allTeams = Arena.Teams.values();
        if (numberOfTeams > allTeams.length) {
            numberOfTeams = allTeams.length;
        }

        // Recalculate the minimum players per team
        int minPlayersPerTeam = totalPlayers / numberOfTeams;

        return dividePlayers(players, numberOfTeams, minPlayersPerTeam, scoreboard);
    }

    /**
     * Get team statistics
     * @param teams Team list
     * @return Statistics string
     */
    public static String getTeamStats(List<Team> teams) {
        if (teams == null || teams.isEmpty()) {
            return "没有队伍";
        }

        StringBuilder stats = new StringBuilder();
        stats.append("队伍分配统计:\n");

        int totalPlayers = 0;
        int minPlayers = Integer.MAX_VALUE;
        int maxPlayers = 0;

        for (Team team : teams) {
            int teamSize = team.getSize();
            totalPlayers += teamSize;

            if (teamSize < minPlayers) minPlayers = teamSize;
            if (teamSize > maxPlayers) maxPlayers = teamSize;

            String teamColor = team.getTeams().getColor() + team.getTeams().getDisplayName();
            stats.append(String.format("  %s<white>队: %d名玩家\n", teamColor, teamSize));
        }

        stats.append("\n总计: ").append(totalPlayers).append("名玩家\n");
        stats.append("队伍数量: ").append(teams.size()).append("\n");
        stats.append("每队人数: ").append(minPlayers).append(" ~ ").append(maxPlayers).append("\n");

        if (teams.size() > 1) {
            double avgPlayers = (double) totalPlayers / teams.size();
            stats.append("平均每队: ").append(String.format("%.1f", avgPlayers)).append("人\n");
        }

        return stats.toString();
    }

    /**
     * Get detailed team information (including player names)
     * @param teams Team list
     * @return Details string
     */
    public static String getTeamDetails(List<Team> teams) {
        if (teams == null || teams.isEmpty()) {
            return "没有队伍";
        }

        StringBuilder details = new StringBuilder();
        details.append("=== 队伍详情 ===\n");

        for (Team team : teams) {
            Arena.Teams teamEnum = team.getTeams();
            String teamColor = teamEnum.getColor() + teamEnum.getDisplayName();

            details.append("\n").append(teamColor).append("<white>队 (").append(team.getSize()).append("人):\n");

            List<Player> players = team.getPlayers();
            if (players.isEmpty()) {
                details.append("  暂无玩家\n");
            } else {
                for (int i = 0; i < players.size(); i++) {
                    Player player = players.get(i);
                    details.append("  ").append(i + 1).append(". ").append(player.getName()).append("\n");
                }
            }
        }

        return details.toString();
    }

    /**
     * Find the team a player belongs to
     * @param teams Team list
     * @param player The player to find
     * @return The team the player is on, or null if not found
     */
    public static Team findPlayerTeam(List<Team> teams, Player player) {
        if (teams == null || player == null) return null;

        for (Team team : teams) {
            if (team.getPlayers().contains(player)) {
                return team;
            }
        }
        return null;
    }

    /**
     * Check whether any team is empty
     * @param teams Team list
     * @return Returns true if any team has no players, otherwise false
     */
    public static boolean hasEmptyTeams(List<Team> teams) {
        if (teams == null) return false;

        for (Team team : teams) {
            if (team.getSize() == 0) {
                return true;
            }
        }
        return false;
    }

    /**
     * Rebalance teams (adjust players so team sizes are more even)
     * @param teams Team list
     */
    public static void rebalanceTeams(List<Team> teams) {
        if (teams == null || teams.size() <= 1) return;

        // Collect all players
        List<Player> allPlayers = new ArrayList<>();
        for (Team team : teams) {
            allPlayers.addAll(team.getPlayers());
            team.getPlayers().clear(); // Clear the team
        }

        // Reassign
        Collections.shuffle(allPlayers);

        int teamIndex = 0;
        for (Player player : allPlayers) {
            teams.get(teamIndex).addPlayer(player);
            teamIndex = (teamIndex + 1) % teams.size();
        }
    }

    /**
     * Sort teams by size (ascending)
     * @param teams Team list
     */
    public static void sortTeamsBySize(List<Team> teams) {
        if (teams == null) return;
        teams.sort(Comparator.comparingInt(Team::getSize));
    }

    /**
     * Sort teams by size (descending)
     * @param teams Team list
     */
    public static void sortTeamsBySizeDesc(List<Team> teams) {
        if (teams == null) return;
        teams.sort((t1, t2) -> Integer.compare(t2.getSize(), t1.getSize()));
    }

    /**
     * Get the team with the most players
     * @param teams Team list
     * @return The team with the most players; if there are multiple, returns the first
     */
    public static Team getLargestTeam(List<Team> teams) {
        if (teams == null || teams.isEmpty()) return null;

        Team largest = teams.get(0);
        for (Team team : teams) {
            if (team.getSize() > largest.getSize()) {
                largest = team;
            }
        }
        return largest;
    }

    /**
     * Get the team with the fewest players
     * @param teams Team list
     * @return The team with the fewest players; if there are multiple, returns the first
     */
    public static Team getSmallestTeam(List<Team> teams) {
        if (teams == null || teams.isEmpty()) return null;

        Team smallest = teams.get(0);
        for (Team team : teams) {
            if (team.getSize() < smallest.getSize()) {
                smallest = team;
            }
        }
        return smallest;
    }

    /**
     * Move a player to another team
     * @param fromTeam Source team
     * @param toTeam Target team
     * @param player The player to move
     * @return Returns true if the move succeeded, otherwise false
     */
    public static boolean movePlayer(Team fromTeam, Team toTeam, Player player) {
        if (fromTeam == null || toTeam == null || player == null) return false;

        if (!fromTeam.getPlayers().contains(player)) return false;

        fromTeam.removePlayer(player);
        toTeam.addPlayer(player);
        return true;
    }

    public static void swapTeams(Team team1, Team team2) {
        if (team1 == null || team2 == null) return;

        List<Player> temp = new ArrayList<>(team1.getPlayers());
        team1.getPlayers().clear();
        team1.getPlayers().addAll(team2.getPlayers());

        team2.getPlayers().clear();
        team2.getPlayers().addAll(temp);
    }
}
