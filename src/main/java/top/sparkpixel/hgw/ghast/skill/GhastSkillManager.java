package top.sparkpixel.hgw.ghast.skill;

import top.sparkpixel.hgw.HappyGhastWar;
import top.sparkpixel.hgw.arena.Arena;
import top.sparkpixel.hgw.game.economy.RuleConfig;
import top.sparkpixel.hgw.game.economy.RuleText;
import top.sparkpixel.hgw.game.item.HgwItems;
import top.sparkpixel.hgw.ghast.GameGhast;
import top.sparkpixel.hgw.util.Language;
import top.sparkpixel.hgw.util.SoundUtil;
import top.sparkpixel.hgw.util.Text;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeModifier;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Fireball;
import org.bukkit.entity.HappyGhast;
import org.bukkit.entity.Player;
import org.bukkit.inventory.EquipmentSlotGroup;
import org.bukkit.scheduler.BukkitTask;

import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Random;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.BooleanSupplier;

/**
 * HappyGhast skill manager
 * <p>
 * Lifecycle constraints: all periodic tasks created by skills are registered in the arena's {@link Arena#getTasks()} task scope,
 * and are cancelled uniformly by the task scope when the game ends or the world closes; on every tick each task re-checks that "the game is still running and the HappyGhast is still valid"
 * to prevent particle/explosion tasks left over from the previous game from continuing into the next game or a closed world.
 * Entities spawned by skills (fireballs) are tagged with arena ownership so they are removed by the entity sweep when the world closes.
 */
public class GhastSkillManager {

    private final HappyGhastWar ghastWar;
    private final Arena arena;
    private final Map<GameGhast, SkillCooldown> skillCooldowns = new HashMap<>();
    /** Nitro Boost: pending cooldown end time and active boost end time per Ghast */
    private final Map<GameGhast, Long> nitroCooldownUntil = new HashMap<>();
    private final Map<GameGhast, Long> nitroActiveUntil = new HashMap<>();

    public GhastSkillManager(HappyGhastWar ghastWar, Arena arena) {
        this.ghastWar = ghastWar;
        this.arena = arena;
    }

    /**
     * Skill cooldown management
     */
    private static class SkillCooldown {
        private long lastUsage;
        private final long cooldown;

        public SkillCooldown(long cooldown) {
            this.cooldown = cooldown;
            this.lastUsage = System.currentTimeMillis();
        }

        public boolean isReady() {
            return System.currentTimeMillis() - lastUsage >= cooldown;
        }

        public void use() {
            this.lastUsage = System.currentTimeMillis();
        }

        public long getTimeRemaining() {
            long remaining = cooldown - (System.currentTimeMillis() - lastUsage);
            return Math.max(0, remaining / 1000); // Return seconds
        }
    }

    /**
     * Register HappyGhast skills
     */
    public void registerSkills() {
        // Set up skill cooldowns for each HappyGhast
        for (GameGhast ghast : arena.getGhasts().values()) {
            // Base skill cooldown: 30 seconds
            long cooldown = 30000L; // 30 seconds
            skillCooldowns.put(ghast, new SkillCooldown(cooldown));
        }
    }

    /**
     * Run a periodic task within the arena task scope; the task ends itself when step returns false.
     * When the game ends or the world closes, the task scope cancels it uniformly, so individual skills do not need their own cleanup.
     */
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
     * Use a skill
     */
    public void useSkill(GameGhast ghast, Player rider) {
        // Only in-game players in a running game may use skills; otherwise skill entities and tasks could leak across games
        if (ghast == null || rider == null || !arena.isRunning() || !arena.isInGame(rider)
                || !alive(ghast.getHappyGhast())) {
            return;
        }
        if (!ghastWar.ruleConfig().isGhastSkillsEnabled()) {
            Text.send(rider, top.sparkpixel.hgw.game.economy.RuleText.raw(ghastWar.getLanguage(rider), "ghast.skills-disabled"));
            return;
        }
        SkillCooldown cooldown = skillCooldowns.get(ghast);
        if (cooldown == null) {
            // Fallback: automatically register cooldowns for unregistered HappyGhasts
            registerSkills();
            cooldown = skillCooldowns.get(ghast);
            if (cooldown == null) {
                Text.send(rider, "<red>该乐魂未注册技能");
                return;
            }
        }
        if (!cooldown.isReady()) {
            long remaining = cooldown.getTimeRemaining();
            Text.send(rider, "<yellow>技能冷却中，还需 " + remaining + " 秒");
            return;
        }

        // Pick a random skill
        // 0: Fireball Burst, 1: Speed Boost, 2: Protective Shield, 3: Explosion Shock; when attack skills are disabled, only 1 / 2 are drawn
        boolean attackSkills = ghastWar.ruleConfig().isGhastAttackSkills();
        int skillType = attackSkills ? ThreadLocalRandom.current().nextInt(4)
                : 1 + ThreadLocalRandom.current().nextInt(2);

        switch (skillType) {
            case 0:
                fireballBurst(ghast, rider);
                break;
            case 1:
                speedBoost(ghast, rider);
                break;
            case 2:
                protectiveShield(ghast, rider);
                break;
            case 3:
                explosionShock(ghast, rider);
                break;
        }

        // Set the skill cooldown
        cooldown.use();
    }

    /**
     * Skill 1: Fireball Burst
     */
    private void fireballBurst(GameGhast ghast, Player rider) {
        HappyGhast entity = ghast.getHappyGhast();
        Location location = entity.getLocation();

        // Send the skill notification
        Text.send(rider, "<red>使用技能：火球爆发！");
        SoundUtil.playAt(location.getWorld(), location, "skill-fireball", Sound.ENTITY_FIREWORK_ROCKET_BLAST, 1.0f, 1.0f);

        // Launch fireballs in 8 directions
        for (int i = 0; i < 8; i++) {
            double angle = (i * Math.PI * 2) / 8;
            org.bukkit.util.Vector direction = new org.bukkit.util.Vector(Math.cos(angle), 0, Math.sin(angle));

            // World has no launchProjectile (that method is on ProjectileSource), so spawn the fireball directly at the HappyGhast's location
            Fireball fireball = location.getWorld().spawn(location, Fireball.class);
            fireball.setDirection(direction.multiply(2));
            fireball.setYield(3.0f); // Increase explosion power
            // Ownership tag: unexploded fireballs are removed by the entity sweep when the world closes
            ghastWar.getEntityTags().tag(fireball, arena.getWorldName());

            // Set up the fireball tracking effect
            periodic(5, () -> {
                if (!fireball.isValid()) {
                    return false;
                }
                // Add flame particles
                fireball.getWorld().spawnParticle(Particle.FLAME, fireball.getLocation(), 5, 0.2, 0.2, 0.2, 0);
                return true;
            });
        }
    }

    /**
     * Skill 2: Speed Boost
     */
    private void speedBoost(GameGhast ghast, Player rider) {
        HappyGhast entity = ghast.getHappyGhast();

        // Send the skill notification
        Text.send(rider, "<blue>使用技能：速度提升！");

        // Increase speed
        if (entity.getAttribute(Attribute.MOVEMENT_SPEED) != null) {
            Objects.requireNonNull(entity.getAttribute(Attribute.MOVEMENT_SPEED)).setBaseValue(0.3); // Normal speed is 0.2
        }

        // Add particle effect (restore speed when it ends)
        final int[] duration = {0};
        periodic(5, () -> {
            if (!alive(entity)) {
                return false;
            }
            if (duration[0] >= 100) { // 5 seconds
                if (entity.getAttribute(Attribute.MOVEMENT_SPEED) != null) {
                    Objects.requireNonNull(entity.getAttribute(Attribute.MOVEMENT_SPEED)).setBaseValue(0.2);
                }
                return false;
            }

            entity.getWorld().spawnParticle(Particle.SWEEP_ATTACK, entity.getLocation(), 3, 0.5, 0.5, 0.5, 0);
            duration[0] += 5;
            return true;
        });
    }

    /**
     * Skill 3: Protective Shield
     */
    private void protectiveShield(GameGhast ghast, Player rider) {
        HappyGhast entity = ghast.getHappyGhast();

        // Send the skill notification
        Text.send(rider, "<green>使用技能：防护罩！");

        // Create the shield effect (particles follow the HappyGhast's current position)
        final int[] duration = {0};
        periodic(5, () -> {
            if (!alive(entity) || duration[0] >= 150) { // 7.5 seconds
                return false;
            }

            Location current = entity.getLocation();
            // Create a rotating ring of particles
            for (int i = 0; i < 8; i++) {
                double angle = (duration[0] * 0.1 + i * Math.PI * 2) / 8;
                double x = Math.cos(angle) * 2;
                double z = Math.sin(angle) * 2;

                current.getWorld().spawnParticle(
                        Particle.SPLASH,
                        current.clone().add(x, 1, z),
                        1, 0, 0, 0, 0
                );
            }

            duration[0] += 5;
            return true;
        });
    }

    /**
     * Skill 4: Explosion Shock
     */
    private void explosionShock(GameGhast ghast, Player rider) {
        HappyGhast entity = ghast.getHappyGhast();
        Location location = entity.getLocation();

        // Send the skill notification
        Text.send(rider, "<dark_purple>使用技能：爆炸冲击！");

        // Spawn multiple explosions around the HappyGhast
        final int[] explosionCount = {0};
        periodic(20, () -> { // One explosion per second
            if (!alive(entity) || explosionCount[0] >= 5) {
                return false;
            }

            // Pick a random explosion position
            Random random = ThreadLocalRandom.current();
            double x = location.getX() + random.nextDouble() * 10 - 5;
            double z = location.getZ() + random.nextDouble() * 10 - 5;
            Location explosionLoc = new Location(location.getWorld(), x, location.getY(), z);

            // Create the explosion
            explosionLoc.getWorld().createExplosion(explosionLoc, 2.0f, false, false);

            // Add particle effects
            explosionLoc.getWorld().spawnParticle(Particle.EXPLOSION, explosionLoc, 20, 1, 1, 1, 0);

            // Knock back nearby enemies (only affects players in this game)
            for (Entity nearby : explosionLoc.getWorld().getNearbyEntities(explosionLoc, 5, 5, 5)) {
                if (nearby instanceof Player target && nearby != rider && arena.isInGame(target)) {
                    org.bukkit.util.Vector direction = target.getLocation().toVector().subtract(explosionLoc.toVector()).normalize();
                    target.setVelocity(direction.multiply(2));
                    Text.send(target, "<red>被爆炸冲击击飞！");
                }
            }

            explosionCount[0]++;
            return true;
        });
    }

    // ---------------------------------------------------------------- Nitro Boost (purchased from the ghast shop)

    /** Whether the Nitro Boost is currently active on this Ghast */
    public boolean isNitroActive(GameGhast ghast) {
        Long until = nitroActiveUntil.get(ghast);
        return until != null && until > System.currentTimeMillis();
    }

    /** Remaining Nitro Boost cooldown in seconds (0 = ready) */
    public long nitroCooldownRemaining(GameGhast ghast) {
        long until = nitroCooldownUntil.getOrDefault(ghast, 0L);
        long remaining = until - System.currentTimeMillis();
        return remaining <= 0 ? 0 : (remaining + 999) / 1000;
    }

    /** Duration of the Nitro Boost in seconds (for shop display) */
    public int nitroDurationSeconds() {
        return ghastWar.ruleConfig().nitroBoostDurationSeconds();
    }

    /**
     * Purchase and activate the Nitro Boost on a Ghast: pays the configured price, temporarily raises movement speed
     * for a fixed duration, then restores it and starts the cooldown.
     *
     * @return whether the boost was activated
     */
    public boolean activateNitro(GameGhast ghast, Player rider) {
        if (ghast == null || rider == null || !arena.isRunning() || !arena.isInGame(rider)
                || !alive(ghast.getHappyGhast())) {
            return false;
        }
        Language language = ghastWar.getLanguage(rider);
        RuleConfig rules = ghastWar.ruleConfig();
        if (!rules.isGhastSkillsEnabled()) {
            Text.send(rider, RuleText.raw(language, "ghast.skills-disabled"));
            return false;
        }
        var team = arena.getPlayerTeam(rider);
        if (team == null || !team.getGhasts().contains(ghast)) {
            Text.send(rider, RuleText.raw(language, "shop.nitro-not-yours"));
            return false;
        }
        if (isNitroActive(ghast)) {
            Text.send(rider, RuleText.raw(language, "shop.nitro-active"));
            return false;
        }
        long cooldown = nitroCooldownRemaining(ghast);
        if (cooldown > 0) {
            Text.send(rider, RuleText.line(language, "shop.nitro-cooldown", String.valueOf(cooldown)));
            return false;
        }
        if (!ghastWar.economy().take(rider, rules.nitroBoostPrice())) {
            Text.send(rider, RuleText.line(language, "shop.not-enough",
                    net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText()
                            .serialize(ghastWar.economy().missing(rider, rules.nitroBoostPrice()))));
            return false;
        }

        HappyGhast entity = ghast.getHappyGhast();
        int duration = rules.nitroBoostDurationSeconds();
        applyNitroModifier(entity, rules.nitroBoostSpeedMultiplier());
        long end = System.currentTimeMillis() + duration * 1000L;
        nitroActiveUntil.put(ghast, end);
        nitroCooldownUntil.put(ghast, end + rules.nitroBoostCooldownSeconds() * 1000L);
        Text.send(rider, RuleText.line(language, "shop.nitro-used", String.valueOf(duration)));
        SoundUtil.playAt(entity.getWorld(), entity.getLocation(), "nitro-boost", Sound.ENTITY_FIREWORK_ROCKET_LAUNCH, 1.0f, 1.0f);
        periodic(5, () -> {
            if (!alive(entity)) {
                nitroActiveUntil.remove(ghast);
                return false;
            }
            if (System.currentTimeMillis() >= end) {
                removeNitroModifier(entity);
                nitroActiveUntil.remove(ghast);
                if (rider.isOnline()) {
                    Text.send(rider, RuleText.raw(ghastWar.getLanguage(rider), "shop.nitro-ended"));
                }
                return false;
            }
            entity.getWorld().spawnParticle(Particle.CLOUD, entity.getLocation(), 4, 0.3, 0.3, 0.3, 0.02);
            return true;
        });
        return true;
    }

    private static void applyNitroModifier(HappyGhast entity, double multiplier) {
        if (entity == null || !entity.isValid()) {
            return;
        }
        // A ridden Happy Ghast is a flying mount: boost both ground and flying movement speed attributes
        for (Attribute attribute : new Attribute[]{Attribute.MOVEMENT_SPEED, Attribute.FLYING_SPEED}) {
            var instance = entity.getAttribute(attribute);
            if (instance == null) {
                continue;
            }
            instance.removeModifier(HgwItems.key("nitro_boost"));
            instance.addTransientModifier(new AttributeModifier(HgwItems.key("nitro_boost"), multiplier - 1.0,
                    AttributeModifier.Operation.MULTIPLY_SCALAR_1, EquipmentSlotGroup.ANY));
        }
    }

    private static void removeNitroModifier(HappyGhast entity) {
        if (entity == null || !entity.isValid()) {
            return;
        }
        for (Attribute attribute : new Attribute[]{Attribute.MOVEMENT_SPEED, Attribute.FLYING_SPEED}) {
            var instance = entity.getAttribute(attribute);
            if (instance != null) {
                instance.removeModifier(HgwItems.key("nitro_boost"));
            }
        }
    }

    /**
     * Get skill cooldown information
     */
    public String getCooldownInfo(GameGhast ghast) {
        SkillCooldown cooldown = skillCooldowns.get(ghast);
        if (cooldown == null) return "未注册";

        if (cooldown.isReady()) {
            return "就绪";
        } else {
            return "冷却中：" + cooldown.getTimeRemaining() + "秒";
        }
    }

    /**
     * Clean up skill data (tasks are cancelled uniformly by the arena task scope)
     */
    public void cleanup() {
        skillCooldowns.clear();
        nitroCooldownUntil.clear();
        nitroActiveUntil.clear();
    }
}
