package top.sparkpixel.hgw.hud;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * HUD text rendering (V1 pure-logic test). Templates come from the hud.lines defaults in config.yml,
 * asserting the examples given in the task brief: global timer 06:17, border countdown 0:21, victory text "...ghast survived and wins 6:17".
 */
class HudLineTest {

    private static final String TIMER = "<yellow>{time}";
    private static final String BORDER = "<red>距下边界上升: <yellow>{border_time}";
    private static final String RESULT = "{winner_color}{winner}队乐魂存活获胜 <yellow>{end_time}";
    private static final String DRAW = "<gray>对局结束 <yellow>{end_time}";
    private static final String TEAM = "{team_color}{team}队乐魂 <green>✔{ghast_alive}";

    private static HudModel model(long elapsed, long nextShrink, String winner, boolean ended, long endSeconds) {
        return new HudModel("arena", ended ? "ENDING" : "PLAYING", "RED", "<red>", "红", 1, 1, 2,
                elapsed, nextShrink, 0, 720, winner, winner == null ? null : "<red>", winner, ended, endSeconds);
    }

    @Test
    void timerLineShowsTheGlobalClock() {
        assertEquals("<yellow>06:17", HudLine.render(TIMER, model(377, -1, null, false, 0)));
        assertTrue(model(377, -1, null, false, 0).hasTeam());
    }

    @Test
    void borderLineShowsTheCountdownToTheNextShrink() {
        assertEquals("<red>距下边界上升: <yellow>0:21", HudLine.render(BORDER, model(377, 21, null, false, 0)));
        HudModel waiting = model(377, 21, null, false, 0);
        assertTrue(waiting.hasBorderCountdown());

        // Shrinking or finished (nextShrink = -1): should not display the border countdown
        HudModel shrinking = model(377, -1, null, false, 0);
        assertFalse(shrinking.hasBorderCountdown());
        assertEquals("<red>距下边界上升: <yellow>", HudLine.render(BORDER, shrinking),
                "没有倒计时时 {border_time} 为空，由调用方决定不使用这一行");
    }

    @Test
    void resultLineMatchesTheVictoryExample() {
        String line = HudLine.render(RESULT, model(377, -1, "红", true, 377));
        assertEquals("<red>红队乐魂存活获胜 <yellow>6:17", line);
        assertTrue(model(377, -1, "红", true, 377).hasResult());
    }

    @Test
    void drawLineIsUsedWhenThereIsNoWinner() {
        assertEquals("<gray>对局结束 <yellow>6:17", HudLine.render(DRAW, model(377, -1, null, true, 377)));
        assertTrue(model(377, -1, null, true, 377).hasResult());
    }

    @Test
    void teamLineShowsTeamNameAndLivingGhasts() {
        assertEquals("<red>红队乐魂 <green>✔1", HudLine.render(TEAM, model(100, 30, null, false, 0)));
    }

    @Test
    void nullOptionalValuesRenderAsEmptyText() {
        HudModel bare = new HudModel(null, "WAIT", null, null, null, 0, 0, 0, 0, -1, 0, 0, null, null, null, false, 0);
        assertEquals("队乐魂存活获胜 <yellow>0:00", HudLine.render(RESULT, bare));
        assertEquals("", HudLine.render(TEAM, bare).replace("队乐魂 <green>✔0", ""));
        assertFalse(bare.hasTeam());
    }

    @Test
    void emptyOrMissingTemplateRendersNothing() {
        assertEquals("", HudLine.render(null, model(0, 0, null, false, 0)));
        assertEquals("", HudLine.render("", model(0, 0, null, false, 0)));
    }

    @Test
    void arenaAndCountPlaceholdersAreReplaced() {
        HudModel m = model(0, 0, null, false, 0);
        assertEquals("arena|2|1", HudLine.render("{arena}|{team_players}|{ghast_total}", m));
    }
}
