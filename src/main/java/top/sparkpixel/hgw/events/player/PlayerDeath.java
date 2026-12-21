package top.sparkpixel.hgw.events.player;

import top.sparkpixel.hgw.HappyGhastWar;
import top.sparkpixel.hgw.arena.Arena;
import top.sparkpixel.hgw.game.economy.DeathDrops;
import top.sparkpixel.hgw.game.player.PlayerData;
import top.sparkpixel.hgw.game.stats.GameStatistics;
import top.sparkpixel.hgw.game.team.Team;
import top.sparkpixel.hgw.util.Text;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerRespawnEvent;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Player death, respawn, and spectating (Rules §13).
 * <p>
 * Death: drop rules 13.1 (see {@link DeathDrops}), auto-respawn after {game.respawn-delay-seconds} seconds.
 * Respawn: return to the team spawn and gain several seconds of invulnerability (Rules 13.2); once all of the team's ghasts are destroyed, no further respawn occurs and the player becomes a spectator (Rules 13.2 / 2.2).
 */
public class PlayerDeath implements Listener {

    private final HappyGhastWar ghastWar;
    private final Map<UUID, Long> protectionGeneration = new HashMap<>();

    public PlayerDeath(HappyGhastWar ghastWar){
        this.ghastWar = ghastWar;
    }

    @EventHandler
    public void death(PlayerDeathEvent e){
        Player victim = e.getEntity();
        Arena arena = ghastWar.arena(victim.getWorld().getName());
        if (arena == null || !arena.isEnable() || arena.getStatus() != Arena.GameStatus.PLAYING
                || !arena.isInGame(victim)) {
            return;
        }
        Player killer = victim.getKiller();

        // Rules 13.1: death drops are decided by the plugin (the world rule is keepInventory, so no vanilla drops occur here)
        DeathDrops.apply(ghastWar, arena, victim, killer);
        e.setKeepInventory(true);
        e.getDrops().clear();
        e.setDroppedExp(0);
        // The plugin broadcasts the death message itself in each player's language; the vanilla message is cleared (replaces the deprecated setDeathMessage(String))
        e.deathMessage(net.kyori.adventure.text.Component.empty());

        Team team = arena.getPlayerTeam(victim);

        // Record death statistics. Kill counts, kill streaks, and kill persistence are all recorded by PlayerKill in the same death event to avoid double counting
        GameStatistics statistics = arena.getStatistics();
        if (statistics != null) {
            statistics.recordDeath(victim);
        }
        PlayerData victimData = arena.getPlayerDatas().get(victim);
        if (victimData != null) {
            victimData.addDeath();
        }

        // Rules 13.2: respawn N seconds after death (staying on the death screen during the countdown)
        int delay = ghastWar.ruleConfig().respawnDelaySeconds();
        if (delay > 0) {
            final long generation = arena.generation();
            Bukkit.getScheduler().runTaskLater(ghastWar, () -> {
                if (generation != arena.generation() || !arena.isRunning() || !arena.isInGame(victim)
                        || !victim.isOnline() || !victim.isDead()) {
                    return;
                }
                victim.spigot().respawn();
            }, delay * 20L);
        } else {
            victim.spigot().respawn();
        }

        if (team == null) {
            return;
        }

        String killerColor = "";
        String killerName = "";
        if (killer != null) {
            Team killerTeam = arena.getPlayerTeam(killer);
            killerColor = killerTeam == null ? "" : killerTeam.getTeams().getColor();
            killerName = killer.getName();
        }
        EntityDamageEvent damageEvent = victim.getLastDamageCause();
        // Each player sees the death message in their own client language
        for (Player viewer : arena.getPlayers()) {
            String message = ghastWar.getLanguage(viewer).getContent(key(team.isCanRespawn(), killer, victim, damageEvent));
            Text.send(viewer, message
                    .replace("{0}", team.getTeams().getColor())
                    .replace("{1}", victim.getName())
                    .replace("{2}", killerColor)
                    .replace("{3}", killerName));
        }
    }

    /** Language key: selected by cause of death and whether the player can still respawn (one-to-one with the legacy messages, rendered in the player's language) */
    private static String key(boolean canRespawn, Player killer, Player victim, EntityDamageEvent damageEvent) {
        String suffix = canRespawn ? "regular" : "final";
        if (damageEvent == null) {
            return "game.player-die-unknown-" + suffix;
        }
        // On fall death, "killer is the victim" is equivalent to having no killer
        boolean validKiller = killer != null && (damageEvent.getCause() != EntityDamageEvent.DamageCause.FALL || killer != victim);
        boolean byOther = validKiller && killer != victim;
        return switch (damageEvent.getCause()) {
            case ENTITY_EXPLOSION -> "game.player-die-bomb-" + (validKiller ? "" : "2-") + suffix;
            case VOID -> byOther ? "game.player-die-knocked-void-" + suffix : "game.player-die-void-" + suffix;
            case ENTITY_ATTACK -> validKiller ? "game.player-die-attack-" + suffix : "game.player-die-unknown-" + suffix;
            case PROJECTILE -> validKiller ? "game.player-die-shoot-" + suffix : "game.player-die-unknown-" + suffix;
            case FALL -> byOther ? "game.player-die-knocked-fall-" + suffix : "game.player-die-void-" + suffix;
            default -> "game.player-die-unknown-" + suffix;
        };
    }

    @EventHandler
    public void respawn(PlayerRespawnEvent e){
        Player player = e.getPlayer();
        Arena arena = ghastWar.getJoinService().arenaOf(player);
        if (arena == null || !arena.isEnable() || !arena.isInGame(player)) {
            return;
        }
        if (!arena.isRunning()) {
            return;
        }

        // Spectators: respawn above the arena and stay in spectator mode (Rules 2.2)
        if (arena.isSpectator(player) || arena.getPlayerTeam(player) == null) {
            e.setRespawnLocation(arena.spectatorSpawn());
            player.setGameMode(GameMode.SPECTATOR);
            return;
        }
        Team team = arena.getPlayerTeam(player);
        Location spawn = arena.safeSpawn(team.getTeams());
        if (spawn == null || spawn.getWorld() == null) {
            return;
        }
        e.setRespawnLocation(spawn);
        // Respawn in spectator mode first (avoiding the death screen), then switch back to survival and teleport to spawn shortly after
        player.setGameMode(GameMode.SPECTATOR);

        // No further respawns once all ghasts are destroyed (Rules 13.2); if the team is eliminated while waiting to respawn, also switch to spectating
        if (!team.isCanRespawn() || arena.isEliminated(team)) {
            Text.title(player, ghastWar.getLanguage(player).getContent("game.cant-respawn-title"), ghastWar.getLanguage(player).getContent("game.cant-respawn-subtitle"));
            arena.enterSpectator(player);
            return;
        }

        Text.title(player, ghastWar.getLanguage(player).getContent("game.respawn-title"), ghastWar.getLanguage(player).getContent("game.respawn-subtitle"));
        final Player respawning = player;
        // The delayed teleport is registered in the arena's task scope: if the match has ended / the player has left / the world is closed, the player is no longer pulled back to the arena
        arena.getTasks().runTaskLater(() -> {
            if (!arena.isRunning() || !arena.isInGame(respawning) || !respawning.isOnline()
                    || !arena.isWorldOpen() || arena.isSpectator(respawning)) {
                return;
            }
            Team current = arena.getPlayerTeam(respawning);
            if (current == null || !current.isCanRespawn() || arena.isEliminated(current)) {
                arena.enterSpectator(respawning);
                return;
            }
            try {
                respawning.teleport(spawn);
            } catch (IllegalArgumentException ex) {
                // The world was unloaded before teleporting: ignore, the player will be sent back to the lobby by the arena's cleanup flow
                ghastWar.getLogger().warning("[HGW] Respawn teleport skipped for " + respawning.getName() + ": " + ex.getMessage());
                return;
            }
            respawning.setGameMode(GameMode.SURVIVAL);
            // Rules 13.1: resources dropped on death are not refunded; only basic equipment is restored here
            arena.giveEquipment(respawning, current, false);
            applyRespawnProtection(arena, respawning);
        }, 3 * 20);
    }

    /**
     * Respawn protection (Rules 13.2: invulnerable for several seconds after respawning).
     * <p>
     * Removing the protection uses an independent synchronous one-shot task rather than the arena task scope: if it were registered in the task scope,
     * the task would be cancelled together when the match ends during the protection period, leaving the player permanently invulnerable.
     */
    private void applyRespawnProtection(Arena arena, Player player) {
        long generation = protectionGeneration.merge(player.getUniqueId(), 1L, Long::sum);
        int seconds = Math.max(0, arena.getArenaConfig().getRespawnInvulnerabilitySeconds());
        if (seconds <= 0) {
            protectionGeneration.remove(player.getUniqueId());
            if (player.isOnline() && player.isValid()) {
                player.setInvulnerable(false);
            }
            return;
        }
        player.setInvulnerable(true);
        player.setNoDamageTicks(seconds * 20);
        Bukkit.getServer().getScheduler().runTaskLater(ghastWar, () -> {
            // On consecutive deaths, the old protection task must not end the new protection period early.
            if (!Long.valueOf(generation).equals(protectionGeneration.get(player.getUniqueId()))) {
                return;
            }
            protectionGeneration.remove(player.getUniqueId());
            if (player.isOnline() && player.isValid()) {
                player.setInvulnerable(false);
            }
        }, seconds * 20L);
    }

    @EventHandler
    public void move(PlayerMoveEvent e){
        Arena arena = ghastWar.arena(e.getPlayer().getWorld().getName());
        if (arena == null || !arena.isEnable() || arena.getStatus() != Arena.GameStatus.PLAYING) return;
        if (!arena.isInGame(e.getPlayer())) return;
        if (e.getPlayer().getLocation().getY() > -100) return;
        e.getPlayer().damage(100.0);
    }
}
