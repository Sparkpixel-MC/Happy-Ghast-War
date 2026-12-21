package top.sparkpixel.hgw.schedule;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Runtime state of one waiting world (the slot ledger lives in {@link WaitingRoomAllocator.Room}).
 * Read and written on the main thread only.
 */
final class WaitingRoom {

    final String name;
    /** true = cloned in memory from a single template; false = opened directly from a template with the same name */
    final boolean cloned;
    final List<UUID> members = new ArrayList<>();

    boolean loaded;
    boolean loading;
    /** This room's countdown (-1 = not counting down) */
    int countdown = -1;
    /** Currently handing off to the real arena */
    boolean starting;
    /** Time when the room became empty (0 = not empty) */
    long emptySince;
    int lastCountdownShown = -1;
    long lastNoArenaNotice;

    WaitingRoom(String name, boolean cloned) {
        this.name = name;
        this.cloned = cloned;
    }
}
