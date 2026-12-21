package top.sparkpixel.hgw.commands.gw.impl.admin;

import top.sparkpixel.hgw.HappyGhastWar;
import top.sparkpixel.hgw.arena.Arena;
import top.sparkpixel.hgw.arena.ArenaConfig;
import top.sparkpixel.hgw.commands.gw.GWCommand;
import top.sparkpixel.hgw.util.Text;
import org.bukkit.GameMode;
import org.bukkit.World;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.io.IOException;
import java.util.List;
import java.util.stream.Stream;

/**
 * /gw admin create &lt;world name&gt; &lt;display name&gt; (Rules §16).
 * <p>
 * Flow: validate the world name and template file → asynchronously open the world from the template (callback on the main thread) → write arena config → register the arena.
 * World names may only contain lowercase letters, digits, underscores, hyphens, dots, and slashes: Bukkit's NamespacedKey and similar APIs reject uppercase letters,
 * so worlds with uppercase letters in their names previously failed to register "after the world was already loaded" (audit H-04).
 */
public class Create extends GWCommand {
    public Create(){
        super("create");
    }

    public void evaluate(HappyGhastWar ghastWar, Player sender, String s, List<String> params) throws IOException {
        if (params.size() < 2){
            Text.send(sender, ghastWar.getLanguage(sender).getContent("commands.missRequireData"));
            return;
        }
        String arenaName = params.get(0);
        String mapName = params.get(1);

        if (HappyGhastWar.arenas.containsKey(arenaName)){
            Text.send(sender, ghastWar.getLanguage(sender).getContent("commands.gameCreateSuccess").replace("&a","&c 已存在"));
            return;
        }
        if (!arenaName.matches("[a-z0-9_./-]{1,64}")){
            Text.send(sender, "<red>世界名称只能包含小写字母、数字、下划线、短横线、点或斜杠：" + arenaName);
            return;
        }
        if (ghastWar.lifecycle() == null || !ghastWar.lifecycle().templateExists(arenaName)){
            Text.send(sender, ghastWar.getLanguage(sender).getContent("commands.world-not-found"));
            Text.send(sender, "<yellow>查找目录：" + (ghastWar.lifecycle() == null ? "?" : ghastWar.lifecycle().getTemplateFolder().getAbsolutePath()));
            Text.send(sender, "<yellow>可用模板：" + String.join(", ", ghastWar.lifecycle() == null ? List.of() : ghastWar.lifecycle().listTemplates()));
            return;
        }

        sender.sendMessage("Creating...");
        ghastWar.lifecycle().open(arenaName).whenComplete((world, error) -> {
            if (!sender.isOnline()){
                return;
            }
            if (world == null || error != null){
                Text.send(sender, ghastWar.getLanguage(sender).getContent("commands.world-load-failed")
                        + (error == null ? "" : " " + error.getMessage()));
                return;
            }
            finish(ghastWar, sender, world, arenaName, mapName);
        });
    }

    /** After the world is open (main thread): apply rules, teleport the admin, write config, and register the arena */
    private static void finish(HappyGhastWar ghastWar, Player sender, World world, String arenaName, String mapName) {
        sender.teleport(world.getSpawnLocation());
        sender.setGameMode(GameMode.CREATIVE);

        // Create config
        ArenaConfig arenaConfig = new ArenaConfig(ghastWar);
        arenaConfig.loadArena(arenaName + ".yml");
        arenaConfig.init(mapName, world);

        // Create instance
        Arena arena = new Arena(ghastWar, arenaName, world, arenaConfig);
        HappyGhastWar.arenas.put(arenaName, arena);

        Text.send(sender, ghastWar.getLanguage(sender).getContent("commands.gameCreateSuccess"));
        Text.send(sender, "<gray>搭建阶段可用 /gw admin disable 关闭保护；完成后 /gw admin enable。");
    }

    @Override
    public void complete(HappyGhastWar ghastWar, CommandSender sender, String alias, List<String> params, List<String> suggestions) {
        if (params.size() == 1 && ghastWar.lifecycle() != null) {
            Stream<String> names = ghastWar.lifecycle().listTemplates().stream()
                    .filter(name -> !HappyGhastWar.arenas.containsKey(name));
            suggestByParameter(names, suggestions, params.getFirst());
        }
    }
}
