package top.sparkpixel.hgw.ghast.armor;

import top.sparkpixel.hgw.HappyGhastWar;
import top.sparkpixel.hgw.arena.Arena;
import top.sparkpixel.hgw.ghast.GameGhast;
import top.sparkpixel.hgw.game.team.Team;
import top.sparkpixel.hgw.util.SoundUtil;
import top.sparkpixel.hgw.util.Text;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.entity.HappyGhast;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.scheduler.BukkitTask;

import java.util.HashMap;
import java.util.Map;
import java.util.function.BooleanSupplier;

/**
 * HappyGhast armor manager
 * <p>
 * Lifecycle constraints: particle tasks are registered in the arena's {@link Arena#getTasks()} task scope and cancelled uniformly when the game ends or the world closes;
 * upgrade announcements are sent only to players in this game, not broadcast server-wide (multiple games can run in parallel on the same server, and server-wide broadcasts would interfere with each other).
 */
public class GhastArmorManager {

    private final HappyGhastWar ghastWar;
    private final Arena arena;
    private final Map<GameGhast, ArmorData> armorDataMap = new HashMap<>();

    public GhastArmorManager(HappyGhastWar ghastWar, Arena arena) {
        this.ghastWar = ghastWar;
        this.arena = arena;
    }

    /**
     * Armor data
     */
    private static class ArmorData {
        private int armorLevel;
        private int maxArmorLevel = 5; // Maximum armor level
        private long lastUpgradeTime;
        private final long upgradeCooldown = 30000L; // 30-second cooldown

        public ArmorData() {
            this.armorLevel = 0;
            this.lastUpgradeTime = 0;
        }

        public int getArmorLevel() {
            return armorLevel;
        }

        public void setArmorLevel(int armorLevel) {
            this.armorLevel = Math.min(armorLevel, maxArmorLevel);
        }

        public boolean canUpgrade() {
            return System.currentTimeMillis() - lastUpgradeTime >= upgradeCooldown;
        }

        public void upgrade() {
            if (canUpgrade()) {
                this.armorLevel++;
                this.lastUpgradeTime = System.currentTimeMillis();
            }
        }

        public long getTimeRemaining() {
            long remaining = upgradeCooldown - (System.currentTimeMillis() - lastUpgradeTime);
            return Math.max(0, remaining / 1000); // Return seconds
        }
    }

    /**
     * Register the HappyGhast armor system
     */
    public void registerArmorSystem() {
        // Set up armor data for each HappyGhast
        for (GameGhast ghast : arena.getGhasts().values()) {
            armorDataMap.put(ghast, new ArmorData());
        }
    }

    /** Run a periodic task within the arena task scope; the task ends itself when step returns false */
    private void periodic(long periodTicks, BooleanSupplier step) {
        final BukkitTask[] self = new BukkitTask[1];
        self[0] = arena.getTasks().runTaskTimer(() -> {
            if (!step.getAsBoolean() && self[0] != null) {
                self[0].cancel();
            }
        }, 1, periodTicks);
    }

    /** Condition for a task to keep running: the game is still in progress and the HappyGhast entity is still valid */
    private boolean alive(HappyGhast entity) {
        return arena.isRunning() && entity != null && entity.isValid();
    }

    /**
     * Upgrade the HappyGhast's armor
     */
    public void upgradeGhastArmor(GameGhast ghast, Player rider) {
        // Only in-game players in a running game may upgrade
        if (ghast == null || rider == null || !arena.isRunning() || !arena.isInGame(rider)
                || !alive(ghast.getHappyGhast())) {
            return;
        }
        ArmorData armorData = armorDataMap.get(ghast);
        if (armorData == null) {
            Text.send(rider, "<red>护甲系统未初始化");
            return;
        }

        if (!armorData.canUpgrade()) {
            long remaining = armorData.getTimeRemaining();
            Text.send(rider, "<yellow>护甲升级冷却中，还需 " + remaining + " 秒");
            return;
        }

        // Check whether the maximum level has been reached
        if (armorData.getArmorLevel() >= armorData.maxArmorLevel) {
            Text.send(rider, "<red>护甲已达到最大等级 " + armorData.maxArmorLevel);
            return;
        }

        // Consume materials: netherite scrap
        if (!consumeUpgradeMaterials(rider)) {
            Text.send(rider, "<red>升级失败：需要 1 个下界合金碎片");
            return;
        }

        // Upgrade the armor
        armorData.upgrade();
        ghast.setArmorLevel(armorData.getArmorLevel());

        // Update the HappyGhast's appearance
        updateGhastAppearance(ghast);

        // Send the upgrade success message
        Text.send(rider, "<green>护甲升级成功！当前等级: " + armorData.getArmorLevel() + "/" + armorData.maxArmorLevel);
        SoundUtil.play(rider, "armor-upgrade", Sound.ENTITY_PLAYER_LEVELUP, 1.0f, 1.0f);

        // Announce the upgrade (only to players in this game)
        Team team = arena.getPlayerTeam(rider);
        if (team != null) {
            String teamColor = team.getTeams().getColor();
            for (Player player : arena.getPlayers()) {
                Text.send(player, teamColor + rider.getName() + " 的乐魂护甲升级到 " + armorData.getArmorLevel() + " 级！");
            }
        }
    }

    /**
     * Consume upgrade materials
     */
    private boolean consumeUpgradeMaterials(Player player) {
        // Check whether the player's inventory contains netherite scrap
        ItemStack alloyScrap = new ItemStack(Material.NETHERITE_SCRAP, 1);

        if (player.getInventory().containsAtLeast(alloyScrap, 1)) {
            // Remove the materials
            player.getInventory().removeItem(alloyScrap);
            return true;
        }

        return false;
    }

    /**
     * Update the HappyGhast's appearance
     */
    private void updateGhastAppearance(GameGhast ghast) {
        HappyGhast entity = ghast.getHappyGhast();
        int armorLevel = ghast.getArmorLevel();

        // Set appearance based on armor level
        switch (armorLevel) {
            case 0:
                // No armor: normal appearance
                entity.setGlowing(false);
                break;
            case 1:
                // Level 1 armor: slight glow
                entity.setGlowing(true);
                break;
            case 2:
                // Level 2 armor: medium glow
                entity.setGlowing(true);
                // Add particle effects
                addArmorParticles(ghast, Particle.END_ROD, 2);
                break;
            case 3:
                // Level 3 armor: strong glow
                entity.setGlowing(true);
                addArmorParticles(ghast, Particle.END_ROD, 4);
                break;
            case 4:
                // Level 4 armor: very strong glow
                entity.setGlowing(true);
                addArmorParticles(ghast, Particle.END_ROD, 6);
                break;
            case 5:
                // Level 5 armor: ultimate glow
                entity.setGlowing(true);
                addArmorParticles(ghast, Particle.END_ROD, 8);
                // Add special effects
                addUltimateEffects(ghast);
                break;
        }
    }

    /**
     * Add armor particle effects (particles follow the HappyGhast's current position)
     */
    private void addArmorParticles(GameGhast ghast, Particle particle, int count) {
        HappyGhast entity = ghast.getHappyGhast();

        final int[] duration = {0};
        periodic(5, () -> {
            if (!alive(entity) || duration[0] >= 100) { // 5 seconds
                return false;
            }

            Location location = entity.getLocation();
            for (int i = 0; i < count; i++) {
                double angle = (duration[0] * 0.1 + i * Math.PI * 2) / count;
                double x = Math.cos(angle) * 1.5;
                double z = Math.sin(angle) * 1.5;

                location.getWorld().spawnParticle(
                        particle,
                        location.clone().add(x, 1, z),
                        1, 0, 0, 0, 0
                );
            }

            duration[0] += 5;
            return true;
        });
    }

    /**
     * Add ultimate armor effects (particles follow the HappyGhast's current position)
     */
    private void addUltimateEffects(GameGhast ghast) {
        HappyGhast entity = ghast.getHappyGhast();

        // Ultimate armor aura effect
        final int[] duration = {0};
        periodic(5, () -> {
            if (!alive(entity) || duration[0] >= 200) { // 10 seconds
                return false;
            }

            Location location = entity.getLocation();
            // Create multi-layered aura rings
            for (int layer = 0; layer < 3; layer++) {
                double radius = 2 + layer * 0.5;
                for (int i = 0; i < 16; i++) {
                    double angle = (duration[0] * 0.05 + i * Math.PI * 2) / 16;
                    double x = Math.cos(angle) * radius;
                    double z = Math.sin(angle) * radius;

                    location.getWorld().spawnParticle(
                            Particle.END_ROD,
                            location.clone().add(x, 1.5 + layer * 0.3, z),
                            1, 0, 0, 0, 0
                    );
                }
            }

            duration[0] += 5;
            return true;
        });

        // Play the special sound effect
        SoundUtil.playAt(entity.getWorld(), entity.getLocation(), "armor-ultimate", Sound.ENTITY_ENDER_DRAGON_GROWL, 1.0f, 0.5f);
    }

    /**
     * Get armor upgrade information
     */
    public String getArmorUpgradeInfo(GameGhast ghast) {
        ArmorData armorData = armorDataMap.get(ghast);
        if (armorData == null) return "未注册";

        int currentLevel = armorData.getArmorLevel();
        int maxLevel = armorData.maxArmorLevel;

        if (armorData.canUpgrade()) {
            return "护甲等级: " + currentLevel + "/" + maxLevel + " (可升级)";
        } else {
            return "护甲等级: " + currentLevel + "/" + maxLevel + " (冷却中: " + armorData.getTimeRemaining() + "秒)";
        }
    }

    /**
     * Clean up armor data (tasks are cancelled uniformly by the arena task scope)
     */
    public void cleanup() {
        armorDataMap.clear();
    }
}
