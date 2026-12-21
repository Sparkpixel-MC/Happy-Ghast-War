package top.sparkpixel.hgw.game.systems;

import org.bukkit.Bukkit;
import org.bukkit.Chunk;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.scheduler.BukkitTask;
import top.sparkpixel.hgw.HappyGhastWar;
import top.sparkpixel.hgw.arena.Arena;
import top.sparkpixel.hgw.game.economy.RuleConfig;
import top.sparkpixel.hgw.game.economy.RuleText;
import top.sparkpixel.hgw.game.rule.BuildRules;
import top.sparkpixel.hgw.game.rule.BuildRules.TeamZone;
import top.sparkpixel.hgw.game.rule.BuildRules.Verdict;
import top.sparkpixel.hgw.game.rule.BuildRules.Zone;
import top.sparkpixel.hgw.game.team.Team;
import top.sparkpixel.hgw.util.Text;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.Iterator;
import java.util.List;
import java.util.Set;

/**
 * Enforcement part of the build and break rules (Rules §12).
 * <ul>
 *   <li>Placement: forbidden inside ghast spawn protection zones; forbidden near enemy spawns (anti spawn-camping); lag-causing blacklisted blocks are forbidden;</li>
 *   <li>Break decisions live in the {@code Resource} listener (handled together with resource respawning);</li>
 *   <li>Each chunk has a cap on non-player entities; the oldest excess entities are removed (preventing infinite entities);</li>
 *   <li>After a shrink stage completes, player builds outside the border are cleared once the grace period expires (Rules 4.3: time to migrate).</li>
 * </ul>
 */
public final class BuildRulesService implements Listener {

    /** Before the first shrink there is no shrink schedule, so the border is the initial radius */
    private static final int ENTITY_CAP_INTERVAL_TICKS = 100;

    private final HappyGhastWar plugin;
    private final Arena arena;
    private BukkitTask capTask;
    private List<Zone> ghastZones = List.of();
    private List<TeamZone> spawnZones = List.of();
    private long lastCapWarning;

    public BuildRulesService(HappyGhastWar plugin, Arena arena) {
        this.plugin = plugin;
        this.arena = arena;
    }

    /** Match start: computes protection zones from this match's teams and starts the entity cap check */
    public void start() {
        RuleConfig rules = plugin.ruleConfig();
        List<Zone> ghasts = new ArrayList<>();
        List<TeamZone> spawns = new ArrayList<>();
        for (Team team : arena.getTeams()) {
            Location ghastSpawn = arena.safeGhastSpawn(team.getTeams());
            if (ghastSpawn != null && rules.ghastSpawnProtectionRadius() > 0) {
                ghasts.add(Zone.of(ghastSpawn.getX(), ghastSpawn.getY(), ghastSpawn.getZ(), rules.ghastSpawnProtectionRadius()));
            }
            Location spawn = arena.safeSpawn(team.getTeams());
            if (spawn != null && rules.spawnGuardRadius() > 0) {
                spawns.add(new TeamZone(team.getTeams().name(),
                        Zone.of(spawn.getX(), spawn.getY(), spawn.getZ(), rules.spawnGuardRadius())));
            }
        }
        this.ghastZones = List.copyOf(ghasts);
        this.spawnZones = List.copyOf(spawns);
        Bukkit.getPluginManager().registerEvents(this, plugin);
        if (rules.maxEntitiesPerChunk() > 0) {
            capTask = arena.getTasks().runTaskTimer(this::enforceEntityCap, ENTITY_CAP_INTERVAL_TICKS, ENTITY_CAP_INTERVAL_TICKS);
        }
    }

    /** Match end: revoke enforcement (the concrete protection values are left for doctor to read) */
    public void stop() {
        HandlerList.unregisterAll(this);
        capTask = null;
        ghastZones = List.of();
        spawnZones = List.of();
    }

    public int ghastZoneCount() {
        return ghastZones.size();
    }

    public int spawnZoneCount() {
        return spawnZones.size();
    }

    public int taskCount() {
        return capTask != null && !capTask.isCancelled() ? 1 : 0;
    }

    /** Whether this block is inside a ghast spawn protection zone (also used by Resource's break check) */
    public boolean inGhastSpawnProtection(Location location) {
        return BuildRules.inGhastSpawnProtection(ghastZones, location.getX(), location.getY(), location.getZ());
    }

    @EventHandler(ignoreCancelled = true)
    public void onPlace(BlockPlaceEvent event) {
        if (arena.getStatus() != Arena.GameStatus.PLAYING || arena.getWorld() == null
                || !event.getBlock().getWorld().equals(arena.getWorld())) {
            return;
        }
        Player player = event.getPlayer();
        // Creative / spectator modes are used for building the map and are not subject to the rules
        if (!arena.isInGame(player) || player.getGameMode() != org.bukkit.GameMode.SURVIVAL
                && player.getGameMode() != org.bukkit.GameMode.ADVENTURE) {
            return;
        }
        Location location = event.getBlock().getLocation();
        Set<String> banned = new java.util.HashSet<>();
        for (Material material : plugin.ruleConfig().bannedBlocks()) {
            banned.add(material.name());
        }
        Team team = arena.getPlayerTeam(player);
        Verdict verdict = BuildRules.forPlacement(location.getX(), location.getY(), location.getZ(),
                team == null ? null : team.getTeams().name(), ghastZones, spawnZones,
                event.getBlockPlaced().getType().name(), banned);
        if (verdict == Verdict.ALLOW) {
            return;
        }
        event.setCancelled(true);
        String key = switch (verdict) {
            case GHAST_SPAWN_PROTECTED -> "build.ghast-protected";
            case ENEMY_SPAWN_AREA -> "build.enemy-spawn";
            case BANNED_BLOCK -> "build.banned";
            default -> "build.not-destructible";
        };
        Text.send(player, RuleText.raw(plugin.getLanguage(player), key));
    }

    /**
     * A shrink stage has completed: clears player builds outside the border at that time after the grace period.
     * Rules 4.3 says "shrinking must not instantly destroy player builds; migration time must be given", so broadcast first and clear later.
     */
    public void onShrinkStageEnded() {
        RuleConfig rules = plugin.ruleConfig();
        if (!rules.isClearOutsideAfterShrink()) {
            return;
        }
        int grace = rules.outsideGraceSeconds();
        for (Player player : arena.getPlayers()) {
            Text.send(player, RuleText.line(plugin.getLanguage(player), "build.grace", String.valueOf(grace)));
        }
        arena.getTasks().runTaskLater(() -> {
            int removed = clearOutside();
            if (removed > 0) {
                for (Player player : arena.getPlayers()) {
                    Text.send(player, RuleText.line(plugin.getLanguage(player), "build.cleared-outside", String.valueOf(removed)));
                }
            }
        }, grace * 20L);
    }

    /** Removes player builds outside the border; returns the number of blocks cleared */
    public int clearOutside() {
        if (arena.getWorld() == null) {
            return 0;
        }
        double radius = arena.currentRadius();
        Location center = arena.getArenaConfig().getCenter();
        int removed = 0;
        Iterator<Location> iterator = arena.playerPlacedBlocks.iterator();
        while (iterator.hasNext()) {
            Location location = iterator.next();
            if (center != null && location.getWorld() != null && location.getWorld().equals(center.getWorld())
                    && Math.hypot(location.getX() - center.getX(), location.getZ() - center.getZ()) <= radius + 0.5) {
                continue;
            }
            iterator.remove();
            org.bukkit.block.Block block = location.getBlock();
            if (block.getType() != Material.AIR && !plugin.ruleConfig().resources().isResource(block.getType().name())) {
                block.setType(Material.AIR, false);
                removed++;
            }
        }
        return removed;
    }

    /** Non-player entity cap per chunk (Rules §12 "no infinite entities") */
    private void enforceEntityCap() {
        if (arena.getStatus() != Arena.GameStatus.PLAYING || arena.getWorld() == null) {
            return;
        }
        int cap = plugin.ruleConfig().maxEntitiesPerChunk();
        for (Chunk chunk : arena.getWorld().getLoadedChunks()) {
            List<Entity> counted = new ArrayList<>();
            for (Entity entity : chunk.getEntities()) {
                // Players, the plugin's own entities, dropped items, and experience orbs do not count toward the cap
                if (entity instanceof Player || entity instanceof org.bukkit.entity.Item
                        || entity instanceof org.bukkit.entity.ExperienceOrb || entity.isDead()
                        || plugin.getEntityTags().isOwned(entity)) {
                    continue;
                }
                counted.add(entity);
            }
            if (counted.size() <= cap) {
                continue;
            }
            // Remove the oldest first
            counted.sort(Comparator.comparingInt(Entity::getTicksLived));
            int excess = counted.size() - cap;
            for (int i = 0; i < excess; i++) {
                counted.get(i).remove();
            }
            if (System.currentTimeMillis() - lastCapWarning > 30000) {
                lastCapWarning = System.currentTimeMillis();
                plugin.getLogger().warning("[build] entity cap (" + cap + "/chunk) enforced in arena " + arena.getName()
                        + " chunk " + chunk.getX() + "," + chunk.getZ() + ": removed " + excess);
            }
        }
    }
}
