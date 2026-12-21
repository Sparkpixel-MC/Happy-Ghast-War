package top.sparkpixel.hgw.stats;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Match record field completeness and serialization round-trip (V1 pure-logic test; no file writes, no database connections). */
class GameResultTest {

    private static final UUID A = UUID.nameUUIDFromBytes("player-a".getBytes());
    private static final UUID B = UUID.nameUUIDFromBytes("player-b".getBytes());

    private static GameResult complete() {
        List<GameResult.PlayerLine> players = List.of(
                new GameResult.PlayerLine(A, "Alice", "RED", 3, 1, 125.5, 12, 2, 1, 0, 754, GameResult.Outcome.WIN),
                new GameResult.PlayerLine(B, "Bob", "BLUE", 0, 4, 20.0, 3, 0, 0, 2, 300, GameResult.Outcome.LOSE));
        return new GameResult("gw1-arena-1700000000000", "gw1", "arena", 1_700_000_000_000L, 1_700_000_754_000L,
                "RED", GameResult.Outcome.WIN, "last-team", players);
    }

    @Test
    void completeRecordHasNoMissingFields() {
        assertTrue(complete().missingFields().isEmpty());
    }

    @Test
    void durationIsDerivedFromTheTimestampsInSeconds() {
        assertEquals(754, complete().getDurationSeconds());
    }

    @Test
    void everyRequiredFieldIsReportedWhenMissing() {
        GameResult bad = new GameResult("", "", "", 0, 0, null, null, null, List.of());
        assertEquals(List.of("gameId", "server", "map", "startTs", "outcome", "endReason"), bad.missingFields());
    }

    @Test
    void playerLinesAreCheckedToo() {
        List<GameResult.PlayerLine> players = List.of(
                new GameResult.PlayerLine(null, "", "", 0, 0, 0, 0, 0, 0, 0, 0, null));
        GameResult result = new GameResult("g", "s", "m", 1L, 2L, null, GameResult.Outcome.DRAW, "timeout-tie", players);
        assertEquals(List.of("players[?].uuid", "players[?].name", "players[?].team", "players[?].outcome"),
                result.missingFields());
    }

    @Test
    void nullOutcomeBecomesUnknown() {
        GameResult result = new GameResult("g", "s", "m", 1L, 2L, null, null, "admin", List.of());
        assertEquals(GameResult.Outcome.UNKNOWN, result.getOutcome());
        assertEquals(List.of("outcome"), result.missingFields());
    }

    @Test
    void jsonRoundTripKeepsEveryField() {
        GameResult original = complete();
        String json = original.toJson();
        GameResult back = GameResult.fromJson(json);

        assertEquals(original.getGameId(), back.getGameId());
        assertEquals(original.getServer(), back.getServer());
        assertEquals(original.getMap(), back.getMap());
        assertEquals(original.getStartTs(), back.getStartTs());
        assertEquals(original.getEndTs(), back.getEndTs());
        assertEquals(original.getDurationSeconds(), back.getDurationSeconds());
        assertEquals(original.getWinnerTeam(), back.getWinnerTeam());
        assertEquals(original.getOutcome(), back.getOutcome());
        assertEquals(original.getEndReason(), back.getEndReason());
        assertEquals(original.getPlayers(), back.getPlayers(), "玩家行逐字段一致（含 UUID 与结果）");
        assertTrue(back.missingFields().isEmpty());
    }

    @Test
    void drawWithoutWinnerSurvivesTheRoundTrip() {
        GameResult draw = new GameResult("g", "s", "m", 1L, 2L, null, GameResult.Outcome.DRAW, "timeout-tie", List.of());
        GameResult back = GameResult.fromJson(draw.toJson());
        assertNull(back.getWinnerTeam());
        assertEquals(GameResult.Outcome.DRAW, back.getOutcome());
        assertTrue(back.getPlayers().isEmpty());
    }

    @Test
    void jsonContainsTheFieldsTheDatabaseColumnsExpect() {
        JsonObject json = JsonParser.parseString(complete().toJson()).getAsJsonObject();
        assertEquals(GameResult.SCHEMA_VERSION, json.get("schema").getAsInt());
        assertEquals(2, json.getAsJsonArray("players").size());
        JsonObject first = json.getAsJsonArray("players").get(0).getAsJsonObject();
        for (String key : List.of("uuid", "name", "team", "kills", "deaths", "ghastDamage", "resourcesMined",
                "upgrades", "airdrops", "ghastRides", "playTimeSeconds", "outcome")) {
            assertTrue(first.has(key), "player line is missing '" + key + "'");
        }
        assertEquals(A.toString(), first.get("uuid").getAsString());
    }

    @Test
    void unknownOutcomeValuesDoNotBreakDeserialization() {
        String json = complete().toJson().replace("\"WIN\"", "\"SOMETHING_NEW\"");
        GameResult back = GameResult.fromJson(json);
        assertEquals(GameResult.Outcome.UNKNOWN, back.getOutcome());
        assertTrue(back.missingFields().contains("outcome"));
    }

    @Test
    void malformedJsonIsRejected() {
        assertThrows(RuntimeException.class, () -> GameResult.fromJson("not json"));
    }

    @Test
    void playerListIsCopiedSoLaterMutationCannotChangeTheRecord() {
        List<GameResult.PlayerLine> source = new ArrayList<>(complete().getPlayers());
        GameResult result = new GameResult("g", "s", "m", 1L, 2L, "RED", GameResult.Outcome.WIN, "last-team", source);
        source.clear();
        assertEquals(2, result.getPlayers().size());
        assertEquals(2, complete().getPlayers().size());
    }
}
