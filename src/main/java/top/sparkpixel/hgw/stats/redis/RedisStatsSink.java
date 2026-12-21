package top.sparkpixel.hgw.stats.redis;

import top.sparkpixel.hgw.stats.GameResult;
import top.sparkpixel.hgw.stats.StatsSink;

import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.logging.Logger;

/**
 * Cross-server stats sync (Redis).
 * <p>
 * PostgreSQL (or another JDBC database) stores the full record of each match; Redis stores each player's cumulative record across <b>all servers</b>,
 * so that when a player runs {@code /gw stats} on any game server, they see the network-wide totals rather than the current match's data.
 * <ul>
 *   <li>At the end of each match: first register the match ID for deduplication, then add each player's values to {@code <prefix>player:<uuid>} (Hash),
 *       and publish the full match record to {@code <channel>} for the lobby or other plugins that need real-time data to subscribe to;</li>
 *   <li>Deduplicate by match ID: replaying the same match record does not add it twice;</li>
 *   <li>{@code <prefix>name:<lowercase name>} stores the name-to-UUID mapping for lookup by name.</li>
 * </ul>
 * This class is only called by the stats thread.
 */
public final class RedisStatsSink implements StatsSink {

    /** Field names in the Hash (order is display order) */
    public static final List<String> FIELDS = List.of("games", "wins", "kills", "deaths", "ghast_damage",
            "resources_mined", "upgrades", "airdrops", "ghast_rides", "play_time_seconds");

    private final RespClient client;
    private final String prefix;
    private final String channel;
    private final Logger logger;

    public RedisStatsSink(RespClient client, String prefix, String channel, Logger logger) {
        this.client = client;
        String base = prefix == null || prefix.isBlank() ? "hgw:stats:" : prefix.trim();
        this.prefix = base.endsWith(":") ? base : base + ":";
        this.channel = channel == null || channel.isBlank() ? "hgw:stats:results" : channel.trim();
        this.logger = logger;
    }

    @Override
    public String name() {
        return "redis";
    }

    @Override
    public void open() throws Exception {
        client.connect();
        client.call("PING");
    }

    @Override
    public void write(GameResult result) throws Exception {
        // Deduplication: SADD returning 1 means this is the first write for this match; returning 0 means it was already synced (e.g. on startup replay), so skip
        Object fresh = client.call("SADD", prefix + "games", result.getGameId());
        if (!String.valueOf(1L).equals(String.valueOf(fresh))) {
            return;
        }
        long now = System.currentTimeMillis();
        for (GameResult.PlayerLine line : result.getPlayers()) {
            UUID id = line.uuid();
            if (id == null) {
                continue;
            }
            String key = prefix + "player:" + id;
            long damage = Math.round(line.ghastDamage());
            client.call("HINCRBY", key, "games", "1");
            if (line.outcome() == GameResult.Outcome.WIN) {
                client.call("HINCRBY", key, "wins", "1");
            }
            client.call("HINCRBY", key, "kills", String.valueOf(line.kills()));
            client.call("HINCRBY", key, "deaths", String.valueOf(line.deaths()));
            client.call("HINCRBY", key, "ghast_damage", String.valueOf(damage));
            client.call("HINCRBY", key, "resources_mined", String.valueOf(line.resourcesMined()));
            client.call("HINCRBY", key, "upgrades", String.valueOf(line.upgrades()));
            client.call("HINCRBY", key, "airdrops", String.valueOf(line.airdrops()));
            client.call("HINCRBY", key, "ghast_rides", String.valueOf(line.ghastRides()));
            client.call("HINCRBY", key, "play_time_seconds", String.valueOf(line.playTimeSeconds()));
            client.call("HSET", key, "last_seen", String.valueOf(now));
            if (line.name() != null && !line.name().isBlank()) {
                client.call("HSET", key, "name", line.name());
                client.call("SET", prefix + "name:" + line.name().toLowerCase(Locale.ROOT), id.toString());
            }
        }
        // Real-time notification: full match record (subscribers decide how to use it)
        client.call("PUBLISH", channel, result.toJson());
        logger.fine(() -> "Stats result " + result.getGameId() + " synced to Redis");
    }

    /** A player's cumulative record; missing fields default to "0". Throws if Redis is unavailable */
    public Map<String, String> totals(UUID player) throws Exception {
        Object reply = client.call("HGETALL", prefix + "player:" + player);
        Map<String, String> values = new HashMap<>();
        if (reply instanceof List<?> items) {
            for (int i = 0; i + 1 < items.size(); i += 2) {
                values.put(String.valueOf(items.get(i)), String.valueOf(items.get(i + 1)));
            }
        }
        for (String field : FIELDS) {
            values.putIfAbsent(field, "0");
        }
        return values;
    }

    /** Looks up UUID by player name (case-insensitive); returns null if no record exists */
    public UUID uuidByName(String name) throws Exception {
        Object reply = client.call("GET", prefix + "name:" + (name == null ? "" : name.toLowerCase(Locale.ROOT)));
        if (reply == null) {
            return null;
        }
        try {
            return UUID.fromString(String.valueOf(reply));
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    /** Whether the connection is available (does not throw on failure) */
    public boolean ping() {
        return client.ping();
    }

    String prefix() {
        return prefix;
    }

    @Override
    public void close() {
        client.close();
    }
}
