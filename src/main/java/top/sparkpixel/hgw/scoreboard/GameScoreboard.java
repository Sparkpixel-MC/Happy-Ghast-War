package top.sparkpixel.hgw.scoreboard;

import me.neznamy.tab.api.TabAPI;
import me.neznamy.tab.api.TabPlayer;
import top.sparkpixel.hgw.HappyGhastWar;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.scoreboard.Criteria;
import org.bukkit.scoreboard.DisplaySlot;
import org.bukkit.scoreboard.Objective;
import org.bukkit.scoreboard.Scoreboard;
import top.sparkpixel.hgw.game.team.Team;
import top.sparkpixel.hgw.util.Text;

import java.util.*;

/**
 * Scoreboard managed through the TAB plugin.
 * <p>
 * The sidebar is rendered by TAB's ScoreboardManager when available (TAB-API 6.1.2,
 * with text using TAB's legacy '§' color format). When TAB is not installed or its scoreboard
 * feature is disabled ({@code getScoreboardManager()} returns null), it automatically falls back to
 * a native Bukkit Objective sidebar, ensuring the scoreboard still works without TAB.
 * <p>
 * The Bukkit {@link Scoreboard} returned by {@link #getScoreboard()} also serves as the data
 * container for team name tags used by {@code TeamDivider}; when a player joins the game they are
 * switched to this scoreboard, and when they leave the main scoreboard is restored.
 */
public class GameScoreboard {
    private final HappyGhastWar plugin;
    private final String roomName;
    private final Scoreboard scoreboard;

    /** TAB's scoreboard manager (null when TAB scoreboard is disabled, in which case the Bukkit fallback is used) */
    private final me.neznamy.tab.api.scoreboard.ScoreboardManager tabScoreboardManager;

    // Game state
    private GameState gameState = GameState.WAITING;
    private int countdownSeconds = 0;
    private int requiredPlayers;
    private int currentPlayers = 0;
    private final String serverName;

    private final String serverIp;

    private final Map<String, Team> teams = new HashMap<>();

    /** Players currently viewing this scoreboard */
    private final Set<Player> players = new LinkedHashSet<>();

    /** TAB custom scoreboard currently shown to players (rebuilt when the state changes) */
    private me.neznamy.tab.api.scoreboard.Scoreboard currentBoard;
    private GameState currentBoardState = null;

    /** Objective name of the Bukkit fallback sidebar */
    private static final String FALLBACK_OBJECTIVE = "gw_sidebar";

    public enum GameState {
        WAITING, COUNTDOWN, PLAYING, ENDING
    }

    public GameScoreboard(HappyGhastWar plugin, String roomName, int teamCount, String serverIp) {
        this(plugin, roomName, teamCount, serverIp, "");
    }

    public GameScoreboard(HappyGhastWar plugin, String roomName, int teamCount, String serverIp, String serverName) {
        this.plugin = plugin;
        this.roomName = roomName;
        this.requiredPlayers = teamCount;
        this.serverName = serverName;
        this.serverIp = serverIp;
        this.scoreboard = Bukkit.getScoreboardManager().getNewScoreboard();
        me.neznamy.tab.api.scoreboard.ScoreboardManager manager = null;
        try {
            manager = TabAPI.getInstance().getScoreboardManager();
        } catch (Throwable ignored) {
            // TAB is not installed
        }
        this.tabScoreboardManager = manager;
    }

    public void init() {
        // Rebuild internal state (called when the game is reset)
        if (currentBoard != null && tabScoreboardManager != null) {
            try {
                tabScoreboardManager.removeScoreboard(currentBoard);
            } catch (IllegalArgumentException ignored) {
                // A scoreboard with this name has not been registered yet
            }
        }
        currentBoard = null;
        currentBoardState = null;
        for (Player player : new ArrayList<>(players)) {
            showTo(player, getLines(player));
        }
    }

    public void addTeam(Team team) {
        teams.put(team.getTeams().getDisplayName(), team);
        updateAllScoreboards();
    }

    /**
     * Show the scoreboard to a player and take over their Bukkit scoreboard (activating team name tags)
     */
    public void createScoreboard(Player player) {
        players.add(player);
        // Take over the player's scoreboard so the team name tags/collision rules registered by TeamDivider take effect
        if (player.getScoreboard() != scoreboard) {
            player.setScoreboard(scoreboard);
        }
        showTo(player, getLines(player));
    }

    /**
     * Remove the player's scoreboard and restore their default scoreboard
     */
    public void removeScoreboard(Player player) {
        players.remove(player);
        if (tabScoreboardManager != null) {
            TabPlayer tp = TabAPI.getInstance().getPlayer(player.getUniqueId());
            if (tp != null) {
                tabScoreboardManager.resetScoreboard(tp);
            }
        } else if (player.getScoreboard() == scoreboard) {
            player.setScoreboard(Bukkit.getScoreboardManager().getMainScoreboard());
        }
    }

    /** Diagnostics: number of players still showing this scoreboard */
    public int trackedPlayerCount() {
        return players.size();
    }

    /** Diagnostics: number of those players who are offline or no longer in the arena (a value > 0 indicates a leak) */
    public int staleTrackedCount(Collection<Player> arenaPlayers) {
        int n = 0;
        for (Player player : players) {
            if (player == null || !player.isOnline() || !arenaPlayers.contains(player)) {
                n++;
            }
        }
        return n;
    }

    /**
     * Update the scoreboard for all players
     */
    public void updateAllScoreboards() {
        if (players.isEmpty()) return;
        // TAB's scoreboard is a shared structure, so it is built using the language of the first viewer
        Player ref = players.iterator().next();
        List<String> lines = getLines(ref);
        for (Player player : new ArrayList<>(players)) {
            showTo(player, lines);
        }
    }

    private void showTo(Player player, List<String> lines) {
        // The title is also MiniMessage markup: like the lines, convert it to legacy '§' before leaving this boundary
        String title = Text.legacy(plugin.getLanguage(player).getContent("scoreboard.title"));
        if (tabScoreboardManager != null) {
            showTabBoard(player, title, lines);
        } else {
            showBukkitFallback(title, lines);
        }
    }

    /**
     * TAB mode: rebuild the scoreboard when the state changes; otherwise only update the title/lines.
     */
    private void showTabBoard(Player player, String title, List<String> lines) {
        if (currentBoard == null || currentBoardState != gameState) {
            if (currentBoard != null) {
                try {
                    tabScoreboardManager.removeScoreboard(currentBoard);
                } catch (IllegalArgumentException ignored) {
                }
            }
            String uniqueName = "gw_" + roomName + "_" + gameState.name().toLowerCase(Locale.ROOT);
            currentBoard = tabScoreboardManager.createScoreboard(uniqueName, title, new ArrayList<>(lines));
            currentBoardState = gameState;
        } else {
            currentBoard.setTitle(title);
            currentBoard.setLines(new ArrayList<>(lines));
        }

        TabPlayer tp = TabAPI.getInstance().getPlayer(player.getUniqueId());
        if (tp != null) {
            tabScoreboardManager.showScoreboard(tp, currentBoard);
        }
    }

    /**
     * Bukkit fallback mode: render the sidebar with a native Objective when TAB is absent.
     */
    private void showBukkitFallback(String title, List<String> lines) {
        Objective old = scoreboard.getObjective(FALLBACK_OBJECTIVE);
        if (old != null) {
            old.unregister();
        }
        Objective obj = scoreboard.registerNewObjective(FALLBACK_OBJECTIVE, Criteria.DUMMY, Text.mm(title));
        obj.setDisplaySlot(DisplaySlot.SIDEBAR);

        int total = Math.min(lines.size(), 15);
        for (int i = 0; i < total; i++) {
            String line = lines.get(i);
            if (line.isEmpty()) {
                // Pad blank lines with invisible color codes so multiple blank lines are distinct (Bukkit deduplicates by entry)
                line = "§" + "0123456789abcdef".charAt(i % 16);
            }
            // Higher score means higher position: line i (top is 0) gets score total-i
            obj.getScore(limitLength(line, 40)).setScore(total - i);
        }
    }

    private String limitLength(String s, int max) {
        return s.length() <= max ? s : s.substring(0, max);
    }

    /**
     * Get the scoreboard lines that should currently be displayed (MiniMessage markup, converted to legacy '§' before leaving this boundary)
     */
    private List<String> getLines(Player player) {
        List<String> lines = switch (gameState) {
            case WAITING -> getWaitingLines(player);
            case COUNTDOWN -> getCountdownLines(player);
            case PLAYING, ENDING -> getPlayingLines(player);
        };
        // Both TAB and Bukkit Objective accept only legacy '§' strings: MiniMessage markup is converted here
        lines.replaceAll(Text::legacy);
        return lines;
    }

    /**
     * Scoreboard content for the waiting state
     */
    private List<String> getWaitingLines(Player player) {
        List<String> lines = plugin.getLanguage(player).getTranslatedList("scoreboard.waiting");
        String date = getDate();
        List<String> processedLines = new ArrayList<>();

        for (String line : lines) {
            processedLines.add(line.replace("{date}", date)
                    .replace("{server}", serverName)
                    .replace("{map}", roomName)
                    .replace("{on}", String.valueOf(currentPlayers))
                    .replace("{max}", String.valueOf(requiredPlayers))
                    .replace("{serverIp}", serverIp));
        }

        return processedLines;
    }

    /**
     * Scoreboard content for the countdown state
     */
    private List<String> getCountdownLines(Player player) {
        List<String> lines = plugin.getLanguage(player).getTranslatedList("scoreboard.starting");
        String date = getDate();
        List<String> processedLines = new ArrayList<>();

        for (String line : lines) {
            processedLines.add(line.replace("{date}", date)
                    .replace("{server}", serverName)
                    .replace("{map}", roomName)
                    .replace("{on}", String.valueOf(currentPlayers))
                    .replace("{max}", String.valueOf(requiredPlayers))
                    .replace("{time}", String.valueOf(countdownSeconds))
                    .replace("{serverIp}", serverIp));
        }

        return processedLines;
    }

    /**
     * Scoreboard content for the in-game state
     */
    private List<String> getPlayingLines(Player player) {
        List<String> lines = plugin.getLanguage(player).getTranslatedList("scoreboard.playing");
        String date = getDate();
        List<String> processedLines = new ArrayList<>();

        // Build all possible placeholder replacements
        Map<String, String> replacements = new HashMap<>();
        replacements.put("{date}", date);
        replacements.put("{server}", serverName);
        replacements.put("{map}", roomName);
        replacements.put("{on}", String.valueOf(currentPlayers));
        replacements.put("{max}", String.valueOf(requiredPlayers));
        replacements.put("{time}", String.valueOf(countdownSeconds));
        replacements.put("{serverIp}", serverIp);

        // Generate display content for each possible team slot; missing teams are replaced with an empty string and the line is dropped
        for (int i = 1; i <= 8; i++) {
            replacements.put("{team" + i + "}", getTeamDisplay(i, player));
        }

        for (String line : lines) {
            String processedLine = line;
            for (Map.Entry<String, String> entry : replacements.entrySet()) {
                processedLine = processedLine.replace(entry.getKey(), entry.getValue());
            }

            // Skip the line if it contains only one team placeholder and that team does not exist (empty after replacement)
            if (processedLine.isEmpty() && line.contains("{team")) {
                boolean onlyTeam = true;
                for (int i = 1; i <= 8; i++) {
                    onlyTeam &= line.equals("{team" + i + "}");
                }
                if (onlyTeam) continue;
            }

            processedLines.add(processedLine);
        }

        return processedLines;
    }

    private String getDate() {
        return new java.text.SimpleDateFormat("yy/MM/dd").format(new Date());
    }

    private String getTeamDisplay(int index, Player player) {
        List<Team> teamList = new ArrayList<>(teams.values());

        if (index <= teamList.size()) {
            Team team = teamList.get(index - 1);
            // MiniMessage color tag (converted to legacy when leaving getLines)
            String colorCode = team.getTeams().getColor();
            String aliveMark = team.isAlive() ?
                    (team.isCanRespawn() ? "<green>✔" : "<gray>" + team.getSize()) :
                    "";
            String deadMark = team.isAlive() ? "" : "<red>✗";
            return colorCode + team.getTeams().getDisplayName()
                    + plugin.getLanguage(player).getContent("scoreboard.team")
                    + " " + aliveMark + deadMark;
        }
        // Team does not exist: return an empty string, and its line will be removed
        return "";
    }

    /**
     * Update the countdown (called every second)
     */
    public void updateCountdown(int seconds) {
        // Only update when the seconds value changes
        if (this.countdownSeconds != seconds || this.gameState != GameState.COUNTDOWN) {
            this.countdownSeconds = seconds;
            this.gameState = GameState.COUNTDOWN;
            updateAllScoreboards();
        }
    }

    /**
     * Update the player counts
     */
    public void updatePlayerCount(int current, int required) {
        // Only update when the player counts change
        if (this.currentPlayers != current || this.requiredPlayers != required) {
            this.currentPlayers = current;
            this.requiredPlayers = required;
            updateAllScoreboards();
        }
    }

    /**
     * Set the game state
     */
    public void setGameState(GameState state) {
        // Only update when the state changes
        if (this.gameState != state) {
            this.gameState = state;
            updateAllScoreboards();
        }
    }

    /**
     * Update a team
     */
    public void updateTeam(Team team) {
        Team existingTeam = teams.get(team.getTeams().getDisplayName());

        // Only update when the team data changes
        if (existingTeam == null || !isTeamDataEqual(existingTeam, team)) {
            teams.put(team.getTeams().getDisplayName(), team);
            updateAllScoreboards();
        }
    }

    /**
     * Compare whether two teams have identical data
     */
    private boolean isTeamDataEqual(Team team1, Team team2) {
        return team1.isAlive() == team2.isAlive() &&
                team1.isCanRespawn() == team2.isCanRespawn() &&
                team1.getSize() == team2.getSize();
    }

    /**
     * Provide a Bukkit scoreboard as the data container for team name tags.
     * This scoreboard is used by {@code TeamDivider} to color player name tags;
     * when TAB is absent it also hosts the fallback sidebar.
     */
    public Scoreboard getScoreboard() {
        return scoreboard;
    }

    public void update() {
        updateAllScoreboards();
    }

    /**
     * Get all teams
     */
    public Collection<Team> getAllTeams() {
        return teams.values();
    }

    /**
     * Clear cached teams (called after Arena.init finishes unregistering,
     * to avoid stale Team objects causing duplicate unregistration or corrupted state)
     */
    public void clearTeams() {
        teams.clear();
    }

}
