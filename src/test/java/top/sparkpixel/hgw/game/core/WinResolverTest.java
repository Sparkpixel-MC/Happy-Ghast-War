package top.sparkpixel.hgw.game.core;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Win/loss resolution (V1 pure-logic test). Corresponds to GAME_RULES §2:
 * 2.1 the last remaining team wins; 2.2 losing all ghasts eliminates a team; 2.3 when time runs out, compare surviving ghasts → ghast health → kills in that order.
 */
class WinResolverTest {

    private static WinResolver.TeamState team(String id, int players, int ghasts, double health, int kills) {
        return new WinResolver.TeamState(id, players, ghasts, health, kills);
    }

    @Test
    void gameKeepsRunningWhileTwoOrMoreTeamsAreAlive() {
        WinResolver.Verdict verdict = WinResolver.evaluate(
                List.of(team("RED", 4, 1, 200, 3), team("BLUE", 4, 1, 180, 1), team("GREEN", 2, 1, 90, 0)),
                Set.of());
        assertEquals(WinResolver.Verdict.RUNNING, verdict);
        assertNull(verdict.winnerId());
        assertFalse(verdict.finished());
        assertTrue(verdict.newlyEliminated().isEmpty());
    }

    @Test
    void lastTeamStandingWins() {
        WinResolver.Verdict verdict = WinResolver.evaluate(
                List.of(team("RED", 4, 1, 120, 5), team("BLUE", 0, 1, 200, 2)),
                Set.of("BLUE"));
        assertEquals("RED", verdict.winnerId());
        assertTrue(verdict.finished());
        assertEquals("last-team", verdict.reason());
        assertTrue(verdict.newlyEliminated().isEmpty(), "BLUE was already known to be eliminated");
    }

    @Test
    void teamWhoseGhastsAreAllDeadIsEliminatedEvenWithPlayersLeft() {
        WinResolver.Verdict verdict = WinResolver.evaluate(
                List.of(team("RED", 4, 1, 200, 0), team("BLUE", 4, 0, 0, 0), team("GREEN", 3, 1, 200, 0)),
                Set.of());
        assertFalse(verdict.finished(), "two teams remain");
        assertEquals(List.of("BLUE"), verdict.newlyEliminated(), "规则 2.2：乐魂全灭 → 淘汰");
    }

    @Test
    void teamWithNoPlayersIsEliminated() {
        WinResolver.Verdict verdict = WinResolver.evaluate(
                List.of(team("RED", 0, 1, 200, 0), team("BLUE", 4, 1, 200, 0)),
                Set.of());
        assertEquals("BLUE", verdict.winnerId());
        assertEquals(List.of("RED"), verdict.newlyEliminated());
    }

    @Test
    void lastTwoTeamsDyingTogetherIsADraw() {
        WinResolver.Verdict verdict = WinResolver.evaluate(
                List.of(team("RED", 4, 0, 0, 0), team("BLUE", 0, 1, 200, 0)),
                Set.of());
        assertTrue(verdict.finished());
        assertNull(verdict.winnerId());
        assertEquals("all-eliminated", verdict.reason());
        assertEquals(List.of("RED", "BLUE"), verdict.newlyEliminated());
    }

    @Test
    void previouslyEliminatedTeamsAreNotReportedAgain() {
        WinResolver.Verdict verdict = WinResolver.evaluate(
                List.of(team("RED", 4, 1, 200, 0), team("BLUE", 0, 0, 0, 0), team("GREEN", 0, 0, 0, 0), team("WHITE", 4, 1, 200, 0)),
                Set.of("GREEN"));
        assertFalse(verdict.finished());
        assertEquals(List.of("BLUE"), verdict.newlyEliminated());
    }

    @Test
    void emptyInputEndsTheGameWithoutAWinner() {
        WinResolver.Verdict verdict = WinResolver.evaluate(List.of(), Set.of());
        assertTrue(verdict.finished());
        assertNull(verdict.winnerId());
    }

    @Test
    void timeoutIsDecidedByGhastCountFirst() {
        WinResolver.Verdict verdict = WinResolver.resolveTimeout(
                List.of(team("RED", 4, 2, 50, 0), team("BLUE", 4, 1, 400, 99)));
        assertEquals("RED", verdict.winnerId());
        assertEquals("timeout-ghasts", verdict.reason());
    }

    @Test
    void timeoutFallsBackToGhastHealthWhenGhastCountsTie() {
        WinResolver.Verdict verdict = WinResolver.resolveTimeout(
                List.of(team("RED", 4, 1, 120.5, 0), team("BLUE", 4, 1, 120.0, 40)));
        assertEquals("RED", verdict.winnerId());
        assertEquals("timeout-health", verdict.reason());
    }

    @Test
    void timeoutFallsBackToKillsWhenCountsAndHealthTie() {
        WinResolver.Verdict verdict = WinResolver.resolveTimeout(
                List.of(team("RED", 4, 1, 100, 7), team("BLUE", 4, 1, 100, 3), team("GREEN", 2, 1, 100, 3)));
        assertEquals("RED", verdict.winnerId());
        assertEquals("timeout-kills", verdict.reason());
    }

    @Test
    void timeoutIsATieWhenEverythingIsEqual() {
        WinResolver.Verdict verdict = WinResolver.resolveTimeout(
                List.of(team("RED", 4, 1, 100, 5), team("BLUE", 4, 1, 100, 5)));
        assertTrue(verdict.finished());
        assertNull(verdict.winnerId());
        assertEquals("timeout-tie", verdict.reason());
    }

    @Test
    void timeoutWithASingleSurvivorAwardsTheWin() {
        WinResolver.Verdict verdict = WinResolver.resolveTimeout(List.of(team("RED", 2, 1, 10, 0)));
        assertEquals("RED", verdict.winnerId());
        assertEquals("last-team", verdict.reason());
    }

    @Test
    void tiesDoNotDependOnIterationOrder() {
        // 3 teams: two teams tie for the highest kill count → must not pick one arbitrarily; it should fall through to a tie
        WinResolver.Verdict verdict = WinResolver.resolveTimeout(
                List.of(team("GREEN", 4, 1, 100, 1), team("BLUE", 4, 1, 100, 5), team("RED", 4, 1, 100, 5)));
        assertNull(verdict.winnerId());
        assertEquals("timeout-tie", verdict.reason());
    }

    @Test
    void idsHelperKeepsInsertionOrder() {
        Set<String> ids = WinResolver.ids(List.of("RED", "BLUE", "RED"));
        assertEquals(List.of("RED", "BLUE"), List.copyOf(ids));
    }
}
