package top.sparkpixel.hgw.events.ghast;

import top.sparkpixel.hgw.HappyGhastWar;
import top.sparkpixel.hgw.arena.Arena;
import top.sparkpixel.hgw.util.SoundUtil;
import top.sparkpixel.hgw.util.Text;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.block.Chest;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;

import java.util.ArrayList;
import java.util.List;

public class AirdropListener implements Listener {

    private final HappyGhastWar ghastWar;

    public AirdropListener(HappyGhastWar ghastWar) {
        this.ghastWar = ghastWar;
    }

    @EventHandler
    public void onPlayerInteract(PlayerInteractEvent e) {
        if (e.getClickedBlock() == null) return;
        if (e.getHand() != EquipmentSlot.HAND) return;
        if (e.getAction() != Action.RIGHT_CLICK_BLOCK) return;
        if (e.getClickedBlock().getType() != Material.CHEST) return;

        if (!(e.getClickedBlock().getState() instanceof Chest chest)) return;

        // Check whether this is an airdrop chest (PDC marker, corresponding to Arena.spawnAirdropCrate)
        if (!isAirdropChest(chest)) return;

        e.setCancelled(true);
        handleAirdropOpen(e.getPlayer(), chest);
    }

    /**
     * Checks whether this is an airdrop chest
     */
    private boolean isAirdropChest(Chest chest) {
        return chest.getPersistentDataContainer().has(HappyGhastWar.airdropKey, PersistentDataType.BYTE);
    }

    /**
     * Handles opening an airdrop chest
     */
    private void handleAirdropOpen(Player player, Chest chest) {
        Arena arena = null;

        // Find the arena the player is in
        for (Arena a : HappyGhastWar.arenas.values()) {
            if (a.getPlayers().contains(player)) {
                arena = a;
                break;
            }
        }

        if (arena == null) return;

        // Play the opening sound effect
        SoundUtil.play(player, "airdrop-open", Sound.ENTITY_ITEM_PICKUP, 1.0f, 1.0f);
        player.getWorld().spawnParticle(Particle.HAPPY_VILLAGER, chest.getLocation().clone().add(0.5, 1, 0.5), 10, 0.5, 0.5, 0.5, 0);

        // Record the obtained items
        List<String> obtainedItems = new ArrayList<>();

        // Iterate over all items in the chest
        for (ItemStack item : chest.getInventory().getContents()) {
            if (item != null && item.getType() != Material.AIR) {
                // Add to the player's inventory
                player.getInventory().addItem(item);

                // Record item information
                String itemName = item.getType().name().toLowerCase().replace('_', ' ');
                obtainedItems.add("<gray>- " + item.getAmount() + "x " + itemName);
            }
        }

        // Send the list of obtained items
        if (!obtainedItems.isEmpty()) {
            Text.send(player, "<green><bold>【空投获得】<reset> 你获得了：");
            for (String item : obtainedItems) {
                Text.send(player, item);
            }
        } else {
            Text.send(player, "<gray>箱子是空的...");
        }

        // Broadcast that the airdrop was opened
        String teamColor = "";
        if (arena.getPlayerTeam(player) != null) {
            teamColor = arena.getPlayerTeam(player).getTeams().getColor().toString();
        }
        for (Player arenaPlayer : arena.getPlayers()) {
            Text.send(arenaPlayer, teamColor + player.getName() + " <green>获得了空投补给！");
        }

        // Statistics
        arena.getStatistics().recordAirdropCollected(player);

        // Extra experience reward
        player.giveExp(50);
        Text.send(player, "<yellow>额外奖励：+50 经验值");

        // Clear and remove the chest (removeAirdrop handles clearing the inventory, removing the block, and the record)
        chest.getInventory().clear();
        org.bukkit.Location blockLoc = chest.getBlock().getLocation();
        arena.consumeAirdrop(blockLoc);
        arena.removeAirdrop(blockLoc, null);

        // Remove the nearby floating airdrop label
        for (org.bukkit.entity.Entity entity : chest.getWorld().getNearbyEntities(blockLoc.clone().add(0.5, 1, 0.5), 2, 2, 2)) {
            if (entity instanceof org.bukkit.entity.TextDisplay textDisplay && Arena.AIRDROP_LABEL_TEXT.equals(textDisplay.text())) {
                entity.remove();
            }
        }
    }
}
