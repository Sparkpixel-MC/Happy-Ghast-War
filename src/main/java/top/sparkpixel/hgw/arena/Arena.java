package top.sparkpixel.hgw.arena;

import com.google.gson.JsonObject;
import top.sparkpixel.hgw.HappyGhastWar;
import top.sparkpixel.hgw.game.core.ShrinkPlan;
import top.sparkpixel.hgw.game.economy.RuleConfig;
import top.sparkpixel.hgw.game.systems.ArenaSystems;
import top.sparkpixel.hgw.game.core.WinResolver;
import top.sparkpixel.hgw.game.party.Party;
import top.sparkpixel.hgw.game.party.PartyManager;
import top.sparkpixel.hgw.game.player.PlayerData;
import top.sparkpixel.hgw.game.stats.GameStatistics;
import top.sparkpixel.hgw.game.team.Team;
import top.sparkpixel.hgw.game.team.TeamChest;
import top.sparkpixel.hgw.game.team.TeamDivider;
import top.sparkpixel.hgw.game.upgrade.AlloyMaker;
import top.sparkpixel.hgw.ghast.GameGhast;
import top.sparkpixel.hgw.ghast.armor.GhastArmorManager;
import top.sparkpixel.hgw.ghast.skill.GhastSkillManager;
import top.sparkpixel.hgw.hud.HudModel;
import top.sparkpixel.hgw.lifecycle.TaskScope;
import top.sparkpixel.hgw.scoreboard.GameScoreboard;
import top.sparkpixel.hgw.stats.GameResult;
import top.sparkpixel.hgw.util.MessageTranslate;
import top.sparkpixel.hgw.util.SoundUtil;
import top.sparkpixel.hgw.util.Text;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.Difficulty;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.Chest;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.Display;
import org.bukkit.entity.Entity;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.HappyGhast;
import org.bukkit.entity.Interaction;
import org.bukkit.entity.Player;
import org.bukkit.entity.TextDisplay;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.inventory.meta.EnchantmentStorageMeta;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.LeatherArmorMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.BoundingBox;
import org.bukkit.util.Transformation;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.stream.Collectors;

/**
 * Game controller for one production arena map.
 * <p>
 * Differences from the old implementation:
 * <ul>
 *   <li>The world lifecycle is delegated to {@code WorldLifecycleService}: templates are read-only; finishing = sweep + unload, never writing back to the template;</li>
 *   <li>Win/elimination follows rules 2.1/2.2/2.3 ({@link WinResolver});</li>
 *   <li>Shrinking is staged per rules 4.2/4.3 ({@link ShrinkPlan});</li>
 *   <li>In-game tasks are registered in {@link TaskScope} and cancelled together at the end; HUD is per-player; results record statistics before cleanup.</li>
 * </ul>
 * When the world is not loaded (idle arena in waiting-world mode), {@link #getWorld()} is null and the main loop idles.
 */
public class Arena {

    // Airdrop-related
    private static final int AIRDROP_INTERVAL = 180; // 3 minutes (180 seconds)
    private static final int AIRDROP_EXPIRE_SECONDS = 60; // unopened crates expire (explode and disappear) after 60 seconds
    private final List<Location> activeAirdrops = new ArrayList<>();
    private final Map<Location, BukkitTask> airdropExpiryTasks = new HashMap<>();
    /** Glass support blocks placed below airdrop crates (removed together with the crate) */
    private final Set<Location> airdropGlassBlocks = new HashSet<>();

    /** Floating airdrop crate name (MiniMessage tags) */
    public static final String AIRDROP_LABEL = "<gold><bold>空投补给箱";
    /** Component corresponding to {@link #AIRDROP_LABEL} (for TextDisplay#text() comparisons) */
    public static final net.kyori.adventure.text.Component AIRDROP_LABEL_TEXT = Text.mm(AIRDROP_LABEL);

    public enum GameStatus {
        WAIT,
        COUNTING,
        STARTING,
        PLAYING,
        ENDING,
        PROCESSING,
        /** World load/unload failed; admin intervention required (/gw admin resetgame) */
        ERROR
    }

    public enum Teams {
        RED("红", "<red>", net.kyori.adventure.text.format.NamedTextColor.RED),
        BLUE("蓝", "<blue>", net.kyori.adventure.text.format.NamedTextColor.BLUE),
        GREEN("绿", "<green>", net.kyori.adventure.text.format.NamedTextColor.GREEN),
        YELLOW("黄", "<yellow>", net.kyori.adventure.text.format.NamedTextColor.YELLOW),
        PURPLE("紫", "<light_purple>", net.kyori.adventure.text.format.NamedTextColor.LIGHT_PURPLE),
        WHITE("白", "<white>", net.kyori.adventure.text.format.NamedTextColor.WHITE),
        GOLD("橙", "<gold>", net.kyori.adventure.text.format.NamedTextColor.GOLD),
        AQUA("青蓝", "<aqua>", net.kyori.adventure.text.format.NamedTextColor.AQUA);

        private final String displayName;

        /** MiniMessage color tag, used for chat/title and other MiniMessage text */
        private final String tag;

        /** Adventure named color, used for scoreboard teams (Team.color) */
        private final net.kyori.adventure.text.format.NamedTextColor namedColor;

        Teams(String displayName, String tag, net.kyori.adventure.text.format.NamedTextColor namedColor) {
            this.displayName = displayName;
            this.tag = tag;
            this.namedColor = namedColor;
        }

        public String getDisplayName() {
            return displayName;
        }

        /** MiniMessage color tag (e.g. {@code <red>}), can be concatenated directly into MiniMessage text */
        public String getColor() {
            return tag;
        }

        /** Scoreboard team color (replacement for legacy ChatColor) */
        public net.kyori.adventure.text.format.NamedTextColor getNamedColor() {
            return namedColor;
        }
    }

    public enum gameStage {
        Development,
        Battle,
        Reduce,
        Ultimate,
        WAIT,
        END,
        COUNT
    }

    private final HappyGhastWar ghastWar;
    private final String name;
    private final String worldName;
    private final ArenaConfig arenaConfig;

    /** Running world; null means not loaded (arena is idle in waiting-world mode) */
    private World world;

    /** In-game tasks (timers, shrinking, HUD, airdrop delays) */
    private final TaskScope tasks;
    /** Arena-resident tasks (main loop, waiting countdown) */
    private final TaskScope idleTasks;

    public GameStatus status = GameStatus.WAIT;
    public gameStage stage = gameStage.WAIT;

    private final List<Player> players = new ArrayList<>();
    private final Map<Player, PlayerData> playerDatas = new HashMap<>();
    private final List<Team> teams = new ArrayList<>();
    private final Map<HappyGhast, GameGhast> ghasts = new HashMap<>();
    /** Teams already marked eliminated in this game */
    private final Set<Teams> eliminated = EnumSet.noneOf(Teams.class);

    public final Map<Location, Material> resources = new HashMap<>();

    /** Teams already broadcast for "mining neutral veins" this game: broadcast once per team per game to prevent spam */
    public final Set<Teams> neutralMiningAnnounced = EnumSet.noneOf(Teams.class);

    /** Coordinates of blocks placed by players this game: these blocks are not part of the map and can be mined normally with vanilla drops */
    public final Set<Location> playerPlacedBlocks = new HashSet<>();

    public final List<Location> rawBlocks = new ArrayList<>();

    public AlloyMaker alloyMaker;
    public TeamChest teamChest;
    public AdvancedCircleShrinker circleShrinker;

    /** Rules gameplay modules: shop / forge / harness / supply chests / building rules / resource respawn / results screen */
    private final ArenaSystems systems;

    /** Admin freeze (rule 14-8): timers, shrinking, and all damage are paused */
    private boolean frozen;

    /** Spectators: players from eliminated teams and spectators joining mid-game (rule 2.2), not in any team */
    private final List<Player> spectators = new ArrayList<>();

    /** Seconds remaining in the current stage (read by debug commands; -1 means no game in progress) */
    public int bossBarTime = -1;

    /** Waiting countdown task (read by debug commands) */
    public BukkitTask countTask;

    public boolean enable = true;

    private final GameScoreboard gameScoreboard;
    private final org.bukkit.scoreboard.Scoreboard scoreboard;
    private final GhastSkillManager skillManager;
    private final GhastArmorManager armorManager;
    private final GameStatistics statistics;

    // In-game state
    private String gameId = "";
    private long elapsedSeconds;
    private int stageRemaining;
    private ShrinkPlan shrinkPlan;
    private int tickCounter;
    private boolean shrinkSoonAnnounced;
    /** World generation: incremented on close, used to invalidate late-arriving delayed callbacks */
    private long generation;
    /** Winner of this game (used by HUD during results); null on a tie */
    private Team winnerTeam;
    private BukkitTask airdropTask;

    public Arena(HappyGhastWar ghastWar, String worldName, World world, ArenaConfig arenaConfig) {
        this.ghastWar = ghastWar;
        this.tasks = new TaskScope(ghastWar);
        this.idleTasks = new TaskScope(ghastWar);
        this.worldName = worldName;
        this.world = world;
        this.arenaConfig = arenaConfig;
        this.name = arenaConfig.getName();

        this.gameScoreboard = new GameScoreboard(ghastWar, name, arenaConfig.getTeamCount(),
                ghastWar.getConfig().getString("serverIp"),
                ghastWar.getConfig().getBoolean("bungee.enable", false)
                        ? ghastWar.getConfig().getString("bungee.serverName", "") : "");
        this.gameScoreboard.setGameState(GameScoreboard.GameState.WAITING);
        this.scoreboard = this.gameScoreboard.getScoreboard();
        this.alloyMaker = new AlloyMaker(ghastWar, new ArrayList<>());
        alloyMaker.setScope(tasks);
        this.teamChest = new TeamChest(ghastWar);
        this.skillManager = new GhastSkillManager(ghastWar, this);
        this.armorManager = new GhastArmorManager(ghastWar, this);
        this.statistics = new GameStatistics(ghastWar);
        this.systems = new ArenaSystems(ghastWar, this);

        if (world != null) {
            applyWorldSettings();
        }
        // The main loop runs every tick; returns immediately when the world is not loaded or not in a game state
        idleTasks.runTaskTimer(this::tick, 1L, 1L);
        sendReadyMessage();
    }

    // ======================================================================
    // Basic accessors
    // ======================================================================

    public boolean isEnable() {
        return enable;
    }

    public void setEnable(boolean enable) {
        this.enable = enable;
        sendRefreshMessage();
    }

    /** Display name (config name) */
    public String getName() {
        return name;
    }

    /** World name = template name */
    public String getWorldName() {
        return worldName;
    }

    /** Running world; null when the arena is idle (waiting-world mode) */
    public World getWorld() {
        return world;
    }

    public boolean isWorldOpen() {
        return world != null && Bukkit.getWorld(worldName) != null;
    }

    public Map<Location, Material> getResources() {
        return resources;
    }

    public List<Location> getRawBlocks() {
        return rawBlocks;
    }

    public Map<HappyGhast, GameGhast> getGhasts() {
        return ghasts;
    }

    /** Teams participating in this game (including eliminated ones) */
    public List<Team> getTeams() {
        return teams;
    }

    public GhastSkillManager getSkillManager() {
        return skillManager;
    }

    public GhastArmorManager getArmorManager() {
        return armorManager;
    }

    public GameStatistics getStatistics() {
        return statistics;
    }

    public ArenaSystems getSystems() {
        return systems;
    }

    /** Short alias for {@link #getSystems()} (used when gameplay modules reference each other) */
    public ArenaSystems systems() {
        return systems;
    }

    /** Whether the game is frozen by an admin (rule 14-8) */
    public boolean isFrozen() {
        return frozen;
    }

    /** Freeze / unfreeze: while frozen, timers, shrinking, and damage are all paused */
    public void setFrozen(boolean value) {
        if (this.frozen == value) {
            return;
        }
        this.frozen = value;
        for (Player player : players) {
            Text.send(player, ghastWar.getLanguage(player).getContent(value ? "rules.freeze.on" : "rules.freeze.off"));
        }
        ghastWar.getLogger().info("[HGW][freeze] arena " + name + (value ? " frozen" : " resumed"));
    }

    /** Snapshot of spectators */
    public List<Player> getSpectators() {
        return List.copyOf(spectators);
    }

    public boolean isSpectator(Player player) {
        return spectators.contains(player);
    }

    /** World generation (incremented on close): delayed tasks use it to determine whether they are stale */
    public long generation() {
        return generation;
    }

    /** Winner of this game (used during results); null on a tie */
    public Team getWinnerTeam() {
        return winnerTeam;
    }

    public boolean isEliminated(Team team) {
        return team != null && eliminated.contains(team.getTeams());
    }

    public HappyGhast ghastById(UUID id) {
        for (HappyGhast ghast : ghasts.keySet()) {
            if (ghast.getUniqueId().equals(id)) {
                return ghast;
            }
        }
        return null;
    }

    /** Team spawn point from config; returns null if not configured */
    public Location safeSpawn(Teams team) {
        String raw = arenaConfig.getConfig().getString("team." + team.name());
        return raw == null ? null : arenaConfig.translateLocation(raw);
    }

    /** Ghast spawn point from config; returns null if not configured */
    public Location safeGhastSpawn(Teams team) {
        String raw = arenaConfig.getConfig().getString("ghast." + team.name());
        return raw == null ? null : arenaConfig.translateLocation(raw);
    }

    /** Current shrink radius: initial radius before shrinking, plan value while shrinking */
    public double currentRadius() {
        if (shrinkPlan != null && stage == gameStage.Reduce) {
            return shrinkPlan.currentRadius();
        }
        if (shrinkPlan != null && (stage == gameStage.Ultimate || stage == gameStage.END)) {
            List<ShrinkPlan.Stage> stages = shrinkPlan.stages();
            return stages.get(stages.size() - 1).toRadius();
        }
        return arenaConfig.getRadius();
    }

    /** Whether the location is outside the current circle (horizontal distance only) */
    public boolean isOutsideCircle(Location location) {
        Location center = arenaConfig.getCenter();
        if (center == null || location == null || location.getWorld() == null) {
            return false;
        }
        double dx = location.getX() - center.getX();
        double dz = location.getZ() - center.getZ();
        return Math.hypot(dx, dz) > currentRadius();
    }

    /**
     * Put a player into spectating (rules 2.2 / 13.2): spectator mode, can exit with /gw leave, returns to the lobby after the game ends.
     */
    public void enterSpectator(Player player) {
        if (player == null || !player.isOnline()) {
            return;
        }
        player.getInventory().clear();
        player.setGlowing(false);
        player.setGameMode(org.bukkit.GameMode.SPECTATOR);
        player.teleport(spectatorSpawn());
        if (!spectators.contains(player)) {
            spectators.add(player);
        }
        Text.send(player, ghastWar.getLanguage(player).getContent("rules.spectator.join"));
    }

    /**
     * Admin spectator: joins the running match as an invisible spectator (spectator mode = cannot be attacked or seen by players)
     * and receives the in-game scoreboard and HUD. Leave with /gw leave.
     *
     * @return whether the player entered spectating
     */
    public boolean enterAdminSpectator(Player player) {
        if (player == null || !player.isOnline()) {
            return false;
        }
        if (world == null || status != GameStatus.PLAYING) {
            return false;
        }
        if (players.contains(player) || spectators.contains(player)) {
            return false;
        }
        player.getInventory().clear();
        player.setGlowing(false);
        player.setGameMode(org.bukkit.GameMode.SPECTATOR);
        player.teleport(spectatorSpawn());
        spectators.add(player);
        gameScoreboard.createScoreboard(player);
        ghastWar.hud().show(player);
        ghastWar.hud().update(player, hudModel(player));
        Text.send(player, ghastWar.getLanguage(player).getContent("rules.spectator.admin-join"));
        return true;
    }

    /** Spectator spawn: above the arena */
    public Location spectatorSpawn() {
        Location center = arenaConfig.getCenter();
        if (world == null || center == null) {
            return arenaConfig.getWait();
        }
        Location spawn = center.clone();
        if (center.getWorld() != null) {
            spawn.setY(Math.min(world.getMaxHeight() - 2, world.getHighestBlockYAt(center.getBlockX(), center.getBlockZ()) + 24));
        }
        return spawn;
    }

    public GameScoreboard getGameScoreboard() {
        return gameScoreboard;
    }

    public GameStatus getStatus() {
        return status;
    }

    public String getGameId() {
        return gameId;
    }

    public long getElapsedSeconds() {
        return elapsedSeconds;
    }

    /** In-game task registry (used by doctor / self-tests) */
    public TaskScope getTasks() {
        return tasks;
    }

    /** Maximum players the arena can hold: waiting-world mode uses waiting.capacity, otherwise team count x team size */
    public int getCapacity() {
        if (ghastWar.isWaitingMode()) {
            return Math.max(2, ghastWar.getConfig().getInt("waiting.capacity", 24));
        }
        return arenaConfig.getTeamCount() * arenaConfig.getTeamSize();
    }

    /** Whether the arena can accept a new game (waiting-world mode) */
    public boolean isIdleForNewGame() {
        return enable && !isRunning() && players.isEmpty() && status != GameStatus.PROCESSING
                && ghastWar.lifecycle().phase(worldName) != top.sparkpixel.hgw.lifecycle.WorldLifecycleService.Phase.OPENING
                && ghastWar.lifecycle().phase(worldName) != top.sparkpixel.hgw.lifecycle.WorldLifecycleService.Phase.CLOSING;
    }

    /** Whether a game is in progress (including starting and results) */
    public boolean isRunning() {
        return status == GameStatus.PLAYING || status == GameStatus.STARTING || status == GameStatus.ENDING;
    }

    public boolean isInGame(Player player) {
        return players.contains(player);
    }

    /** State synchronization with GameScoreboard */
    public GameScoreboard.GameState getGameState() {
        switch (status) {
            case WAIT:
                return GameScoreboard.GameState.WAITING;
            case COUNTING:
                return GameScoreboard.GameState.COUNTDOWN;
            case PLAYING:
                return GameScoreboard.GameState.PLAYING;
            case ENDING:
                return GameScoreboard.GameState.ENDING;
            case STARTING:
            case PROCESSING:
                return GameScoreboard.GameState.PLAYING;
            default:
                return GameScoreboard.GameState.WAITING;
        }
    }

    /** The player's team (by scoreboard team) */
    public Team getTeam(Player player) {
        return gameScoreboard.getAllTeams().stream()
                .filter(team -> team.getPlayers().contains(player))
                .findFirst()
                .orElse(null);
    }

    /** The player's team (by this game's team list) */
    public Team getPlayerTeam(Player player) {
        for (Team team : teams) {
            if (team.getPlayers().contains(player)) {
                return team;
            }
        }
        return null;
    }

    public void updateAllTabs() {
        if (ghastWar.getTabManager() != null) ghastWar.getTabManager().updateAllTabs();
    }

    public void updatePlayerTab(Player player) {
        if (ghastWar.getTabManager() != null) ghastWar.getTabManager().updatePlayerTab(player);
    }

    /** Players in this game (read-only snapshot; use addPlayer / removePlayer for changes to avoid external mutation of the list) */
    public List<Player> getPlayers() {
        return List.copyOf(players);
    }

    public Map<Player, PlayerData> getPlayerDatas() {
        return playerDatas;
    }

    public ArenaConfig getArenaConfig() {
        return this.arenaConfig;
    }

    // ======================================================================
    // Main loop
    // ======================================================================

    private void tick() {
        if (world == null || Bukkit.getWorld(worldName) == null) {
            return;
        }
        tickCounter++;
        try {
            teleportBlockDisplays();
            switch (status) {
                case WAIT -> handleWait();
                case STARTING -> {
                    try {
                        status = GameStatus.PROCESSING;
                        startGameNow();
                        status = GameStatus.PLAYING;
                    } catch (Exception e) {
                        // An exception mid-startup leaves the arena half-initialized: do a full cleanup and reload the world,
                        // otherwise the countdown is immediately retriggered when the player count is satisfied, causing repeated teleports + spammed "game start"
                        ghastWar.getLogger().severe("Game start failed for arena " + name + ": " + e.getMessage());
                        e.printStackTrace();
                        abortStartup();
                    }
                }
                case PLAYING -> {
                    if (!frozen && tickCounter % 10 == 0) {
                        checkWin();
                    }
                    gameScoreboard.update();
                }
                default -> {
                }
            }
        } catch (Exception e) {
            ghastWar.getLogger().severe("Arena " + name + " tick failed: " + e.getMessage());
            e.printStackTrace();
        }
    }

    /**
     * Freeze the game: cancel all in-game tasks in the task scope and stop the alloy furnace polling.
     * The polling task is registered in the task scope; after the scope is closed, AlloyMaker's internal task ID becomes invalid, so both steps must be done together.
     */
    private void closeGameTasks() {
        tasks.close();
        if (alloyMaker != null) {
            alloyMaker.stopChecking();
        }
    }

    /** Recovery after a failed start: return players to the waiting state and reload the world */
    private void abortStartup() {
        closeGameTasks();
        systems.stopGame();
        for (Player player : new ArrayList<>(players)) {
            if (player.isOnline()) {
                player.setGlowing(false);
            }
        }
        cleanupEntities();
        playerDatas.clear();
        status = GameStatus.WAIT;
        if (ghastWar.isWaitingMode()) {
            // No in-arena waiting area to return to: send back to the lobby
            kickAllToLobby();
            closeWorldAndIdle();
        } else {
            reopenWorld(this::init);
        }
    }

    // ======================================================================
    // World lifecycle
    // ======================================================================

    private void applyWorldSettings() {
        if (world == null) {
            return;
        }
        ghastWar.lifecycle().applyGameRules(world, arenaConfig.isPvpEnabled());
    }

    /**
     * Whether an admin is currently editing this arena (/gw admin edit): the world is open, the arena is disabled,
     * and the editing admin can build freely until /gw admin endedit publishes the template.
     */
    private boolean editing;

    public boolean isEditing() {
        return editing;
    }

    /**
     * Enter edit mode: disable the arena, open its world from the template (if not already open),
     * teleport the admin to the arena center in creative mode and give build access.
     *
     * @return future resolving to whether the arena entered edit mode (false if a match/waiting players are present or the world failed to open)
     */
    public CompletableFuture<Boolean> enterEdit(Player admin) {
        if (admin == null || !admin.isOnline()) {
            return CompletableFuture.completedFuture(false);
        }
        if (status != GameStatus.WAIT || isRunning() || !players.isEmpty() || !spectators.isEmpty()) {
            return CompletableFuture.completedFuture(false);
        }
        top.sparkpixel.hgw.lifecycle.WorldLifecycleService.Phase phase = ghastWar.lifecycle().phase(worldName);
        if (phase != top.sparkpixel.hgw.lifecycle.WorldLifecycleService.Phase.OPEN
                && phase != top.sparkpixel.hgw.lifecycle.WorldLifecycleService.Phase.CLOSED) {
            return CompletableFuture.completedFuture(false);
        }
        enable = false;
        return ensureWorldOpen().thenApply(v -> {
            if (!isWorldOpen() || world == null) {
                return false;
            }
            Location target = arenaConfig.getCenter();
            if (target == null || target.getWorld() == null || !target.getWorld().equals(world)) {
                target = world.getSpawnLocation();
            }
            admin.teleport(target);
            admin.setGameMode(org.bukkit.GameMode.CREATIVE);
            editing = true;
            sendRefreshMessage();
            return true;
        });
    }

    /**
     * Finish edit mode: publish the current world as the template, send the editing admin back to the lobby,
     * and re-enable the arena. In waiting-world mode the world is closed (reopened from the template on the next match).
     *
     * @return whether the template was published successfully
     */
    public boolean finishEdit(Player admin) {
        if (!editing) {
            return false;
        }
        if (!backupWorld()) {
            return false;
        }
        editing = false;
        if (admin != null && admin.isOnline()) {
            ghastWar.sendToLobby(admin);
        }
        enable = true;
        if (ghastWar.isWaitingMode()) {
            closeWorldAndIdle();
        }
        sendRefreshMessage();
        return true;
    }

    /** Ensure the world is open (on legacy-mode startup / reopening after a game ends). Callback runs on the main thread. */
    public CompletableFuture<Void> ensureWorldOpen() {
        if (isWorldOpen()) {
            return CompletableFuture.completedFuture(null);
        }
        return ghastWar.lifecycle().open(worldName).thenAccept(w -> {
            world = w;
            applyWorldSettings();
        });
    }

    /** Waiting-world mode: start a game with the given players. On success players are teleported to this map; on failure players stay where they are. */
    public CompletableFuture<Boolean> beginGame(Collection<Player> candidates) {
        if (!isIdleForNewGame()) {
            return CompletableFuture.completedFuture(false);
        }
        List<Player> list = new ArrayList<>();
        for (Player player : candidates) {
            if (player != null && player.isOnline() && !list.contains(player)) {
                list.add(player);
            }
        }
        if (list.size() < 2 || list.size() > getCapacity()) {
            return CompletableFuture.completedFuture(false);
        }
        status = GameStatus.PROCESSING;
        final long gen = generation;
        return ensureWorldOpen().thenApply(v -> {
            if (gen != generation) {
                return false;
            }
            try {
                players.clear();
                players.addAll(list);
                for (Player player : list) {
                    gameScoreboard.createScoreboard(player);
                }
                startGameNow();
                status = GameStatus.PLAYING;
                return true;
            } catch (Exception e) {
                ghastWar.getLogger().severe("Game start failed for arena " + name + ": " + e.getMessage());
                e.printStackTrace();
                abortStartup();
                return false;
            }
        });
    }

    /** Close the world and set the arena to idle (waiting-world mode) or reopen it (legacy mode) */
    private void finishClose() {
        generation++;
        boolean ok = ghastWar.lifecycle().close(worldName, this::beforeWorldClose);
        if (!ok) {
            // The world is still in memory: enter ERROR and wait for an admin to resolve it; never start the next game in this state
            status = GameStatus.ERROR;
            ghastWar.getLogger().severe("Arena " + name + " entered ERROR state: world could not be unloaded."
                    + " Run /gw admin resetgame " + name + " after resolving.");
            return;
        }
        world = null;
        winnerTeam = null;
        if (ghastWar.isWaitingMode()) {
            init();
        } else {
            reopenWorld(this::init);
        }
    }

    private void reopenWorld(Runnable onReady) {
        status = GameStatus.PROCESSING;
        final long gen = generation;
        ensureWorldOpen().whenComplete((v, ex) -> {
            if (gen != generation) {
                return;
            }
            if (ex != null) {
                status = GameStatus.ERROR;
                ghastWar.getLogger().severe("Arena " + name + " could not reload its world: " + ex.getMessage()
                        + ". Run /gw admin resetgame " + name + " after fixing the template.");
                return;
            }
            try {
                onReady.run();
            } catch (Exception e) {
                ghastWar.getLogger().severe("Arena " + name + " failed to reset state: " + e.getMessage());
                e.printStackTrace();
                status = GameStatus.WAIT;
            }
        });
    }

    /** Cleanup before world unload (main thread, world still loaded) */
    private void beforeWorldClose() {
        closeGameTasks();
        if (circleShrinker != null) {
            circleShrinker.stopShrinking();
        }
        cleanupEntities();
    }

    /** Remove all entities created by this arena and clear references (does not touch entities belonging to the map) */
    public int cleanupEntities() {
        int n = 0;
        for (GameGhast ghast : new ArrayList<>(ghasts.values())) {
            ghast.unregister();
            n++;
        }
        ghasts.clear();
        if (world != null && Bukkit.getWorld(worldName) != null) {
            n += ghastWar.lifecycle().tags().countOwned(world);
            // Hygiene sweep as well: removes leftover untagged ghast/display entities from older games or polluted templates
            ghastWar.lifecycle().tags().sweep(world, true);
        }
        return n;
    }

    /**
     * Reset in-memory game state. Called by {@link #reopenWorld} after the world has been (re)loaded;
     * also called after the arena closes in waiting-world mode to return to idle.
     */
    public void init() {
        ghastWar.getLogger().info("[HGW] Resetting game: " + name);
        this.stage = gameStage.WAIT;

        // Team cleanup must happen first: if any later step throws, the previous game's scoreboard teams must not remain
        for (Team team : gameScoreboard.getAllTeams()) {
            try {
                team.unRegister();
            } catch (Exception e) {
                ghastWar.getLogger().warning("Failed to unregister team " + team.getTeams().getDisplayName() + ": " + e.getMessage());
            }
        }
        gameScoreboard.clearTeams();
        teams.clear();
        eliminated.clear();

        if (countTask != null) {
            countTask.cancel();
            countTask = null;
        }
        systems.stopGame();
        if (circleShrinker != null) {
            circleShrinker.stopShrinking();
        }

        rawBlocks.clear();
        teamChest.reset();
        cleanupAirdropSystem();
        skillManager.cleanup();
        armorManager.cleanup();
        statistics.cleanup();

        gameScoreboard.setGameState(GameScoreboard.GameState.WAITING);
        updateAllTabs();
        bossBarTime = -1;
        elapsedSeconds = 0;
        stageRemaining = 0;
        shrinkPlan = null;
        gameId = "";
        winnerTeam = null;

        players.clear();
        playerDatas.clear();
        ghasts.clear();
        gameScoreboard.init();
        resources.clear();
        neutralMiningAnnounced.clear();
        playerPlacedBlocks.clear();
        spectators.clear();
        frozen = false;
        ghastWar.getLogger().info("[HGW] Game reset successful: " + name);
        status = GameStatus.WAIT;
        sendReadyMessage();
    }

    /** Admin force reset: terminate the current game (recorded in stats as aborted), send players away, reload the world */
    public void forceReset() {
        if (status == GameStatus.PROCESSING || status == GameStatus.ERROR) {
            // Stuck/error state: go directly through the close flow
            closeGameTasks();
            systems.stopGame();
            kickAllToLobby();
            closeWorldAndIdle();
            return;
        }
        if (status == GameStatus.PLAYING || status == GameStatus.ENDING || status == GameStatus.STARTING) {
            submitResult(null, "admin-reset", GameResult.Outcome.ABORTED);
        }
        finishReplay();
        closeGameTasks();
        systems.stopGame();
        if (countTask != null) {
            countTask.cancel();
            countTask = null;
        }
        if (circleShrinker != null) {
            circleShrinker.stopShrinking();
        }
        kickAllToLobby();
        closeWorldAndIdle();
    }

    /** Finish replay recording for this game and write to disk (called on game end, admin reset, server shutdown) */
    private void finishReplay() {
        if (ghastWar.replay() != null) {
            ghastWar.replay().finish(this);
        }
    }

    /** Plugin disable */
    public void stop() {
        if (status == GameStatus.PLAYING || status == GameStatus.ENDING || status == GameStatus.STARTING) {
            submitResult(null, "server-stop", GameResult.Outcome.ABORTED);
        }
        finishReplay();
        closeGameTasks();
        systems.unregister();
        idleTasks.close();
        if (countTask != null) {
            countTask.cancel();
        }
        if (circleShrinker != null) {
            circleShrinker.stopShrinking();
        }
        List<Player> everyone = new ArrayList<>(players);
        for (Player spectator : spectators) {
            if (!everyone.contains(spectator)) {
                everyone.add(spectator);
            }
        }
        for (Player player : everyone) {
            ghastWar.hud().hide(player.getUniqueId());
            if (player.isOnline()) {
                player.setGlowing(false);
                gameScoreboard.removeScoreboard(player);
                if (player.getGameMode() == org.bukkit.GameMode.SPECTATOR) {
                    player.setGameMode(org.bukkit.GameMode.SURVIVAL);
                }
            }
            alloyMaker.removePlayer(player);
            statistics.stopTracking(player);
        }
        players.clear();
        spectators.clear();
        playerDatas.clear();
        cleanupAirdropSystem();
        skillManager.cleanup();
        armorManager.cleanup();
        for (GameGhast ghast : new ArrayList<>(ghasts.values())) {
            ghast.unregister();
        }
        ghasts.clear();
        for (Team team : new ArrayList<>(teams)) {
            team.unRegister();
        }
        teams.clear();
    }

    private void closeWorldAndIdle() {
        cleanupEntities();
        finishClose();
    }

    /** Send all players in the world back to the lobby and remove them from the lists */
    private void kickAllToLobby() {
        if (world == null) {
            for (Player player : new ArrayList<>(players)) {
                removePlayer(player);
            }
            for (Player spectator : new ArrayList<>(spectators)) {
                removePlayer(spectator);
            }
            return;
        }
        for (Player player : new ArrayList<>(world.getPlayers())) {
            ghastWar.sendToLobby(player);
            removePlayer(player);
        }
        for (Player player : new ArrayList<>(players)) {
            removePlayer(player);
        }
        for (Player spectator : new ArrayList<>(spectators)) {
            removePlayer(spectator);
        }
    }

    // ======================================================================
    // Waiting / starting (legacy mode: waiting point is inside the arena map)
    // ======================================================================

    private int minPlayers() {
        return Math.max(2, ghastWar.getConfig().getInt("join.min-players", 4));
    }

    /** Number of teams to enable for this game: no more than the configured team count, nor the number of independently formable groups and players */
    private int activeTeamCount(List<Player> roster) {
        PartyManager partyManager = ghastWar.getPartyManager();
        Set<UUID> parties = new HashSet<>();
        int solos = 0;
        for (Player player : roster) {
            Party party = partyManager == null ? null : partyManager.getParty(player);
            if (party == null) {
                solos++;
            } else {
                parties.add(party.getPartyId());
            }
        }
        int groups = solos + parties.size();
        return Math.max(2, Math.min(arenaConfig.getTeamCount(), Math.min(groups, roster.size())));
    }

    public void handleWait() {
        int size = players.size();
        int teamCount = arenaConfig.getTeamCount();
        int teamSize = arenaConfig.getTeamSize();
        int minPlayers = Math.min(minPlayers(), getCapacity());

        gameScoreboard.updatePlayerCount(size, teamCount * teamSize);

        if (size >= minPlayers) {
            // Never create another countdown while one is already running: the overwritten old task would leak
            if (countTask != null && !countTask.isCancelled()) {
                return;
            }
            List<Player> roster = new ArrayList<>(players);
            boolean canStart = TeamDivider.canStartCountdown(roster, activeTeamCount(roster),
                    HappyGhastWar.getInstance().getPartyManager());
            if (!canStart) {
                return;
            }
            status = GameStatus.COUNTING;
            int timeCount = arenaConfig.getTimeCount();
            for (Player player : players) {
                Text.send(player, ghastWar.getLanguage(player).getContent("game.getMinPlayers").replace("{time}", timeCount + ""));
            }
            gameScoreboard.setGameState(GameScoreboard.GameState.COUNTDOWN);
            updateAllTabs();
            final int[] remaining = {timeCount};
            countTask = idleTasks.runTaskTimer(() -> {
                if (status != GameStatus.COUNTING) {
                    idleTasks.cancel(countTask);
                    return;
                }
                gameScoreboard.updateCountdown(remaining[0]);
                if (players.size() < minPlayers) {
                    for (Player player : players) {
                        Text.send(player, ghastWar.getLanguage(player).getContent("game.game-cancel-message"));
                    }
                    idleTasks.cancel(countTask);
                    countTask = null;
                    status = GameStatus.WAIT;
                    gameScoreboard.setGameState(GameScoreboard.GameState.WAITING);
                    updateAllTabs();
                    return;
                }
                if (remaining[0] > 0 && remaining[0] <= 5) {
                    String subtitle = translateCount(remaining[0]);
                    for (Player player : players) {
                        String title = ghastWar.getLanguage(player).getContent("game.arena-start-countdown-title");
                        Text.title(player, title, subtitle);
                        SoundUtil.play(player, "countdown", Sound.UI_BUTTON_CLICK, 1.0f, 1.0f);
                        Text.send(player, ghastWar.getLanguage(player).getContent("game.getMinPlayers").replace("{time}", remaining[0] + ""));
                    }
                }
                if (remaining[0] < 1) {
                    idleTasks.cancel(countTask);
                    countTask = null;
                    status = GameStatus.STARTING;
                    return;
                }
                remaining[0]--;
            }, 0, 20);
        }
    }

    public String translateCount(int c) {
        return switch (c) {
            case 5 -> HappyGhastWar.language.getContent("game.arena-start-countdown-subtitle-5");
            case 4 -> HappyGhastWar.language.getContent("game.arena-start-countdown-subtitle-4");
            case 3 -> HappyGhastWar.language.getContent("game.arena-start-countdown-subtitle-3");
            case 2 -> HappyGhastWar.language.getContent("game.arena-start-countdown-subtitle-2");
            case 1 -> HappyGhastWar.language.getContent("game.arena-start-countdown-subtitle-1");
            default -> "";
        };
    }

    /**
     * Join in legacy mode. In waiting-world mode everything goes through JoinService and this method is not called.
     */
    public boolean addPlayer(Player player) {
        if (ghastWar.isWaitingMode()) {
            return ghastWar.getJoinService().join(player) == top.sparkpixel.hgw.schedule.JoinService.Result.JOINED;
        }
        if (!enable) {
            Text.send(player, "<red>该游戏已禁用!");
            return false;
        }
        if (spectators.contains(player)) {
            Text.send(player, "<red>你正在旁观此游戏，请先使用 /gw leave 离开！");
            return false;
        }
        if (!arenaConfig.getMissingSetup().isEmpty()) {
            Text.send(player, "<red>场地 [" + name + "] 配置不完整，无法加入，缺少：");
            for (String item : arenaConfig.getMissingSetup()) {
                Text.send(player, "<gray> - " + item);
            }
            return false;
        }
        if (isRunning() || status == GameStatus.PROCESSING || status == GameStatus.ERROR) {
            joinAsSpectator(player);
            return true;
        }
        Party party = HappyGhastWar.getInstance().getPartyManager().getParty(player);
        PartyManager partyManager = HappyGhastWar.getInstance().getPartyManager();
        boolean leader = party != null && party.isLeader(player);

        if (leader) {
            List<Player> partyMembers = party.getOnlineMembers();
            int partySize = partyMembers.size();
            if (partySize > arenaConfig.getTeamSize()) {
                Text.send(player, ghastWar.getLanguage(player).getContent("game.party-too-large")
                        .replace("{0}", String.valueOf(partySize))
                        .replace("{1}", String.valueOf(arenaConfig.getTeamSize())));
                return false;
            }
            for (Player member : partyMembers) {
                if (players.contains(member)) {
                    Text.send(player, "<red>" + member.getName() + " 已经在游戏中!");
                    return false;
                }
            }
            // Capacity must accommodate the whole party at once
            if (players.size() + partyMembers.size() > getCapacity()) {
                Text.send(player, ghastWar.getLanguage(player).getContent("commands.gameFull"));
                return false;
            }
            List<Player> allPlayersAfterJoin = new ArrayList<>(players);
            allPlayersAfterJoin.addAll(partyMembers);
            // Only gate the join on the countdown-start condition once the roster could actually start a game;
            // below min-players the arena is still filling up and must accept any valid join
            if (allPlayersAfterJoin.size() >= minPlayers()
                    && !TeamDivider.canStartCountdown(allPlayersAfterJoin, activeTeamCount(allPlayersAfterJoin), partyManager)) {
                Text.send(player, ghastWar.getLanguage(player).getContent("game.party-not-enough-space"));
                return false;
            }
            for (Player member : partyMembers) {
                internalAddPlayer(member);
            }
        } else {
            List<Player> allPlayersAfterJoin = new ArrayList<>(players);
            allPlayersAfterJoin.add(player);
            if (players.size() >= getCapacity()) {
                Text.send(player, ghastWar.getLanguage(player).getContent("commands.gameFull"));
                return false;
            }
            if (allPlayersAfterJoin.size() >= minPlayers()
                    && !TeamDivider.canStartCountdown(allPlayersAfterJoin, activeTeamCount(allPlayersAfterJoin), partyManager)) {
                Text.send(player, ghastWar.getLanguage(player).getContent("game.party-not-enough-space"));
                return false;
            }
            if (party != null && !players.contains(party.getLeader())) {
                Text.send(player, "<red>请等待队长 " + party.getLeader().getName() + " 先加入游戏!");
                return false;
            }
            internalAddPlayer(player);
        }
        return true;
    }

    /** Add a player to the arena's waiting list and teleport them to the waiting point (legacy). The caller has already performed all validations. */
    public void internalAddPlayer(Player player) {
        if (status != GameStatus.WAIT && status != GameStatus.COUNTING) {
            joinAsSpectator(player);
            return;
        }
        if (players.contains(player)) {
            return;
        }
        for (Player player1 : players) {
            Text.send(player1, ghastWar.getLanguage(player1).getContent("game.player-join-game").replace("{name}", player.getName()));
        }
        player.setPlayerTime(1000, false);
        player.setPlayerWeather(org.bukkit.WeatherType.CLEAR);
        player.getInventory().clear();
        giveWaitEquipment(player);
        gameScoreboard.createScoreboard(player);
        players.add(player);
        player.teleport(arenaConfig.getWait());
        sendRefreshMessage();
    }

    /**
     * Join while a game is in progress (legacy mode), handled per {@code join.midgame}:
     * WAIT = teleport to the waiting point and wait for the next game (old behavior); SPECTATE = watch in spectator mode (rule 2.2); DENY = reject the join.
     */
    public void joinAsSpectator(Player player) {
        if (ghastWar.isWaitingMode() || world == null) {
            Text.send(player, ghastWar.getLanguage(player).getContent("commands.gameAlreadyRunning"));
            return;
        }
        RuleConfig.MidgameJoin mode = ghastWar.ruleConfig().midgameJoin();
        if (mode == RuleConfig.MidgameJoin.DENY) {
            Text.send(player, ghastWar.getLanguage(player).getContent("commands.gameAlreadyRunning"));
            return;
        }
        if (mode == RuleConfig.MidgameJoin.SPECTATE) {
            player.setPlayerTime(1000, false);
            player.setPlayerWeather(org.bukkit.WeatherType.CLEAR);
            enterSpectator(player);
            return;
        }
        player.setPlayerTime(1000, false);
        player.setPlayerWeather(org.bukkit.WeatherType.CLEAR);
        player.getInventory().clear();
        giveWaitEquipment(player);
        gameScoreboard.createScoreboard(player);
        player.teleport(arenaConfig.getWait());
        Text.send(player, ghastWar.getLanguage(player).getContent("commands.join-spectator"));
    }

    public void removePlayer(Player player) {
        if (player == null) {
            return;
        }
        boolean inGame = players.contains(player);
        boolean wasTracked = playerDatas.containsKey(player) || statistics.getTeamOf(player) != null;
        boolean watching = spectators.remove(player);
        if (!inGame && !wasTracked && !watching) {
            // Not part of this game (e.g. builders/spectators passing through the arena leaving the arena world): do no cleanup.
            // Previously the inventory was cleared unconditionally, wiping items of players not in the game (audit H-48).
            return;
        }
        if (player.isOnline() && player.getGameMode() == org.bukkit.GameMode.SPECTATOR) {
            // Spectating or respawn waiting ended: restore survival mode before returning to the lobby, avoiding players staying in the lobby in spectator mode
            player.setGameMode(org.bukkit.GameMode.SURVIVAL);
        }
        for (Player player1 : players) {
            if (player1 != player) {
                Text.send(player1, ghastWar.getLanguage(player1).getContent("game.player-leave-game").replace("{name}", player.getName()));
            }
        }
        ghastWar.hud().hide(player.getUniqueId());
        player.getInventory().clear();
        player.setGlowing(false);
        gameScoreboard.removeScoreboard(player);
        players.remove(player);
        playerDatas.remove(player);
        alloyMaker.removePlayer(player);
        if (wasTracked) {
            // Left mid-game: keep their statistics and mark them as left early
            statistics.markLeftEarly(player);
        } else {
            statistics.stopTracking(player);
        }
        for (Team team : new ArrayList<>(teams)) {
            if (team.getPlayers().contains(player)) {
                team.removePlayer(player);
            }
        }
        sendRefreshMessage();
    }

    // ======================================================================
    // Game start
    // ======================================================================

    /** Perform the game start (divide teams, spawn ghasts, give equipment, start timers). status should be PROCESSING before calling. */
    private void startGameNow() {
        sendPlayingMessage();
        List<Player> roster = new ArrayList<>(players);
        List<Team> gteams;
        try {
            gteams = TeamDivider.dividePlayers(
                    roster,
                    activeTeamCount(roster),
                    1,
                    scoreboard,
                    HappyGhastWar.getInstance().getPartyManager());
        } catch (IllegalArgumentException e) {
            throw new IllegalStateException("Team division failed: " + e.getMessage(), e);
        }
        this.teams.clear();
        this.teams.addAll(gteams);

        gameId = ghastWar.getServerId() + "-" + worldName + "-" + System.currentTimeMillis();
        elapsedSeconds = 0;
        // Rule 14-8: record this game from the start (written to disk at the end)
        if (ghastWar.replay() != null) {
            ghastWar.replay().start(this);
        }
        eliminated.clear();
        gameScoreboard.setGameState(GameScoreboard.GameState.PLAYING);
        updateAllTabs();

        // Per-game statistics (rule 3.5: results show kills / ghast damage / upgrades)
        statistics.beginGame(gameId, System.currentTimeMillis());
        neutralMiningAnnounced.clear();
        playerPlacedBlocks.clear();

        world.setDifficulty(Difficulty.EASY);

        this.circleShrinker = new AdvancedCircleShrinker(ghastWar, arenaConfig.getCenter(), arenaConfig.getRadius(), this);
        for (Team team : teams) {
            gameScoreboard.addTeam(team);
            Location spawn = arenaConfig.getSpawn(team.getTeams());
            for (int i = 0; i < arenaConfig.getGhastAmount(); i++) {
                Location ghastSpawn = arenaConfig.getGhastSpawn(team.getTeams());
                GameGhast ghast = spawnGhast(team.getTeams(), ghastSpawn);
                ghast.getHappyGhast().setAI(false);
                team.addGhast(ghast);
            }
            for (Player player : team.getPlayers()) {
                // Every participant enters the match in survival mode (no leftover creative/spectator/flying state)
                player.setGameMode(org.bukkit.GameMode.SURVIVAL);
                player.setAllowFlight(false);
                player.setFlying(false);
                player.teleport(spawn);
                player.setPlayerTime(1000, false);
                player.setPlayerWeather(org.bukkit.WeatherType.CLEAR);
                PlayerData playerData = new PlayerData(player, team);
                playerDatas.put(player, playerData);
                player.setGlowing(true);
                giveEquipment(player, team);
                alloyMaker.addPlayer(player);
                statistics.recordTeam(player, team.getTeams().name());
                statistics.startTracking(player);
            }
        }

        // Register skill cooldown and armor data for all ghasts
        skillManager.registerSkills();
        armorManager.registerArmorSystem();

        // Rules gameplay: supply chests, build protection zones, per-team starter supplies, template purchase counts (must run after team division and ghast spawning)
        systems.startGame();

        for (Player player : players) {
            String startTitle = ghastWar.getLanguage(player).getContent("game.game-start-title");
            String startSubTitle = ghastWar.getLanguage(player).getContent("game.game-start-subtitle");
            Text.title(player, startTitle, startSubTitle);
            Text.send(player, ghastWar.getLanguage(player).getContent("game.game-start-message"));
            SoundUtil.play(player, "game-start", Sound.ENTITY_PLAYER_LEVELUP, 1.0f, 1.0f);
            SoundUtil.play(player, "game-start-click", Sound.UI_BUTTON_CLICK, 1.0f, 1.0f);
            ghastWar.hud().show(player);
        }
        this.stage = gameStage.Development;
        bossBarTime = arenaConfig.getDevelop();
        startGameTicker();
        // Alloy furnace line-of-sight checks only poll during an active game; the task is registered in the task scope and cancelled when the game ends
        alloyMaker.startChecking();
        startAirdropSystem();
        refreshHud();
    }

    /** Start the in-game 1 Hz timer task (stage progression + HUD refresh) */
    private void startGameTicker() {
        stageRemaining = arenaConfig.getDevelop();
        shrinkSoonAnnounced = false;
        tasks.reopen();
        tasks.runTaskTimer(this::gameTick, 20L, 20L);
    }

    /** Advance the game stage once per second */
    void gameTick() {
        if (status != GameStatus.PLAYING) {
            return;
        }
        if (frozen) {
            // Rule 14-8 game freeze: timers, shrinking, harness regeneration, and resource respawn are all paused
            return;
        }
        elapsedSeconds++;
        systems.tick();
        int announce = ghastWar.getConfig().getInt("shrink.announce-seconds", 30);
        switch (stage) {
            case Development -> {
                stageRemaining--;
                if (stageRemaining <= 0) {
                    enterStage(gameStage.Battle, arenaConfig.getBattle());
                }
            }
            case Battle -> {
                stageRemaining--;
                if (announce > 0 && stageRemaining == announce && !shrinkSoonAnnounced) {
                    shrinkSoonAnnounced = true;
                    broadcastKey("border.shrink-soon", "{time}", String.valueOf(stageRemaining));
                }
                if (stageRemaining <= 0) {
                    enterReduce();
                }
            }
            case Reduce -> {
                ShrinkPlan.Event event = shrinkPlan == null ? ShrinkPlan.Event.PLAN_DONE : shrinkPlan.tickSecond();
                long next = shrinkPlan == null ? -1 : shrinkPlan.nextShrinkInSeconds();
                if (announce > 0 && next == announce && event == ShrinkPlan.Event.NONE) {
                    broadcastKey("border.shrink-soon", "{time}", String.valueOf(next));
                }
                if (event == ShrinkPlan.Event.PLAN_DONE) {
                    // Rule 12: after a shrink stage completes, clear player builds outside the circle once the grace period expires
                    systems.build().onShrinkStageEnded();
                    enterStage(gameStage.Ultimate, arenaConfig.getUltimate());
                } else {
                    if (event == ShrinkPlan.Event.SHRINK_END) {
                        systems.build().onShrinkStageEnded();
                    }
                    bossBarTime = (int) Math.max(0, shrinkPlan == null ? 0 : shrinkPlan.remainingSeconds());
                }
            }
            case Ultimate -> {
                stageRemaining--;
                if (stageRemaining <= 0) {
                    timeoutEnd();
                    return;
                }
            }
            default -> {
            }
        }
        refreshHud();
    }

    private void enterStage(gameStage next, int seconds) {
        this.stage = next;
        stageRemaining = Math.max(1, seconds);
        bossBarTime = seconds;
        shrinkSoonAnnounced = false;
        refreshHud();
    }

    /** Final shrink radius: never smaller than the furthest team/ghast spawn distance plus a safety margin */
    private double safeShrinkTargetRadius() {
        double target = arenaConfig.getTargetRadius();
        Location center = arenaConfig.getCenter();
        if (center == null || center.getWorld() == null) return target;
        double margin = Math.max(10, ghastWar.ruleConfig().spawnGuardRadius() + 4);
        for (Team team : teams) {
            for (Location spawn : new Location[]{safeSpawn(team.getTeams()), safeGhastSpawn(team.getTeams())}) {
                if (spawn == null || spawn.getWorld() == null || !spawn.getWorld().equals(center.getWorld())) continue;
                double distance = Math.hypot(spawn.getX() - center.getX(), spawn.getZ() - center.getZ());
                target = Math.max(target, distance + margin);
            }
        }
        target = Math.min(target, arenaConfig.getRadius());
        if (target > arenaConfig.getTargetRadius()) {
            ghastWar.getLogger().info("[HGW] Arena " + name + ": shrink target radius raised from "
                    + arenaConfig.getTargetRadius() + " to " + String.format(java.util.Locale.ROOT, "%.1f", target)
                    + " so team spawns stay inside the border.");
        }
        return target;
    }

    private void enterReduce() {
        int stages = arenaConfig.getShrinkStages();
        int total = arenaConfig.getReduce();
        shrinkPlan = ShrinkPlan.of(arenaConfig.getRadius(), safeShrinkTargetRadius(), stages, total,
                ghastWar.getConfig().getDouble("shrink.wait-fraction", ShrinkPlan.DEFAULT_WAIT_FRACTION));
        enterStage(gameStage.Reduce, total);
        circleShrinker.startShrinking(shrinkPlan, arenaConfig.getBorderDamage(),
                ghastWar.getConfig().getInt("shrink.damage-interval-ticks", 40),
                ghastWar.getConfig().getDouble("shrink.damage-step-per-stage", 0.5));
    }

    /** Time expired: resolve per rule 2.3 */
    private void timeoutEnd() {
        List<WinResolver.TeamState> alive = new ArrayList<>();
        for (Team team : teams) {
            if (!eliminated.contains(team.getTeams()) && team.getGhasts().isEmpty()) {
                eliminated.add(team.getTeams());
            }
        }
        for (Team team : teams) {
            if (!eliminated.contains(team.getTeams())) {
                alive.add(snapshot(team));
            }
        }
        WinResolver.Verdict verdict = WinResolver.resolveTimeout(alive);
        Team winner = verdict.winnerId() == null ? null : findTeam(verdict.winnerId());
        if (winner == null) {
            // Multiple teams' ghasts survive and all three comparisons are tied: per the rules, leave it to an admin to decide; this game is recorded as a tie
            for (Player player : players) {
                Text.send(player, ghastWar.getLanguage(player).getContent("game.timeout-tie"));
            }
        }
        endGame(winner, verdict.reason());
    }

    /** Regular win/loss detection (rules 2.1 / 2.2) */
    public void checkWin() {
        if (status != GameStatus.PLAYING || teams.isEmpty()) {
            return;
        }
        List<WinResolver.TeamState> states = new ArrayList<>(teams.size());
        Set<String> already = new HashSet<>();
        for (Team team : teams) {
            states.add(snapshot(team));
            if (eliminated.contains(team.getTeams())) {
                already.add(team.getTeams().name());
            }
        }
        WinResolver.Verdict verdict = WinResolver.evaluate(states, already);
        for (String id : verdict.newlyEliminated()) {
            eliminate(findTeam(id));
        }
        if (verdict.finished()) {
            endGame(verdict.winnerId() == null ? null : findTeam(verdict.winnerId()), verdict.reason());
        }
    }

    private WinResolver.TeamState snapshot(Team team) {
        double health = 0;
        for (GameGhast ghast : team.getGhasts()) {
            HappyGhast entity = ghast.getHappyGhast();
            if (entity != null && entity.isValid()) {
                health += entity.getHealth();
            }
        }
        int kills = 0;
        for (Player player : team.getPlayers()) {
            PlayerData data = playerDatas.get(player);
            if (data != null) {
                kills += data.getKills();
            }
        }
        return new WinResolver.TeamState(team.getTeams().name(), team.getPlayers().size(), team.getGhasts().size(),
                health, kills);
    }

    private Team findTeam(String id) {
        for (Team team : teams) {
            if (team.getTeams().name().equals(id)) {
                return team;
            }
        }
        return null;
    }

    /** Team elimination: broadcast, mark, remove its ghasts, refresh scoreboard and HUD */
    private void eliminate(Team team) {
        if (team == null || eliminated.contains(team.getTeams())) {
            return;
        }
        eliminated.add(team.getTeams());
        team.setAlive(false);
        team.setCanRespawn(false);
        for (GameGhast ghast : new ArrayList<>(team.getGhasts())) {
            team.removeGhast(ghast);
            ghasts.remove(ghast.getHappyGhast());
            // Rule 10.2: when a ghast is destroyed, harness effects disappear and the team's binding slot is released
            systems.harness().onGhastRemoved(ghast);
            ghast.unregister();
        }
        // Rules 2.2 / 13.2: players of an eliminated team no longer respawn and enter spectating (can exit with /gw leave)
        for (Player player : new ArrayList<>(team.getPlayers())) {
            team.removePlayer(player);
            if (player.isOnline()) {
                enterSpectator(player);
            }
        }
        for (Player player : players) {
            String message = ghastWar.getLanguage(player).getContent("game.team-eliminated")
                    .replace("{0}", team.getTeams().getColor())
                    .replace("{1}", team.getTeams().getDisplayName());
            Text.send(player, message);
        }
        gameScoreboard.updateTeam(team);
        refreshHud();
    }

    public void checkGhast(Team team, Arena arena) {
        if (!team.getGhasts().isEmpty()) return;
        for (Player player : team.getPlayers()) {
            Text.title(player, ghastWar.getLanguage(player).getContent("game.respawn-unavailable-title"), ghastWar.getLanguage(player).getContent("game.respawn-unavailable-subtitle"));
        }
        team.setCanRespawn(false);
        arena.getGameScoreboard().updateTeam(team);
        // Rule 2.2: all ghasts destroyed means immediate elimination
        eliminate(team);
    }

    // ======================================================================
    // Results
    // ======================================================================

    /** Results: broadcast, record statistics, freeze the game, then send players away and reset the arena after 15 seconds */
    private void endGame(Team winTeam, String reason) {
        if (status != GameStatus.PLAYING) {
            return;
        }
        status = GameStatus.ENDING;
        this.stage = gameStage.END;
        this.winnerTeam = winTeam;
        bossBarTime = 0;

        // First finalize play time and record statistics, then clear memory (keeps game end and statistics records consistent)
        for (Player player : new ArrayList<>(players)) {
            statistics.stopTracking(player);
        }
            submitResult(winTeam, reason, null);
        finishReplay();

        List<Map.Entry<Player, GameStatistics.PlayerStats>> topThree = statistics.getTopStats(3);
        List<Map.Entry<Player, GameStatistics.PlayerStats>> statTop = topThree;

        String winnerNames = winTeam == null ? "-" :
                winTeam.getPlayers().stream().map(Player::getName).collect(Collectors.joining(", "));
        for (Player player : players) {
            String color = winTeam == null ? "<gray>" : winTeam.getTeams().getColor();
            String displayName = winTeam == null ? "-" : winTeam.getTeams().getDisplayName();
            String winMessage = ghastWar.getLanguage(player).getContent("game.end-winner-team")
                    .replace("{0}", color)
                    .replace("{1}", displayName);

            String first = ghastWar.getLanguage(player).getContent("game.null-player"), firstKills = "0";
            String second = ghastWar.getLanguage(player).getContent("game.null-player"), secondKills = "0";
            String third = ghastWar.getLanguage(player).getContent("game.null-player"), thirdKills = "0";
            if (!topThree.isEmpty()) {
                first = topThree.getFirst().getKey().getName();
                firstKills = String.valueOf(topThree.getFirst().getValue().getKills());
            }
            if (topThree.size() > 1) {
                second = topThree.get(1).getKey().getName();
                secondKills = String.valueOf(topThree.get(1).getValue().getKills());
            }
            if (topThree.size() > 2) {
                third = topThree.get(2).getKey().getName();
                thirdKills = String.valueOf(topThree.get(2).getValue().getKills());
            }
            String topMessage = ghastWar.getLanguage(player).getContent("game.end-top-chat")
                    .replace("{0}", color)
                    .replace("{1}", displayName)
                    .replace("{2}", winnerNames)
                    .replace("{firstName}", first)
                    .replace("{firstKills}", firstKills)
                    .replace("{secondName}", second)
                    .replace("{secondKills}", secondKills)
                    .replace("{thirdName}", third)
                    .replace("{thirdKills}", thirdKills);

            if (winTeam != null && winTeam.getPlayers().contains(player)) {
                Text.title(player, ghastWar.getLanguage(player).getContent("game.end-victory-title"), "");
            } else {
                Text.title(player, ghastWar.getLanguage(player).getContent("game.end-game-over-title"), "");
            }
            Text.send(player, winMessage);
            Text.send(player, topMessage);
            if (!statTop.isEmpty()) {
                String mvpLine = statistics.buildMvpSummary(player, statTop);
                if (mvpLine != null && !mvpLine.isEmpty()) {
                    Text.send(player, mvpLine);
                }
            }
            // Rule 3.5: the results screen shows the winner, kills, ghast damage, and template usage count
            systems.results().show(player);
        }

        // Close the shop / forge and return items inside them; stop supply chest refreshing and building checks
        systems.stopGame();
        // Freeze the game: shrinking, timers, and airdrop delay tasks all stop; results text is refreshed separately by the HUD
        closeGameTasks();
        if (circleShrinker != null) {
            circleShrinker.stopShrinking();
        }
        gameScoreboard.setGameState(GameScoreboard.GameState.ENDING);
        for (GameGhast ghast : new ArrayList<>(ghasts.values())) {
            ghast.getInteraction().setResponsive(false);
        }
        refreshHud();

        final long gen = generation;
        Bukkit.getScheduler().runTaskLater(ghastWar, () -> {
            if (gen != generation) {
                return;
            }
            if (status != GameStatus.ENDING) {
                return;
            }
            status = GameStatus.PROCESSING;
            kickAllToLobby();
            for (Team team : new ArrayList<>(teams)) {
                team.unRegister();
            }
            closeWorldAndIdle();
        }, 15 * 20L);
    }

    /** Admin end decision (rule 2.1-3): if exactly one team is not eliminated, declare it the winner; otherwise record a tie */
    public boolean adminEndGame() {
        return adminEndGame((Teams) null) == 0;
    }

    /**
     * Admin decision (rules 2.1-3 / 2.3-4): when a team is specified, declare it the winner directly (decisions after a timeout tie also go here).
     *
     * @return 0 = ended; 1 = no game currently in progress; 2 = this team is not in the game
     */
    public int adminEndGame(Teams winner) {
        if (status != GameStatus.PLAYING) {
            return 1;
        }
        if (winner != null) {
            Team target = findTeam(winner.name());
            if (target == null) {
                return 2;
            }
            endGame(target, "admin-decision");
            return 0;
        }
        Team chosen = null;
        int alive = 0;
        for (Team team : teams) {
            if (!eliminated.contains(team.getTeams())) {
                alive++;
                chosen = team;
            }
        }
        endGame(alive == 1 ? chosen : null, "admin-decision");
        return 0;
    }

    private void submitResult(Team winTeam, String reason, GameResult.Outcome override) {
        try {
            Set<String> eliminatedIds = new HashSet<>();
            for (Teams t : eliminated) {
                eliminatedIds.add(t.name());
            }
            GameResult result = statistics.buildResult(ghastWar.getServerId(), name,
                    winTeam == null ? null : winTeam.getTeams().name(), eliminatedIds, reason, override);
            ghastWar.stats().submit(result);
        } catch (RuntimeException e) {
            ghastWar.getLogger().severe("Failed to build game result for arena " + name + ": " + e.getMessage());
            e.printStackTrace();
        }
    }

    // ======================================================================
    // HUD
    // ======================================================================

    /** Players participating in the game who should see the HUD */
    public Collection<Player> hudAudience() {
        List<Player> audience = new ArrayList<>(players);
        for (Player spectator : spectators) {
            if (!audience.contains(spectator)) {
                audience.add(spectator);
            }
        }
        return audience;
    }

    /** Build a HUD snapshot for a player */
    public HudModel hudModel(Player player) {
        Team team = getPlayerTeam(player);
        int ghastAlive = team == null ? 0 : team.getGhasts().size();
        int ghastTotal = team == null ? 0 : arenaConfig.getGhastAmount();
        int playersAlive = team == null ? 0 : team.getPlayers().size();
        long nextBorder;
        switch (stage) {
            case Development -> nextBorder = stageRemaining + Math.max(0, arenaConfig.getBattle());
            case Battle -> nextBorder = stageRemaining;
            case Reduce -> nextBorder = shrinkPlan == null ? -1 : shrinkPlan.nextShrinkInSeconds();
            default -> nextBorder = -1;
        }
        Team winner = status == GameStatus.ENDING ? winnerTeam : null;
        return new HudModel(
                name,
                getGameState().name(),
                team == null ? null : team.getTeams().name(),
                team == null ? null : team.getTeams().getColor(),
                team == null ? null : team.getTeams().getDisplayName(),
                ghastAlive,
                ghastTotal,
                playersAlive,
                elapsedSeconds,
                nextBorder,
                shrinkPlan == null ? 0 : shrinkPlan.remainingSeconds(),
                shrinkPlan == null ? 0 : shrinkPlan.totalSeconds(),
                winner == null ? null : winner.getTeams().name(),
                winner == null ? null : winner.getTeams().getColor(),
                winner == null ? null : winner.getTeams().getDisplayName(),
                status == GameStatus.ENDING,
                elapsedSeconds);
    }

    /** Refresh the HUD for all players in the game (called once per second by the timer task; also called on ghast death, elimination, and game end) */
    public void refreshHud() {
        if (status != GameStatus.PLAYING && status != GameStatus.ENDING) {
            return;
        }
        for (Player player : hudAudience()) {
            ghastWar.hud().update(player, hudModel(player));
        }
    }

    private void broadcastKey(String key, String placeholder, String value) {
        for (Player player : players) {
            Text.send(player, ghastWar.getLanguage(player).getContent(key).replace(placeholder, value));
        }
    }

    // ======================================================================
    // Appearance / equipment
    // ======================================================================

    public Color getColor(Teams teams) {
        switch (teams) {
            case RED -> {
                return Color.RED;
            }
            case BLUE -> {
                return Color.BLUE;
            }
            case GREEN -> {
                return Color.GREEN;
            }
            case YELLOW -> {
                return Color.YELLOW;
            }
            case AQUA -> {
                return Color.AQUA;
            }
            case WHITE -> {
                return Color.WHITE;
            }
            case GOLD -> {
                return Color.ORANGE;
            }
            case PURPLE -> {
                return Color.PURPLE;
            }
            default -> {
                return Color.BLACK;
            }
        }
    }

    public Material getHarness(Teams teams) {
        return switch (teams) {
            case RED -> Material.RED_HARNESS;
            case BLUE -> Material.BLUE_HARNESS;
            case GREEN -> Material.GREEN_HARNESS;
            case YELLOW -> Material.YELLOW_HARNESS;
            case AQUA -> Material.CYAN_HARNESS;
            case WHITE -> Material.WHITE_HARNESS;
            case GOLD -> Material.ORANGE_HARNESS;
            case PURPLE -> Material.PURPLE_HARNESS;
        };
    }

    public void giveWaitEquipment(Player player) {
        ItemStack lobby = new ItemStack(Material.RED_BED);
        org.bukkit.inventory.meta.ItemMeta lobbyMeta = lobby.getItemMeta();
        lobbyMeta.displayName(Text.mm(ghastWar.getLanguage(player).getContent("item.lobby-bed-name")));
        lobbyMeta.lore(ghastWar.getLanguage(player).getTranslatedList("item.lobby-bed-lore").stream()
                .map(Text::mm)
                .collect(java.util.stream.Collectors.toList()));
        lobby.setItemMeta(lobbyMeta);
        player.getInventory().setItem(0, lobby);

        // Rule 3.1: rules and shop preview can be viewed during waiting / countdown
        ItemStack guide = new ItemStack(Material.COMPASS);
        org.bukkit.inventory.meta.ItemMeta guideMeta = guide.getItemMeta();
        guideMeta.displayName(Text.mm(ghastWar.getLanguage(player).getContent("rules.preview.item-name")));
        guideMeta.lore(ghastWar.getLanguage(player).getTranslatedList("rules.preview.item-lore").stream()
                .map(Text::mm)
                .collect(java.util.stream.Collectors.toList()));
        guideMeta.getPersistentDataContainer().set(top.sparkpixel.hgw.game.item.HgwItems.key("menu"),
                org.bukkit.persistence.PersistentDataType.STRING, "shop_preview");
        guide.setItemMeta(guideMeta);
        player.getInventory().setItem(1, guide);
    }

    public void giveEquipment(Player player, Team team) {
        giveEquipment(player, team, true);
    }

    /**
     * Give equipment.
     *
     * @param firstSpawn whether this is the first spawn of the game. Rule 13.1 states that death drops resources, so on respawn only basic equipment is restored,
     *                   and emeralds and starter supplies are not given again (otherwise each death would generate currency)
     */
    public void giveEquipment(Player player, Team team, boolean firstSpawn) {
        player.getInventory().clear();
        ItemStack helmet = new ItemStack(Material.LEATHER_HELMET);
        LeatherArmorMeta helmetMeta = (LeatherArmorMeta) helmet.getItemMeta();
        helmetMeta.setColor(getColor(team.getTeams()));
        helmet.setItemMeta(helmetMeta);

        ItemStack chest = new ItemStack(Material.LEATHER_CHESTPLATE);
        LeatherArmorMeta chestMeta = (LeatherArmorMeta) chest.getItemMeta();
        chestMeta.setColor(getColor(team.getTeams()));
        chest.setItemMeta(chestMeta);

        ItemStack leg = new ItemStack(Material.LEATHER_LEGGINGS);
        LeatherArmorMeta legMeta = (LeatherArmorMeta) leg.getItemMeta();
        legMeta.setColor(getColor(team.getTeams()));
        leg.setItemMeta(legMeta);

        ItemStack boots = new ItemStack(Material.LEATHER_BOOTS);
        LeatherArmorMeta bootsMeta = (LeatherArmorMeta) boots.getItemMeta();
        bootsMeta.setColor(getColor(team.getTeams()));
        boots.setItemMeta(bootsMeta);

        PlayerInventory inv = player.getInventory();
        inv.setHelmet(helmet);
        inv.setChestplate(chest);
        inv.setLeggings(leg);
        inv.setBoots(boots);

        // Basic tools and equipment are determined by the map config (rules 3.2-3 / 6.3-3)
        for (ItemStack item : arenaConfig.getStarterItems()) {
            inv.addItem(item);
        }

        // Unique items are obtained from the shop / center chest / kills by default (rule 11.1); the old "starter catapult" is controlled by the arena config
        if (firstSpawn && arenaConfig.isStarterCatapult()) {
            inv.addItem(ghastWar.uniques().create(top.sparkpixel.hgw.game.rule.UniqueItem.CATAPULT,
                    ghastWar.getLanguage(player)));
        }
        if (!firstSpawn) {
            return;
        }

        // Starter resources: rules 6.3 / 18 -- each player starts with 8 emeralds (amount from arena config)
        int emeralds = arenaConfig.getStartEmeralds();
        if (emeralds > 0) {
            inv.addItem(new ItemStack(Material.EMERALD, emeralds));
        }

        // Starter supplies are given per arena config: none = none / modest = small starter kit / full = old large amount
        String starterKit = arenaConfig.getStarterKit();
        if ("full".equalsIgnoreCase(starterKit)) {
            inv.addItem(new ItemStack(Material.OAK_LOG, 64 * 4));
            inv.addItem(new ItemStack(Material.IRON_INGOT, 64));
            inv.addItem(new ItemStack(Material.COPPER_INGOT, 50));
            inv.addItem(new ItemStack(Material.COAL, 50));
        } else if (!"none".equalsIgnoreCase(starterKit)) {
            // modest (default): enough to start crafting, but mining remains the main resource source
            inv.addItem(new ItemStack(Material.OAK_LOG, 16));
            inv.addItem(new ItemStack(Material.IRON_INGOT, 8));
            inv.addItem(new ItemStack(Material.COPPER_INGOT, 8));
            inv.addItem(new ItemStack(Material.COAL, 8));
        }

    }

    // ======================================================================
    // Ghast
    // ======================================================================

    public GameGhast spawnGhast(Teams team, Location location) {
        if (location.getWorld() == null) {
            throw new IllegalStateException("Cannot spawn ghast: world not loaded");
        }
        HappyGhast happyGhast = location.getWorld().spawn(location, HappyGhast.class);
        // Ownership tags let the world-close/cleanup sweep remove these entities even if the ghasts map was cleared early
        ghastWar.getEntityTags().tag(happyGhast, worldName);
        happyGhast.getEquipment().setItem(EquipmentSlot.BODY, new ItemStack(getHarness(team)));
        happyGhast.setGlowing(true);
        double health = arenaConfig.getGhastHealth();
        GameGhast.setMaxHealth(happyGhast, health);
        happyGhast.setHealth(health);

        BlockDisplay display = location.getWorld().spawn(location, BlockDisplay.class);
        ghastWar.getEntityTags().tag(display, worldName);
        display.setBlock(Material.FURNACE.createBlockData());

        TextDisplay textDisplay = location.getWorld().spawn(location, TextDisplay.class);
        ghastWar.getEntityTags().tag(textDisplay, worldName);
        textDisplay.text(Text.mm(team.getColor() + team.getDisplayName() + "队<white>乐魂"));

        textDisplay.setBillboard(Display.Billboard.CENTER);  // Always faces the player
        textDisplay.setAlignment(TextDisplay.TextAlignment.CENTER);
        textDisplay.setSeeThrough(true); // See through to what is behind
        textDisplay.setShadowed(true);   // Has shadow

        Interaction interaction = (Interaction) world.spawnEntity(location, EntityType.INTERACTION);
        ghastWar.getEntityTags().tag(interaction, worldName);
        interaction.setInteractionWidth(1f);
        interaction.setInteractionHeight(1f);

        GameGhast gameGhast = new GameGhast(happyGhast, display, textDisplay, interaction, skillManager, armorManager);
        ghasts.put(happyGhast, gameGhast);
        // Ownership tag: used to precisely sweep entities when the arena closes
        String owner = gameId.isEmpty() ? worldName : gameId;
        ghastWar.lifecycle().tags().tag(happyGhast, owner);
        ghastWar.lifecycle().tags().tag(display, owner);
        ghastWar.lifecycle().tags().tag(textDisplay, owner);
        ghastWar.lifecycle().tags().tag(interaction, owner);
        return gameGhast;
    }

    public void removeGhast(GameGhast ghast) {
        if (ghast == null) {
            return;
        }
        ghasts.remove(ghast.getHappyGhast());
        for (Team team : teams) {
            if (team.getGhasts().contains(ghast)) {
                team.removeGhast(ghast);
            }
        }
    }

    private void teleportBlockDisplays() {
        if (ghasts.isEmpty() || world == null) {
            return;
        }
        ghasts.forEach((happyGhast, gameGhast) -> {
            BlockDisplay blockDisplay = gameGhast.getBlockDisplay();
            if (!happyGhast.isValid() || !blockDisplay.isValid()) {
                return;
            }
            BoundingBox ghastBox = happyGhast.getBoundingBox();
            double cx = ghastBox.getMinX() + ghastBox.getWidthX() / 2;
            double cy = ghastBox.getMinY() + ghastBox.getHeight() / 2;
            double cz = ghastBox.getMinZ() + ghastBox.getWidthZ() / 2;
            float heightAbove = 2.5f;
            Location targetLocation = new Location(happyGhast.getWorld(), cx, cy + heightAbove, cz);
            blockDisplay.teleport(targetLocation);

            TextDisplay textDisplay = gameGhast.getTextDisplay();
            textDisplay.teleport(targetLocation.clone().add(0, 1, 0));

            Interaction interaction = gameGhast.getInteraction();
            interaction.teleport(targetLocation.clone().add(0, -0.5, 0));

            float yawRad = (float) Math.toRadians(-happyGhast.getLocation().getYaw());
            Quaternionf rotation = new Quaternionf().rotateYXZ(yawRad, 0, 0);
            Vector3f rotatedOffset = rotation.transform(new Vector3f(0.5f, 0.5f, 0.5f));
            Transformation current = blockDisplay.getTransformation();
            blockDisplay.setTransformation(new Transformation(
                    new Vector3f(-rotatedOffset.x, -rotatedOffset.y, -rotatedOffset.z),
                    rotation,
                    current.getScale(),
                    new Quaternionf()));

            world.spawnParticle(Particle.DUST, targetLocation, 2, 0.05, 0.05, 0.05, 0,
                    new Particle.DustOptions(Color.BLACK, 1.0f));
        });
    }

    // ======================================================================
    // Proxy communication / lobby
    // ======================================================================

    public void sendReadyMessage() {
        if (!ghastWar.getConfig().getBoolean("bungee.enable", false)) return;
        JsonObject jsonObject = new MessageTranslate(ghastWar).FromArena(this);
        jsonObject.addProperty("action", "ready");
        ghastWar.socketClient.sendMessage(jsonObject.toString());
    }

    public void sendRefreshMessage() {
        if (!ghastWar.getConfig().getBoolean("bungee.enable", false)) return;
        JsonObject jsonObject = new MessageTranslate(ghastWar).FromArena(this);
        jsonObject.addProperty("action", "refresh");
        ghastWar.socketClient.sendMessage(jsonObject.toString());
    }

    public void sendPlayingMessage() {
        if (!ghastWar.getConfig().getBoolean("bungee.enable", false)) return;
        JsonObject jsonObject = new MessageTranslate(ghastWar).FromArena(this);
        jsonObject.addProperty("action", "playing");
        ghastWar.socketClient.sendMessage(jsonObject.toString());
    }

    public void tpToLobby(Player player, HappyGhastWar ghastWar) {
        ghastWar.sendToLobby(player);
    }

    // ======================================================================
    // Backup / template publishing
    // ======================================================================

    /**
     * Publish the current arena world as a template (the only template write path).
     * Only allowed when the arena is disabled and there are no players in a game or waiting.
     */
    public boolean backupWorld() {
        if (enable || !players.isEmpty() || isRunning() || !isWorldOpen()) {
            return false;
        }
        try {
            // Never bake leftover plugin entities (old ghasts, displays, airdrops) into the template
            cleanupEntities();
            ghastWar.lifecycle().saveAsTemplate(worldName);
            return true;
        } catch (Exception e) {
            ghastWar.getLogger().severe("Failed to publish arena " + name + ": " + e.getMessage());
            e.printStackTrace();
            return false;
        }
    }

    // ======================================================================
    // Airdrop system
    // ======================================================================

    public void startAirdropSystem() {
        stopAirdropTask();
        airdropTask = tasks.runTaskTimer(this::scheduleRandomAirdrop, AIRDROP_INTERVAL * 20L, AIRDROP_INTERVAL * 20L);
    }

    private void stopAirdropTask() {
        if (airdropTask != null) {
            airdropTask.cancel();
            airdropTask = null;
        }
    }

    private void scheduleRandomAirdrop() {
        // Only trigger airdrops during Battle / Reduce / Ultimate stages
        if (status != GameStatus.PLAYING) return;
        if (stage != gameStage.Battle && stage != gameStage.Reduce && stage != gameStage.Ultimate) return;
        // Drop after a random delay of 0-120 seconds
        int delay = new Random().nextInt(120) * 20;
        tasks.runTaskLater(this::createAirdrop, delay);
    }

    private void createAirdrop() {
        if (world == null || Bukkit.getWorld(worldName) == null || status != GameStatus.PLAYING) return;
        Location airdropLocation = findSafeAirdropLocation();
        if (airdropLocation == null) return;

        broadcastAirdropWarning(airdropLocation);

        final Location dropLoc = airdropLocation;
        // Particle falling animation lands after 3 seconds and spawns the crate; the task self-destructs when done
        final int[] ticks = {0};
        final BukkitTask[] holder = new BukkitTask[1];
        holder[0] = tasks.runTaskTimer(() -> {
            boolean playing = status == GameStatus.PLAYING && Bukkit.getWorld(worldName) != null;
            if (!playing || ticks[0] >= 60) {
                if (ticks[0] >= 60 && playing) {
                    spawnAirdropCrate(dropLoc);
                }
                tasks.cancel(holder[0]);
                return;
            }
            double progress = ticks[0] / 60.0;
            Location particleLoc = dropLoc.clone().add(0, 30 * (1 - progress), 0);
            world.spawnParticle(Particle.CLOUD, particleLoc, 8, 0.3, 0.3, 0.3, 0.01);
            ticks[0] += 2;
        }, 0L, 2L);
    }

    private Location findSafeAirdropLocation() {
        if (world == null) return null;
        Location center = arenaConfig.getCenter();
        if (center == null || center.getWorld() == null) return null;
        // Drop at the exact configured center (setcenter): keep x/z and prefer the center's own Y so platforms/trees do not shift the crate
        int x = center.getBlockX();
        int z = center.getBlockZ();
        int baseY = Math.max(world.getMinHeight() + 1, Math.min(world.getMaxHeight() - 2, center.getBlockY()));
        // Make sure the target chunk is loaded/generated before reading blocks or highest Y (unloaded chunks otherwise return void heights like -62)
        world.getChunkAt(new Location(world, x, baseY, z));
        Location found = null;
        for (int offset = 0; offset <= 32 && found == null; offset++) {
            for (int sign = 1; sign >= -1; sign -= 2) {
                if (offset == 0 && sign < 0) continue;
                int y = baseY + sign * offset;
                if (y <= world.getMinHeight() || y >= world.getMaxHeight() - 1) continue;
                Block at = world.getBlockAt(x, y, z);
                Block below = world.getBlockAt(x, y - 1, z);
                if (at.isPassable() && below.getType().isSolid()) {
                    found = new Location(world, x + 0.5, y, z + 0.5);
                    break;
                }
            }
        }
        if (found == null) {
            int highest = world.getHighestBlockYAt(x, z);
            int y = highest > world.getMinHeight() + 1 ? highest + 1 : baseY;
            found = new Location(world, x + 0.5, y, z + 0.5);
        }
        ghastWar.getLogger().info("[HGW] Airdrop target: center " + center.getBlockX() + "," + center.getBlockY() + ","
                + center.getBlockZ() + " -> " + found.getBlockX() + "," + found.getBlockY() + "," + found.getBlockZ());
        return found;
    }

    private boolean isWithinArenaBounds(Location location) {
        Location center = arenaConfig.getCenter();
        int radius = arenaConfig.getRadius();
        if (center == null || center.getWorld() == null) return false;
        if (location.getWorld() == null || !location.getWorld().equals(center.getWorld())) return false;
        double dx = location.getX() - center.getX();
        double dz = location.getZ() - center.getZ();
        return Math.sqrt(dx * dx + dz * dz) <= radius;
    }

    private void broadcastAirdropWarning(Location location) {
        for (Player player : world.getPlayers()) {
            String message = ghastWar.getLanguage(player).getContent("game.airdrop-warning")
                    .replace("{x}", String.valueOf(location.getBlockX()))
                    .replace("{y}", String.valueOf(location.getBlockY()))
                    .replace("{z}", String.valueOf(location.getBlockZ()));
            Text.send(player, message);
            SoundUtil.play(player, "airdrop-warning", Sound.ENTITY_ELDER_GUARDIAN_CURSE, 1.0f, 1.0f);
        }
        world.spawnParticle(Particle.SMOKE, location.clone().add(0, 20, 0), 40, 3, 3, 3, 0.02);
    }

    /** Spawn the landed airdrop crate (real block + PDC marker, recognized by AirdropListener) */
    private void spawnAirdropCrate(Location location) {
        if (world == null || Bukkit.getWorld(worldName) == null || status != GameStatus.PLAYING) return;
        SoundUtil.playAt(world, location, "airdrop-land-pop", Sound.ENTITY_ITEM_PICKUP, 1.0f, 1.0f);
        SoundUtil.playAt(world, location, "airdrop-land", Sound.BLOCK_ANVIL_LAND, 0.6f, 1.4f);
        world.spawnParticle(Particle.CLOUD, location, 50, 2, 1, 2, 0.05);
        world.spawnParticle(Particle.GLOW, location, 20, 1, 1, 1, 0);

        Block block = location.getBlock();
        // Place a glass block below the crate so it always has support (prevents the chest from being dropped/broken)
        Block below = block.getRelative(org.bukkit.block.BlockFace.DOWN);
        if (!below.getType().isSolid()) {
            below.setType(Material.GLASS);
            airdropGlassBlocks.add(below.getLocation());
        }
        block.setType(Material.CHEST);
        if (block.getState() instanceof Chest chest) {
            chest.getPersistentDataContainer().set(HappyGhastWar.airdropKey, PersistentDataType.BYTE, (byte) 1);
            chest.update();
            fillAirdropChest(chest.getInventory());
        }

        // Floating name above the crate (with ownership tag)
        TextDisplay label = world.spawn(location.clone().add(0.5, 1.2, 0), TextDisplay.class);
        label.text(AIRDROP_LABEL_TEXT);
        label.setBillboard(Display.Billboard.CENTER);
        label.setShadowed(true);
        ghastWar.lifecycle().tags().tag(label, worldName);

        final Location chestLocation = block.getLocation();
        activeAirdrops.add(chestLocation);
        // Unopened crates expire: broadcast "空投已爆炸" and remove the crate without dropping its contents
        BukkitTask expiry = tasks.runTaskLater(() -> {
            airdropExpiryTasks.remove(chestLocation);
            if (!activeAirdrops.contains(chestLocation)) return;
            Block current = chestLocation.getBlock();
            if (!(current.getType() == Material.CHEST
                    && current.getState() instanceof Chest chest
                    && chest.getPersistentDataContainer().has(HappyGhastWar.airdropKey, PersistentDataType.BYTE))) {
                activeAirdrops.remove(chestLocation);
                return;
            }
            for (Player player : world.getPlayers()) {
                Text.send(player, ghastWar.getLanguage(player).getContent("game.airdrop-expired"));
            }
            world.spawnParticle(Particle.EXPLOSION_EMITTER, chestLocation.clone().add(0.5, 0.5, 0.5), 1);
            SoundUtil.playAt(world, chestLocation, "airdrop-expire", Sound.ENTITY_GENERIC_EXPLODE, 1.5f, 1.0f);
            chest.getInventory().clear();
            removeAirdrop(chestLocation, null);
            removeAirdropLabel(chestLocation);
        }, AIRDROP_EXPIRE_SECONDS * 20L);
        airdropExpiryTasks.put(chestLocation, expiry);
    }

    /** Remove the floating label above an airdrop crate location */
    private void removeAirdropLabel(Location blockLocation) {
        if (blockLocation == null || blockLocation.getWorld() == null) return;
        for (Entity entity : blockLocation.getWorld().getNearbyEntities(blockLocation.clone().add(0.5, 1.2, 0.5), 3, 3, 3)) {
            if (entity instanceof TextDisplay textDisplay && AIRDROP_LABEL_TEXT.equals(textDisplay.text())) {
                entity.remove();
            }
        }
    }

    /** Remove the glass support block below an airdrop crate if it was placed by the airdrop system */
    private void removeAirdropGlass(Location chestLocation) {
        if (chestLocation == null) return;
        Location below = chestLocation.clone().subtract(0, 1, 0);
        if (airdropGlassBlocks.remove(below)) {
            Block block = below.getBlock();
            if (block.getType() == Material.GLASS) {
                block.setType(Material.AIR);
            }
        }
    }

    /** Remove the airdrop crate and its floating name */
    public void removeAirdrop(Location blockLocation, TextDisplay label) {
        if (label != null && label.isValid()) {
            label.remove();
        }
        if (blockLocation == null) return;
        BukkitTask expiry = airdropExpiryTasks.remove(blockLocation);
        if (expiry != null) {
            expiry.cancel();
        }
        Block block = blockLocation.getBlock();
        if (block.getType() == Material.CHEST
                && block.getState() instanceof Chest chest
                && chest.getPersistentDataContainer().has(HappyGhastWar.airdropKey, PersistentDataType.BYTE)) {
            for (ItemStack item : chest.getInventory().getContents()) {
                if (item != null && item.getType() != Material.AIR) {
                    blockLocation.getWorld().dropItemNaturally(blockLocation.clone().add(0.5, 1, 0.5), item);
                }
            }
            chest.getInventory().clear();
            chest.getPersistentDataContainer().remove(HappyGhastWar.airdropKey);
            chest.update();
            block.setType(Material.AIR);
        }
        removeAirdropGlass(blockLocation);
        activeAirdrops.remove(blockLocation);
    }

    /** Fill the airdrop crate (rich high-tier supplies + real enchanted gear and books) */
    private void fillAirdropChest(org.bukkit.inventory.Inventory inventory) {
        Random random = new Random();
        List<ItemStack> airdropItems = new ArrayList<>();
        airdropItems.add(new ItemStack(Material.NETHERITE_INGOT, random.nextInt(3) + 1));
        airdropItems.add(new ItemStack(Material.ENCHANTED_GOLDEN_APPLE, 1));
        airdropItems.add(new ItemStack(Material.GOLDEN_APPLE, random.nextInt(3) + 2));
        airdropItems.add(new ItemStack(Material.DIAMOND, random.nextInt(4) + 3));
        airdropItems.add(new ItemStack(Material.WIND_CHARGE, random.nextInt(5) + 4));
        airdropItems.add(new ItemStack(Material.EXPERIENCE_BOTTLE, random.nextInt(9) + 8));
        airdropItems.add(new ItemStack(Material.GOLD_BLOCK, random.nextInt(3) + 1));
        airdropItems.add(new ItemStack(Material.IRON_INGOT, random.nextInt(13) + 8));
        airdropItems.add(enchantedItem(Material.DIAMOND_SWORD, Map.of(
                Enchantment.SHARPNESS, 4, Enchantment.UNBREAKING, 3)));
        airdropItems.add(enchantedItem(Material.DIAMOND_PICKAXE, Map.of(
                Enchantment.EFFICIENCY, 4, Enchantment.UNBREAKING, 3)));
        airdropItems.add(enchantedItem(Material.DIAMOND_CHESTPLATE, Map.of(
                Enchantment.PROTECTION, 4, Enchantment.UNBREAKING, 3)));
        airdropItems.add(createRandomEnchantedBook(random));
        airdropItems.add(createRandomEnchantedBook(random));
        if (random.nextInt(100) < 50) {
            airdropItems.add(new ItemStack(Material.TOTEM_OF_UNDYING, 1));
        }
        Collections.shuffle(airdropItems, random);
        for (ItemStack item : airdropItems) {
            if (inventory.firstEmpty() != -1) {
                inventory.addItem(item);
            }
        }
    }

    /** Create an enchanted item with the given enchantments */
    private ItemStack enchantedItem(Material material, Map<Enchantment, Integer> enchants) {
        ItemStack item = new ItemStack(material);
        item.editMeta(meta -> {
            for (Map.Entry<Enchantment, Integer> entry : enchants.entrySet()) {
                meta.addEnchant(entry.getKey(), entry.getValue(), true);
            }
        });
        return item;
    }

    /** Create a randomly enchanted book with real enchantments */
    private ItemStack createRandomEnchantedBook(Random random) {
        ItemStack book = new ItemStack(Material.ENCHANTED_BOOK);
        Enchantment[] pool = {
                Enchantment.PROTECTION, Enchantment.SHARPNESS, Enchantment.POWER,
                Enchantment.UNBREAKING, Enchantment.FEATHER_FALLING, Enchantment.THORNS,
                Enchantment.EFFICIENCY, Enchantment.MENDING
        };
        Enchantment enchantment = pool[random.nextInt(pool.length)];
        int level = Math.min(enchantment.getMaxLevel(), 2 + random.nextInt(2));
        if (book.getItemMeta() instanceof EnchantmentStorageMeta meta) {
            meta.addStoredEnchant(enchantment, level, true);
            meta.addItemFlags(ItemFlag.HIDE_ENCHANTS);
            book.setItemMeta(meta);
        }
        return book;
    }

    public List<Location> getActiveAirdrops() {
        return new ArrayList<>(activeAirdrops);
    }

    /** Remove the record after a player opens the airdrop */
    public void consumeAirdrop(Location blockLocation) {
        activeAirdrops.remove(blockLocation);
        BukkitTask expiry = airdropExpiryTasks.remove(blockLocation);
        if (expiry != null) {
            expiry.cancel();
        }
    }

    /** Clean up the airdrop system: stop scheduling, remove landed crates and labels */
    public void cleanupAirdropSystem() {
        stopAirdropTask();
        for (BukkitTask task : new ArrayList<>(airdropExpiryTasks.values())) {
            if (task != null) {
                task.cancel();
            }
        }
        airdropExpiryTasks.clear();
        for (Location location : new ArrayList<>(activeAirdrops)) {
            if (location.getWorld() == null || Bukkit.getWorld(worldName) == null) {
                removeAirdropGlass(location);
                continue;
            }
            Block block = location.getBlock();
            if (block.getType() == Material.CHEST
                    && block.getState() instanceof Chest chest
                    && chest.getPersistentDataContainer().has(HappyGhastWar.airdropKey, PersistentDataType.BYTE)) {
                chest.getInventory().clear();
                chest.getPersistentDataContainer().remove(HappyGhastWar.airdropKey);
                chest.update();
                block.setType(Material.AIR);
            }
            removeAirdropGlass(location);
            for (Entity entity : location.getWorld().getNearbyEntities(location.clone().add(0.5, 1, 0.5), 2, 2, 2)) {
                if (entity instanceof TextDisplay textDisplay && ghastWar.lifecycle().tags().isOwned(textDisplay)) {
                    entity.remove();
                }
            }
        }
        for (Location glass : new ArrayList<>(airdropGlassBlocks)) {
            Block block = glass.getBlock();
            if (block.getType() == Material.GLASS) {
                block.setType(Material.AIR);
            }
        }
        airdropGlassBlocks.clear();
        activeAirdrops.clear();
    }
}