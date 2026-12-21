package top.sparkpixel.hgw.game.systems;

import org.bukkit.Location;
import org.bukkit.Material;
import top.sparkpixel.hgw.HappyGhastWar;
import top.sparkpixel.hgw.arena.Arena;
import top.sparkpixel.hgw.game.rule.RespawnQueue;
import top.sparkpixel.hgw.game.rule.ResourceTable;

import java.util.HashMap;
import java.util.Map;

/**
 * Respawn of resource blocks (Rules §1 "harvest map resources", §6.2 refresh rate, §4.2 "no new ore spawns", §3.4 "resource nodes outside the circle gradually expire").
 * <p>
 * After a resource is mined, the block disappears and queues for respawn by resource type; if the location is already outside the circle when due, it does not respawn (the resource node expires),
 * and if a player-placed block already occupies the location, it is skipped as well. Scheduling advances in seconds, driven by the arena timer, and pauses along with the match when paused.
 */
public final class ResourceRegen {

    private final HappyGhastWar plugin;
    private final Arena arena;
    private final RespawnQueue<Location> queue = new RespawnQueue<>();
    /** Position awaiting respawn → original block */
    private final Map<Location, Material> pending = new HashMap<>();
    /** Number of resource nodes that did not respawn because they fell outside the circle (for diagnostics) */
    private int expiredOutside;

    public ResourceRegen(HappyGhastWar plugin, Arena arena) {
        this.plugin = plugin;
        this.arena = arena;
    }

    public void start() {
        queue.clear();
        pending.clear();
        expiredOutside = 0;
    }

    public void stop() {
        queue.clear();
        pending.clear();
    }

    /** Resource block mined: the block disappears and a respawn is scheduled */
    public void mined(Location blockLocation, Material original) {
        Location key = blockLocation.toBlockLocation();
        pending.put(key, original);
        ResourceTable.Resource resource = plugin.ruleConfig().resources().ofBlock(original.name());
        queue.schedule(key, resource == null ? ResourceTable.RESPAWN_DEFAULT : resource.respawnSeconds(), 0);
    }

    /** Advance once per second: restore due resource nodes to their original positions */
    public void tick() {
        if (arena.getWorld() == null || queue.size() == 0) {
            return;
        }
        boolean respawnOutside = plugin.ruleConfig().isRespawnOutsideCircle();
        for (RespawnQueue.EntryResult<Location> entry : queue.tick()) {
            Location location = entry.key();
            Material original = pending.remove(location);
            if (original == null) {
                continue;
            }
            if (!respawnOutside && arena.isOutsideCircle(location)) {
                // Rule 4.2 / 3.4: resource nodes outside the circle no longer respawn
                expiredOutside++;
                continue;
            }
            if (!location.getBlock().isEmpty()) {
                // Location is occupied by a player: skip respawn this time
                continue;
            }
            // Do not trigger physics updates, to avoid chain-collapsing gravel / ore above
            location.getBlock().setType(original, false);
        }
    }

    public int pendingCount() {
        return pending.size();
    }

    public int expiredOutsideCount() {
        return expiredOutside;
    }
}
