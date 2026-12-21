package top.sparkpixel.hgw.game.forge;

import net.kyori.adventure.key.Key;
import org.bukkit.inventory.EquipmentSlotGroup;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeModifier;
import org.bukkit.entity.HappyGhast;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import top.sparkpixel.hgw.HappyGhastWar;
import top.sparkpixel.hgw.arena.Arena;
import top.sparkpixel.hgw.game.economy.RuleText;
import top.sparkpixel.hgw.game.item.HgwItems;
import top.sparkpixel.hgw.game.rule.TemplateType;
import top.sparkpixel.hgw.game.rule.UpgradeRoutes;
import top.sparkpixel.hgw.game.rule.UpgradeRoutes.Route;
import top.sparkpixel.hgw.game.rule.UpgradeRoutes.Step;
import top.sparkpixel.hgw.game.team.Team;
import top.sparkpixel.hgw.ghast.GameGhast;
import top.sparkpixel.hgw.util.Language;
import top.sparkpixel.hgw.util.SoundUtil;
import top.sparkpixel.hgw.util.Text;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Ghast harness upgrades (Rules §10). The harness is the mount equipment on a ghast; players upgrade it in the ghast UI using a harness template + wind charges.
 * <ul>
 *   <li>T1 speed +25%, T2 +50%, T3 +100%, T4 +100% plus slow health regeneration;</li>
 *   <li>At most 2 harness bindings per team (Rules 8.5 / 10.2);</li>
 *   <li>Effects disappear when the ghast is destroyed; the harness cannot be traded or dropped (shears cannot remove it, and it does not drop on death).</li>
 * </ul>
 */
public final class HarnessManager implements Listener {

    /** Maximum number of harnesses bound per team (Rules 10.2) */
    public static final int MAX_BINDINGS_PER_TEAM = 2;
    private static final Key SPEED_KEY = HgwItems.key("harness_speed");
    /** T4 regeneration: 8 seconds out of combat, then 2 health every 3 seconds */
    private static final long REGEN_DELAY_MS = 8000;
    private static final double REGEN_PER_SECOND = 2.0 / 3.0;

    /** A harness binding on a ghast */
    private record Binding(int tier, Arena.Teams team) {
    }

    private final HappyGhastWar plugin;
    private final Arena arena;
    private final Map<UUID, Binding> bindings = new HashMap<>();
    private final Map<UUID, Long> lastDamaged = new HashMap<>();

    public HarnessManager(HappyGhastWar plugin, Arena arena) {
        this.plugin = plugin;
        this.arena = arena;
        Bukkit.getPluginManager().registerEvents(this, plugin);
    }

    public void unregister() {
        HandlerList.unregisterAll(this);
    }

    /** New match: clears all harness state (ghast entities were already swept with the previous match) */
    public void reset() {
        bindings.clear();
        lastDamaged.clear();
    }

    public int tier(GameGhast ghast) {
        Binding binding = bindingOf(ghast);
        return binding == null ? 0 : binding.tier();
    }

    public int bindings(Team team) {
        int count = 0;
        for (Binding binding : bindings.values()) {
            if (binding.team() == team.getTeams()) {
                count++;
            }
        }
        return count;
    }

    private Binding bindingOf(GameGhast ghast) {
        return ghast == null || ghast.getHappyGhast() == null ? null
                : bindings.get(ghast.getHappyGhast().getUniqueId());
    }

    /** The next upgrade for the current tier; returns null if already maxed */
    public Step next(GameGhast ghast) {
        return UpgradeRoutes.next(Route.HARNESS, tier(ghast), plugin.ruleConfig().forgeOptions());
    }

    /** Returns the language key for the reason when upgrade is blocked; returns null if upgrade is allowed */
    public String blockReason(Player player, GameGhast ghast) {
        Team team = arena.getPlayerTeam(player);
        if (team == null || !team.getGhasts().contains(ghast)) {
            return "harness.not-yours";
        }
        if (next(ghast) == null) {
            return "forge.max";
        }
        if (tier(ghast) == 0) {
            if (bindings(team) >= MAX_BINDINGS_PER_TEAM) {
                return "harness.max-bindings";
            }
            if (countTemplates(player, TemplateType.HARNESS) < 1) {
                return "harness.need-template";
            }
        }
        return null;
    }

    /** Upgrades the harness: the first upgrade consumes a harness template; subsequent upgrades consume only materials */
    public boolean upgrade(Player player, GameGhast ghast) {
        Language language = plugin.getLanguage(player);
        String reason = blockReason(player, ghast);
        if (reason != null) {
            Text.send(player, RuleText.raw(language, reason));
            return false;
        }
        Step step = next(ghast);
        if (!plugin.economy().take(player, step.materials())) {
            Text.send(player, RuleText.raw(language, "shop.not-enough",
                    PlainTextComponentSerializer.plainText().serialize(plugin.economy().missing(player, step.materials()))));
            return false;
        }
        UUID id = ghast.getHappyGhast().getUniqueId();
        if (tier(ghast) == 0) {
            consumeTemplate(player);
            bindings.put(id, new Binding(step.to(), arena.getPlayerTeam(player).getTeams()));
            arena.getStatistics().recordTemplateUsed(player);
        } else {
            bindings.put(id, new Binding(step.to(), bindings.get(id).team()));
        }
        lastDamaged.put(id, System.currentTimeMillis());
        applySpeed(ghast.getHappyGhast(), step.to());
        arena.getStatistics().recordUpgradePerformed(player);
        SoundUtil.play(player, "armor-upgrade", Sound.ENTITY_PLAYER_LEVELUP, 1, 1.2f);
        Text.send(player, RuleText.line(language, "harness.upgraded",
                String.valueOf(step.to()), RuleText.raw(language, "harness.effect.t" + step.to())));
        return true;
    }

    private static int countTemplates(Player player, TemplateType type) {
        int count = 0;
        for (ItemStack item : player.getInventory().getContents()) {
            if (HgwItems.templateType(item) == type) {
                count += item.getAmount();
            }
        }
        return count;
    }

    private static void consumeTemplate(Player player) {
        for (ItemStack item : player.getInventory().getContents()) {
            if (HgwItems.templateType(item) == TemplateType.HARNESS) {
                item.setAmount(item.getAmount() - 1);
                return;
            }
        }
    }

    private static void applySpeed(HappyGhast ghast, int tier) {
        if (ghast == null || !ghast.isValid()) {
            return;
        }
        var instance = ghast.getAttribute(Attribute.MOVEMENT_SPEED);
        if (instance == null) {
            return;
        }
        instance.removeModifier(SPEED_KEY);
        double multiplier = UpgradeRoutes.harnessSpeedMultiplier(tier);
        if (multiplier != 1.0) {
            instance.addTransientModifier(new AttributeModifier(HgwItems.key("harness_speed"), multiplier - 1.0,
                    AttributeModifier.Operation.MULTIPLY_SCALAR_1, EquipmentSlotGroup.ANY));
        }
    }

    /** Ghast dies: effects disappear with the entity and the team's binding slot is released (Rules 10.2-3) */
    public void onGhastRemoved(GameGhast ghast) {
        Binding binding = bindingOf(ghast);
        if (binding == null) {
            return;
        }
        UUID id = ghast.getHappyGhast().getUniqueId();
        bindings.remove(id);
        lastDamaged.remove(id);
        applySpeed(ghast.getHappyGhast(), 0);
    }

    /** Driven once per second by the arena timer: T4 slow health regeneration */
    public void tick() {
        if (arena.getStatus() != Arena.GameStatus.PLAYING) {
            return;
        }
        long now = System.currentTimeMillis();
        for (Map.Entry<UUID, Binding> entry : bindings.entrySet()) {
            if (!UpgradeRoutes.harnessRegen(entry.getValue().tier())) {
                continue;
            }
            HappyGhast entity = arena.ghastById(entry.getKey());
            if (entity == null || !entity.isValid() || entity.getHealth() >= GameGhast.maxHealthOf(entity)) {
                continue;
            }
            if (now - lastDamaged.getOrDefault(entry.getKey(), 0L) < REGEN_DELAY_MS) {
                continue;
            }
            entity.setHealth(Math.min(GameGhast.maxHealthOf(entity), entity.getHealth() + REGEN_PER_SECOND));
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onDamage(EntityDamageEvent event) {
        if (event.getEntity() instanceof HappyGhast ghast && bindings.containsKey(ghast.getUniqueId())) {
            lastDamaged.put(ghast.getUniqueId(), System.currentTimeMillis());
        }
    }

    /**
     * Harnesses cannot be traded or dropped (Rules 10.2-4): shears cannot remove a harness from a ghast, and another harness cannot replace it.
     */
    @EventHandler(ignoreCancelled = true)
    public void onHarnessInteract(PlayerInteractEntityEvent event) {
        if (!(event.getRightClicked() instanceof HappyGhast ghast) || !arena.getGhasts().containsKey(ghast)
                || event.getHand() != EquipmentSlot.HAND) {
            return;
        }
        ItemStack item = event.getPlayer().getInventory().getItemInMainHand();
        if (item.getType() == Material.SHEARS || item.getType().name().endsWith("_HARNESS")) {
            event.setCancelled(true);
            Text.send(event.getPlayer(), RuleText.raw(plugin.getLanguage(event.getPlayer()), "harness.locked"));
        }
    }
}
