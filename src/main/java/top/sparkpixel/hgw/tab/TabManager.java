package top.sparkpixel.hgw.tab;

import me.neznamy.tab.api.TabAPI;
import me.neznamy.tab.api.TabPlayer;
import me.neznamy.tab.api.event.player.PlayerLoadEvent;
import me.neznamy.tab.api.event.plugin.TabLoadEvent;
import me.neznamy.tab.api.placeholder.PlaceholderManager;
import me.neznamy.tab.api.tablist.HeaderFooterManager;
import me.neznamy.tab.api.tablist.TabListFormatManager;
import top.sparkpixel.hgw.HappyGhastWar;
import top.sparkpixel.hgw.arena.Arena;
import top.sparkpixel.hgw.game.team.Team;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;
import top.sparkpixel.hgw.scoreboard.GameScoreboard;
import top.sparkpixel.hgw.util.Text;

/**
 * TAB plugin integration manager (TAB-API 6.1.2).
 * <p>
 * Responsibilities:
 * <ul>
 *   <li>Register %gw_*% custom placeholders (for use in TAB configuration)</li>
 *   <li>Set game-state-related Tab header/footer via {@link HeaderFooterManager}</li>
 *   <li>Colorize team member entries in the player list via {@link TabListFormatManager}</li>
 *   <li>Listen for TAB's {@link PlayerLoadEvent} / {@link TabLoadEvent},
 *       reapplying all API calls after a player finishes loading or TAB reloads</li>
 * </ul>
 * All TAB features can be disabled in its configuration, in which case the corresponding managers return null;
 * this class performs null checks throughout and safely degrades to a no-op when TAB is not installed or a feature is disabled.
 */
public class TabManager {
    private final JavaPlugin plugin;

    // Lazy lookup: TAB may finish loading later than this plugin
    private boolean tabHooked = false;

    public TabManager(JavaPlugin plugin) {
        this.plugin = plugin;
    }

    /**
     * Initialization: registers placeholders + event listeners. Can be called from any thread.
     */
    public void initialize() {
        registerGlobalPlaceholders();

        try {
            // Apply personalized display when a player finishes loading on TAB's side (join or TAB reload)
            TabAPI.getInstance().getEventBus().register(PlayerLoadEvent.class, event ->
                    plugin.getServer().getScheduler().runTask(plugin, () -> applyToPlayer(event.getPlayer())));

            // Reapply all player displays after the TAB plugin loads/reloads (API calls are invalidated by a reload)
            TabAPI.getInstance().getEventBus().register(TabLoadEvent.class, event ->
                    plugin.getServer().getScheduler().runTask(plugin, this::updateAllTabs));

            tabHooked = true;
            plugin.getLogger().info("Hooked into TAB API.");
        } catch (Throwable t) {
            // When TAB is not installed, getEventBus() may return null or throw
            plugin.getLogger().info("TAB not detected, tab-list integration disabled (scoreboards fall back to Bukkit).");
        }
    }

    public void shutdown() {
        if (!tabHooked) return;
        try {
            for (Player player : Bukkit.getOnlinePlayers()) {
                TabPlayer tp = TabAPI.getInstance().getPlayer(player.getUniqueId());
                if (tp == null) continue;

                HeaderFooterManager hf = TabAPI.getInstance().getHeaderFooterManager();
                if (hf != null) {
                    hf.setHeaderAndFooter(tp, null, null);
                }
                TabListFormatManager tf = TabAPI.getInstance().getTabListFormatManager();
                if (tf != null) {
                    tf.setPrefix(tp, null);
                    tf.setSuffix(tp, null);
                }
            }
        } catch (Throwable ignored) {
        }
    }

    /**
     * Apply Tab header/footer and team-name format to a single player (called on the main thread).
     */
    public void applyToPlayer(TabPlayer tabPlayer) {
        if (tabPlayer == null) return;
        Player player = (Player) tabPlayer.getPlayer();
        if (player == null || !player.isOnline()) return;

        HeaderFooterManager hf = TabAPI.getInstance().getHeaderFooterManager();
        if (hf != null) {
            String[] headerFooter = createHeaderFooter(player);
            hf.setHeaderAndFooter(tabPlayer, headerFooter[0], headerFooter[1]);
        }

        applyTabFormat(tabPlayer, player);
    }

    /**
     * Update Tab display for all online players.
     */
    public void updateAllTabs() {
        if (!tabHooked) return;
        try {
            for (Player player : Bukkit.getOnlinePlayers()) {
                TabPlayer tp = TabAPI.getInstance().getPlayer(player.getUniqueId());
                if (tp != null && tp.isLoaded()) {
                    applyToPlayer(tp);
                }
            }
        } catch (Throwable ignored) {
            // TAB is not installed or has been unloaded
        }
    }

    /**
     * Update Tab display for a single player.
     */
    public void updatePlayerTab(Player player) {
        if (!tabHooked) return;
        try {
            TabPlayer tp = TabAPI.getInstance().getPlayer(player.getUniqueId());
            if (tp != null && tp.isLoaded()) {
                applyToPlayer(tp);
            }
        } catch (Throwable ignored) {
            // TAB is not installed or has been unloaded
        }
    }

    /**
     * Generate header/footer text based on game state (MiniMessage tags, converted to legacy '§' at the boundary).
     */
    private String[] createHeaderFooter(Player player) {
        String bar = "<dark_gray><strikethrough>                                                ";
        String header = bar;
        String footer = bar;

        Arena arena = getArenaOf(player);
        if (arena == null) {
            header = "<gold><bold>乐魂战 <gray>Happy Ghast War";
            footer = "<gray>www.example.com";
        } else {
            switch (getGameState(player)) {
                case WAITING -> {
                    header = "<gold><bold>乐魂战 <gray>- <yellow>等待玩家中...";
                    footer = "<gray>使用 <yellow>/gw leave <gray>离开";
                }
                case COUNTDOWN -> {
                    header = "<yellow><bold>乐魂战 <gray>- <green>即将开始！";
                    footer = "<gray>准备战斗！";
                }
                case PLAYING, ENDING -> {
                    header = "<red><bold>乐魂战 <gray>- <red>战斗中！";
                    Team team = getTeamOf(player);
                    if (team != null) {
                        footer = team.getTeams().getColor() + "你的队伍: <white>" + team.getTeams().getDisplayName()
                                + " <gray>存活: <green>" + team.getSize();
                    } else {
                        footer = "<gray>存活到最后即胜利！";
                    }
                }
            }
        }

        // TAB fully supports legacy '§' format: convert MiniMessage tags uniformly at the boundary
        return new String[]{
                Text.legacy(header),
                Text.legacy(footer)
        };
    }

    /**
     * Set the team prefix in the player list (Tab list) so teammates are colored in the list.
     */
    private void applyTabFormat(TabPlayer tabPlayer, Player player) {
        try {
            TabListFormatManager tf = TabAPI.getInstance().getTabListFormatManager();
            if (tf == null) return;

            Team team = getTeamOf(player);
            if (team != null) {
                String color = team.getTeams().getColor();
                tf.setPrefix(tabPlayer, Text.legacy(color + "[" + team.getTeams().getDisplayName() + "]<reset> "));
            } else {
                // Reset after leaving the team (null = restore TAB's configured original value)
                if (tf.getCustomPrefix(tabPlayer) != null) {
                    tf.setPrefix(tabPlayer, null);
                }
            }
        } catch (Throwable t) {
            plugin.getLogger().warning("Failed to set tab format for player " + player.getName() + ": " + t.getMessage());
        }
    }

    /**
     * Register %gw_*% placeholders (identifiers must be wrapped in %).
     */
    private void registerGlobalPlaceholders() {
        try {
            PlaceholderManager pm = TabAPI.getInstance().getPlaceholderManager();

            // Number of online players (server-level, refreshed every 1 second)
            pm.registerServerPlaceholder("%gw_online%", 1000,
                    () -> String.valueOf(Bukkit.getOnlinePlayers().size()));

            // Total number of arenas
            pm.registerServerPlaceholder("%gw_arenas%", 1000,
                    () -> String.valueOf(HappyGhastWar.getArenas().size()));

            // Game state of the arena the player is in (player-level, refreshed every 500ms)
            pm.registerPlayerPlaceholder("%gw_gamestate%", 500, tp -> {
                Player player = (Player) tp.getPlayer();
                if (player == null) return "LOBBY";
                Arena arena = getArenaOf(player);
                if (arena == null) return "LOBBY";
                return getGameState(player).name();
            });

            // Name of the arena the player is in
            pm.registerPlayerPlaceholder("%gw_map%", 1000, tp -> {
                Player player = (Player) tp.getPlayer();
                if (player == null) return "-";
                Arena arena = getArenaOf(player);
                return arena == null ? "-" : arena.getName();
            });

            plugin.getLogger().info("Registered %gw_*% placeholders into TAB.");
        } catch (Throwable t) {
            plugin.getLogger().warning("Failed to register placeholders: " + t.getMessage());
        }
    }

    // ------------------------------------------------------------------
    // Query helpers
    // ------------------------------------------------------------------

    /** The arena the player is currently in (returns null if not in any arena) */
    private Arena getArenaOf(Player player) {
        Arena byWorld = HappyGhastWar.getArenas().get(player.getWorld().getName());
        if (byWorld != null) {
            return byWorld;
        }
        // Fallback: the player has joined but has not yet been teleported into the arena world
        for (Arena arena : HappyGhastWar.getArenas().values()) {
            if (arena.getPlayers().contains(player)) {
                return arena;
            }
        }
        return null;
    }

    private GameScoreboard.GameState getGameState(Player player) {
        Arena arena = getArenaOf(player);
        if (arena == null) {
            return GameScoreboard.GameState.WAITING;
        }
        return arena.getGameState();
    }

    private Team getTeamOf(Player player) {
        Arena arena = getArenaOf(player);
        return arena == null ? null : arena.getTeam(player);
    }
}
