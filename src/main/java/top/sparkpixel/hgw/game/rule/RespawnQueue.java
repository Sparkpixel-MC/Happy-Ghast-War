package top.sparkpixel.hgw.game.rule;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Queue;

/**
 * Respawn scheduling for resource blocks (rule §1 "gather map resources", §6.2 respawn speed, §4.2 "no new ore spawns").
 * <p>
 * Blocks are queued after being mined; when they fall due, the caller decides whether to actually place them back (e.g. still inside the circle and the original position is still air).
 * Advances in "seconds", driven by the match clock, so scheduling pauses along with the match. Pure logic.
 *
 * @param <K> position key
 */
public final class RespawnQueue<K> {

    private record Entry<E>(E key, int materialIndex) {
    }

    private final Map<Integer, Queue<Entry<K>>> schedule = new HashMap<>();
    private int cursor;
    private int pending;

    /**
     * @param delaySeconds seconds until due (minimum 1)
     */
    public void schedule(K key, int delaySeconds, int materialIndex) {
        int delay = Math.max(1, delaySeconds);
        schedule.computeIfAbsent(cursor + delay, tick -> new ArrayDeque<Entry<K>>()).add(new Entry(key, materialIndex));
        pending++;
    }

    /**
     * Advance one second and return the entries that become due this second; the caller then restores the block using {@link EntryResult#materialIndex()}.
     */
    public List<EntryResult<K>> tick() {
        cursor++;
        Queue<Entry<K>> due = schedule.remove(cursor);
        if (due == null || due.isEmpty()) {
            return List.of();
        }
        List<EntryResult<K>> result = new ArrayList<>(due.size());
        for (Entry<K> entry : due) {
            result.add(new EntryResult<>(entry.key, entry.materialIndex));
            pending--;
        }
        return result;
    }

    /** Due entry: key + data attached when the schedule was created (usually the index of the original block type) */
    public record EntryResult<K>(K key, int materialIndex) {
    }

    public int size() {
        return pending;
    }

    public void clear() {
        schedule.clear();
        pending = 0;
    }
}
