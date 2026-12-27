package top.sparkpixel.hgw;

import com.google.common.io.ByteArrayDataOutput;
import com.google.common.io.ByteStreams;
import com.infernalsuite.asp.api.loaders.SlimeLoader;
import top.sparkpixel.hgw.arena.Arena;
import top.sparkpixel.hgw.arena.ArenaConfig;
import top.sparkpixel.hgw.arena.ArenaSelector;
import top.sparkpixel.hgw.commands.gw.GWCommandRouter;
import top.sparkpixel.hgw.commands.party.PartyCommandRouter;
import top.sparkpixel.hgw.diagnostics.Doctor;
import top.sparkpixel.hgw.diagnostics.SelfTests;
import top.sparkpixel.hgw.events.ProxyDataEvent;
import top.sparkpixel.hgw.events.game.*;
import top.sparkpixel.hgw.events.ghast.AirdropListener;
import top.sparkpixel.hgw.events.ghast.GhastDeath;
import top.sparkpixel.hgw.events.player.GhastSkillStatusListener;
import top.sparkpixel.hgw.events.player.GhastSkillTrigger;
import top.sparkpixel.hgw.events.player.PlayerDeath;
import top.sparkpixel.hgw.events.player.PlayerKill;
import top.sparkpixel.hgw.game.economy.EconomyService;
import top.sparkpixel.hgw.game.economy.RuleConfig;
import top.sparkpixel.hgw.game.economy.TradeListener;
import top.sparkpixel.hgw.game.item.HgwItems;
import top.sparkpixel.hgw.game.party.PartyManager;
import top.sparkpixel.hgw.game.prop.UniqueItemService;
import top.sparkpixel.hgw.hud.HudService;
import top.sparkpixel.hgw.lifecycle.EntityTags;
import top.sparkpixel.hgw.lifecycle.WorldLifecycleService;
import top.sparkpixel.hgw.schedule.JoinService;
import top.sparkpixel.hgw.schedule.WaitingRoomListener;
import top.sparkpixel.hgw.schedule.WaitingRoomManager;
import top.sparkpixel.hgw.stats.StatsService;
import top.sparkpixel.hgw.tab.TabManager;
import top.sparkpixel.hgw.util.Language;
import top.sparkpixel.hgw.util.Metrics;
import top.sparkpixel.hgw.util.SocketClient;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.command.PluginCommand;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.Listener;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Main plugin class: only responsible for wiring and lifecycle ordering.
 * <p>
 * Startup order (the order itself is part of the fix):
 * config/language -> world lifecycle service -> TAB/items/party/HUD/stats -> commands -> arenas -> waiting world -> listeners -> proxy connection -> startup self-test.
 * <p>
 * Shutdown order: stop arenas (submit stats for unfinished games) -> shut down waiting world -> close all worlds (**do not save**, templates stay read-only) -> remaining services.
 */
public final class HappyGhastWar extends JavaPlugin {

    public static FileConfiguration config;

    public static Language language;

    /** Arena registry (key = world name). Static access is kept for existing listeners; cleared on plugin disable */
    public static Map<String, Arena> arenas = new HashMap<>();

    /** Identifier key for airdrop crates (PersistentDataContainer) */
    public static NamespacedKey airdropKey;

    private RuleConfig ruleConfig;
    private EconomyService economy;
    private UniqueItemService uniques;

    private PartyManager partyManager;

    private ArenaSelector arenaSelector;

    private TabManager tabManager;

    private WorldLifecycleService lifecycle;
    private EntityTags entityTags;
    private JoinService joinService;
    private WaitingRoomManager waitingRoomManager;
    private HudService hud;
    private StatsService stats;
    private Doctor doctor;
    private SelfTests selfTests;
    private top.sparkpixel.hgw.game.replay.ReplayService replay;

    /** Player name cache (players may be offline when statistics are written to disk) */
    private final Map<UUID, String> playerNameCache = new ConcurrentHashMap<>();

    /** Players who have received a proxy join instruction and are waiting for delayed handling */
    private final Set<UUID> proxyPending = ConcurrentHashMap.newKeySet();

    private String serverId = "hgw";

    private Metrics metrics;

    public SocketClient socketClient;

    public Map<String, Language> languageMap = new HashMap<>();

    @Override
    public void onEnable() {
        int pluginId = 29369;
        metrics = new Metrics(this, pluginId);

        airdropKey = new NamespacedKey(this, "airdrop");
        HgwItems.init(this);

        socketClient = new SocketClient(this);

        getServer().getMessenger().registerOutgoingPluginChannel(this, "BungeeCord");

        getLogger().info("Loading configs...");
        saveDefaultConfig();
        config = getConfig();
        language = loadLanguage("default", getConfig().getString("language", "zh_cn.yml"));
        loadLanguage("zh_cn", "zh_cn.yml");
        loadLanguage("zh_tw", "zh_tw.yml");
        loadLanguage("en_us", "en_us.yml");
        loadLanguage("de_de", "de_de.yml");
        loadLanguage("es_es", "es_es.yml");
        loadLanguage("fr_fr", "fr_fr.yml");
        loadLanguage("ru_ru", "ru_ru.yml");

        String configuredServer = config.getString("bungee.serverName", "hgw");
        serverId = configuredServer == null || configuredServer.isBlank() ? "hgw" : configuredServer;

        // ---- World lifecycle (templates read-only) ----
        entityTags = new EntityTags(this);
        try {
            lifecycle = new WorldLifecycleService(this, resolveSlimeFolder(), entityTags);
        } catch (Throwable t) {
            getLogger().severe("AdvancedSlimePaper is required but its API is unavailable: " + t
                    + ". Disabling HappyGhastWar.");
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        getLogger().info("Initialized SlimeLoader at " + lifecycle.getTemplateFolder().getAbsolutePath()
                + " (templates are read-only at runtime)");

        // ---- Rules system: config -> economy -> unique items (used by arena construction) ----
        ruleConfig = new RuleConfig(this);
        ruleConfig.reload();
        economy = new EconomyService(this);
        uniques = new UniqueItemService(this);
        uniques.enable();

        // ---- Services that must be ready before arena construction ----
        tabManager = new TabManager(this);
        tabManager.initialize();

        partyManager = new PartyManager();

        hud = new HudService(this);
        hud.enable();
        stats = new StatsService(this);
        stats.enable();

        joinService = new JoinService(this);
        waitingRoomManager = new WaitingRoomManager(this);

        getLogger().info("Loading commands...");
        registerCommands();

        getLogger().info("Loading Arenas...");
        loadArenas();

        waitingRoomManager.enable();
        if (waitingRoomManager.isEnabled()) {
            registerEvents(new WaitingRoomListener(this));
        }

        registerEvents(new ClickFurnaceEvent(this));
        registerEvents(new JoinGameEvent(this));
        registerEvents(new LeaveGameEvent(this));
        registerEvents(new GhastDeath(this));
        registerEvents(new PlayerDeath(this));
        registerEvents(new AirdropListener(this));
        registerEvents(new GhastSkillStatusListener(this));
        registerEvents(new GhastSkillTrigger(this));
        registerEvents(new PlayerKill(this));
        registerEvents(new Protection(this));
        registerEvents(new Resource(this));
        registerEvents(new TradeListener(this));
        registerEvents(new ProxyDataEvent(this));
        registerEvents(new Waiting(this));

        arenaSelector = new ArenaSelector(this);

        doctor = new Doctor(this);
        selfTests = new SelfTests(this);
        replay = new top.sparkpixel.hgw.game.replay.ReplayService(this);
        registerEvents(replay);
        replay.enable();

        if (config.getBoolean("bungee.enable", false)) {
            getLogger().info("Trying to connect to the Proxy Server...");
            // Socket connection is blocking I/O, so put it on an async thread to avoid blocking the main thread
            String host = config.getString("bungee.host");
            int port = config.getInt("bungee.port");
            getServer().getScheduler().runTaskAsynchronously(this,
                    () -> socketClient.connect(host, port, serverId));
        }

        // Startup self-test: does not depend on any player or chat command
        List<String> startup = config.getStringList("startup.selftest");
        if (!startup.isEmpty()) {
            getServer().getScheduler().runTaskLater(this, () -> selfTests.runFromStartup(startup), 60L);
        }
    }

    private File resolveSlimeFolder() {
        // SlimeWorld directory: defaults to slime_worlds under the server root, overridable via slime-worlds-folder (relative paths are based on the server root)
        String worldsFolder = config.getString("slime-worlds-folder", "slime_worlds");
        File dir = new File(worldsFolder);
        if (!dir.isAbsolute()) {
            dir = new File(getDataFolder().getParentFile().getParent(), worldsFolder);
        }
        return dir;
    }

    /**
     * Register arenas from arenas/*.yml.
     * Legacy mode: then open each arena's world asynchronously; waiting-world mode: worlds are opened later when a game starts.
     */
    private void loadArenas() {
        File arenaFolder = new File(getDataFolder(), "arenas");
        if (!arenaFolder.exists() && !arenaFolder.mkdirs()) {
            getLogger().severe("Cannot create arenas folder: " + arenaFolder.getAbsolutePath());
            return;
        }
        boolean waitingMode = isWaitingMode();
        File[] arenaFiles = arenaFolder.listFiles();
        int loaded = 0;
        if (arenaFiles != null) {
            for (File file : arenaFiles) {
                if (!file.getName().endsWith(".yml")) {
                    continue;
                }
                String fileName = file.getName();
                String worldName = fileName.substring(0, fileName.length() - 4);
                // Independent try/catch per arena: a single arena failure must not interrupt loading of the remaining arenas
                try {
                    if (!lifecycle.templateExists(worldName)) {
                        getLogger().warning("SlimeWorld file not found for arena " + worldName
                                + " (expected " + new File(lifecycle.getTemplateFolder(), worldName + ".slime").getAbsolutePath()
                                + ", " + fileName + "), skipping...");
                        continue;
                    }
                    ArenaConfig arenaConfig = new ArenaConfig(this);
                    arenaConfig.loadArena(fileName);
                    if (arenaConfig.getName() == null || arenaConfig.getName().isBlank()) {
                        arenaConfig.getConfig().set("name", worldName);
                        arenaConfig.reload();
                    }
                    Arena arena = new Arena(this, worldName, null, arenaConfig);
                    arenas.put(worldName, arena);
                    loaded++;
                    if (!waitingMode) {
                        arena.ensureWorldOpen().whenComplete((v, ex) -> {
                            if (ex != null) {
                                getLogger().severe("Arena " + worldName + " world could not be loaded: " + ex.getMessage());
                            }
                        });
                    }
                    getLogger().info("Loaded arena " + worldName);
                } catch (Exception e) {
                    getLogger().severe("Failed to load arena " + fileName + ": " + e.getMessage());
                    e.printStackTrace();
                }
            }
        }
        getLogger().info("Loaded " + loaded + " arena(s) in total."
                + (waitingMode ? " (waiting-room mode: worlds open on demand)" : ""));
    }

    @Override
    public void onDisable() {
        getLogger().info("Disabling: stopping arenas (worlds are NOT saved; templates stay read-only)...");

        // 1) Stop arenas: cancel tasks, remove HUD, submit stats for games in progress
        for (Arena arena : new ArrayList<>(arenas.values())) {
            try {
                arena.stop();
            } catch (Exception e) {
                getLogger().severe("Failed to stop arena " + arena.getName() + ": " + e.getMessage());
            }
        }

        // Replay: finish recording and wait for disk writes, end ongoing viewing
        if (replay != null) {
            replay.shutdown();
            replay.unregister();
        }

        // 2) Shut down the waiting world and all worlds opened by this plugin (without saving)
        try {
            if (waitingRoomManager != null) {
                waitingRoomManager.shutdown();
            }
        } catch (Exception e) {
            getLogger().severe("Failed to shut down waiting rooms: " + e.getMessage());
        }
        try {
            if (lifecycle != null) {
                lifecycle.closeAll();
            }
        } catch (Exception e) {
            getLogger().severe("Failed to close worlds: " + e.getMessage());
        }
        arenas.clear();

        if (hud != null) {
            hud.shutdown();
        }
        if (tabManager != null) {
            tabManager.shutdown();
        }
        if (stats != null) {
            stats.shutdown();
        }
        if (socketClient != null) {
            socketClient.disconnect();
        }
        proxyPending.clear();
        ProxyDataEvent.clearPending();
        playerNameCache.clear();
        if (uniques != null) {
            uniques.shutdown();
        }
        if (metrics != null) {
            metrics.shutdown();
        }
    }

    private void registerEvents(Listener listener) {
        getServer().getPluginManager().registerEvents(listener, this);
    }

    public Language loadLanguage(String name, String filename) {
        Language lang = new Language(this);
        lang.loadLanguage(filename);
        languageMap.put(name, lang);
        if (name.equals("default")) {
            getLogger().info("Loaded language " + name);
        }
        return lang;
    }

    public void registerCommands() {
        GWCommandRouter router = new GWCommandRouter(this);
        for (String name : new String[]{"hgw", "gw", "ghastwar"}) {
            PluginCommand pluginCommand = this.getCommand(name);
            if (pluginCommand != null) {
                pluginCommand.setExecutor(router);
                pluginCommand.setTabCompleter(router);
            }
        }
        PluginCommand partyCommand = this.getCommand("party");
        if (partyCommand != null) {
            PartyCommandRouter partyRouter = new PartyCommandRouter(this);
            partyCommand.setExecutor(partyRouter);
            partyCommand.setTabCompleter(partyRouter);
        }
    }

    /** /gw admin reload: reload config, language, HUD, and waiting-world settings (does not affect games in progress) */
    public void reloadAll() {
        reloadConfig();
        config = getConfig();
        for (Language lang : languageMap.values()) {
            lang.reload();
        }
        if (hud != null) {
            hud.reload();
        }
        if (waitingRoomManager != null) {
            waitingRoomManager.reload();
        }
        if (ruleConfig != null) {
            ruleConfig.reload();
        }
        sendArenaRefresh();
    }

    /**
     * Reload arena yml files from disk (used by /gw admin reloadarena). A null/blank argument reloads every registered arena;
     * otherwise a single arena is matched by world name or display name. Does not touch matches in progress.
     *
     * @return world names of the arenas that were reloaded (empty if the target was not found)
     */
    public List<String> reloadArenaConfigs(String arenaArg) {
        List<String> reloaded = new ArrayList<>();
        if (arenaArg == null || arenaArg.isBlank()) {
            for (Arena arena : arenas.values()) {
                arena.getArenaConfig().reloadFromDisk();
                reloaded.add(arena.getWorldName());
            }
            return reloaded;
        }
        Arena target = arenas.get(arenaArg);
        if (target == null) {
            for (Arena arena : arenas.values()) {
                if (arena.getName() != null && arena.getName().equalsIgnoreCase(arenaArg)) {
                    target = arena;
                    break;
                }
            }
        }
        if (target != null) {
            target.getArenaConfig().reloadFromDisk();
            reloaded.add(target.getWorldName());
        }
        return reloaded;
    }

    /**
     * Modify keys related to the rules system in config.yml and apply them immediately (used by admin commands such as settemplateprice / setuplimit).
     */
    public void updateRuleConfig(java.util.function.Consumer<org.bukkit.configuration.file.FileConfiguration> change) {
        reloadConfig();
        config = getConfig();
        change.accept(config);
        saveConfig();
        if (ruleConfig != null) {
            ruleConfig.reload();
        }
    }

    /** Re-report all arena states to the proxy */
    public void sendArenaRefresh() {
        for (Arena arena : arenas.values()) {
            arena.sendRefreshMessage();
        }
    }

    public static HappyGhastWar getInstance() {
        return HappyGhastWar.getPlugin(HappyGhastWar.class);
    }

    public PartyManager getPartyManager() {
        return partyManager;
    }

    public ArenaSelector getArenaSelector() {
        return arenaSelector;
    }

    public TabManager getTabManager() {
        return tabManager;
    }

    public WorldLifecycleService lifecycle() {
        return lifecycle;
    }

    public EntityTags getEntityTags() {
        return entityTags;
    }

    public HudService hud() {
        return hud;
    }

    public StatsService stats() {
        return stats;
    }

    public JoinService getJoinService() {
        return joinService;
    }

    public WaitingRoomManager getWaitingRoomManager() {
        return waitingRoomManager;
    }

    public Doctor getDoctor() {
        return doctor;
    }

    public SelfTests getSelfTests() {
        return selfTests;
    }

    /** Game replay (rule 14-8): recording and viewing */
    public top.sparkpixel.hgw.game.replay.ReplayService replay() {
        return replay;
    }

    /** Player name cache (UUID -> name), for async threads that only read plain data */
    public Map<UUID, String> getPlayerNameCache() {
        return playerNameCache;
    }

    public Set<UUID> getProxyPending() {
        return proxyPending;
    }

    /** This server's name on the proxy (used for statistics records and game IDs) */
    public String getServerId() {
        return serverId;
    }

    /** Whether the "standalone waiting world" mode is enabled */
    public boolean isWaitingMode() {
        return config != null && config.getBoolean("waiting.enabled", false);
    }

    /** Template loader (for legacy callers) */
    public SlimeLoader getTemplateLoader() {
        return lifecycle == null ? null : lifecycle.getTemplateLoader();
    }

    public static Map<String, Arena> getArenas() {
        return arenas;
    }

    /** Get an arena by world name; returns null if it does not exist (or if null is passed). New code should use this entry point instead of reading the static map directly */
    public Arena arena(String worldName) {
        return worldName == null ? null : arenas.get(worldName);
    }

    /** Read-only snapshot of the arena registry */
    public Map<String, Arena> arenasView() {
        return Map.copyOf(arenas);
    }

    /** Rules system config (economy / shop / supply chests / unique items / building / resources) */
    public RuleConfig ruleConfig() {
        return ruleConfig;
    }

    /** Counting and settlement of in-game currency */
    public EconomyService economy() {
        return economy;
    }

    /** Unique items */
    public UniqueItemService uniques() {
        return uniques;
    }

    public Location translateLocation(String raw) {
        String[] data = raw.split(",");
        World world = Bukkit.getWorld(data[0]);
        double x = Double.parseDouble(data[1]);
        double y = Double.parseDouble(data[2]);
        double z = Double.parseDouble(data[3]);
        return new Location(world, x, y, z);
    }

    public Location getLobby() {
        String s = config.getString("lobby", "unknown");
        if (s.equals("unknown")) {
            World world = Bukkit.getWorld("world");
            if (world == null) {
                // If there is no main world named world, take the first loaded world
                world = Bukkit.getWorlds().getFirst();
            }
            return world.getSpawnLocation();
        }
        return translateLocation(s);
    }

    public void setLobby(Location location) {
        String loc = String.format("%s,%s,%s,%s", location.getWorld().getName(), location.getX(), location.getY(), location.getZ());
        config.set("lobby", loc);
        saveConfig();
        reloadConfig();
        config = getConfig();
    }

    /**
     * Send a player back to the lobby: the only return-to-lobby entry point (audit H-29: previously implemented in three places).
     * In bungee mode, first move to this server's lobby world (if different from the current world), then switch back to the lobby server via the proxy.
     */
    public void sendToLobby(Player player) {
        if (player == null || !player.isOnline()) {
            return;
        }
        try {
            Location lobby = getLobby();
            if (lobby != null && lobby.getWorld() != null && !lobby.getWorld().equals(player.getWorld())) {
                player.teleport(lobby);
            }
        } catch (RuntimeException e) {
            getLogger().warning("Could not move " + player.getName() + " to the local lobby: " + e.getMessage());
        }
        if (config.getBoolean("bungee.enable", false)) {
            ByteArrayDataOutput out = ByteStreams.newDataOutput();
            out.writeUTF("Connect");
            out.writeUTF(config.getString("bungee.lobby", "hub"));
            player.sendPluginMessage(this, "BungeeCord", out.toByteArray());
        }
    }

    /**
     * Return the language pack matching the player's client language, falling back to the default language if not found.
     * Non-player contexts such as console/placeholders also get the default language when null is passed.
     */
    public Language getLanguage(Player player) {
        if (player == null || !getConfig().getBoolean("language-follow-client", true)) {
            return language;
        }
        // Paper 1.21.11: Player#getLocale() is deprecated; use locale(), which returns a Locale
        Locale locale = player.locale();
        if (locale == null || locale.getLanguage().isEmpty()) {
            return language;
        }
        String key = locale.toString().toLowerCase(Locale.ROOT);
        Language lang = languageMap.get(key);
        if (lang == null && key.contains("_")) {
            lang = languageMap.get(key.split("_")[0]);
        }
        if (lang == null) {
            return language;
        }
        return lang;
    }

    public SocketClient getSocketClient() {
        return socketClient;
    }
}
