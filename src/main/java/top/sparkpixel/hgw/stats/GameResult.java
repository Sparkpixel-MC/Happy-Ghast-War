package top.sparkpixel.hgw.stats;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Statistics record for a single match (immutable). One per match, with per-player metrics.
 * <p>
 * Fields: match ID, server, map, start/end timestamps, duration, winning team, end reason, and for each player:
 * UUID / name / team / kills / deaths / ghast damage / resources mined / upgrades / airdrops / ghast rides / time present / outcome.
 * Serialization uses explicit field reads/writes without reflection, making it easy for external systems to parse with a fixed schema.
 */
public final class GameResult {

    public enum Outcome {
        /** The player's team won */
        WIN,
        /** The player's team lost but lasted until the end */
        LOSE,
        /** No winner */
        DRAW,
        /** The player's team was eliminated mid-match */
        ELIMINATED,
        /** Left before the match ended */
        QUIT,
        /** The match was aborted (admin reset / server shutdown); no win or loss counted */
        ABORTED,
        /** Unknown (historical data) */
        UNKNOWN
    }

    public record PlayerLine(
            UUID uuid,
            String name,
            String team,
            int kills,
            int deaths,
            double ghastDamage,
            int resourcesMined,
            int upgrades,
            int airdrops,
            int ghastRides,
            long playTimeSeconds,
            Outcome outcome) {
    }

    public static final int SCHEMA_VERSION = 1;

    private final String gameId;
    private final String server;
    private final String map;
    private final long startTs;
    private final long endTs;
    private final long durationSeconds;
    private final String winnerTeam;
    private final Outcome outcome;
    private final String endReason;
    private final List<PlayerLine> players;

    public GameResult(String gameId, String server, String map, long startTs, long endTs,
                      String winnerTeam, Outcome outcome, String endReason, List<PlayerLine> players) {
        this.gameId = gameId;
        this.server = server;
        this.map = map;
        this.startTs = startTs;
        this.endTs = endTs;
        this.durationSeconds = Math.max(0, (endTs - startTs) / 1000);
        this.winnerTeam = winnerTeam;
        this.outcome = outcome == null ? Outcome.UNKNOWN : outcome;
        this.endReason = endReason;
        this.players = List.copyOf(players == null ? List.of() : players);
    }

    public String getGameId() {
        return gameId;
    }

    public String getServer() {
        return server;
    }

    public String getMap() {
        return map;
    }

    public long getStartTs() {
        return startTs;
    }

    public long getEndTs() {
        return endTs;
    }

    public long getDurationSeconds() {
        return durationSeconds;
    }

    /** Winning team ID; null on a draw or when there is no winner */
    public String getWinnerTeam() {
        return winnerTeam;
    }

    public Outcome getOutcome() {
        return outcome;
    }

    public String getEndReason() {
        return endReason;
    }

    public List<PlayerLine> getPlayers() {
        return players;
    }

    /** List of missing required fields; empty means the record is complete */
    public List<String> missingFields() {
        List<String> missing = new ArrayList<>();
        if (isBlank(gameId)) {
            missing.add("gameId");
        }
        if (isBlank(server)) {
            missing.add("server");
        }
        if (isBlank(map)) {
            missing.add("map");
        }
        if (startTs <= 0) {
            missing.add("startTs");
        }
        if (endTs < startTs) {
            missing.add("endTs");
        }
        if (outcome == Outcome.UNKNOWN) {
            missing.add("outcome");
        }
        if (endReason == null) {
            missing.add("endReason");
        }
        for (PlayerLine line : players) {
            String prefix = "players[" + (line.uuid() == null ? "?" : line.uuid()) + "].";
            if (line.uuid() == null) {
                missing.add(prefix + "uuid");
            }
            if (isBlank(line.name())) {
                missing.add(prefix + "name");
            }
            if (isBlank(line.team())) {
                missing.add(prefix + "team");
            }
            if (line.outcome() == null || line.outcome() == Outcome.UNKNOWN) {
                missing.add(prefix + "outcome");
            }
        }
        return missing;
    }

    public String toJson() {
        JsonObject o = new JsonObject();
        o.addProperty("schema", SCHEMA_VERSION);
        o.addProperty("gameId", gameId);
        o.addProperty("server", server);
        o.addProperty("map", map);
        o.addProperty("startTs", startTs);
        o.addProperty("endTs", endTs);
        o.addProperty("durationSeconds", durationSeconds);
        if (winnerTeam == null) {
            o.add("winnerTeam", null);
        } else {
            o.addProperty("winnerTeam", winnerTeam);
        }
        o.addProperty("outcome", outcome.name());
        o.addProperty("endReason", endReason == null ? "" : endReason);
        JsonArray array = new JsonArray();
        for (PlayerLine line : players) {
            JsonObject p = new JsonObject();
            p.addProperty("uuid", line.uuid() == null ? "" : line.uuid().toString());
            p.addProperty("name", line.name());
            p.addProperty("team", line.team());
            p.addProperty("kills", line.kills());
            p.addProperty("deaths", line.deaths());
            p.addProperty("ghastDamage", line.ghastDamage());
            p.addProperty("resourcesMined", line.resourcesMined());
            p.addProperty("upgrades", line.upgrades());
            p.addProperty("airdrops", line.airdrops());
            p.addProperty("ghastRides", line.ghastRides());
            p.addProperty("playTimeSeconds", line.playTimeSeconds());
            p.addProperty("outcome", line.outcome() == null ? Outcome.UNKNOWN.name() : line.outcome().name());
            array.add(p);
        }
        o.add("players", array);
        return o.toString();
    }

    /** Restores from JSON; throws {@link IllegalArgumentException} if the structure is invalid */
    public static GameResult fromJson(String json) {
        JsonObject o = JsonParser.parseString(json).getAsJsonObject();
        JsonArray array = o.has("players") ? o.getAsJsonArray("players") : new JsonArray();
        List<PlayerLine> lines = new ArrayList<>(array.size());
        for (JsonElement element : array) {
            JsonObject p = element.getAsJsonObject();
            String uuidRaw = str(p, "uuid");
            lines.add(new PlayerLine(
                    isBlank(uuidRaw) ? null : UUID.fromString(uuidRaw),
                    str(p, "name"),
                    str(p, "team"),
                    p.has("kills") ? p.get("kills").getAsInt() : 0,
                    p.has("deaths") ? p.get("deaths").getAsInt() : 0,
                    p.has("ghastDamage") ? p.get("ghastDamage").getAsDouble() : 0,
                    p.has("resourcesMined") ? p.get("resourcesMined").getAsInt() : 0,
                    p.has("upgrades") ? p.get("upgrades").getAsInt() : 0,
                    p.has("airdrops") ? p.get("airdrops").getAsInt() : 0,
                    p.has("ghastRides") ? p.get("ghastRides").getAsInt() : 0,
                    p.has("playTimeSeconds") ? p.get("playTimeSeconds").getAsLong() : 0,
                    parseOutcome(str(p, "outcome"))));
        }
        return new GameResult(
                str(o, "gameId"),
                str(o, "server"),
                str(o, "map"),
                o.has("startTs") ? o.get("startTs").getAsLong() : 0,
                o.has("endTs") ? o.get("endTs").getAsLong() : 0,
                o.has("winnerTeam") && !o.get("winnerTeam").isJsonNull() ? o.get("winnerTeam").getAsString() : null,
                parseOutcome(str(o, "outcome")),
                str(o, "endReason"),
                lines);
    }

    private static Outcome parseOutcome(String s) {
        if (isBlank(s)) {
            return Outcome.UNKNOWN;
        }
        try {
            return Outcome.valueOf(s);
        } catch (IllegalArgumentException e) {
            return Outcome.UNKNOWN;
        }
    }

    private static String str(JsonObject o, String key) {
        return o.has(key) && !o.get(key).isJsonNull() ? o.get(key).getAsString() : "";
    }

    private static boolean isBlank(String s) {
        return s == null || s.isBlank();
    }
}
