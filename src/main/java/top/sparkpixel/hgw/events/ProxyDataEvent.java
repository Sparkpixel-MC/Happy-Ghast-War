package top.sparkpixel.hgw.events;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import top.sparkpixel.hgw.HappyGhastWar;
import top.sparkpixel.hgw.api.ClientDataReceiveEvent;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Join instructions sent down by the proxy (cross-server entry point).
 * <p>
 * Flow: the proxy sends {@code {"type":"join","player":"<uuid>","arena":"<optional arena>"}} before the player arrives;
 * this class only validates and buffers it (it may come from a socket thread, so it only reads/writes concurrent containers and touches no Bukkit objects),
 * and once the player actually joins this server, it is handed to {@code JoinService} on the main thread for assignment.
 * <p>
 * Buffered entries have a TTL and a count cap so they do not accumulate indefinitely when the player never comes online or the proxy sends duplicates.
 * How the proxy delivers instructions to this plugin (plugin messaging / socket, or the specific FancyNPCs mechanism) needs user confirmation;
 * this class only defines the data format and does not assume the other side's implementation.
 */
public class ProxyDataEvent implements Listener {

    /** How long a pending join instruction is kept at most (discarded if the player does not join this server in time) */
    private static final long PENDING_TTL_MILLIS = 120_000L;
    /** Upper limit on pending instructions (prevents forged/duplicate sends from exhausting memory) */
    private static final int PENDING_MAX = 256;

    private record Pending(String arena, long receivedAt) {}

    /**
     * uuid -> pending instruction. Shared across listener instances: even if the listener is registered repeatedly, the same instruction is only taken by the first handler.
     */
    private static final Map<String, Pending> PENDING_JOINS = new ConcurrentHashMap<>();

    private final HappyGhastWar ghastWar;

    public ProxyDataEvent(HappyGhastWar ghastWar){
        this.ghastWar = ghastWar;
    }

    /** Clears the buffer on plugin disable to avoid processing old instructions from the previous round after reload */
    public static void clearPending() {
        PENDING_JOINS.clear();
    }

    @EventHandler
    public void proxydata(ClientDataReceiveEvent e){
        String raw = e.getData();
        JsonObject jsonObject;
        try {
            jsonObject = JsonParser.parseString(raw).getAsJsonObject();
        } catch (Exception ex) {
            // Do not echo the raw content: the proxy data format is not controlled by this plugin
            ghastWar.getLogger().warning("Received malformed proxy data (" + (raw == null ? 0 : raw.length()) + " chars); ignored.");
            return;
        }
        JsonElement typeElement = jsonObject.get("type");
        if (typeElement == null || !typeElement.isJsonPrimitive() || !"join".equals(typeElement.getAsString())) return;

        JsonElement playerElement = jsonObject.get("player");
        if (playerElement == null || !playerElement.isJsonPrimitive()) return;
        String uuid = playerElement.getAsString();
        try {
            UUID.fromString(uuid);
        } catch (IllegalArgumentException ex) {
            ghastWar.getLogger().warning("Proxy join request carried an invalid player uuid; ignored.");
            return;
        }
        JsonElement arenaElement = jsonObject.get("arena");
        String arena = arenaElement != null && arenaElement.isJsonPrimitive() ? arenaElement.getAsString() : null;

        purgeExpired();
        if (PENDING_JOINS.size() >= PENDING_MAX && !PENDING_JOINS.containsKey(uuid)) {
            ghastWar.getLogger().warning("Proxy join queue is full (" + PENDING_MAX + "); dropped a request for " + uuid);
            return;
        }
        PENDING_JOINS.put(uuid, new Pending(arena, System.currentTimeMillis()));
    }

    /** Discards instructions past their TTL */
    private static void purgeExpired() {
        long now = System.currentTimeMillis();
        List<String> expired = new ArrayList<>();
        for (Map.Entry<String, Pending> entry : PENDING_JOINS.entrySet()) {
            if (now - entry.getValue().receivedAt() > PENDING_TTL_MILLIS) {
                expired.add(entry.getKey());
            }
        }
        for (String key : expired) {
            PENDING_JOINS.remove(key);
        }
    }

    @EventHandler
    public void join(PlayerJoinEvent e){
        Pending pending = PENDING_JOINS.remove(e.getPlayer().getUniqueId().toString());
        if (pending == null || System.currentTimeMillis() - pending.receivedAt() > PENDING_TTL_MILLIS) {
            return;
        }
        ghastWar.getJoinService().handleProxyJoin(e.getPlayer(), pending.arena());
    }

    /** For diagnostics: current number of buffered pending instructions */
    public static int pendingCount() {
        return PENDING_JOINS.size();
    }
}
