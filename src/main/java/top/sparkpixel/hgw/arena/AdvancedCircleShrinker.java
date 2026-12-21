package top.sparkpixel.hgw.arena;

import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.WorldBorder;
import org.bukkit.entity.Entity;
import org.bukkit.entity.HappyGhast;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;
import top.sparkpixel.hgw.HappyGhastWar;
import top.sparkpixel.hgw.game.core.ShrinkPlan;
import top.sparkpixel.hgw.game.team.Team;
import top.sparkpixel.hgw.lifecycle.TaskScope;
import top.sparkpixel.hgw.util.SoundUtil;
import top.sparkpixel.hgw.util.Text;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * Circle shrink executor: advances the radius per {@link ShrinkPlan}, maintains the visual world border, and applies outside-circle damage.
 * <p>
 * Rule mapping:
 * <ul>
 *   <li>4.2 Outside-circle damage is applied at the configured interval (default every 2 seconds) and increases with each stage;</li>
 *   <li>4.3 When a ghast is outside the circle, send a migration warning to its team.</li>
 * </ul>
 * All tasks are registered on the arena's {@link TaskScope}; {@link #stopShrinking()} only broadcasts "shrink stopped" when the arena is still in a game,
 * and only resets the world border when the world is still loaded (audit H-23).
 */
public class AdvancedCircleShrinker {

    private static final int GHAST_WARNING_INTERVAL_MS = 5000;

    private final JavaPlugin plugin;
    private final Arena arena;
    private final TaskScope tasks;
    private final CircleShrinker circleShrinker;
    private final List<org.bukkit.scheduler.BukkitTask> ownTasks = new ArrayList<>();

    private boolean active;
    private ShrinkPlan plan;
    private double damagePerSecond;
    private double stepPerStage;
    private long lastGhastWarning;

    private final Set<UUID> damageCooldown = new HashSet<>();

    /** Shrink area visualization: the world's own world border (a square approximating the circular border, with 0 damage) */
    private WorldBorder border;

    public AdvancedCircleShrinker(JavaPlugin plugin, Location center, double initialRadius, Arena arena) {
        this.plugin = plugin;
        this.arena = arena;
        this.tasks = arena.getTasks();
        this.circleShrinker = new CircleShrinker(center, initialRadius);
        // Mark the initial shrink area with the world border at game start for player reference
        updateBorder();
    }

    /**
     * Start shrinking according to the plan.
     *
     * @param plan                shrink plan
     * @param damagePerSecond     base outside-circle damage (rule 4.2: 1 point every 2 seconds -> interval determined by parameter)
     * @param damageIntervalTicks damage application interval (ticks), default 40
     * @param stepPerStage        damage increment multiplier per stage entered (rule 4.2 "gradually increase")
     */
    public void startShrinking(ShrinkPlan plan, double damagePerSecond, int damageIntervalTicks, double stepPerStage) {
        stopShrinking();
        this.plan = plan;
        this.active = true;
        this.damagePerSecond = Math.max(0, damagePerSecond);
        this.stepPerStage = Math.max(0, stepPerStage);

        World world = circleShrinker.getCenter().getWorld();
        if (world == null) {
            active = false;
            return;
        }
        // Mark the initial shrink area with the world border at game start
        updateBorder();

        // Advance the radius per the plan every tick
        ownTasks.add(tasks.runTaskTimer(() -> {
            // Radius does not advance while the game is frozen (rule 14-8)
            if (!active || arena.status != Arena.GameStatus.PLAYING || !isWorldLoaded() || arena.isFrozen()) {
                return;
            }
            circleShrinker.setRadius(plan.currentRadius());
            updateBorder();
        }, 1L, 1L));

        // Outside-circle damage
        int interval = Math.max(20, damageIntervalTicks);
        if (this.damagePerSecond > 0) {
            ownTasks.add(tasks.runTaskTimer(this::applyOutsideDamage, interval, interval));
        }

        // Border animation (one ring of particles every 2 ticks)
        ownTasks.add(tasks.runTaskTimer(this::animateBorder, 0L, 2L));

        broadcastSound("shrink-start", Sound.ENTITY_WITHER_SPAWN, 1.0f, 1.0f);
        broadcastMessageKey("border.shrink-start");
    }

    /** Stop all shrink-related tasks and reset the world border */
    public void stopShrinking() {
        boolean wasActive = active;
        active = false;
        for (org.bukkit.scheduler.BukkitTask task : ownTasks) {
            tasks.cancel(task);
        }
        ownTasks.clear();
        damageCooldown.clear();
        resetBorder();
        if (wasActive && arena.status == Arena.GameStatus.PLAYING) {
            broadcastSound("shrink-stop", Sound.ENTITY_PLAYER_LEVELUP, 1.0f, 1.0f);
            broadcastMessageKey("border.shrink-stop");
        }
    }

    private void applyOutsideDamage() {
        damageCooldown.clear();
        if (!active || arena.status != Arena.GameStatus.PLAYING || plan == null || !isWorldLoaded() || arena.isFrozen()) {
            return;
        }
        World world = circleShrinker.getCenter().getWorld();
        double damage = damagePerSecond * plan.damageMultiplier(stepPerStage);
        // Rule 4.3: ghasts outside the circle "should take extra damage or receive a forced-migration warning" -- do both; multiplier is configurable (0 = no extra damage)
        double ghastMultiplier = Math.max(0, ((HappyGhastWar) plugin).getConfig().getDouble("shrink.ghast-outside-damage-multiplier", 2.0));
        for (Entity entity : new ArrayList<>(world.getEntities())) {
            if (!(entity instanceof LivingEntity living) || !living.isValid() || living.isDead()) {
                continue;
            }
            if (damageCooldown.contains(living.getUniqueId()) || !circleShrinker.isOutsideCircle(living)) {
                continue;
            }
            damageCooldown.add(living.getUniqueId());

            if (living instanceof Player player) {
                living.damage(damage);
                double distance = circleShrinker.getDistanceToCircleEdge(player);
                String message = ((HappyGhastWar) plugin).getLanguage(player).getContent("border.outside-damage")
                        .replace("{damage}", String.format("%.1f", damage))
                        .replace("{distance}", String.format("%.1f", Math.max(0, distance)));
                Text.send(player, message);
                SoundUtil.play(player, "border-damage", Sound.ENTITY_GENERIC_HURT, 1.0f, 1.0f);
            } else if (living instanceof HappyGhast ghast) {
                living.damage(damage * ghastMultiplier);
                if (System.currentTimeMillis() - lastGhastWarning >= GHAST_WARNING_INTERVAL_MS) {
                    lastGhastWarning = System.currentTimeMillis();
                    for (Team team : arena.getTeams()) {
                        for (top.sparkpixel.hgw.ghast.GameGhast gameGhast : team.getGhasts()) {
                            if (gameGhast.getHappyGhast().equals(ghast)) {
                                for (Player member : team.getPlayers()) {
                                    Text.send(member, ((HappyGhastWar) plugin).getLanguage(member).getContent("border.ghast-outside")
                                            .replace("{0}", team.getTeams().getColor())
                                            .replace("{1}", team.getTeams().getDisplayName()));
                                }
                            }
                        }
                    }
                }
            } else {
                living.damage(damage);
            }
        }
    }

    private void animateBorder() {
        if (!active || arena.status != Arena.GameStatus.PLAYING || !isWorldLoaded()) {
            return;
        }
        World world = circleShrinker.getCenter().getWorld();
        double radius = circleShrinker.getRadius();
        Location center = circleShrinker.getCenter();
        for (int i = 0; i < 72; i++) { // One particle every 5 degrees
            double angle = Math.toRadians(i * 5);
            double x = center.getX() + Math.cos(angle) * radius;
            double z = center.getZ() + Math.sin(angle) * radius;
            world.spawnParticle(Particle.CLOUD, new Location(world, x, center.getY() + 1, z), 1, 0, 0, 0, 0);
        }
    }

    private void broadcastMessageKey(String key) {
        HappyGhastWar ghastWarPlugin = (HappyGhastWar) plugin;
        for (Player player : circleShrinker.getPlayersInsideCircle()) {
            Text.send(player, ghastWarPlugin.getLanguage(player).getContent(key));
        }
    }

    private void broadcastSound(String key, Sound fallback, float volume, float pitch) {
        Sound sound = SoundUtil.get(key, fallback);
        for (Player player : circleShrinker.getPlayersInsideCircle()) {
            player.playSound(player.getLocation(), sound, volume, pitch);
        }
    }

    private boolean isWorldLoaded() {
        World world = circleShrinker.getCenter().getWorld();
        return world != null && org.bukkit.Bukkit.getWorld(world.getName()) != null;
    }

    /**
     * Visualize the current shrink area with the world border (the world border is a square, approximated using the circle's diameter):
     * damage is set to 0 for display only; outside-circle damage is applied by the damage task.
     */
    private void updateBorder() {
        World world = circleShrinker.getCenter().getWorld();
        if (world == null || !isWorldLoaded()) {
            return;
        }
        if (border == null || !border.getWorld().equals(world)) {
            border = world.getWorldBorder();
        }
        border.setDamageAmount(0);
        border.setCenter(circleShrinker.getCenter());
        border.setSize(circleShrinker.getRadius() * 2);
    }

    /** Reset the world border to the world's default state; discard the reference directly if the world is unloaded */
    private void resetBorder() {
        if (border == null) {
            return;
        }
        World world = border.getWorld();
        if (world != null && org.bukkit.Bukkit.getWorld(world.getName()) != null) {
            try {
                border.reset();
            } catch (RuntimeException ignored) {
                // World is unloading
            }
        }
        border = null;
    }

    /** Check whether the player is outside the circle */
    public boolean isPlayerOutside(Player player) {
        return circleShrinker.isPlayerOutsideCircle(player);
    }

    /** Get current circle info */
    public String getStatus() {
        return circleShrinker.getInfo();
    }

    public CircleShrinker getCircleShrinker() {
        return circleShrinker;
    }

    /** Whether shrinking is active */
    public boolean isActive() {
        return active;
    }

    /** Number of live tasks currently registered by this executor (used by doctor) */
    public int activeTaskCount() {
        int n = 0;
        for (org.bukkit.scheduler.BukkitTask task : ownTasks) {
            if (!task.isCancelled()) {
                n++;
            }
        }
        return n;
    }
}
