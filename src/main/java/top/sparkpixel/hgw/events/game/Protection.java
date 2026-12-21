package top.sparkpixel.hgw.events.game;

import top.sparkpixel.hgw.HappyGhastWar;
import top.sparkpixel.hgw.arena.Arena;
import top.sparkpixel.hgw.game.team.Team;
import top.sparkpixel.hgw.ghast.GameGhast;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.entity.*;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.block.SignChangeEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.entity.EntitySpawnEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.vehicle.VehicleEnterEvent;
import org.bukkit.event.weather.WeatherChangeEvent;
import top.sparkpixel.hgw.util.Text;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

public class Protection implements Listener {

    private HappyGhastWar ghastWar;

    public Protection(HappyGhastWar ghastWar){
        this.ghastWar = ghastWar;
    }

    /** Rule 14-8: during a frozen match, all damage inside the arena is cancelled */
    @EventHandler(ignoreCancelled = true)
    public void frozenDamage(EntityDamageEvent e){
        if (!(e.getEntity() instanceof Player player)) return;
        Arena arena = ghastWar.arena(player.getWorld().getName());
        if (arena != null && arena.isEnable() && arena.getStatus() == Arena.GameStatus.PLAYING && arena.isFrozen()
                && arena.isInGame(player)) {
            e.setCancelled(true);
        }
    }

    @EventHandler
    public void damage(EntityDamageByEntityEvent e){
        if (e.getEntity().getType() != EntityType.HAPPY_GHAST) return;
        if (!HappyGhastWar.arenas.containsKey(e.getEntity().getLocation().getWorld().getName())) return;
        Arena arena = HappyGhastWar.arenas.get(e.getEntity().getLocation().getWorld().getName());
        if (!arena.getGhasts().containsKey((HappyGhast) e.getEntity())) return;
        GameGhast ghast = arena.getGhasts().get((HappyGhast) e.getEntity());
        Team ghast_team = null;
        Team damager_team = null;
        Entity damager;
        switch (e.getDamager().getType()){
            case PLAYER -> damager = e.getDamager();
            case ARROW -> damager = (Entity) ((Arrow)e.getDamager()).getShooter();
            case FIREBALL -> damager = (Entity) ((Fireball) e.getDamager()).getShooter();
            case TNT -> damager = (Entity) ((TNTPrimed) e.getDamager()).getSource();
            default -> {
                return;
            }
        }
        if (!(damager instanceof Player attacker)) return;
        if (arena.isFrozen() || !arena.isRunning()) {
            e.setCancelled(true);
            return;
        }
        for (Team team : arena.getTeams()){
            if (team.getGhasts().contains(ghast)){
                ghast_team = team;
            }
            if (team.getPlayers().contains(attacker)){
                damager_team = team;
            }
        }



        if (ghast_team == null || damager_team == null) return;

        if (ghast_team.equals(damager_team)){
            // Send the message to the player themselves: previously it was sent to e.getDamager() (an arrow/fireball projectile), so the player never actually received it
            Text.send(attacker, ghastWar.getLanguage(attacker).getContent("game.protect-ghast"));
            e.setCancelled(true);
        } else {
            // Apply armor damage reduction
            double damage = e.getDamage();
            double reduction = ghast.getArmorLevel() * 0.05; // Each armor level reduces damage by 5%
            double reducedDamage = damage * (1 - reduction);

            if (reducedDamage < damage) {
                // Record damage reduction information
                Text.send(attacker,
                        "<gray>乐魂护甲减免了 " + String.format("%.1f", damage - reducedDamage) + " 点伤害!");
            }

            e.setDamage(reducedDamage);
            // Effective damage dealt to the Happy Ghast counts toward this match's statistics (only if the event was not cancelled)
            if (arena.isRunning() && arena.getStatistics() != null && !e.isCancelled()) {
                arena.getStatistics().recordGhastDamage(attacker, Math.max(0, reducedDamage));
            }
        }
    }

    @EventHandler
    public void enter(VehicleEnterEvent e){
        if (e.getVehicle().getType() != EntityType.HAPPY_GHAST) return;
        if (!(e.getEntered() instanceof Player)) return;
        if (!HappyGhastWar.arenas.containsKey(e.getVehicle().getLocation().getWorld().getName())) return;
        Arena arena = HappyGhastWar.arenas.get(e.getVehicle().getLocation().getWorld().getName());
        if (!arena.getGhasts().containsKey((HappyGhast) e.getVehicle())) return;
        GameGhast ghast = arena.getGhasts().get((HappyGhast) e.getVehicle());
        Team ghast_team = null;
        Team enter_team = null;

        for (Team team : arena.getTeams()){
            if (team.getGhasts().contains(ghast)){
                ghast_team = team;
            }
            if (team.getPlayers().contains((Player) e.getEntered())){
                enter_team = team;
            }
        }

        if (ghast_team == null || enter_team == null) return;

        if (!ghast_team.equals(enter_team)){
            e.setCancelled(true);
            Text.send(e.getEntered(), ghastWar.getLanguage((Player) e.getEntered()).getContent("game.enter-other-ghast"));
        }
    }

    @EventHandler
    public void blockExplode(BlockExplodeEvent e){
        if (!HappyGhastWar.arenas.containsKey(e.getBlock().getWorld().getName())) return;
        Arena arena = HappyGhastWar.arenas.get(e.getBlock().getWorld().getName());
        if (arena.status != Arena.GameStatus.PLAYING){
            e.setCancelled(true);
            return;
        }
        e.blockList().removeIf(block -> block.getType() == Material.FURNACE || block.getType() == Material.BLAST_FURNACE);
        protectFromExplosion(arena, e.blockList());
        for (Block block : e.blockList()){
            block.setType(Material.AIR);
        }
        e.blockList().clear();
    }

    @EventHandler
    public void entityExplode(EntityExplodeEvent e){
        if (!HappyGhastWar.arenas.containsKey(e.getEntity().getWorld().getName())) return;
        Arena arena = HappyGhastWar.arenas.get(e.getEntity().getWorld().getName());
        if (arena.status != Arena.GameStatus.PLAYING){
            e.setCancelled(true);
            return;
        }
        e.blockList().removeIf(block -> block.getType() == Material.FURNACE || block.getType() == Material.BLAST_FURNACE);
        protectFromExplosion(arena, e.blockList());
        for (Block block : e.blockList()){
            block.setType(Material.AIR);
        }
        e.blockList().clear();
    }

    /**
     * Explosions do not destroy: resource blocks (which would disrupt the respawn schedule), the Happy Ghast spawn protection zone, registered supply crates, and team shops (furnaces).
     */
    private void protectFromExplosion(Arena arena, List<Block> blocks) {
        var resources = ghastWar.ruleConfig().resources();
        blocks.removeIf(block -> resources.isResource(block.getType().name())
                || arena.getSystems().build().inGhastSpawnProtection(block.getLocation()));
    }

    @EventHandler
    public void breakBlock(BlockBreakEvent e){
        if (!HappyGhastWar.arenas.containsKey(e.getBlock().getWorld().getName())) return;
        Arena arena = HappyGhastWar.arenas.get(e.getBlock().getWorld().getName());
        if (!arena.isEnable()) return;
        if (arena.status != Arena.GameStatus.PLAYING){
            e.setCancelled(true);
        }
    }

    // Signs cannot be edited: the edit screen opened by sneak-right-clicking triggers SignChangeEvent on confirmation,
    // cancelling it restores the original text (hanging signs are protected as well); during map setup, /gw disable disables this protection
    @EventHandler(ignoreCancelled = true)
    public void signEdit(SignChangeEvent e){
        if (!HappyGhastWar.arenas.containsKey(e.getBlock().getWorld().getName())) return;
        Arena arena = HappyGhastWar.arenas.get(e.getBlock().getWorld().getName());
        if (!arena.isEnable()) return;
        e.setCancelled(true);
    }

    @EventHandler
    public void fallDamage(EntityDamageEvent e){
        if (!HappyGhastWar.arenas.containsKey(e.getEntity().getWorld().getName())) return;
        Arena arena = HappyGhastWar.arenas.get(e.getEntity().getWorld().getName());
        if (!arena.isEnable()) return;
        if (arena.status != Arena.GameStatus.PLAYING) return;
        if (e.getCause() != EntityDamageEvent.DamageCause.FALL) return;
        // Fall damage is enabled by default (game.fall-damage: true); cancelled only when the arena config explicitly disables it
        if (!arena.getArenaConfig().isFallDamageEnabled()) {
            e.setCancelled(true);
        }
    }

    private List<Integer> disabledSlot = new ArrayList<>(Arrays.asList(36,37,38,39));

    @EventHandler
    public void clickInv(InventoryClickEvent e){
        if (e.getClickedInventory() == null) return;
        Player player = (Player) e.getWhoClicked();
        if (!HappyGhastWar.arenas.containsKey(player.getWorld().getName())) return;
        Arena arena = HappyGhastWar.arenas.get(player.getWorld().getName());
        if (!arena.isEnable()) return;
        if (arena.status != Arena.GameStatus.PLAYING) return;
        if (e.getClickedInventory().getType() != InventoryType.PLAYER) return;
        if (!disabledSlot.contains(e.getSlot())) return;
        e.setCancelled(true);

    }

    @EventHandler
    public void interact(PlayerInteractEvent e){
        if (!HappyGhastWar.arenas.containsKey(e.getPlayer().getWorld().getName())) return;
        Arena arena = HappyGhastWar.arenas.get(e.getPlayer().getWorld().getName());
        if (!arena.isEnable()) return;
        if (arena.status != Arena.GameStatus.PLAYING){
            e.setCancelled(true);
        }
    }


    /** Default value used when the whitelist is not configured (or the key is removed): entities needed for the match plus common combat entities like experience orbs and potions */
    public static final List<String> DEFAULT_ENTITY_WHITELIST = List.of(
            "HAPPY_GHAST", "ITEM", "BLOCK_DISPLAY", "TEXT_DISPLAY", "INTERACTION", "FIREWORK_ROCKET",
            "ARROW", "SPECTRAL_ARROW", "FISHING_BOBBER", "WIND_CHARGE", "FIREBALL", "SMALL_FIREBALL",
            "TNT", "TNT_MINECART", "EXPERIENCE_ORB", "SPLASH_POTION", "LINGERING_POTION",
            "TRIDENT", "SNOWBALL", "EGG", "ENDER_PEARL", "EVOKER_FANGS");

    @EventHandler
    public void entitySpawn(EntitySpawnEvent e){
        Arena arena = ghastWar.arena(e.getEntity().getWorld().getName());
        if (arena == null) return;
        // Audit H-26: the whitelist comes from entity-white-list in config.yml; fall back to the built-in default if the key does not exist
        List<String> white = ghastWar.getConfig().isList("entity-white-list")
                ? ghastWar.getConfig().getStringList("entity-white-list") : DEFAULT_ENTITY_WHITELIST;
        if (white.contains(e.getEntity().getType().name())) return;

        e.setCancelled(true);
    }

    /**
     * Rule 8.3: equipment bound to an upgrade route cannot be dropped for teammates; other items (including unique items, which can be picked up after dropping on death per rule 11.2) may be dropped.
     */
    @EventHandler
    public void playerDrop(PlayerDropItemEvent e){
        Arena arena = ghastWar.arena(e.getPlayer().getWorld().getName());
        if (arena == null || !arena.isEnable() || !arena.isInGame(e.getPlayer())) return;
        if (top.sparkpixel.hgw.game.item.HgwItems.isBound(e.getItemDrop().getItemStack())) {
            e.setCancelled(true);
            Text.send(e.getPlayer(), top.sparkpixel.hgw.game.economy.RuleText.raw(
                    ghastWar.getLanguage(e.getPlayer()), "trade.blocked-drop"));
        }
    }

    @EventHandler
    public void weather(WeatherChangeEvent e){
        if (!HappyGhastWar.arenas.containsKey(e.getWorld().getName())) return;
        e.setCancelled(true);
    }

}
