package top.sparkpixel.hgw.game.result;

import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.SkullMeta;
import top.sparkpixel.hgw.HappyGhastWar;
import top.sparkpixel.hgw.arena.Arena;
import top.sparkpixel.hgw.game.economy.RuleText;
import top.sparkpixel.hgw.game.stats.GameStatistics;
import top.sparkpixel.hgw.game.team.Team;
import top.sparkpixel.hgw.util.Language;
import top.sparkpixel.hgw.util.Text;

import java.util.List;
import java.util.Map;

/**
 * Result GUI (rule §3.5): opened for every player after a victory condition is triggered, showing the winner, each team, and each player's
 * kills / deaths / ghast damage / template uses. Read-only; does not involve any inventory operations.
 */
public final class ResultGUI {

    /** Identifies holders of the result GUI (other listeners use this to prevent taking items out of it) */
    public static final class Holder implements InventoryHolder {
        Inventory inventory;

        @Override
        public Inventory getInventory() {
            return inventory;
        }
    }

    private static final int SLOT_WINNER = 4;
    private static final int TEAM_START = 9;
    private static final int TEAM_END = 17;
    private static final int PLAYER_START = 18;

    private final HappyGhastWar plugin;
    private final Arena arena;

    public ResultGUI(HappyGhastWar plugin, Arena arena) {
        this.plugin = plugin;
        this.arena = arena;
    }

    public static boolean isResultInventory(Inventory inventory) {
        return inventory != null && inventory.getHolder(false) instanceof Holder;
    }

    public void show(Player viewer) {
        Language language = plugin.getLanguage(viewer);
        Holder holder = new Holder();
        holder.inventory = Bukkit.createInventory(holder, 54, RuleText.line(language, "result.title"));

        // Winner / draw
        Team winner = arena.getWinnerTeam();
        ItemStack banner = new ItemStack(winner == null ? Material.GRAY_BANNER : Material.WHITE_BANNER);
        long seconds = arena.getElapsedSeconds();
        banner.editMeta(meta -> {
            meta.displayName(winner == null ? RuleText.line(language, "result.draw")
                    : Text.mm(winner.getTeams().getColor() + winner.getTeams().getDisplayName()
                    + RuleText.raw(language, "result.winner")));
            meta.lore(List.of(RuleText.line(language, "result.duration",
                    String.valueOf(seconds / 60), String.valueOf(seconds % 60))));
        });
        holder.inventory.setItem(SLOT_WINNER, banner);

        List<Map.Entry<Player, GameStatistics.PlayerStats>> stats = arena.getStatistics().getAllStats();

        // Team summary: surviving ghasts, kills, ghast damage, template uses
        int slot = TEAM_START;
        for (Team team : arena.getTeams()) {
            if (slot >= TEAM_END) {
                break;
            }
            int kills = 0;
            double damage = 0;
            int templates = 0;
            for (Map.Entry<Player, GameStatistics.PlayerStats> entry : stats) {
                if (team.getPlayers().contains(entry.getKey())) {
                    kills += entry.getValue().getKills();
                    damage += entry.getValue().getGhastDamage();
                    templates += entry.getValue().getTemplatesUsed();
                }
            }
            String color = team.getTeams().getColor();
            ItemStack item = new ItemStack(woolOf(team.getTeams()));
            int teamKills = kills;
            int teamDamage = (int) damage;
            int teamTemplates = templates;
            item.editMeta(meta -> {
                meta.displayName(Text.mm(color + team.getTeams().getDisplayName() + RuleText.raw(language, "result.team")));
                meta.lore(List.of(
                        RuleText.line(language, "result.team-ghasts", String.valueOf(team.getGhasts().size())),
                        RuleText.line(language, "result.kills", String.valueOf(teamKills)),
                        RuleText.line(language, "result.ghast-damage", String.valueOf(teamDamage)),
                        RuleText.line(language, "result.templates", String.valueOf(teamTemplates))));
            });
            holder.inventory.setItem(slot++, item);
        }

        // Per player
        slot = PLAYER_START;
        for (Map.Entry<Player, GameStatistics.PlayerStats> entry : stats) {
            if (slot >= holder.inventory.getSize()) {
                break;
            }
            Player player = entry.getKey();
            GameStatistics.PlayerStats s = entry.getValue();
            Team team = arena.getPlayerTeam(player);
            String color = team == null ? "<gray>" : team.getTeams().getColor();
            ItemStack head = new ItemStack(Material.PLAYER_HEAD);
            head.editMeta(SkullMeta.class, meta -> {
                meta.setPlayerProfile(Bukkit.createProfile(player.getUniqueId(), player.getName()));
                meta.displayName(Text.mm(color + player.getName()));
                meta.lore(List.of(
                        RuleText.line(language, "result.kills", String.valueOf(s.getKills())),
                        RuleText.line(language, "result.deaths", String.valueOf(s.getDeaths())),
                        RuleText.line(language, "result.ghast-damage", String.valueOf((int) s.getGhastDamage())),
                        RuleText.line(language, "result.templates", String.valueOf(s.getTemplatesUsed()))));
            });
            holder.inventory.setItem(slot++, head);
        }
        viewer.openInventory(holder.inventory);
    }

    private static Material woolOf(Arena.Teams team) {
        return switch (team) {
            case RED -> Material.RED_WOOL;
            case BLUE -> Material.BLUE_WOOL;
            case GREEN -> Material.GREEN_WOOL;
            case YELLOW -> Material.YELLOW_WOOL;
            case PURPLE -> Material.PURPLE_WOOL;
            case WHITE -> Material.WHITE_WOOL;
            case GOLD -> Material.ORANGE_WOOL;
            case AQUA -> Material.CYAN_WOOL;
        };
    }
}
