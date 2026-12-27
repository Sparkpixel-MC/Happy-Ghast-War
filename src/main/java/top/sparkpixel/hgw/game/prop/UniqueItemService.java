package top.sparkpixel.hgw.game.prop;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.entity.Arrow;
import org.bukkit.entity.Fireball;
import org.bukkit.entity.FishHook;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.event.EventHandler;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.ProjectileLaunchEvent;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerFishEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.CrossbowMeta;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Vector;
import top.sparkpixel.hgw.HappyGhastWar;
import top.sparkpixel.hgw.arena.Arena;
import top.sparkpixel.hgw.game.economy.RuleConfig;
import top.sparkpixel.hgw.game.economy.RuleText;
import top.sparkpixel.hgw.game.item.HgwItems;
import top.sparkpixel.hgw.game.rule.UniqueItem;
import top.sparkpixel.hgw.game.shop.ShopGUI;
import top.sparkpixel.hgw.util.Language;
import top.sparkpixel.hgw.util.SoundUtil;
import top.sparkpixel.hgw.util.Text;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Unique items (Rules §11): catapult, rapid crossbow, teleport hook, heavy crossbow, plus the legacy core cannon outside the rules.
 * <p>
 * Items are identified by item tags ({@link HgwItems#unique}), independent of display name and player language (Audit H-39).
 * Cooldowns are tracked per player by "item type", regardless of how many items of that type are held:
 * catapult 20 seconds, teleport hook 15 seconds (Rules §11 table); the heavy crossbow and core cannon use the shorter legacy cooldowns; all are configurable.
 * Only effective in an in-progress match.
 */
public final class UniqueItemService implements Listener {

    private static final double CATAPULT_POWER = 1.5;
    private static final double HEAVY_ARROW_DAMAGE = 8.0;
    private static final long CANNON_CHARGE_TICKS = 30;
    private static final int CANNON_COOLDOWN_SECONDS = 8;

    private final JavaPlugin plugin;
    private final Map<UUID, Location> hookLocations = new HashMap<>();
    private final Map<UUID, BukkitTask> hookTasks = new HashMap<>();
    private final Map<UUID, BukkitTask> cannonTasks = new HashMap<>();
    private BukkitTask reloadTask;

    public UniqueItemService(JavaPlugin plugin) {
        this.plugin = plugin;
        Bukkit.getPluginManager().registerEvents(this, plugin);
    }

    public void enable() {
        // Rapid crossbow auto-reload: checked once per second, iterating only over players currently in a match
        reloadTask = Bukkit.getScheduler().runTaskTimer(plugin, this::reloadRapidCrossbows, 20L, 20L);
    }

    public void shutdown() {
        HandlerList.unregisterAll(this);
        if (reloadTask != null) {
            reloadTask.cancel();
            reloadTask = null;
        }
        hookTasks.values().forEach(BukkitTask::cancel);
        cannonTasks.values().forEach(BukkitTask::cancel);
        hookTasks.clear();
        cannonTasks.clear();
        hookLocations.clear();
    }

    // ---------------------------------------------------------------- Queries

    /** Create a unique item */
    public ItemStack create(UniqueItem item, Language language) {
        return HgwItems.unique(item, RuleText.uniqueName(language, item), RuleText.lines(language, "unique." + item.id() + ".lore"));
    }

    /** Number of unique items carried by the player (including the off-hand) */
    public int carried(Player player) {
        int count = 0;
        for (ItemStack item : player.getInventory().getContents()) {
            if (HgwItems.unique(item) != null) {
                count += item.getAmount();
            }
        }
        return count;
    }

    /** Rule 11.2: each player may only carry a limited number of unique items at once; the item itself must also be enabled */
    public boolean canCarry(Player player, UniqueItem item) {
        RuleConfig rules = plugin().ruleConfig();
        return player != null && item != null && rules.isUniqueEnabled(item)
                && carried(player) < rules.uniqueCarryLimit();
    }

    /** Rule 11.2: whether the player can receive another unique item (used for kill rewards) */
    public boolean hasRoom(Player player) {
        return carried(player) < plugin().ruleConfig().uniqueCarryLimit();
    }

    public NamespacedKey cooldownKey(UniqueItem item) {
        return HgwItems.key("cooldown_" + item.id());
    }

    public int cooldownSeconds(UniqueItem item) {
        return item == UniqueItem.CANNON ? CANNON_COOLDOWN_SECONDS : plugin().ruleConfig().uniqueCooldownSeconds(item);
    }

    private void startCooldown(Player player, UniqueItem item) {
        int seconds = cooldownSeconds(item);
        if (seconds > 0) {
            player.setCooldown(cooldownKey(item), seconds * 20);
            // Vanilla item cooldown drives the client-side cooldown sweep animation (like the goat horn)
            Material material = Material.matchMaterial(item.material());
            if (material != null) {
                player.setCooldown(material, seconds * 20);
            }
        }
    }

    private int remainingSeconds(Player player, UniqueItem item) {
        return (player.getCooldown(cooldownKey(item)) + 19) / 20;
    }

    /** The arena where the player is currently in a match; otherwise null */
    private Arena activeArena(Player player) {
        Arena arena = arenaOf(player);
        return arena != null && arena.getStatus() == Arena.GameStatus.PLAYING && arena.isInGame(player)
                && !arena.isFrozen() ? arena : null;
    }

    private Arena arenaOf(Player player) {
        return ((HappyGhastWar) plugin).arena(player.getWorld().getName());
    }

    private static UniqueItem uniqueIn(Player player, EquipmentSlot hand) {
        return HgwItems.unique(hand == EquipmentSlot.HAND ? player.getInventory().getItemInMainHand()
                : player.getInventory().getItemInOffHand());
    }

    private boolean cooling(Player player, UniqueItem item) {
        if (player.getCooldown(cooldownKey(item)) <= 0) {
            return false;
        }
        Text.send(player, RuleText.raw(plugin().getLanguage(player), "unique.cooldown",
                RuleText.raw(plugin().getLanguage(player), "unique." + item.id() + ".name"),
                String.valueOf(remainingSeconds(player, item))));
        return true;
    }

    private HappyGhastWar plugin() {
        return (HappyGhastWar) plugin;
    }

    // ---------------------------------------------------------------- Catapult

    @EventHandler
    public void onInteract(PlayerInteractEvent event) {
        if (event.getHand() != EquipmentSlot.HAND || event.getAction() != Action.RIGHT_CLICK_AIR
                && event.getAction() != Action.RIGHT_CLICK_BLOCK) {
            return;
        }
        Player player = event.getPlayer();
        UniqueItem item = uniqueIn(player, EquipmentSlot.HAND);
        if (item == UniqueItem.CATAPULT) {
            if (activeArena(player) == null || cooling(player, item)) {
                event.setCancelled(true);
                return;
            }
            event.setCancelled(true);
            useCatapult(player);
        } else if (item == UniqueItem.CANNON) {
            event.setCancelled(true);
            if (activeArena(player) != null && !cooling(player, item)) {
                startCannonCharge(player);
            }
        } else if (item == UniqueItem.HEAVY_CROSSBOW) {
            // Block the shot before the vanilla crossbow fires, so it neither consumes ammo nor plays a failed shot
            if (activeArena(player) != null && cooling(player, item)) {
                event.setCancelled(true);
            }
        }
    }

    /** Catapult: launches the player in the direction they are looking */
    private void useCatapult(Player player) {
        Vector direction = player.getLocation().getDirection();
        player.setVelocity(direction.multiply(CATAPULT_POWER));
        SoundUtil.play(player, "prop-jump", Sound.ENTITY_BLAZE_SHOOT, 1.0f, 1.0f);
        player.getWorld().spawnParticle(Particle.CLOUD, player.getLocation(), 20, 0.5, 0.5, 0.5, 0.1);
        startCooldown(player, UniqueItem.CATAPULT);
    }

    // ---------------------------------------------------------------- Teleport hook

    @EventHandler
    public void onFish(PlayerFishEvent event) {
        Player player = event.getPlayer();
        ItemStack item = player.getInventory().getItemInMainHand();
        if (item.getType() != Material.FISHING_ROD || HgwItems.unique(item) != UniqueItem.TELEPORT_HOOK) {
            return;
        }
        if (activeArena(player) == null) {
            return;
        }
        PlayerFishEvent.State state = event.getState();
        FishHook hook = event.getHook();
        if (state == PlayerFishEvent.State.FISHING) {
            if (!hookLocations.containsKey(player.getUniqueId())) {
                if (cooling(player, UniqueItem.TELEPORT_HOOK)) {
                    event.setCancelled(true);
                    return;
                }
                trackHook(player, hook);
            }
            return;
        }
        Location recorded = hookLocations.get(player.getUniqueId());
        if (recorded == null) {
            if (state == PlayerFishEvent.State.REEL_IN && hook != null) {
                Text.send(player, RuleText.raw(plugin().getLanguage(player), "unique.teleport_hook.no-spot"));
            }
            return;
        }
        // Landing spot recorded: teleport to it when reeling in (or when something is caught)
        event.setCancelled(true);
        hookLocations.remove(player.getUniqueId());
        BukkitTask task = hookTasks.remove(player.getUniqueId());
        if (task != null) {
            task.cancel();
        }
        if (hook != null) {
            hook.remove();
        }
        startCooldown(player, UniqueItem.TELEPORT_HOOK);
        Arena arena = arenaOf(player);
        if (arena != null) {
            arena.getTasks().runTaskLater(() -> {
                if (player.isOnline() && arena.isInGame(player)) {
                    player.teleport(recorded);
                }
            }, 5L);
        }
    }

    /** Poll the fish hook after casting: record the position and retract the hook when it lands or hooks an entity */
    private void trackHook(Player player, FishHook hook) {
        UUID id = player.getUniqueId();
        int[] ticks = {0};
        BukkitTask[] holder = new BukkitTask[1];
        holder[0] = Bukkit.getScheduler().runTaskTimer(plugin, () -> {
            ticks[0] += 2;
            if (!hook.isValid() || hook.isDead() || hookLocations.containsKey(id) || ticks[0] > 200) {
                hookTasks.remove(id);
                cancel(holder[0]);
                return;
            }
            Location spot = null;
            if (hook.isOnGround()) {
                spot = hook.getLocation().clone();
            } else if (hook.getState() == FishHook.HookState.HOOKED_ENTITY && hook.getHookedEntity() != null) {
                spot = hook.getHookedEntity().getLocation();
            }
            if (spot == null) {
                return;
            }
            hookLocations.put(id, spot);
            hookTasks.remove(id);
            cancel(holder[0]);
            Text.send(player, RuleText.raw(plugin().getLanguage(player), "unique.teleport_hook.marked"));
            hook.remove();
        }, 0L, 2L);
        hookTasks.put(id, holder[0]);
    }

    private static void cancel(BukkitTask task) {
        if (task != null && !task.isCancelled()) {
            task.cancel();
        }
    }

    // ---------------------------------------------------------------- Rapid crossbow / Heavy crossbow

    /** Rapid crossbow: automatically consumes one arrow to load when unloaded (regardless of whether it is held) */
    private void reloadRapidCrossbows() {
        for (Player player : new ArrayList<>(Bukkit.getOnlinePlayers())) {
            if (activeArena(player) == null) {
                continue;
            }
            // Modify slots directly: getContents() returns copies, so meta changes made on that array may never reach the inventory
            ItemStack[] contents = player.getInventory().getContents();
            for (int slot = 0; slot < contents.length; slot++) {
                ItemStack item = player.getInventory().getItem(slot);
                if (item == null || item.getType() != Material.CROSSBOW || HgwItems.unique(item) != UniqueItem.RAPID_CROSSBOW
                        || !(item.getItemMeta() instanceof CrossbowMeta meta) || meta.hasChargedProjectiles()) {
                    continue;
                }
                if (!player.getInventory().containsAtLeast(new ItemStack(Material.ARROW), 1)) {
                    return;
                }
                player.getInventory().removeItem(new ItemStack(Material.ARROW));
                meta.addChargedProjectile(new ItemStack(Material.ARROW));
                item.setItemMeta(meta);
                player.getInventory().setItem(slot, item);
                SoundUtil.play(player, "crossbow-load", Sound.ITEM_CROSSBOW_LOADING_END, 0.6f, 1.4f);
                return;
            }
        }
    }

    /** Heavy crossbow: arrows have no drop, high damage, slow fire rate (cooldown after each shot) */
    @EventHandler
    public void onLaunch(ProjectileLaunchEvent event) {
        if (!(event.getEntity() instanceof Arrow arrow) || !(arrow.getShooter() instanceof Player player)) {
            return;
        }
        // The crossbow may be held in either hand
        boolean heavy = uniqueIn(player, EquipmentSlot.HAND) == UniqueItem.HEAVY_CROSSBOW
                || HgwItems.unique(player.getInventory().getItemInOffHand()) == UniqueItem.HEAVY_CROSSBOW;
        if (!heavy || activeArena(player) == null) {
            return;
        }
        if (player.getCooldown(cooldownKey(UniqueItem.HEAVY_CROSSBOW)) > 0) {
            event.setCancelled(true);
            return;
        }
        arrow.setGravity(false);
        arrow.setCritical(false);
        arrow.setDamage(HEAVY_ARROW_DAMAGE);
        startCooldown(player, UniqueItem.HEAVY_CROSSBOW);
    }

    // ---------------------------------------------------------------- Legacy core cannon (outside the rules)

    /** Fires one fireball after a 1.5-second charge; switching the held item during the charge cancels it */
    private void startCannonCharge(Player player) {
        UUID id = player.getUniqueId();
        if (cannonTasks.containsKey(id)) {
            return;
        }
        Text.send(player, RuleText.raw(plugin().getLanguage(player), "unique.cannon.charging"));
        SoundUtil.play(player, "prop-fireball-charge", Sound.BLOCK_FIRE_EXTINGUISH, 0.5f, 0.5f);
        int[] ticks = {0};
        BukkitTask[] holder = new BukkitTask[1];
        holder[0] = Bukkit.getScheduler().runTaskTimer(plugin, () -> {
            if (!player.isOnline() || uniqueIn(player, EquipmentSlot.HAND) != UniqueItem.CANNON || activeArena(player) == null) {
                cannonTasks.remove(id);
                cancel(holder[0]);
                return;
            }
            if (++ticks[0] < CANNON_CHARGE_TICKS) {
                return;
            }
            cannonTasks.remove(id);
            cancel(holder[0]);
            Location spawn = player.getEyeLocation().add(player.getLocation().getDirection().multiply(2)).subtract(0, 0.5, 0);
            Fireball fireball = player.getWorld().spawn(spawn, Fireball.class);
            fireball.setShooter(player);
            fireball.setDirection(player.getLocation().getDirection());
            fireball.setYield(2.0f);
            fireball.setVelocity(player.getLocation().getDirection().multiply(1.5));
            SoundUtil.play(player, "prop-fireball", Sound.ENTITY_BLAZE_SHOOT, 1.0f, 1.0f);
            player.getWorld().spawnParticle(Particle.FLAME, spawn, 20, 0.1, 0.1, 0.1, 0.05);
            startCooldown(player, UniqueItem.CANNON);
        }, 0L, 1L);
        cannonTasks.put(id, holder[0]);
    }

    // ---------------------------------------------------------------- Legacy shields (extras page)

    @EventHandler(ignoreCancelled = true)
    public void onShieldDamage(EntityDamageEvent event) {
        if (!(event.getEntity() instanceof Player player)) {
            return;
        }
        ItemStack offhand = player.getInventory().getItemInOffHand();
        boolean alloy = HgwItems.hasFlag(offhand, ShopGUI.EXTRA_FLAG, ShopGUI.EXTRA_ALLOY_SHIELD);
        boolean hard = HgwItems.hasFlag(offhand, ShopGUI.EXTRA_FLAG, ShopGUI.EXTRA_HARD_SHIELD);
        if (!alloy && !hard) {
            return;
        }
        double multiplier = alloy ? 0.75 : 0.85;
        if (event.getCause() == EntityDamageEvent.DamageCause.PROJECTILE
                || alloy && event.getCause() == EntityDamageEvent.DamageCause.ENTITY_EXPLOSION) {
            multiplier *= alloy ? 0.6 : 0.7;
        }
        event.setDamage(event.getDamage() * multiplier);
        if (alloy && event instanceof EntityDamageByEntityEvent byEntity
                && byEntity.getDamager() instanceof Projectile projectile) {
            projectile.setVelocity(projectile.getVelocity().multiply(-1.5));
        }
    }

    // ---------------------------------------------------------------- Cleanup

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        clear(event.getPlayer().getUniqueId());
    }

    @EventHandler
    public void onChangeWorld(PlayerChangedWorldEvent event) {
        clear(event.getPlayer().getUniqueId());
    }

    private void clear(UUID id) {
        hookLocations.remove(id);
        cancel(hookTasks.remove(id));
        cancel(cannonTasks.remove(id));
    }

    /** For diagnostics: number of fish hooks / charge tasks still being tracked */
    public int activeTaskCount() {
        Set<UUID> active = new HashSet<>(hookTasks.keySet());
        active.addAll(cannonTasks.keySet());
        return active.size();
    }
}
