package top.sparkpixel.hgw.events.game;

import top.sparkpixel.hgw.HappyGhastWar;
import top.sparkpixel.hgw.arena.Arena;
import top.sparkpixel.hgw.game.economy.RuleText;
import top.sparkpixel.hgw.game.rule.ResourceTable;
import top.sparkpixel.hgw.game.team.Team;
import top.sparkpixel.hgw.util.Text;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;

import java.util.List;

/**
 * Resource gathering and block breaking (Rules §1, §6.2, §12).
 * <p>
 * Order of break checks:
 * <ol>
 *   <li>Creative / spectator modes do not participate (used for map building);</li>
 *   <li>Nothing can be broken inside the Ghast spawn protection zone (rule 12);</li>
 *   <li>Blocks placed by players during this match: vanilla breaking, vanilla drops;</li>
 *   <li>Resource blocks: the block disappears, drops are produced per the resource table, and respawn is scheduled (respawn speed per rule 6.2);
 *       resource nodes that fall outside the border are no longer respawned once they expire (rules 4.2 / 3.4);</li>
 *   <li>Map blocks in the "destructible whitelist": vanilla breaking;</li>
 *   <li>All other map blocks cannot be broken.</li>
 * </ol>
 * Resource zoning (private / neutral) is kept: within private-zone-radius of any team's spawn is that team's private resource,
 * manual addzone rich nodes and the central area far from spawns are neutral resources.
 */
public class Resource implements Listener {

    private final HappyGhastWar ghastWar;

    public Resource(HappyGhastWar ghastWar){
        this.ghastWar = ghastWar;
    }

    /**
     * Record blocks actively placed by players during this match: these blocks are not part of the map structure,
     * so breaking them uses vanilla mining and vanilla drops, preventing the map resource mechanics from interfering.
     * Whether placement is allowed is decided by BuildRulesService (rule §12).
     */
    @EventHandler(ignoreCancelled = true)
    public void place(BlockPlaceEvent e){
        Arena arena = ghastWar.arena(e.getBlock().getWorld().getName());
        if (arena == null || !arena.isEnable()) return;
        // Only placements during a match (PLAYING) need to be distinguished: placements outside a match are cancelled by Protection,
        // while map blocks built in creative mode must retain their "map block" identity
        if (arena.getStatus() != Arena.GameStatus.PLAYING) return;
        if (!arena.isInGame(e.getPlayer()) || e.getPlayer().getGameMode() == GameMode.CREATIVE) return;
        arena.playerPlacedBlocks.add(e.getBlock().getLocation());
    }

    /** Open the shop preview during the waiting phase (rule §3.1): the compass in hand */
    @EventHandler
    public void preview(PlayerInteractEvent e){
        if (e.getHand() != EquipmentSlot.HAND || e.getAction() != Action.RIGHT_CLICK_AIR
                && e.getAction() != Action.RIGHT_CLICK_BLOCK) {
            return;
        }
        ItemStack item = e.getItem();
        if (item == null || item.getType() != Material.COMPASS
                || !top.sparkpixel.hgw.game.item.HgwItems.hasFlag(item, "menu", "shop_preview")) {
            return;
        }
        Arena arena = ghastWar.arena(e.getPlayer().getWorld().getName());
        if (arena == null || !arena.isEnable() || !arena.isInGame(e.getPlayer())) {
            return;
        }
        e.setCancelled(true);
        arena.getSystems().shop().open(e.getPlayer());
    }

    @EventHandler(ignoreCancelled = false)
    public void destroy(BlockBreakEvent e){
        Arena arena = ghastWar.arena(e.getBlock().getWorld().getName());
        if (arena == null || !arena.isEnable()) return;

        Block block = e.getBlock();
        Player player = e.getPlayer();
        ResourceTable resources = ghastWar.ruleConfig().resources();

        // Creative/spectator modes do not participate in the resource system:
        // creative is used for map building (breaking removes the block directly, no restore or drop); spectators cannot break blocks
        if (player.getGameMode() == GameMode.CREATIVE || player.getGameMode() == GameMode.SPECTATOR) return;

        // Not in a match: breaking is cancelled by Protection (survival mode), resource logic does not intervene
        if (arena.getStatus() != Arena.GameStatus.PLAYING) return;

        // Blocks actively placed by players this match: not part of the map, allow vanilla breaking and vanilla drops
        // (remove also clears the record, preventing the set from growing indefinitely)
        boolean playerPlaced = arena.playerPlacedBlocks.remove(block.getLocation());
        if (playerPlaced && !arena.getSystems().build().inGhastSpawnProtection(block.getLocation())) return;

        // Rule 12: forbidden to break Ghast spawn protection blocks
        if (arena.getSystems().build().inGhastSpawnProtection(block.getLocation())) {
            e.setCancelled(true);
            Text.send(player, RuleText.raw(ghastWar.getLanguage(player), "build.ghast-protected"));
            return;
        }
        if (playerPlaced) return;

        // ---------------------------------------------------------------
        // Resource zoning (fully automatic, no manual binding needed):
        //   Private resource zone = within private-zone-radius of any team's spawn → that team's development resources
        //   Neutral resource zone = manual addzone rich nodes or the central area far from all team spawns (mid island)
        // ---------------------------------------------------------------
        ResourceTable.Resource resource = resources.ofBlock(block.getType().name());
        Arena.Teams ownerTeam = ownerTeamOf(arena, block.getLocation());
        boolean neutral = resource != null && (isInManualNeutralZone(arena, block.getLocation()) || ownerTeam == null);

        // Private resource zone territory protection (optional toggle): non-team members cannot mine
        if (resource != null && !neutral && ownerTeam != null && arena.getArenaConfig().isPrivateZoneLock()) {
            Team playerTeam = arena.getPlayerTeam(player);
            if (playerTeam == null || playerTeam.getTeams() != ownerTeam) {
                e.setCancelled(true);
                Text.send(player, ghastWar.getLanguage(player).getContent("game.private-zone-locked")
                        .replace("{0}", ownerTeam.getColor())
                        .replace("{1}", ownerTeam.getDisplayName()));
                return;
            }
        }

        if (resource == null) {
            // Non-resource block: only map blocks in the "destructible whitelist" can be broken (rule 12)
            if (!ghastWar.ruleConfig().destructibleWhitelist().contains(block.getType())) {
                e.setCancelled(true);
                Text.send(player, RuleText.raw(ghastWar.getLanguage(player), "build.not-destructible"));
            }
            return;
        }

        // Neutral resource zone: broadcast a contest message map-wide when mined (once per team per match to prevent spam)
        if (neutral) {
            Team team = arena.getPlayerTeam(player);
            if (team != null && arena.neutralMiningAnnounced.add(team.getTeams())) {
                for (Player arenaPlayer : arena.getPlayers()) {
                    Text.send(arenaPlayer, ghastWar.getLanguage(arenaPlayer).getContent("game.neutral-zone-mining")
                            .replace("{0}", team.getTeams().getColor())
                            .replace("{1}", team.getTeams().getDisplayName()));
                }
            }
        }

        // ---------------------------------------------------------------
        // Resource block: cancel vanilla breaking → block disappears, drops produced per the resource table, respawn scheduled
        // The drop spawns at the mining player's location (the space occupied by the player's body is always air):
        // map ores are mostly surrounded by solid blocks / solid above, and if spawned inside a block the vanilla
        // "stuck-in-block self-rescue" pushes it all the way to the map surface, where players cannot pick it up
        // ---------------------------------------------------------------
        e.setCancelled(true);
        e.setDropItems(false);
        Location location = block.getLocation();
        Material original = block.getType();
        block.setType(Material.AIR, false);
        ItemStack drop = dropOf(resource);
        player.getWorld().dropItem(player.getLocation().add(0, 0.5, 0), drop);
        arena.getSystems().resources().mined(location, original);
        arena.getStatistics().recordResourceMined(player);
    }

    /** Resource drop: match currencies are vanilla items; template shards are not map resources */
    private static ItemStack dropOf(ResourceTable.Resource resource) {
        Material material = Material.matchMaterial(resource.drop());
        return material == null ? new ItemStack(Material.AIR) : new ItemStack(material, resource.amount());
    }

    /**
     * Determine which team's private resource zone a block belongs to: within private-zone-radius of that team's spawn is its territory.
     * Returns the team's enum id (Arena.Teams); returns null if not within any team's radius (i.e. the central/public area).
     */
    private Arena.Teams ownerTeamOf(Arena arena, Location location) {
        int radius = arena.getArenaConfig().getPrivateZoneRadius();
        if (radius <= 0 || location.getWorld() == null) return null;

        double radiusSq = (double) radius * radius;
        for (Team team : arena.getTeams()) {
            Location spawn = arena.safeSpawn(team.getTeams());
            if (spawn == null || spawn.getWorld() == null || !spawn.getWorld().equals(location.getWorld())) continue;
            if (location.distanceSquared(spawn) <= radiusSq) {
                return team.getTeams();
            }
        }
        return null;
    }

    /**
     * Check whether a position is inside a manually marked neutral rich node (specified by addzone, 10-block range).
     * Used to force an area to be treated as a mid island (even if it is close to a team's spawn).
     */
    private boolean isInManualNeutralZone(Arena arena, Location location) {
        List<String> neutralZones = arena.getArenaConfig().getNeutralZones();
        if (neutralZones == null || neutralZones.isEmpty()) return false;

        for (String zone : neutralZones) {
            String[] data = zone.split(",");
            if (data.length >= 4) {
                String worldName = data[0];
                try {
                    double x = Double.parseDouble(data[1]);
                    double y = Double.parseDouble(data[2]);
                    double z = Double.parseDouble(data[3]);

                    if (location.getWorld() != null && location.getWorld().getName().equals(worldName)) {
                        Location zoneLocation = new Location(location.getWorld(), x, y, z);
                        if (location.distance(zoneLocation) <= 10) { // 10-block range
                            return true;
                        }
                    }
                } catch (NumberFormatException ignored) {
                }
            }
        }
        return false;
    }
}
