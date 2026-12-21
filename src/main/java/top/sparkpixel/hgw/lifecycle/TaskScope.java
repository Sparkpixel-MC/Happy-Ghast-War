package top.sparkpixel.hgw.lifecycle;

import org.bukkit.Bukkit;
import org.bukkit.plugin.Plugin;
import org.bukkit.scheduler.BukkitTask;

import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * A task registry per arena/waiting world.
 * <p>
 * All periodic/delayed tasks created during a match are registered through this class, and cancelled together by {@link #close()} when the match ends or the world is closed,
 * avoiding "old tasks still running within the 15-second settlement" and "callbacks still operating on the world after it is unloaded" (Audit H-21/H-24).
 * After a task is cancelled, the main thread may still execute the last queued callback, so callbacks should validate the arena state themselves.
 * <p>
 * All methods must be called on the main thread.
 */
public final class TaskScope {

    private final Plugin plugin;
    private final Set<BukkitTask> tasks = new HashSet<>();
    private final AtomicInteger counter = new AtomicInteger();
    private boolean closed;

    public TaskScope(Plugin plugin) {
        this.plugin = plugin;
    }

    /** Whether it is closed (after closing, no new tasks are accepted and passed-in tasks are cancelled immediately) */
    public synchronized boolean isClosed() {
        return closed;
    }

    /** Reopens registration (called when a new match starts) */
    public synchronized void reopen() {
        closed = false;
    }

    /** Registers a task created by the caller itself (e.g. the return value of BukkitRunnable.runTaskTimer) */
    public synchronized void adopt(BukkitTask task) {
        if (task == null) {
            return;
        }
        if (closed) {
            cancelQuietly(task);
            return;
        }
        purge();
        tasks.add(task);
    }

    /** Cancels a single task and removes it from the registry; null-safe */
    public synchronized void cancel(BukkitTask task) {
        if (task == null) {
            return;
        }
        tasks.remove(task);
        cancelQuietly(task);
    }

    /** Cancels all registered tasks and returns the number cancelled */
    public synchronized int cancelAll() {
        purge();
        int n = tasks.size();
        for (BukkitTask task : tasks) {
            cancelQuietly(task);
        }
        tasks.clear();
        return n;
    }

    /** Closes the registry and cancels all tasks */
    public synchronized void close() {
        closed = true;
        cancelAll();
    }

    /** Number of registered tasks still alive (reported by doctor) */
    public synchronized int activeCount() {
        purge();
        return tasks.size();
    }

    /** Cumulative task sequence number created by this registry (for diagnostics only) */
    public int sequence() {
        return counter.incrementAndGet();
    }

    /** Runs once on the main thread after delayTicks; delayTicks &lt;= 0 means the next tick */
    public BukkitTask runTaskLater(Runnable runnable, long delayTicks) {
        counter.incrementAndGet();
        final BukkitTask[] holder = new BukkitTask[1];
        BukkitTask task = Bukkit.getScheduler().runTaskLater(plugin, () -> {
            try {
                runnable.run();
            } finally {
                forget(holder[0]);
            }
        }, Math.max(1L, delayTicks));
        holder[0] = task;
        adopt(task);
        return task;
    }

    /** Periodic task (main thread) */
    public BukkitTask runTaskTimer(Runnable runnable, long delayTicks, long periodTicks) {
        counter.incrementAndGet();
        BukkitTask task = Bukkit.getScheduler().runTaskTimer(plugin, runnable, Math.max(1L, delayTicks), Math.max(1L, periodTicks));
        adopt(task);
        return task;
    }

    private synchronized void forget(BukkitTask task) {
        if (task != null) {
            tasks.remove(task);
        }
    }

    private void purge() {
        tasks.removeIf(BukkitTask::isCancelled);
    }

    private void cancelQuietly(BukkitTask task) {
        try {
            task.cancel();
        } catch (IllegalStateException ignored) {
            // The task has not been scheduled yet
        }
    }
}
