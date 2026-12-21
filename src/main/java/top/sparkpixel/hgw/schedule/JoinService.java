package top.sparkpixel.hgw.schedule;

import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.scheduler.BukkitRunnable;
import top.sparkpixel.hgw.HappyGhastWar;
import top.sparkpixel.hgw.arena.Arena;
import top.sparkpixel.hgw.game.party.Party;
import top.sparkpixel.hgw.util.Text;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Unified join/leave entry point. Commands, proxy commands, and automatic join-on-server-join all go through here to ensure:
 * <ul>
 *   <li>Waiting-world mode: assigned to a waiting world that prioritizes filling up ({@link WaitingRoomManager});</li>
 *   <li>Legacy mode: directly joins the arena waiting list, subject to the arena's capacity/enabled/config integrity checks;</li>
 *   <li>Party members follow their leader into the same waiting world.</li>
 * </ul>
 */
public final class JoinService {

    public enum Result { JOINED, ALREADY, FULL, UNAVAILABLE, IN_GAME, FAILED }

    private final HappyGhastWar plugin;

    public JoinService(HappyGhastWar plugin) {
        this.plugin = plugin;
    }

    /** The match the player is in (in any arena's player list) */
    public Arena arenaOf(Player player) {
        Arena byWorld = HappyGhastWar.getArenas().get(player.getWorld().getName());
        if (byWorld != null && byWorld.getPlayers().contains(player)) {
            return byWorld;
        }
        for (Arena arena : HappyGhastWar.getArenas().values()) {
            if (arena.getPlayers().contains(player)) {
                return arena;
            }
        }
        return null;
    }

    /** Automatic join: /hgw join without arguments, and automatic join on server join */
    public Result join(Player player) {
        if (!player.isOnline()) {
            return Result.FAILED;
        }
        if (plugin.isWaitingMode()) {
            return joinWaiting(player, null);
        }
        Arena best = pickBestArena();
        if (best == null) {
            Text.send(player, plugin.getLanguage(player).getContent("commands.noArenaAvailable"));
            return Result.UNAVAILABLE;
        }
        return joinLegacy(player, best);
    }

    /** Legacy mode: join a specific arena; in waiting-world mode equivalent to {@link #join} */
    public Result joinArena(Player player, String arenaName) {
        if (!player.isOnline()) {
            return Result.FAILED;
        }
        if (plugin.isWaitingMode()) {
            return joinWaiting(player, null);
        }
        Arena arena = HappyGhastWar.getArenas().get(arenaName);
        if (arena == null) {
            Text.send(player, plugin.getLanguage(player).getContent("commands.gameNotFound"));
            return Result.UNAVAILABLE;
        }
        return joinLegacy(player, arena);
    }

    private Result joinLegacy(Player player, Arena arena) {
        if (!arena.isEnable()) {
            Text.send(player, "<red>该游戏已禁用!");
            return Result.UNAVAILABLE;
        }
        if (!arena.getArenaConfig().getMissingSetup().isEmpty()) {
            Text.send(player, "<red>场地 [" + arena.getName() + "] 配置不完整，无法加入，缺少：");
            for (String item : arena.getArenaConfig().getMissingSetup()) {
                Text.send(player, "<gray> - " + item);
            }
            return Result.UNAVAILABLE;
        }
        if (arena.isInGame(player)) {
            Text.send(player, "<red>你已在此游戏中!");
            return Result.ALREADY;
        }
        return arena.addPlayer(player) ? Result.JOINED : Result.FAILED;
    }

    private Result joinWaiting(Player player, String preferredRoom) {
        WaitingRoomManager rooms = plugin.getWaitingRoomManager();
        if (!rooms.isEnabled()) {
            Text.send(player, plugin.getLanguage(player).getContent("commands.noArenaAvailable"));
            return Result.UNAVAILABLE;
        }
        if (rooms.recall(player)) {
            return Result.ALREADY;
        }
        if (arenaOf(player) != null) {
            Text.send(player, plugin.getLanguage(player).getContent("commands.gameAlreadyRunning"));
            return Result.IN_GAME;
        }
        String follow = preferredRoom;
        List<Player> group = new ArrayList<>();
        Party party = plugin.getPartyManager() == null ? null : plugin.getPartyManager().getParty(player);
        if (party != null && party.isLeader(player)) {
            for (Player member : party.getOnlineMembers()) {
                if (!group.contains(member)) {
                    group.add(member);
                }
            }
        } else {
            group.add(player);
            if (party != null && party.getLeader() != null) {
                String leaderRoom = rooms.getRoomName(party.getLeader());
                if (leaderRoom != null) {
                    follow = leaderRoom;
                }
            }
        }
        WaitingRoomManager.JoinOutcome outcome = rooms.joinGroup(group, follow);
        switch (outcome) {
            case JOINED:
                return Result.JOINED;
            case ALREADY:
                return Result.ALREADY;
            case FULL:
                for (Player member : group) {
                    Text.send(member, plugin.getLanguage(member).getContent("commands.serverFull"));
                }
                return Result.FULL;
            default:
                Text.send(player, plugin.getLanguage(player).getContent("commands.noArenaAvailable"));
                return Result.UNAVAILABLE;
        }
    }

    /** Legacy mode: pick the joinable arena with the most players (prioritize filling up) */
    private Arena pickBestArena() {
        return HappyGhastWar.getArenas().values().stream()
                .filter(Arena::isEnable)
                .filter(arena -> arena.status != Arena.GameStatus.PLAYING
                        && arena.status != Arena.GameStatus.ENDING
                        && arena.status != Arena.GameStatus.STARTING
                        && arena.status != Arena.GameStatus.PROCESSING
                        && arena.status != Arena.GameStatus.ERROR)
                .filter(arena -> arena.getArenaConfig().getMissingSetup().isEmpty())
                .filter(arena -> arena.getPlayers().size() < arena.getCapacity())
                .max(Comparator.comparingInt(a -> a.getPlayers().size()))
                .orElse(null);
    }

    /** Leave the current waiting world or match */
    public Result leave(Player player) {
        if (plugin.isWaitingMode()) {
            WaitingRoomManager rooms = plugin.getWaitingRoomManager();
            if (rooms.getRoom(player) != null) {
                rooms.leave(player);
                return Result.JOINED;
            }
            Arena arena = arenaOf(player);
            if (arena == null) {
                Text.send(player, plugin.getLanguage(player).getContent("commands.gameNotFound"));
                return Result.UNAVAILABLE;
            }
            arena.removePlayer(player);
            plugin.sendToLobby(player);
            return Result.JOINED;
        }
        Arena arena = HappyGhastWar.getArenas().get(player.getWorld().getName());
        if (arena == null) {
            arena = arenaOf(player);
        }
        if (arena == null) {
            Text.send(player, plugin.getLanguage(player).getContent("commands.gameNotFound"));
            return Result.UNAVAILABLE;
        }
        Party party = plugin.getPartyManager() == null ? null : plugin.getPartyManager().getParty(player);
        if (party != null && party.isLeader(player)) {
            for (Player member : party.getOnlineMembers()) {
                plugin.sendToLobby(member);
                arena.removePlayer(member);
            }
        } else {
            if (party != null && arena.getPlayers().contains(party.getLeader())) {
                Text.send(player, "<red>请等待队长 " + party.getLeader().getName() + " 先离开游戏!");
                return Result.FAILED;
            }
            plugin.sendToLobby(player);
            arena.removePlayer(player);
        }
        return Result.JOINED;
    }

    /** Player joins this server: automatically assign after one tick delay (in waiting-world mode with auto-join enabled) */
    public void handleServerJoin(Player player) {
        if (!plugin.isWaitingMode() || !plugin.getConfig().getBoolean("waiting.auto-join", true)) {
            return;
        }
        new BukkitRunnable() {
            @Override
            public void run() {
                Player online = Bukkit.getPlayer(player.getUniqueId());
                if (online == null || !online.isOnline() || plugin.getProxyPending().contains(online.getUniqueId())) {
                    return;
                }
                if (plugin.getWaitingRoomManager().getRoom(online) != null) {
                    plugin.getWaitingRoomManager().recall(online);
                    return;
                }
                if (arenaOf(online) != null) {
                    return;
                }
                join(online);
            }
        }.runTaskLater(plugin, 1L);
    }

    /**
     * Join sent by the proxy: executed after one tick delay (teleporting during PlayerJoinEvent is unreliable).
     * Sets the "proxy command pending" flag synchronously on entry so that automatic assignment triggered in the same tick ({@link #handleServerJoin}) cannot preempt it.
     */
    public void handleProxyJoin(Player player, String arenaName) {
        plugin.getProxyPending().add(player.getUniqueId());
        new BukkitRunnable() {
            @Override
            public void run() {
                try {
                    Player online = Bukkit.getPlayer(player.getUniqueId());
                    if (online == null || !online.isOnline()) {
                        return;
                    }
                    if (arenaName == null || arenaName.isBlank()) {
                        join(online);
                    } else {
                        joinArena(online, arenaName);
                    }
                } finally {
                    plugin.getProxyPending().remove(player.getUniqueId());
                }
            }
        }.runTaskLater(plugin, 1L);
    }
}
