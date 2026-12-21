package top.sparkpixel.hgw.game.replay;

import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Recorder for a single match (main thread only). Samples all players' and ghasts' positions, facing, state, and held items at fixed intervals,
 * and records swing / hurt / damage dealt / death events; when the match ends, {@link ReplayService} encodes and writes it to disk.
 * <p>
 * This class only translates Bukkit objects into {@link ReplayCodec} plain data and makes no decisions.
 */
public final class ReplayRecorder {

    private final ReplayCodec.Encoder encoder = new ReplayCodec.Encoder();
    private final Map<UUID, Integer> players = new HashMap<>();
    private final Map<UUID, Integer> ghasts = new HashMap<>();
    private final int sampleIntervalTicks;
    private int ticks;
    /** Set after recording ends: no further sample writes are allowed while the replay IO thread encodes it */
    private volatile boolean finished;

    public ReplayRecorder(int sampleIntervalTicks) {
        this.sampleIntervalTicks = Math.max(1, sampleIntervalTicks);
    }

    /** Registers a player; repeated registration returns the existing index */
    public int player(Player player, String team) {
        return players.computeIfAbsent(player.getUniqueId(),
                id -> encoder.entity(ReplayCodec.PLAYER, id, player.getName(), team));
    }

    /** Registers a ghast */
    public int ghast(Entity entity, String name, String team) {
        return ghasts.computeIfAbsent(entity.getUniqueId(),
                id -> encoder.entity(ReplayCodec.GHAST, null, name, team));
    }

    public boolean hasPlayer(Player player) {
        return players.containsKey(player.getUniqueId());
    }

    public int entityCount() {
        return encoder.entityCount();
    }

    /** Called once per game tick; records a frame when the sample interval is reached */
    public void tick() {
        if (finished) {
            return;
        }
        if (ticks % sampleIntervalTicks == 0) {
            sample();
        }
        ticks++;
    }

    private void sample() {
        ReplayCodec.Pose[] poses = new ReplayCodec.Pose[encoder.entityCount()];
        for (Map.Entry<UUID, Integer> entry : players.entrySet()) {
            Player player = Bukkit.getPlayer(entry.getKey());
            if (player == null || !player.isOnline() || player.isDead() || player.getGameMode() == GameMode.SPECTATOR) {
                continue;
            }
            Location location = player.getLocation();
            int flags = 0;
            if (player.getPose() == org.bukkit.entity.Pose.SNEAKING) {
                flags |= ReplayCodec.SNEAKING;
            }
            if (player.isSprinting()) {
                flags |= ReplayCodec.SPRINTING;
            }
            if (player.getPose() == org.bukkit.entity.Pose.FALL_FLYING) {
                flags |= ReplayCodec.GLIDING;
            }
            if (player.getPose() == org.bukkit.entity.Pose.SWIMMING) {
                flags |= ReplayCodec.SWIMMING;
            }
            if (((org.bukkit.entity.Entity) player).isOnGround()) {
                flags |= ReplayCodec.ON_GROUND;
            }
            poses[entry.getValue()] = new ReplayCodec.Pose(flags, location.getX(), location.getY(), location.getZ(),
                    location.getYaw(), location.getPitch(), itemName(player.getInventory().getItemInMainHand()));
        }
        for (Map.Entry<UUID, Integer> entry : ghasts.entrySet()) {
            Entity entity = Bukkit.getEntity(entry.getKey());
            if (entity == null || !entity.isValid() || entity.isDead()) {
                continue;
            }
            Location location = entity.getLocation();
            poses[entry.getValue()] = new ReplayCodec.Pose(0, location.getX(), location.getY(), location.getZ(),
                    location.getYaw(), 0f, null);
        }
        // Entities not assigned a pose are absent in this frame
        encoder.frame(poses);
    }

    private static String itemName(ItemStack item) {
        return item == null || item.getType().isAir() ? null : item.getType().name();
    }

    /** Player swings arm (forwarded from event) */
    public void swing(Player player) {
        Integer index = players.get(player.getUniqueId());
        if (index != null) {
            encoder.event(ticks, ReplayCodec.SWING, index, 0);
        }
    }

    /** A registered entity takes damage; damage is stored rounded in units of 0.1 */
    public void hurt(Entity entity, double amount) {
        Integer index = indexOf(entity.getUniqueId());
        if (index != null) {
            encoder.event(ticks, ReplayCodec.HURT, index, scaled(amount));
        }
    }

    /** The attacker dealt damage to the victim */
    public void damage(Entity attacker, Entity victim, double amount) {
        if (attacker instanceof Player player) {
            Integer from = players.get(player.getUniqueId());
            if (from != null) {
                encoder.event(ticks, ReplayCodec.DAMAGE_DEALT, from, scaled(amount));
            }
        }
        hurt(victim, amount);
    }

    /** A registered entity dies */
    public void death(Entity entity) {
        Integer index = indexOf(entity.getUniqueId());
        if (index != null) {
            encoder.event(ticks, ReplayCodec.DEATH, index, 0);
        }
    }

    private static int scaled(double amount) {
        return (int) Math.round(Math.max(0, Math.min(Integer.MAX_VALUE / 10.0, amount)) * 10);
    }

    private Integer indexOf(UUID entity) {
        Integer index = players.get(entity);
        return index != null ? index : ghasts.get(entity);
    }

    public int sampleCount() {
        return encoder.frameCount();
    }

    /**
     * Ends recording and encodes.
     *
     * @return Replay file contents; returns null if there are no samples
     */
    public byte[] finish(String gameId, String arena, String world, String server, long startTs) {
        finished = true;
        if (encoder.frameCount() == 0) {
            return null;
        }
        return encoder.encode(gameId, arena, world, server, startTs, sampleIntervalTicks);
    }

    /** For diagnostics: current number of recorded sample frames */
    public int frameCount() {
        return encoder.frameCount();
    }

    /** For diagnostics: current number of recorded events */
    public int eventCount() {
        return encoder.eventCount();
    }
}
