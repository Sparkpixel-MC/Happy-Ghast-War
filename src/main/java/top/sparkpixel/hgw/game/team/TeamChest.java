package top.sparkpixel.hgw.game.team;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.Block;
import top.sparkpixel.hgw.HappyGhastWar;
import top.sparkpixel.hgw.arena.Arena;
import top.sparkpixel.hgw.util.Text;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;


import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

public class TeamChest implements Listener {

    // Stores the chest data for all teams
    private final Map<Team, Inventory> teamChests = new ConcurrentHashMap<>();

    // Stores currently open GUIs for easier cleanup
    private final Map<UUID, Team> openInventories = new ConcurrentHashMap<>();

    // Map chest blocks registered as team chests (/gw admin addchest team)
    private final Set<Location> blockLocations = ConcurrentHashMap.newKeySet();

    public TeamChest() {
    }

    /**
     * Constructor that takes a plugin: automatically registers the event listener (recommended; Arena uses this constructor)
     */
    public TeamChest(org.bukkit.plugin.java.JavaPlugin plugin) {
        if (plugin != null && plugin.isEnabled()) {
            org.bukkit.Bukkit.getPluginManager().registerEvents(this, plugin);
        }
    }

    /** Replace the set of physical blocks that act as team chests (loaded from the arena's team-tier chest entries) */
    public void setBlockLocations(Collection<Location> locations) {
        blockLocations.clear();
        if (locations == null) return;
        for (Location location : locations) {
            if (location != null && location.getWorld() != null) {
                blockLocations.add(location.toBlockLocation());
            }
        }
    }

    public boolean isBlockLocation(Location location) {
        return location != null && blockLocations.contains(location.toBlockLocation());
    }

    @EventHandler
    public void onTeamChestInteract(PlayerInteractEvent event) {
        if (event.getHand() != EquipmentSlot.HAND || event.getAction() != Action.RIGHT_CLICK_BLOCK || !event.hasBlock()) {
            return;
        }
        Block block = event.getClickedBlock();
        if (block == null || !isBlockLocation(block.getLocation())) {
            return;
        }
        event.setCancelled(true);
        Player player = event.getPlayer();
        Arena arena = HappyGhastWar.getArenas().get(player.getWorld().getName());
        if (arena == null) {
            return;
        }
        Team team = arena.getPlayerTeam(player);
        if (team == null || !team.getPlayers().contains(player)) {
            Text.send(player, "<red>只有队伍成员才能使用队伍箱！");
            return;
        }
        openTeamChest(player, team);
    }

    @EventHandler
    public void onTeamChestBreak(BlockBreakEvent event) {
        if (isBlockLocation(event.getBlock().getLocation())) {
            event.setCancelled(true);
            Text.send(event.getPlayer(), "<red>队伍箱不能破坏！");
        }
    }

    /**
     * Get or create a team's chest
     * @param team Team object
     * @return The team's chest Inventory
     */
    public Inventory getTeamChest(Team team) {
        if (team == null) return null;

        if (teamChests.containsKey(team)) {
            return teamChests.get(team);
        }

        // Create a new team chest
        Inventory inventory = Bukkit.createInventory(new TeamChestHolder(team), 6 * 9, Text.mm("<gold>团队箱子 <gray>- <yellow>" + team.getTeams().getDisplayName()));

        teamChests.put(team, inventory);
        return inventory;
    }

    /**
     * Open the team chest for a player
     * @param player The player
     * @param team The team the player belongs to
     * @return Whether the chest was opened successfully
     */
    public boolean openTeamChest(Player player, Team team) {
        if (team == null || !team.getPlayers().contains(player)) {
            Text.send(player, "<red>你必须加入队伍才能使用团队箱子！");
            return false;
        }

        Inventory chest = getTeamChest(team);
        if (chest == null) return false;

        player.openInventory(chest);
        openInventories.put(player.getUniqueId(), team);
        return true;
    }

    /**
     * Check whether the player has permission to access this chest
     */
    private boolean canAccessChest(Player player, Team team) {
        return team != null && team.getPlayers().contains(player);
    }

    // Event listener section

    @EventHandler
    public void onInventoryClick(InventoryClickEvent event) {
        if (!(event.getWhoClicked() instanceof Player)) return;

        Player player = (Player) event.getWhoClicked();
        UUID playerId = player.getUniqueId();

        // Check whether the clicked inventory is a team chest
        if (!openInventories.containsKey(playerId)) return;

        Team team = openInventories.get(playerId);

        // Check permissions
        if (!canAccessChest(player, team)) {
            event.setCancelled(true);
            player.closeInventory();
            Text.send(player, "<red>你已不在该队伍，无法使用团队箱子！");
            openInventories.remove(playerId);
            return;
        }

        // Prevent players from moving border items
        if (event.getCurrentItem() != null &&
                event.getCurrentItem().getType() == Material.BLACK_STAINED_GLASS_PANE) {
            org.bukkit.inventory.meta.ItemMeta meta = event.getCurrentItem().getItemMeta();
            if (meta != null && " ".equals(Text.plain(meta.displayName()))) {
                event.setCancelled(true);
            }
        }
    }

    @EventHandler
    public void onInventoryDrag(InventoryDragEvent event) {
        if (!(event.getWhoClicked() instanceof Player)) return;

        Player player = (Player) event.getWhoClicked();
        UUID playerId = player.getUniqueId();

        if (!openInventories.containsKey(playerId)) return;

        Team team = openInventories.get(playerId);

        if (!canAccessChest(player, team)) {
            event.setCancelled(true);
            player.closeInventory();
            Text.send(player, "<red>你已不在该队伍，无法使用团队箱子！");
            openInventories.remove(playerId);
        }
    }

    @EventHandler
    public void onInventoryClose(InventoryCloseEvent event) {
        Player player = (Player) event.getPlayer();
        openInventories.remove(player.getUniqueId());
    }

    /**
     * Get the item contents of the specified team's chest
     * @param team Team object
     * @return Item array
     */
    public ItemStack[] getTeamChestContents(Team team) {
        Inventory chest = teamChests.get(team);
        if (chest == null) return new ItemStack[0];
        return chest.getContents();
    }

    /**
     * Set the item contents of a team's chest
     * @param team Team name
     * @param contents Item array
     */
    public void setTeamChestContents(Team team, ItemStack[] contents) {
        Inventory chest = getTeamChest(
                team
        );
        if (chest != null && contents.length <= 54) {
            chest.setContents(contents);
        }
    }

    /**
     * Delete a team's chest (when a team is disbanded)
     * @param team Team name
     * @return Whether deletion succeeded
     */
    public boolean removeTeamChest(Team team) {
        // Save the data first
        Inventory chest = teamChests.get(team);

        // Close all players currently viewing this chest
        for (Map.Entry<UUID, Team> entry : openInventories.entrySet()) {
            if (entry.getValue().equals(team)) {
                Player player = Bukkit.getPlayer(entry.getKey());
                if (player != null && player.isOnline()) {
                    player.closeInventory();
                }
            }
        }

        return teamChests.remove(team) != null;
    }

    /**
     * Get the map of all team chests
     * @return Map of team name -> chest
     */
    public Map<Team, Inventory> getAllTeamChests() {
        return new HashMap<>(teamChests);
    }

    public void reset(){
        teamChests.forEach((team, itemStacks) -> {
            removeTeamChest(team);
        });
        teamChests.clear();
        openInventories.clear();
        blockLocations.clear();
    }
}

class TeamChestHolder implements org.bukkit.inventory.InventoryHolder {
    private final String teamName;
    private final Team team;

    public TeamChestHolder(Team team) {
        this.teamName = team.getTeams().getDisplayName();
        this.team = team;
    }

    public String getTeamName() {
        return teamName;
    }

    @Override
    public Inventory getInventory() {
        return null; // This holder is only used for identification; the actual chest is managed by TeamChest
    }
}