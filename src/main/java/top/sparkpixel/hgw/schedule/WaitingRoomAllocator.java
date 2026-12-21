package top.sparkpixel.hgw.schedule;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Waiting world slot allocator (requirement P1). Pure logic; does not depend on Bukkit.
 * <p>
 * Rules:
 * <ol>
 *   <li>Prefer placing newcomers into a waiting world that already has players but is not full (the one with the most players first; ties go to the lowest index);</li>
 *   <li>When no candidate with players exists, use the empty room with the lowest index (loaded or loading);</li>
 *   <li>Only open a new room when all currently opened worlds are full; once the number of opened rooms reaches the limit, reject ({@link Allocation#FULL}).</li>
 * </ol>
 * Atomicity: a slot is recorded in {@code assigned} at the moment {@link #allocate} returns, regardless of whether the world's asynchronous loading has completed.
 * Therefore, when "multiple players join simultaneously at the instant all rooms are full", only one new room is opened; there is no over-allocation and no duplicate creation of a same-named world.
 * <p>
 * This class is not thread-safe: all calls must be completed on the main thread (the scheduling decision thread).
 */
public final class WaitingRoomAllocator {

    public enum RoomState { CLOSED, LOADING, OPEN, CLOSING }

    /** Slot ledger for a single waiting world */
    public static final class Room {
        private final String name;
        private final int capacity;
        private int assigned;
        private RoomState state = RoomState.CLOSED;

        Room(String name, int capacity) {
            this.name = name;
            this.capacity = Math.max(1, capacity);
        }

        public String name() {
            return name;
        }

        public int capacity() {
            return capacity;
        }

        public int assigned() {
            return assigned;
        }

        public RoomState state() {
            return state;
        }

        public int free() {
            return Math.max(0, capacity - assigned);
        }

        public boolean isFull() {
            return free() == 0;
        }

        public boolean isAccepting() {
            return state == RoomState.OPEN || state == RoomState.LOADING;
        }

        private void take(int seats) {
            assigned += seats;
        }

        private void giveBack(int seats) {
            assigned = Math.max(0, assigned - seats);
        }
    }

    /**
     * Result of one allocation.
     *
     * @param room    The allocated room; null when rejected
     * @param created Whether a waiting world was newly opened for this allocation
     */
    public record Allocation(Room room, boolean created) {
        public static final Allocation FULL = new Allocation(null, false);

        public boolean isFull() {
            return room == null;
        }
    }

    private final Map<String, Room> rooms = new LinkedHashMap<>();
    private final int maxRooms;

    /**
     * @param names    Waiting world names (in opening order)
     * @param capacity Capacity of each waiting world
     * @param maxRooms Maximum number of waiting worlds open at the same time (must not exceed the number of names)
     */
    public WaitingRoomAllocator(List<String> names, int capacity, int maxRooms) {
        Objects.requireNonNull(names, "names");
        for (String name : names) {
            rooms.put(name, new Room(name, capacity));
        }
        this.maxRooms = Math.max(0, Math.min(maxRooms, names.size()));
    }

    /** Allocate for a single player */
    public Allocation allocate() {
        return allocate(1);
    }

    /**
     * Atomically allocates seats slots for a group of players who must share a room (a party).
     * Returns {@link Allocation#FULL} if no room can hold the entire group at once; the party is never split.
     */
    public Allocation allocate(int seats) {
        int n = Math.max(1, seats);
        Room bestWithPlayers = null;
        Room bestEmpty = null;
        for (Room room : rooms.values()) {
            if (!room.isAccepting() || room.free() < n) {
                continue;
            }
            if (room.assigned() > 0) {
                if (bestWithPlayers == null || room.assigned() > bestWithPlayers.assigned()) {
                    bestWithPlayers = room;
                }
            } else if (bestEmpty == null) {
                bestEmpty = room;
            }
        }
        Room target = bestWithPlayers != null ? bestWithPlayers : bestEmpty;
        if (target != null) {
            target.take(n);
            return new Allocation(target, false);
        }
        // None of the opened rooms can fit the group: open a new one (only if the new room itself can hold the entire group)
        if (usedRooms() < maxRooms) {
            for (Room room : rooms.values()) {
                if (room.state() == RoomState.CLOSED && room.free() >= n) {
                    room.state = RoomState.LOADING;
                    room.take(n);
                    return new Allocation(target(room), true);
                }
            }
        }
        return Allocation.FULL;
    }

    /** Release seats slots (player leaves / room handed off to an official arena) */
    public void release(String roomName, int seats) {
        Room room = rooms.get(roomName);
        if (room != null) {
            room.giveBack(Math.max(1, seats));
        }
    }

    /**
     * Place a group of players into the **specified** room (used for "party members follow the leader"). The room must be accepting players and fit the entire group;
     * otherwise returns {@link Allocation#FULL} without falling back to another room.
     */
    public Allocation allocateIn(String roomName, int seats) {
        Room room = rooms.get(roomName);
        int n = Math.max(1, seats);
        if (room == null || !room.isAccepting() || room.free() < n) {
            return Allocation.FULL;
        }
        room.take(n);
        return new Allocation(room, false);
    }

    /** World loading complete */
    public void markOpen(String roomName) {
        Room room = rooms.get(roomName);
        if (room != null) {
            room.state = RoomState.OPEN;
        }
    }

    /** Loading of a newly opened room failed: roll back the slots and close it */
    public void markLoadFailed(String roomName) {
        Room room = rooms.get(roomName);
        if (room != null && room.state() == RoomState.LOADING) {
            room.assigned = 0;
            room.state = RoomState.CLOSED;
        }
    }

    /**
     * The room begins handing off to an official arena: stop accepting players but keep the allocated slots.
     * If the handoff fails, call {@link #markOpen(String)} to restore the open state.
     */
    public void markStarting(String roomName) {
        Room room = rooms.get(roomName);
        if (room != null && room.isAccepting()) {
            room.state = RoomState.CLOSING;
        }
    }

    /** Room begins closing; no new players are accepted while closing */
    public void markClosing(String roomName) {
        Room room = rooms.get(roomName);
        if (room != null) {
            room.assigned = 0;
            room.state = RoomState.CLOSING;
        }
    }

    /** Room has been closed */
    public void markClosed(String roomName) {
        Room room = rooms.get(roomName);
        if (room != null) {
            room.assigned = 0;
            room.state = RoomState.CLOSED;
        }
    }

    public Room room(String name) {
        return rooms.get(name);
    }

    public List<Room> rooms() {
        return new ArrayList<>(rooms.values());
    }

    /** Number of opened rooms (loading / open / closing) */
    public int usedRooms() {
        int n = 0;
        for (Room room : rooms.values()) {
            if (room.state() != RoomState.CLOSED) {
                n++;
            }
        }
        return n;
    }

    public int totalAssigned() {
        int n = 0;
        for (Room room : rooms.values()) {
            n += room.assigned();
        }
        return n;
    }

    public int capacity() {
        return maxRooms * rooms.values().stream().findFirst().map(Room::capacity).orElse(0);
    }

    private Room target(Room room) {
        return room;
    }
}
