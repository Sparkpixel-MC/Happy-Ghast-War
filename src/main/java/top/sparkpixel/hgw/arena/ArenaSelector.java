package top.sparkpixel.hgw.arena;

import top.sparkpixel.hgw.HappyGhastWar;
import top.sparkpixel.hgw.util.SoundUtil;
import top.sparkpixel.hgw.util.Text;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;

import java.util.*;

public class ArenaSelector implements Listener {

    private final HappyGhastWar plugin;
    private final Map<UUID, Inventory> openInventories;
    private final Map<UUID, Integer> refreshTasks;

    public ArenaSelector(HappyGhastWar plugin) {
        this.plugin = plugin;
        this.openInventories = new HashMap<>();
        this.refreshTasks = new HashMap<>();
        Bukkit.getPluginManager().registerEvents(this, plugin);
    }

    public void openSelector(Player player) {
        // Get all available arenas
        List<Arena> availableArenas = getAvailableArenas();

        // Calculate GUI size (9 per row, at most 6 rows)
        int rows = Math.max(1, (int) Math.ceil(availableArenas.size() / 9.0));
        int size = Math.min(rows * 9, 54);

        // Create GUI
        Inventory gui = Bukkit.createInventory(null, size, Text.mm("<gold><bold>选择游戏 <gray>(点击加入)"));

        // Add arena items
        for (int i = 0; i < Math.min(availableArenas.size(), size); i++) {
            Arena arena = availableArenas.get(i);
            gui.setItem(i, createArenaItem(arena));
        }

        // If there is space left, add the refresh item
        if (size > availableArenas.size()) {
            ItemStack refreshItem = new ItemStack(Material.COMPASS);
            ItemMeta meta = refreshItem.getItemMeta();
            meta.displayName(Text.mm("<yellow>刷新列表"));
            meta.lore(Arrays.asList(
                    "点击刷新可用游戏列表"
            ).stream().map(Text::mm).collect(java.util.stream.Collectors.toList()));
            refreshItem.setItemMeta(meta);
            gui.setItem(size - 1, refreshItem);
        }

        // Open GUI
        player.openInventory(gui);
        openInventories.put(player.getUniqueId(), gui);

        // Start the refresh task
        startRefreshTask(player);
    }


    private List<Arena> getAvailableArenas() {
        // Here we need to retrieve arenas based on your HappyGhastWar class structure
        return HappyGhastWar.getArenas().values().stream()
                .filter(Arena::isEnable) // Enabled state
                .filter(arena -> arena.status != Arena.GameStatus.PLAYING
                        && arena.status != Arena.GameStatus.ENDING
                        && arena.status != Arena.GameStatus.STARTING
                        && arena.status != Arena.GameStatus.PROCESSING
                        && arena.status != Arena.GameStatus.ERROR) // Joinable state
                .filter(ArenaSelector::isSetupComplete) // Config complete (waiting point/spawn points etc. set)
                .filter(arena -> arena.getPlayers().size() < arena.getCapacity()) // Not full
                .sorted(Comparator.comparingInt(a -> -a.getPlayers().size())) // Most players first (fill up preferentially)
                .collect(java.util.stream.Collectors.toList());
    }

    /** Whether the arena config is complete */
    private static boolean isSetupComplete(Arena arena) {
        try {
            return arena.getArenaConfig().isSetupComplete();
        } catch (Exception e) {
            return false;
        }
    }

    private ItemStack createArenaItem(Arena arena) {
        ItemStack item = new ItemStack(Material.GRASS_BLOCK);

        // Choose different materials based on player count
        int playerCount = arena.getPlayers().size();
        int maxPlayers = arena.getCapacity();
        double fillPercentage = maxPlayers == 0 ? 0 : (double) playerCount / maxPlayers;

        // Choose material color based on fill percentage
        if (fillPercentage >= 0.75) {
            item = item.withType(Material.RED_CONCRETE);
        } else if (fillPercentage >= 0.5) {
            item = item.withType(Material.YELLOW_CONCRETE);
        } else if (fillPercentage >= 0.25) {
            item = item.withType(Material.GREEN_CONCRETE);
        } else {
            item = item.withType(Material.BLUE_CONCRETE);
        }

        ItemMeta meta = item.getItemMeta();

        // Set display name
        String statusColor = (fillPercentage >= 0.75) ?
                "<red>" : (fillPercentage >= 0.5) ?
                "<yellow>" : "<green>";

        meta.displayName(Text.mm("<gold>" + arena.getName() +
                statusColor + " [" + playerCount + "/" + maxPlayers + "]"));

        // Set lore
        List<String> lore = new ArrayList<>();
        lore.add("<gray>状态: " + getStatusText(arena, fillPercentage));
        lore.add("<gray>队伍数: " + "<white>" + arena.getArenaConfig().getTeamCount());
        lore.add("<gray>队伍大小: " + "<white>" + arena.getArenaConfig().getTeamSize());
        lore.add("");
        lore.add("<yellow>点击加入游戏!");

        meta.lore(lore.stream().map(Text::mm).collect(java.util.stream.Collectors.toList()));
        item.setItemMeta(meta);

        return item;
    }

    private String getStatusText(Arena arena, double fillPercentage) {
        int playerCount = arena.getPlayers().size();
        int maxPlayers = arena.getCapacity();

        if (playerCount == 0) {
            return "<green>等待玩家";
        } else if (maxPlayers > 0 && playerCount < maxPlayers / 2) {
            return "<yellow>等待更多玩家";
        } else if (playerCount < maxPlayers) {
            return "<gold>即将开始";
        } else {
            return "<red>已满员";
        }
    }

    private void startRefreshTask(Player player) {
        // Cancel the previous task
        stopRefresh(player.getUniqueId());

        // Create a new task (must be on the main thread: gui.clear/setItem and ItemStack construction are not thread-safe)
        int taskId = Bukkit.getScheduler().runTaskTimer(plugin, () -> {
            if (!player.isOnline() || !openInventories.containsKey(player.getUniqueId())) {
                // GUI closed or player offline: the task does not need to keep running (previously it just returned empty each time until the quit event)
                stopRefresh(player.getUniqueId());
                return;
            }

            // Refresh GUI
            Inventory gui = openInventories.get(player.getUniqueId());
            List<Arena> arenas = getAvailableArenas();

            // Clear old items
            gui.clear();

            // Add new items
            for (int i = 0; i < Math.min(arenas.size(), gui.getSize() - 1); i++) {
                Arena arena = arenas.get(i);
                gui.setItem(i, createArenaItem(arena));
            }

            // Add refresh button
            ItemStack refreshItem = new ItemStack(Material.COMPASS);
            ItemMeta meta = refreshItem.getItemMeta();
            meta.displayName(Text.mm("<yellow>刷新列表"));
            meta.lore(Arrays.asList(
                    "点击刷新可用游戏列表"
            ).stream().map(Text::mm).collect(java.util.stream.Collectors.toList()));
            refreshItem.setItemMeta(meta);
            gui.setItem(gui.getSize() - 1, refreshItem);

        }, 0L, 100L).getTaskId();

        refreshTasks.put(player.getUniqueId(), taskId);
    }

    @EventHandler
    public void onInventoryClick(InventoryClickEvent event) {
        if (!(event.getWhoClicked() instanceof Player)) return;

        Player player = (Player) event.getWhoClicked();
        UUID playerId = player.getUniqueId();

        // Check whether this is our GUI
        if (!openInventories.containsKey(playerId) ||
                !event.getInventory().equals(openInventories.get(playerId))) {
            return;
        }

        event.setCancelled(true);

        if (event.getCurrentItem() == null || event.getCurrentItem().getType() == Material.AIR) {
            return;
        }

        ItemStack clicked = event.getCurrentItem();

        // Handle the refresh button
        if (clicked.getType() == Material.COMPASS &&
                clicked.hasItemMeta() &&
                Text.plain(clicked.getItemMeta().displayName()).contains("刷新列表")) {

            // Refresh GUI
            openInventories.remove(playerId);
            openSelector(player);
            SoundUtil.play(player, "gui-click", org.bukkit.Sound.UI_BUTTON_CLICK, 1.0f, 1.0f);
            return;
        }

        // Handle arena items
        if (clicked.hasItemMeta() && clicked.getItemMeta().hasDisplayName()) {
            String displayName = net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText()
                    .serialize(clicked.getItemMeta().displayName());

            // Extract the arena name (format: "Arena Name [x/y]")
            // Note: because the name may contain spaces, split on " [" and take the first part
            if (displayName.contains(" [")) {
                String arenaName = displayName.split(" \\[")[0];

                // Find the corresponding arena
                Optional<Arena> arenaOpt = HappyGhastWar.getArenas().values().stream()
                        .filter(a -> a.getName().equals(arenaName))
                        .findFirst();

                if (arenaOpt.isPresent()) {
                    Arena arena = arenaOpt.get();

                    // Validation of disabled / incomplete config / already started / already in game / full is all handled uniformly by JoinService (audit H-12:
                    // previously the GUI and command paths had inconsistent capacity rules, and the GUI also bypassed waiting-world assignment).
                    // Here we only handle the GUI's own closing and prompts.
                    player.closeInventory();
                    top.sparkpixel.hgw.schedule.JoinService.Result result =
                            plugin.getJoinService().joinArena(player, arena.getWorldName());
                    if (result != top.sparkpixel.hgw.schedule.JoinService.Result.JOINED
                            && result != top.sparkpixel.hgw.schedule.JoinService.Result.ALREADY) {
                        openInventories.remove(playerId);
                        stopRefresh(playerId);
                        return;
                    }

                    Text.send(player, "<green>已加入游戏: <gold>" + arenaName);
                    SoundUtil.play(player, "arena-join", org.bukkit.Sound.ENTITY_PLAYER_LEVELUP, 1.0f, 1.0f);

                    // Remove from the list
                    openInventories.remove(playerId);
                    stopRefresh(playerId);
                }
            }
        }
    }

    @EventHandler
    public void onInventoryClose(InventoryCloseEvent event) {
        if (!(event.getPlayer() instanceof Player)) return;

        Player player = (Player) event.getPlayer();
        UUID playerId = player.getUniqueId();

        if (openInventories.containsKey(playerId)) {
            openInventories.remove(playerId);

            // Cancel the refresh task
            stopRefresh(playerId);
        }
    }

    @EventHandler
    public void onPlayerQuit(PlayerQuitEvent event) {
        Player player = event.getPlayer();
        UUID playerId = player.getUniqueId();

        // Clean up resources
        if (openInventories.containsKey(playerId)) {
            openInventories.remove(playerId);
        }

        stopRefresh(playerId);
    }

    /** Cancel and remove the refresh task for a player's GUI */
    private void stopRefresh(UUID playerId) {
        Integer taskId = refreshTasks.remove(playerId);
        if (taskId != null) {
            Bukkit.getScheduler().cancelTask(taskId);
        }
    }
}