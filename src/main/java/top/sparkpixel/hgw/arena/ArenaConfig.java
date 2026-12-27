package top.sparkpixel.hgw.arena;

import top.sparkpixel.hgw.HappyGhastWar;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.Material;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.inventory.ItemStack;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.logging.Logger;

public class ArenaConfig {
    private final HappyGhastWar main;
    private File file;
    private YamlConfiguration config;
    private final Logger logger;
    private String name;

    public ArenaConfig(HappyGhastWar ghastWar){
        this.main = ghastWar;
        this.logger = ghastWar.getLogger();
    }

    public void loadArena(String name){
        this.name = name;
        try{
            file = new File(main.getDataFolder()+"/arenas",name);
            config = YamlConfiguration.loadConfiguration(file);
            config.save(file);
            logger.info("Successfully loaded Arena " + name);
        } catch (IOException e) {
            logger.severe("Failed to load Arena "+name);
            throw new RuntimeException(e);
        }

    }

    public File getFile() {
        return file;
    }

    public YamlConfiguration getConfig() {
        return config;
    }

    public void reload(){
        if (config == null){
            return;
        }
        try {
            config.save(file);
            config.load(file);
            logger.info("Successfully reloaded Arena " + name);
        } catch (InvalidConfigurationException | IOException e) {
            logger.severe("Failed to reload Arena "+name);
            throw new RuntimeException(e);
        }
    }

    /**
     * Re-read the arena yml from disk without saving the in-memory copy first,
     * so manual edits made to the file are picked up (/gw admin reloadarena).
     */
    public void reloadFromDisk(){
        if (config == null || file == null){
            return;
        }
        try {
            config.load(file);
            logger.info("Successfully reloaded Arena " + name + " from disk");
        } catch (InvalidConfigurationException | IOException e) {
            logger.severe("Failed to reload Arena "+name + " from disk: " + e.getMessage());
            throw new RuntimeException(e);
        }
    }

    public void init(String name, World world){
        config.set("name",name);
        config.set("worldName",world.getName());
        config.set("game.teams",4);
        config.set("game.teamSize",4);
        config.set("game.timeCount",60);
        // The defaults below come from GAME_RULES.md §18 (only applied to newly created arenas; existing arena configs are unchanged)
        config.set("game.ghast-amount",1);
        config.set("game.ghast-health",200);
        config.set("game.radius",200);
        config.set("game.target-radius",50);
        // Stage durations (seconds)
        config.set("bossbar.develop",180);
        config.set("bossbar.battle",240);
        config.set("bossbar.reduce",720);   // Total shrink duration: 12 minutes
        config.set("bossbar.ultimate",300);
        config.set("game.shrink-stages",6); // 6 shrink stages
        config.set("game.resource-respawn",45);
        config.set("game.border-damage",1.0);
        config.set("game.start-emeralds",8);
        config.set("game.respawn-invulnerability-seconds",5);
        config.set("game.fall-damage",true); // true = players take fall damage (default), false = disable fall damage
        config.set("game.pvp",true); // true = players can attack each other (default), false = disable PVP
        config.set("game.starter-kit","modest"); // none = no resources / modest = small starter kit / full = old large amount
        config.set("game.private-zone-radius",30); // Within this distance of a team spawn = private resource zone; the rest = neutral zone (center island)
        config.set("game.private-zone-lock",false); // true = private zone can only be mined by its own team
        config.set("chests",new ArrayList<>());
        config.set("neutralZones",new ArrayList<>());
        // Rules 3.2-3 / 6.3-3: basic tools and equipment are determined by the map config
        config.set("game.starter-items", new ArrayList<>(List.of(
                "STONE_PICKAXE", "STONE_SWORD", "STONE_AXE", "WOODEN_SHOVEL", "SPYGLASS")));
        config.set("game.starter-iron-sword", false);
        config.set("game.starter-iron-pickaxe", false);
        config.set("game.starter-catapult", false);

        reload();
    }

    public int getTimeCount(){
        return config.getInt("game.timeCount");
    }

    public String getName(){
        return config.getString("name");
    }

    public int getTeamCount(){
        return config.getInt("game.teams");
    }

    public int getTeamSize(){
        return config.getInt("game.teamSize");
    }

    public String getWorldName(){
        return config.getString("worldName");
    }

    public int getGhastAmount(){
        // Keep consistent with the default in init() (rule §18: 1 ghast per team); for existing arena configs use whatever is written
        return Math.max(1, config.getInt("game.ghast-amount",1));
    }

    /** Ghast health (rule §18: 200; existing arenas without this key also use 200) */
    public double getGhastHealth(){
        return Math.max(1.0, config.getDouble("game.ghast-health",200));
    }

    /** Number of shrink stages (rule §4.2: 6 stages) */
    public int getShrinkStages(){
        return Math.max(1, config.getInt("game.shrink-stages",6));
    }

    /** Number of emeralds given at game start (rule §6.3: 8; 0 = none) */
    public int getStartEmeralds(){
        return Math.max(0, config.getInt("game.start-emeralds",8));
    }

    /** Seconds of invulnerability after respawn (rule §13.2: 5; 0 = disabled) */
    public int getRespawnInvulnerabilitySeconds(){
        return Math.max(0, config.getInt("game.respawn-invulnerability-seconds",5));
    }

    public int getDevelop(){
        return config.getInt("bossbar.develop");
    }

    public int getBattle(){
        return config.getInt("bossbar.battle");
    }

    /** Total shrink window duration (seconds). Rule §4.2 defaults to 12 minutes; the shrink plan advances in stages within this window */
    public int getReduce(){
        return config.getInt("bossbar.reduce",720);
    }

    public int getUltimate(){
        return config.getInt("bossbar.ultimate");
    }

    /** Normal resource respawn time (seconds) */
    public int getResourceRespawnSeconds(){
        return config.getInt("game.resource-respawn",45);
    }

    /** Neutral zone resource respawn time (seconds), faster than normal zones */
    public int getNeutralRespawnSeconds(){
        return Math.max(5,getResourceRespawnSeconds()/2);
    }

    /** Base value of each outside-circle damage tick (application interval: shrink.damage-interval-ticks in config.yml, default every 2 seconds) */
    public double getBorderDamage(){
        return config.getDouble("game.border-damage",1.0);
    }

    /** Whether players take fall damage (enabled by default) */
    public boolean isFallDamageEnabled(){
        return config.getBoolean("game.fall-damage",true);
    }

    /** Whether player-vs-player PVP is allowed (enabled by default, written to world properties) */
    public boolean isPvpEnabled(){
        return config.getBoolean("game.pvp",true);
    }

    /**
     * Starter resource tier:
     * none   = no resources at all (pure gathering start)
     * modest = small starter kit (default)
     * full   = old large amount
     */
    public String getStarterKit(){
        return config.getString("game.starter-kit","modest");
    }

    /**
     * Private resource zone radius: ore within this distance of any team spawn is that team's development resource (normal respawn speed, no broadcast);
     * ore far from all team spawns is automatically treated as a neutral resource zone (center island, faster respawn and broadcast contest).
     * 0 = disable zoning; everything is treated as neutral resources.
     */
    public int getPrivateZoneRadius(){
        return config.getInt("game.private-zone-radius",30);
    }

    /** Whether private resource zones are locked (when enabled, only team members can mine ore near that team's spawn) */
    public boolean isPrivateZoneLock(){
        return config.getBoolean("game.private-zone-lock",false);
    }

    /** Supply chest entry: location + tier (normal / rare / center; null if unspecified) */
    public record ChestEntry(Location location, String tier) {
    }

    /**
     * Register a supply chest.
     *
     * @param tier tier (normal / rare / center or Chinese), null means the default tier
     */
    public void addChest(Location location, String tier){
        String loc = String.format("%s,%s,%s,%s",location.getWorld().getName(),location.getX(),location.getY(),location.getZ());
        List<String> list = config.getStringList("chests");
        list.add(loc + (tier == null || tier.isBlank() ? "" : "," + tier));
        config.set("chests",list);

        reload();
    }

    /** Legacy-compatible call: register with the default tier */
    public void addChest(Location location){
        addChest(location, null);
    }

    /** All supply chest entries (format "world,x,y,z[,tier]"; entries with invalid coordinates are skipped) */
    public List<ChestEntry> getChestEntries(){
        List<ChestEntry> entries = new ArrayList<>();
        for (String raw : config.getStringList("chests")) {
            String[] data = raw.split(",");
            if (data.length < 4) {
                continue;
            }
            try {
                Location location = translateLocation(String.join(",", data[0], data[1], data[2], data[3]));
                if (location.getWorld() != null) {
                    entries.add(new ChestEntry(location, data.length >= 5 ? data[4].trim() : null));
                }
            } catch (RuntimeException ignored) {
                // World not loaded or coordinates are not numbers: skip
            }
        }
        return entries;
    }

    public void removeChest(Location location){
        String loc = String.format("%s,%s,%s,%s",location.getWorld().getName(),location.getX(),location.getY(),location.getZ());
        List<String> list = config.getStringList("chests");
        // Entries may carry a tier suffix (",normal" / ",rare" / ",center" / ",team"); match the location prefix
        list.removeIf(entry -> entry.equals(loc) || entry.startsWith(loc + ","));
        config.set("chests",list);

        reload();
    }

    /** All supply chest locations (for legacy callers) */
    public List<Location> getChests(){
        List<Location> locations = new ArrayList<>();
        getChestEntries().forEach(entry -> locations.add(entry.location()));
        return locations;
    }

    /**
     * Basic tools and equipment given at game start (rules 3.2-3 / 6.3-3).
     * Each entry is written as "material name[:amount]"; if not configured, the old fixed tools are used.
     */
    public List<ItemStack> getStarterItems(){
        List<String> raw = config.getStringList("game.starter-items");
        List<String> spec = raw.isEmpty() ? List.of("STONE_PICKAXE", "STONE_SWORD", "STONE_AXE", "WOODEN_SHOVEL", "SPYGLASS") : raw;
        List<ItemStack> items = new ArrayList<>();
        for (String entry : spec) {
            String[] parts = entry.split(":");
            Material material = Material.matchMaterial(parts[0].trim());
            if (material == null || material.isAir()) {
                logger.warning("[HGW] arena " + name + ": unknown starter item '" + entry + "', ignored");
                continue;
            }
            int amount = parts.length > 1 ? Math.max(1, parseIntOr(parts[1], 1)) : 1;
            items.add(new ItemStack(material, Math.min(amount, material.getMaxStackSize())));
        }
        // Rule 6.3-3: configurable whether to give a basic iron sword and iron pickaxe
        if (config.getBoolean("game.starter-iron-sword", false)) {
            items.add(new ItemStack(Material.IRON_SWORD));
        }
        if (config.getBoolean("game.starter-iron-pickaxe", false)) {
            items.add(new ItemStack(Material.IRON_PICKAXE));
        }
        return items;
    }

    /** Legacy behavior: give a catapult at game start (rule 11.1 requires unique items to be acquired, so disabled by default) */
    public boolean isStarterCatapult(){
        return config.getBoolean("game.starter-catapult", false);
    }

    private static int parseIntOr(String raw, int fallback) {
        try {
            return Integer.parseInt(raw.trim());
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    /**
     * Get the neutral zone config
     * Format: world,x,y,z,resource type
     */
    public List<String> getNeutralZones(){
        return config.getStringList("neutralZones");
    }


    /**
     * Add a neutral zone
     */
    public void addNeutralZone(Location location, String resourceType){
        removeNeutralZone(location);
        String loc = String.format("%s,%s,%s,%s,%s",location.getWorld().getName(),location.getX(),location.getY(),location.getZ(),resourceType);
        List<String> list = config.getStringList("neutralZones");
        list.add(loc);
        config.set("neutralZones",list);
        reload();
    }

    /**
     * Remove a neutral zone
     */
    public void removeNeutralZone(Location location){
        String loc = String.format("%s,%s,%s,%s",location.getWorld().getName(),location.getX(),location.getY(),location.getZ());
        List<String> list = config.getStringList("neutralZones");
        list.removeIf(s -> s.startsWith(loc));
        config.set("neutralZones",list);
        reload();
    }

    public Location translateLocation(String raw){
        String[] data = raw.split(",");
        World world = Bukkit.getWorld(data[0]);
        double x = Double.parseDouble(data[1]);
        double y = Double.parseDouble(data[2]);
        double z = Double.parseDouble(data[3]);
        return new Location(world,x,y,z);
    }

    public Location getGhastSpawn(Arena.Teams teams){
        return translateLocation(Objects.requireNonNull(config.getString("ghast." + teams.name())));
    }

    public void setGhastAmount(int amount){
        config.set("game.ghast-amount",amount);

        reload();
    }

    public Location getSpawn(Arena.Teams teams){
        return translateLocation(Objects.requireNonNull(config.getString("team." + teams.name())));
    }

    public int getRadius(){
        return config.getInt("game.radius");
    }

    public int getTargetRadius(){
        return config.getInt("game.target-radius");
    }

    public Location getCenter(){
        return translateLocation(Objects.requireNonNull(config.getString("game.center")));
    }

    public void setRadius(int r){
        config.set("game.radius",r);

        reload();
    }

    public void setTargetRadius(int r){
        config.set("game.target-radius",r);

        reload();
    }

    public void setCenter(Location location){
        String loc = String.format("%s,%s,%s,%s",location.getWorld().getName(),location.getX(),location.getY(),location.getZ());
        config.set("game.center",loc);

        reload();
    }

    public void setTeamSpawn(Arena.Teams teams, Location location){
        String loc = String.format("%s,%s,%s,%s",location.getWorld().getName(),location.getX(),location.getY(),location.getZ());
        config.set("team."+teams.name(),loc);

        reload();
    }

    public Location getWait(){
        return translateLocation(Objects.requireNonNull(config.getString("wait")));
    }

    /**
     * Return the list of missing required config items (including hints for the corresponding setup commands).
     * An empty list means the arena config is complete and ready to join/start.
     */
    public List<String> getMissingSetup(){
        List<String> missing = new ArrayList<>();
        if (config == null){
            missing.add("配置文件未加载");
            return missing;
        }
        if (config.getString("wait") == null) missing.add("等待点 (用 /gw admin setwait 设置)");
        if (config.getString("game.center") == null) missing.add("毒圈中心 (用 /gw admin setcenter 设置)");
        if (config.getInt("game.radius") <= 0) missing.add("初始毒圈半径 (用 /gw admin setradius <r> 设置)");
        if (config.getInt("game.target-radius") <= 0) missing.add("缩圈目标半径 (用 /gw admin settargetradius <r> 设置)");
        if (config.getInt("game.teams") < 2) missing.add("队伍数量 (创建时默认 4)");
        if (config.getInt("game.teamSize") < 1) missing.add("每队人数上限");
        if (config.getInt("game.timeCount") < 1) missing.add("开局倒计时秒数");
        if (config.getInt("game.ghast-amount", 0) < 1) missing.add("每队乐魂数量 (用 /gw admin setghastamount <n> 设置)");

        // TeamDivider takes the first N colors in enum order as teams, so the spawn points for these teams must all be configured
        int teamCount = Math.min(config.getInt("game.teams"), Arena.Teams.values().length);
        for (int i = 0; i < teamCount; i++) {
            Arena.Teams team = Arena.Teams.values()[i];
            if (config.getString("team." + team.name()) == null)
                missing.add(team.getDisplayName() + "队(" + team.name() + ")出生点 (用 /gw admin setspawn " + team.name() + " 设置)");
            if (config.getString("ghast." + team.name()) == null)
                missing.add(team.getDisplayName() + "队(" + team.name() + ")乐魂出生点 (用 /gw admin setghastspawn " + team.name() + " 设置)");
        }
        return missing;
    }

    /** Whether the arena config is complete (ready to join/start) */
    public boolean isSetupComplete(){
        return getMissingSetup().isEmpty();
    }

    public void setWait(Location location){
        String loc = String.format("%s,%s,%s,%s",location.getWorld().getName(),location.getX(),location.getY(),location.getZ());
        config.set("wait",loc);

        reload();
    }

    public void setGhastSpawn(Arena.Teams teams, Location location){
        String loc = String.format("%s,%s,%s,%s",location.getWorld().getName(),location.getX(),location.getY(),location.getZ());
        config.set("ghast."+teams.name(),loc);

        reload();
    }
}
