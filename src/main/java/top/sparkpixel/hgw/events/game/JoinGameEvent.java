package top.sparkpixel.hgw.events.game;

import top.sparkpixel.hgw.HappyGhastWar;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;

public class JoinGameEvent implements Listener {

    private final HappyGhastWar ghastWar;

    public JoinGameEvent(HappyGhastWar ghastWar){
        this.ghastWar = ghastWar;
    }

    @EventHandler
    public void joinFromServer(PlayerJoinEvent e){
        // Call once explicitly to ensure the language pack is cached for this player's locale
        ghastWar.getLanguage(e.getPlayer());
        // In waiting-world mode, players entering this server are assigned automatically by the scheduler (controlled by waiting.auto-join;
        // if the proxy also sends a join command, the scheduler yields to that command)
        ghastWar.getJoinService().handleServerJoin(e.getPlayer());
    }
}
