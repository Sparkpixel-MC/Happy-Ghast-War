package top.sparkpixel.hgw.game.upgrade;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import top.sparkpixel.hgw.util.SoundUtil;
import top.sparkpixel.hgw.util.Text;
import org.bukkit.block.Block;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.BoundingBox;
import org.bukkit.util.Vector;
import top.sparkpixel.hgw.lifecycle.TaskScope;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/*
 * Furnace smelting feature:
 * Hold an iron ingot in the main hand + a copper ingot in the off hand + look at a furnace (a block or the furnace BlockDisplay above the HappyGhast)
 * After continuing for requiredTicks, consumes iron + copper and produces one netherite ingot.
 *
 * Lifecycle: the polling task only runs while a game is in progress and is registered in the arena's TaskScope (Arena calls startChecking / stopChecking);
 * when the game ends it is cancelled uniformly by the task scope, so it does not spin every tick on an idle arena.
 */
public class AlloyMaker {
    private final JavaPlugin plugin;
    private final List<Player> playersToCheck;
    private final Map<UUID, Integer> progressMap = new HashMap<>();
    private final Map<UUID, Object> targetMap = new HashMap<>(); // Stores the target object (Block or Entity)
    private final Map<UUID, Location> targetLocationMap = new HashMap<>();
    private final int requiredTicks = 100;
    private int taskId = -1;
    private BukkitTask ownTask;
    private TaskScope scope;
    private double blockDisplayCheckDistance = 5.0; // BlockDisplay check distance

    public AlloyMaker(JavaPlugin plugin, List<Player> playersToCheck) {
        this.plugin = plugin;
        this.playersToCheck = new ArrayList<>(playersToCheck);
    }

    /** Register the polling task with the given task scope (called by the arena; the task is cancelled automatically when the scope closes) */
    public void setScope(TaskScope scope) {
        this.scope = scope;
    }

    public void setBlockDisplayCheckDistance(double distance) {
        this.blockDisplayCheckDistance = distance;
    }

    public double getBlockDisplayCheckDistance() {
        return blockDisplayCheckDistance;
    }

    /** Diagnostics: whether the polling task is actually still running */
    public boolean isChecking() {
        return taskId != -1 && (ownTask == null || !ownTask.isCancelled());
    }

    /** Diagnostics: number of cached entries for offline players (a value > 0 indicates a leak) */
    public int offlineTrackedCount() {
        int n = 0;
        for (UUID id : progressMap.keySet()) {
            if (Bukkit.getPlayer(id) == null) {
                n++;
            }
        }
        for (Player player : playersToCheck) {
            if (player == null || !player.isOnline()) {
                n++;
            }
        }
        return n;
    }

    /**
     * Look-detection interval (ticks). Running raycasts and nearby-entity sorting every frame is unnecessary (audit H-25); by default it checks every 10 ticks,
     * and progress is accumulated by the interval so the total smelting duration stays the same.
     */
    private int checkIntervalTicks() {
        int interval = plugin.getConfig().getInt("alloy.check-interval-ticks", 10);
        return Math.max(1, Math.min(20, interval));
    }

    public void startChecking() {
        if (isChecking()) {
            return;
        }

        Runnable tick = this::checkAllPlayers;
        BukkitTask task;
        try {
            long interval = checkIntervalTicks();
            task = scope != null ? scope.runTaskTimer(tick, interval, interval)
                    : Bukkit.getScheduler().runTaskTimer(plugin, tick, 0L, interval);
        } catch (IllegalStateException e) {
            // Scheduler rejected the task (plugin is disabling)
            return;
        }
        if (task == null || task.isCancelled()) {
            return; // Task scope is closed: do not start now; it will be started again on the next game start
        }
        ownTask = task;
        taskId = task.getTaskId();
    }

    public void stopChecking() {
        if (ownTask != null) {
            if (scope != null) {
                scope.cancel(ownTask);
            } else {
                ownTask.cancel();
            }
            ownTask = null;
        } else if (taskId != -1) {
            Bukkit.getScheduler().cancelTask(taskId);
        }
        taskId = -1;
        playersToCheck.clear();
        progressMap.clear();
        targetMap.clear();
        targetLocationMap.clear();
    }

    public void addPlayer(Player player) {
        if (!playersToCheck.contains(player)) {
            playersToCheck.add(player);
        }
    }

    public void removePlayer(Player player) {
        if (playersToCheck.remove(player)) {
            progressMap.remove(player.getUniqueId());
            targetMap.remove(player.getUniqueId());
            targetLocationMap.remove(player.getUniqueId());
        }
    }

    public List<Player> getPlayersToCheck() {
        return new ArrayList<>(playersToCheck);
    }

    public int getPlayerProgress(Player player) {
        return progressMap.getOrDefault(player.getUniqueId(), 0);
    }

    private void checkAllPlayers() {
        List<Player> playersCopy = new ArrayList<>(playersToCheck);

        for (Player player : playersCopy) {
            if (!player.isOnline()) {
                // Player is offline: remove them and clean up data
                removePlayer(player);
                continue;
            }

            checkPlayer(player);
        }
    }

    /** Look-detection result */
    private record LookResult(boolean valid, Object target, Location location) {
    }

    private LookResult isLookingAtValidTarget(Player player) {
        Location eyeLocation = player.getEyeLocation();
        Vector direction = eyeLocation.getDirection();

        // Check blocks
        Block targetBlock = player.getTargetBlockExact(5); // Within 5 blocks
        if (targetBlock != null && isFurnaceBlock(targetBlock)) {
            return new LookResult(true, targetBlock, targetBlock.getLocation());
        }

        // Check BlockDisplay entities
        List<Entity> nearbyEntities = player.getNearbyEntities(
                blockDisplayCheckDistance,
                blockDisplayCheckDistance,
                blockDisplayCheckDistance
        );
        nearbyEntities.sort(Comparator.comparingDouble(e -> e.getLocation().distance(eyeLocation)));

        for (Entity entity : nearbyEntities) {
            if (entity instanceof BlockDisplay blockDisplay) {
                // Check whether the BlockDisplay shows a furnace
                if (isFurnaceBlockDisplay(blockDisplay)) {
                    // Check whether the player is actually looking at this BlockDisplay
                    if (isLookingAtEntity(player, blockDisplay, 5.0)) {
                        return new LookResult(true, blockDisplay, blockDisplay.getLocation());
                    }
                }
            }
        }

        return new LookResult(false, null, null);
    }

    private boolean isFurnaceBlock(Block block) {
        Material type = block.getType();
        return type == Material.FURNACE ||
                type == Material.BLAST_FURNACE ||
                type == Material.SMOKER;
    }

    private boolean isFurnaceBlockDisplay(BlockDisplay blockDisplay) {
        BlockData blockData = blockDisplay.getBlock();
        if (blockData == null) return false;

        Material material = blockData.getMaterial();
        return material == Material.FURNACE ||
                material == Material.BLAST_FURNACE ||
                material == Material.SMOKER;
    }

    private boolean isLookingAtEntity(Player player, Entity entity, double maxDistance) {
        Location eyeLocation = player.getEyeLocation();
        Vector direction = eyeLocation.getDirection();

        // Get the entity's bounding box
        BoundingBox entityBox = entity.getBoundingBox();

        // Expand it slightly to avoid precision issues
        entityBox.expand(0.1, 0.1, 0.1);

        // Create a ray from the player's eye position along the view direction
        Location rayStart = eyeLocation.clone();
        Vector rayDirection = direction.clone();

        // Check whether the ray intersects the entity's bounding box
        Vector min = entityBox.getMin();
        Vector max = entityBox.getMax();

        // Simple ray-box intersection test
        double tMin = (min.getX() - rayStart.getX()) / rayDirection.getX();
        double tMax = (max.getX() - rayStart.getX()) / rayDirection.getX();

        if (tMin > tMax) {
            double temp = tMin;
            tMin = tMax;
            tMax = temp;
        }

        double tyMin = (min.getY() - rayStart.getY()) / rayDirection.getY();
        double tyMax = (max.getY() - rayStart.getY()) / rayDirection.getY();

        if (tyMin > tyMax) {
            double temp = tyMin;
            tyMin = tyMax;
            tyMax = temp;
        }

        if ((tMin > tyMax) || (tyMin > tMax)) return false;

        if (tyMin > tMin) tMin = tyMin;
        if (tyMax < tMax) tMax = tyMax;

        double tzMin = (min.getZ() - rayStart.getZ()) / rayDirection.getZ();
        double tzMax = (max.getZ() - rayStart.getZ()) / rayDirection.getZ();

        if (tzMin > tzMax) {
            double temp = tzMin;
            tzMin = tzMax;
            tzMax = temp;
        }

        if ((tMin > tzMax) || (tzMin > tMax)) return false;

        if (tzMin > tMin) tMin = tzMin;
        if (tzMax < tMax) tMax = tzMax;

        // Check whether the distance is within range
        return tMin > 0 && tMin <= maxDistance;
    }

    private void checkPlayer(Player player) {
        UUID uuid = player.getUniqueId();

        // Check whether the main hand holds an iron ingot
        ItemStack mainHand = player.getInventory().getItemInMainHand();
        boolean hasIronInMainHand = mainHand != null &&
                mainHand.getType() == Material.IRON_INGOT &&
                mainHand.getAmount() > 0;

        // Check whether the off hand holds a copper ingot
        ItemStack offHand = player.getInventory().getItemInOffHand();
        boolean hasCopperInOffHand = offHand != null &&
                offHand.getType() == Material.COPPER_INGOT &&
                offHand.getAmount() > 0;

        // Check whether the player is looking at a furnace (block or BlockDisplay entity)
        LookResult lookResult = isLookingAtValidTarget(player);
        boolean isLookingAtFurnace = lookResult.valid();

        // If all conditions are met
        if (hasIronInMainHand && hasCopperInOffHand && isLookingAtFurnace) {
            // Check whether the player is looking at the same target
            Object currentTarget = lookResult.target();
            Location currentLocation = lookResult.location();

            Object lastTarget = targetMap.get(uuid);
            Location lastLocation = targetLocationMap.get(uuid);

            boolean isSameTarget = false;

            if (lastTarget != null && currentTarget != null) {
                // If both are blocks, compare locations
                if (lastTarget instanceof Block lastBlock && currentTarget instanceof Block currentBlock) {
                    isSameTarget = lastBlock.getLocation().equals(currentBlock.getLocation());
                }
                // If both are entities, compare UUIDs
                else if (lastTarget instanceof Entity lastEntity && currentTarget instanceof Entity currentEntity) {
                    isSameTarget = lastEntity.getUniqueId().equals(currentEntity.getUniqueId());
                }
                // If both are locations, compare locations
                else if (lastLocation != null && currentLocation != null) {
                    isSameTarget = lastLocation.distanceSquared(currentLocation) < 0.01; // Tolerance within 0.1 blocks
                }
            }

            if (!isSameTarget) {
                // Looking at a different target: reset progress
                progressMap.put(uuid, checkIntervalTicks());
                targetMap.put(uuid, currentTarget);
                targetLocationMap.put(uuid, currentLocation);
                sendProgressMessage(player, checkIntervalTicks());
            } else {
                // Looking at the same target: increase progress
                int step = checkIntervalTicks();
                int currentProgress = progressMap.getOrDefault(uuid, 0) + step;
                progressMap.put(uuid, currentProgress);

                // Send a progress message every 20 ticks
                if (currentProgress % 20 < step) {
                    sendProgressMessage(player, currentProgress);
                }

                // Check whether smelting is complete
                if (currentProgress >= requiredTicks) {
                    giveAlloyIngot(player);
                    resetPlayerProgress(player);
                }
            }
        } else {
            // Conditions not met: reset progress
            if (progressMap.containsKey(uuid)) {
                sendInterruptMessage(player);
                resetPlayerProgress(player);
            }
        }
    }

    private void sendProgressMessage(Player player, int progress) {
        float percent = progress * 100.0f / requiredTicks;
        int bars = (int) (percent / 10);
        String bar = "<green>" + "■".repeat(bars) + "<gray>" + "■".repeat(10 - bars);
        player.sendActionBar(Text.mm("<gold>熔炼中... " + bar + " <yellow>" + (int) percent + "%"));
    }

    private void sendInterruptMessage(Player player) {
        player.sendActionBar(Text.mm("<red>熔炼中断！请保持主手铁锭、副手铜锭并注视熔炉 5 秒。"));
    }

    private void resetPlayerProgress(Player player) {
        UUID uuid = player.getUniqueId();
        progressMap.remove(uuid);
        targetMap.remove(uuid);
        targetLocationMap.remove(uuid);
    }

    private void giveAlloyIngot(Player player) {
        // Consume the iron ingot in the main hand
        ItemStack mainHand = player.getInventory().getItemInMainHand();
        if (mainHand.getType() == Material.IRON_INGOT) {
            if (mainHand.getAmount() > 1) {
                mainHand.setAmount(mainHand.getAmount() - 1);
            } else {
                player.getInventory().setItemInMainHand(null);
            }
        }

        // Consume the copper ingot in the off hand
        ItemStack offHand = player.getInventory().getItemInOffHand();
        if (offHand.getType() == Material.COPPER_INGOT) {
            if (offHand.getAmount() > 1) {
                offHand.setAmount(offHand.getAmount() - 1);
            } else {
                player.getInventory().setItemInOffHand(null);
            }
        }

        // Produce one netherite ingot
        player.getInventory().addItem(new ItemStack(Material.NETHERITE_INGOT, 1));
        player.sendActionBar(Text.mm("<green><bold>熔炼完成！获得 1 个下界合金锭"));
        SoundUtil.play(player, "alloy-done", org.bukkit.Sound.BLOCK_BLASTFURNACE_FIRE_CRACKLE, 1.0f, 1.2f);
        Location loc = player.getLocation().add(0, 1, 0);
        player.getWorld().spawnParticle(org.bukkit.Particle.FLAME, loc, 12, 0.3, 0.3, 0.3, 0.01);
    }
}
