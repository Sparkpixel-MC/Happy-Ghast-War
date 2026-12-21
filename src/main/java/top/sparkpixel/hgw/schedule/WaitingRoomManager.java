package top.sparkpixel.hgw.schedule;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import top.sparkpixel.hgw.HappyGhastWar;
import top.sparkpixel.hgw.arena.Arena;
import top.sparkpixel.hgw.lifecycle.TaskScope;
import top.sparkpixel.hgw.util.Text;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * Runtime management of waiting worlds (requirement P1).
 * <p>
 * Responsibilities: load/unload waiting worlds on demand, place players into rooms assigned by the allocator, drive the match-start countdown,
 * pick an idle official arena and hand off after the countdown ends, then unload empty waiting worlds.
 * Slot atomicity is guaranteed by {@link WaitingRoomAllocator}: allocation reserves immediately, independent of the world's asynchronous loading.
 * All methods are called on the main thread.
 */
public final class WaitingRoomManager {

    public enum JoinOutcome { JOINED, ALREADY, FULL, UNAVAILABLE }

    private final HappyGhastWar plugin;
    private final TaskScope tasks;
    private final Map<String, WaitingRoom> rooms = new LinkedHashMap<>();
    private final Map<UUID, String> playerRoom = new HashMap<>();

    private WaitingRoomAllocator allocator = new WaitingRoomAllocator(List.of(), 1, 0);
    private boolean enabled;
    private int capacity = 24;
    private String cloneSource = "";
    private Location spawnOverride;
    private int countdownSeconds = 30;
    private int fullCountdownSeconds = 5;
    private int unloadDelaySeconds = 20;
    private int roundRobin;

    public WaitingRoomManager(HappyGhastWar plugin) {
        this.plugin = plugin;
        this.tasks = new TaskScope(plugin);
    }

    // ------------------------------------------------------------------
    // Configuration
    // ------------------------------------------------------------------

    public void enable() {
        enabled = plugin.getConfig().getBoolean("waiting.enabled", false);
        if (!enabled) {
            return;
        }
        int configuredCapacity = Math.max(2, plugin.getConfig().getInt("waiting.capacity", 24));
        capacity = configuredCapacity;
        int maxRooms = Math.max(1, plugin.getConfig().getInt("waiting.max-rooms", 3));
        List<String> names = new ArrayList<>(plugin.getConfig().getStringList("waiting.rooms"));
        if (names.isEmpty()) {
            String prefix = plugin.getConfig().getString("waiting.room-prefix", "waiting_room_");
            int predefined = Math.max(plugin.getConfig().getInt("waiting.predefined-rooms", 3), maxRooms);
            for (int i = 1; i <= predefined; i++) {
                names.add(prefix + String.format(Locale.ROOT, "%02d", i));
            }
        }
        cloneSource = plugin.getConfig().getString("waiting.clone-source", "");
        List<String> usable = new ArrayList<>();
        for (String name : names) {
            if (plugin.lifecycle().templateExists(name)
                    || (!cloneSource.isBlank() && plugin.lifecycle().templateExists(cloneSource))) {
                usable.add(name);
            } else {
                plugin.getLogger().warning("Waiting room '" + name + "' skipped: no template '" + name
                        + ".slime' and no clone-source template. Check waiting.rooms / waiting.clone-source.");
            }
        }
        allocator = new WaitingRoomAllocator(usable, configuredCapacity, maxRooms);
        countdownSeconds = Math.max(3, plugin.getConfig().getInt("waiting.countdown-seconds", 30));
        fullCountdownSeconds = Math.max(3, plugin.getConfig().getInt("waiting.full-countdown-seconds", 5));
        unloadDelaySeconds = Math.max(0, plugin.getConfig().getInt("waiting.unload-delay-seconds", 20));
        spawnOverride = parseLocation(plugin.getConfig().getString("waiting.spawn", ""));
        tasks.reopen();
        tasks.runTaskTimer(this::tick, 20L, 20L);
        plugin.getLogger().info("Waiting rooms enabled: " + usable + " (capacity " + configuredCapacity + " each, max "
                + maxRooms + ", min players " + plugin.getConfig().getInt("waiting.min-players", 4) + ")");
    }

    private static Location parseLocation(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String[] parts = raw.split(",");
        if (parts.length < 3) {
            return null;
        }
        try {
            return new Location(null,
                    Double.parseDouble(parts[0].trim()), Double.parseDouble(parts[1].trim()),
                    Double.parseDouble(parts[2].trim()),
                    parts.length > 3 ? (float) Double.parseDouble(parts[3].trim()) : 0f,
                    parts.length > 4 ? (float) Double.parseDouble(parts[4].trim()) : 0f);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    public boolean isEnabled() {
        return enabled;
    }

    public int getCapacity() {
        return capacity;
    }

    public int getMinPlayers() {
        return Math.max(2, plugin.getConfig().getInt("waiting.min-players", 4));
    }

    // ------------------------------------------------------------------
    // Queries
    // ------------------------------------------------------------------

    public WaitingRoom getRoom(Player player) {
        String name = playerRoom.get(player.getUniqueId());
        return name == null ? null : rooms.get(name);
    }

    public String getRoomName(Player player) {
        return playerRoom.get(player.getUniqueId());
    }

    public boolean isWaitingWorld(String worldName) {
        return worldName != null && rooms.containsKey(worldName);
    }

    public int getWaitingPlayerCount() {
        int n = 0;
        for (WaitingRoom room : rooms.values()) {
            n += room.members.size();
        }
        return n;
    }

    public int getOpenRoomCount() {
        return rooms.size();
    }

    public List<WaitingRoomAllocator.Room> allocatorRooms() {
        return allocator.rooms();
    }

    /** For doctor: snapshot of room → world → loading phase */
    public Map<String, String> describeRooms() {
        Map<String, String> out = new LinkedHashMap<>();
        for (WaitingRoom room : rooms.values()) {
            out.put(room.name, "members=" + room.members.size()
                    + (room.loaded ? ",open" : room.loading ? ",loading" : ",closed")
                    + (room.starting ? ",starting" : ""));
        }
        return out;
    }

    /** Task registry (for doctor) */
    public TaskScope getTasks() {
        return tasks;
    }

    // ------------------------------------------------------------------
    // Join / Leave
    // ------------------------------------------------------------------

    /**
     * Place a group of players into a waiting world.
     *
     * @param group         Players who must share a room (party)
     * @param preferredRoom Specific room name (following the party leader); when null, allocate using "prefer filling rooms that already have players"
     */
    public JoinOutcome joinGroup(List<Player> group, String preferredRoom) {
        if (!enabled) {
            return JoinOutcome.UNAVAILABLE;
        }
        List<Player> newcomers = new ArrayList<>();
        for (Player player : group) {
            if (player != null && player.isOnline() && !playerRoom.containsKey(player.getUniqueId())) {
                newcomers.add(player);
            }
        }
        if (newcomers.isEmpty()) {
            return JoinOutcome.ALREADY;
        }
        WaitingRoomAllocator.Allocation allocation = preferredRoom != null
                ? allocator.allocateIn(preferredRoom, newcomers.size())
                : allocator.allocate(newcomers.size());
        if (allocation.isFull()) {
            return JoinOutcome.FULL;
        }
        String roomName = allocation.room().name();
        WaitingRoom existing = rooms.get(roomName);
        if (existing != null && existing.starting) {
            // Defensive: the allocator already stopped accepting players via markStarting; if some path still hits a room being handed off, roll back the slots.
            allocator.release(roomName, newcomers.size());
            return JoinOutcome.FULL;
        }
        WaitingRoom room = rooms.computeIfAbsent(roomName,
                n -> new WaitingRoom(n, !plugin.lifecycle().templateExists(n)));
        for (Player player : newcomers) {
            playerRoom.put(player.getUniqueId(), roomName);
            room.members.add(player.getUniqueId());
            player.getInventory().clear();
        }
        if (room.loaded) {
            bringIn(room);
        } else {
            for (Player player : newcomers) {
                Text.send(player, plugin.getLanguage(player).getContent("commands.waiting-loading"));
            }
            ensureLoaded(room);
        }
        return JoinOutcome.JOINED;
    }

    private void ensureLoaded(WaitingRoom room) {
        if (room.loaded || room.loading) {
            return;
        }
        room.loading = true;
        java.util.concurrent.CompletableFuture<World> future = room.cloned
                ? plugin.lifecycle().openClone(cloneSource, room.name)
                : plugin.lifecycle().open(room.name);
        final String roomName = room.name;
        future.whenComplete((world, error) -> {
            WaitingRoom current = rooms.get(roomName);
            if (current == null) {
                // The room was closed during loading
                if (world != null) {
                    plugin.lifecycle().close(roomName, null);
                }
                return;
            }
            current.loading = false;
            if (world == null) {
                plugin.getLogger().severe("Waiting room " + roomName + " failed to load: " + error);
                disband(current, "commands.waiting-load-failed");
                return;
            }
            current.loaded = true;
            allocator.markOpen(roomName);
            bringIn(current);
        });
    }

    /** Teleport all online members in the room into the waiting world and give them the leave item */
    private void bringIn(WaitingRoom room) {
        Location spawn = spawnOf(room);
        WaitingRoomAllocator.Room handle = allocator.room(room.name);
        for (UUID id : new ArrayList<>(room.members)) {
            Player player = Bukkit.getPlayer(id);
            if (player == null || !player.isOnline()) {
                continue;
            }
            if (player.getWorld() == null || !player.getWorld().getName().equals(room.name)) {
                player.teleport(spawn);
            }
            giveLeaveBed(player);
            Text.send(player, plugin.getLanguage(player).getContent("commands.waiting-joined")
                    .replace("{room}", room.name)
                    .replace("{count}", String.valueOf(handle == null ? room.members.size() : handle.assigned()))
                    .replace("{max}", String.valueOf(handle == null ? getCapacity() : handle.capacity())));
        }
    }

    private Location spawnOf(WaitingRoom room) {
        World world = Bukkit.getWorld(room.name);
        if (world == null) {
            return plugin.getLobby();
        }
        if (spawnOverride != null) {
            Location copy = spawnOverride.clone();
            copy.setWorld(world);
            return copy;
        }
        return world.getSpawnLocation();
    }

    /** Player is already in the room (e.g. a duplicate join): teleport them to the room spawn again */
    public boolean recall(Player player) {
        WaitingRoom room = getRoom(player);
        if (room == null || !room.loaded) {
            return false;
        }
        bringIn(room);
        return true;
    }

    private void giveLeaveBed(Player player) {
        ItemStack bed = new ItemStack(Material.RED_BED);
        org.bukkit.inventory.meta.ItemMeta meta = bed.getItemMeta();
        meta.displayName(Text.mm(plugin.getLanguage(player).getContent("item.lobby-bed-name")));
        meta.lore(plugin.getLanguage(player).getTranslatedList("item.lobby-bed-lore").stream()
                .map(Text::mm).collect(java.util.stream.Collectors.toList()));
        bed.setItemMeta(meta);
        player.getInventory().setItem(0, bed);
    }

    /** Player voluntarily leaves the waiting world */
    public void leave(Player player) {
        WaitingRoom room = getRoom(player);
        if (room == null) {
            return;
        }
        removeFromRoom(player, room);
        Text.send(player, plugin.getLanguage(player).getContent("commands.waiting-left"));
        player.getInventory().clear();
        plugin.sendToLobby(player);
    }

    /** Player disconnected */
    public void handleQuit(Player player) {
        WaitingRoom room = getRoom(player);
        if (room != null) {
            removeFromRoom(player, room);
        }
    }

    /** Player was teleported out of the waiting world by an external force (not a match-start handoff) */
    public void handleWorldExit(Player player) {
        WaitingRoom room = getRoom(player);
        if (room != null && !room.starting) {
            removeFromRoom(player, room);
        }
    }

    private void removeFromRoom(Player player, WaitingRoom room) {
        if (playerRoom.remove(player.getUniqueId()) != null) {
            room.members.remove(player.getUniqueId());
            allocator.release(room.name, 1);
        }
        if (room.members.isEmpty()) {
            room.emptySince = System.currentTimeMillis();
        }
    }

    /** Room is unavailable: send all members away and close it */
    private void disband(WaitingRoom room, String messageKey) {
        for (UUID id : new ArrayList<>(room.members)) {
            Player player = Bukkit.getPlayer(id);
            if (player != null && player.isOnline()) {
                Text.send(player, plugin.getLanguage(player).getContent(messageKey));
                player.getInventory().clear();
                plugin.sendToLobby(player);
            }
            playerRoom.remove(id);
        }
        room.members.clear();
        // When disbanding/reloading, any loaded waiting world must be unloaded, so the room object is not removed while the world stays in memory.
        if (plugin.lifecycle() != null) {
            plugin.lifecycle().close(room.name, null);
        }
        allocator.markClosed(room.name);
        rooms.remove(room.name);
    }

    // ------------------------------------------------------------------
    // Per-second scheduling
    // ------------------------------------------------------------------

    void tick() {
        if (!enabled) {
            return;
        }
        long now = System.currentTimeMillis();
        int minPlayers = getMinPlayers();
        int capacity = getCapacity();
        for (WaitingRoom room : new ArrayList<>(rooms.values())) {
            // Clean up offline members
            for (UUID id : new ArrayList<>(room.members)) {
                Player player = Bukkit.getPlayer(id);
                if (player == null || !player.isOnline()) {
                    room.members.remove(id);
                    playerRoom.remove(id);
                    allocator.release(room.name, 1);
                }
            }
            if (!room.loaded) {
                continue;
            }
            if (room.members.isEmpty()) {
                if (room.emptySince == 0) {
                    room.emptySince = now;
                } else if (now - room.emptySince >= unloadDelaySeconds * 1000L) {
                    unload(room);
                }
                continue;
            }
            room.emptySince = 0;
            if (room.starting) {
                continue;
            }
            int size = room.members.size();
            if (size >= capacity) {
                if (room.countdown < 0 || room.countdown > fullCountdownSeconds) {
                    room.countdown = fullCountdownSeconds;
                    announce(room, "commands.waiting-countdown", fullCountdownSeconds);
                }
            } else if (size >= minPlayers) {
                if (room.countdown < 0) {
                    room.countdown = countdownSeconds;
                    announce(room, "commands.waiting-countdown", countdownSeconds);
                }
            } else {
                if (room.countdown >= 0) {
                    room.countdown = -1;
                    announce(room, "commands.waiting-cancelled", 0);
                }
                continue;
            }
            if (room.countdown > 0) {
                room.countdown--;
                if (room.countdown <= 5 && room.countdown >= 1 && room.lastCountdownShown != room.countdown) {
                    room.lastCountdownShown = room.countdown;
                    for (UUID id : room.members) {
                        Player player = Bukkit.getPlayer(id);
                        if (player != null) {
                            Text.title(player, plugin.getLanguage(player)
                                    .getContent("game.arena-start-countdown-subtitle-" + room.countdown), "");
                        }
                    }
                }
            }
            if (room.countdown == 0) {
                // Keep at 0 while no arena is free, retrying every second until an arena becomes available
                tryStart(room, now);
            }
        }
    }

    private void announce(WaitingRoom room, String key, int seconds) {
        for (UUID id : room.members) {
            Player player = Bukkit.getPlayer(id);
            if (player != null) {
                Text.send(player, plugin.getLanguage(player).getContent(key).replace("{time}", String.valueOf(seconds)));
            }
        }
    }

    /** Countdown reached zero: pick an idle official arena and hand off */
    private void tryStart(WaitingRoom room, long now) {
        List<Player> members = new ArrayList<>();
        for (UUID id : room.members) {
            Player player = Bukkit.getPlayer(id);
            if (player != null && player.isOnline()) {
                members.add(player);
            }
        }
        Arena arena = pickArena(members.size());
        if (arena == null) {
            room.countdown = 0;
            if (now - room.lastNoArenaNotice >= 5000L) {
                room.lastNoArenaNotice = now;
                announce(room, "commands.no-arena-free", 0);
            }
            return;
        }
        room.starting = true;
        final String roomName = room.name;
        // Stop accepting players immediately during handoff, so new players are not allocated to a waiting room about to close.
        allocator.markStarting(roomName);
        arena.beginGame(members).whenComplete((ok, error) -> {
            WaitingRoom current = rooms.get(roomName);
            if (current == null) {
                return;
            }
            if (Boolean.TRUE.equals(ok)) {
                for (Player player : members) {
                    playerRoom.remove(player.getUniqueId());
                }
                current.members.clear();
                allocator.markClosing(roomName);
                allocator.markClosed(roomName);
                rooms.remove(roomName);
                plugin.lifecycle().close(roomName, null);
            } else {
                current.starting = false;
                allocator.markOpen(roomName);
                current.countdown = countdownSeconds;
                announce(current, "commands.start-failed", 0);
            }
        });
    }

    private Arena pickArena(int players) {
        List<Arena> candidates = new ArrayList<>();
        for (Arena arena : HappyGhastWar.getArenas().values()) {
            if (arena.isIdleForNewGame() && arena.getArenaConfig().getMissingSetup().isEmpty()
                    && arena.getCapacity() >= players) {
                candidates.add(arena);
            }
        }
        if (candidates.isEmpty()) {
            return null;
        }
        roundRobin = (roundRobin + 1) % candidates.size();
        return candidates.get(roundRobin);
    }

    private void unload(WaitingRoom room) {
        String name = room.name;
        allocator.markClosing(name);
        boolean ok = plugin.lifecycle().close(name, null);
        if (ok) {
            allocator.markClosed(name);
            rooms.remove(name);
        } else {
            // Unload failed: keep the room and restore it to the accepting state, retrying next cycle, to avoid being stuck in CLOSING forever.
            plugin.getLogger().warning("Waiting room " + name + " could not be unloaded; will retry.");
            allocator.markOpen(name);
            room.emptySince = System.currentTimeMillis();
        }
    }

    /** Plugin disable: close all waiting worlds (do not teleport players; the server is about to stop) */
    public void shutdown() {
        tasks.close();
        for (WaitingRoom room : new ArrayList<>(rooms.values())) {
            allocator.markClosing(room.name);
            plugin.lifecycle().close(room.name, null);
            allocator.markClosed(room.name);
        }
        rooms.clear();
        playerRoom.clear();
        enabled = false;
    }

    /** Config reload: send away all waiting players and close the rooms */
    public void reload() {
        if (!enabled) {
            enable();
            return;
        }
        tasks.close();
        for (WaitingRoom room : new ArrayList<>(rooms.values())) {
            disband(room, "commands.waiting-reloaded");
        }
        rooms.clear();
        playerRoom.clear();
        enable();
    }
}
