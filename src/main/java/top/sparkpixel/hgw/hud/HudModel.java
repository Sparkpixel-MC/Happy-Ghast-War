package top.sparkpixel.hgw.hud;

/**
 * An immutable HUD snapshot for a single player at a single moment.
 * <p>
 * Built by the main thread; only read by the render thread (built-in BossBar/action bar) and Custom Nameplates' placeholder reader thread.
 * Fields cover only the four categories of elements described in the requirements and carry no extra information.
 *
 * @param phase            WAIT / COUNTDOWN / PLAYING / ENDING
 * @param elapsedSeconds   Global timer: seconds since the match started
 * @param nextShrinkSeconds Seconds until the next border rise; -1 when there is no pending rise (currently shrinking or already ended)
 * @param shrinkRemainingSeconds Seconds until the scheduled end of the shrink (used for BossBar progress)
 * @param shrinkTotalSeconds Total seconds of the shrink schedule (used for BossBar progress)
 * @param winnerDisplay    Display name of the winning team at settlement; null if there is no winner
 * @param ended            Whether the match has entered settlement
 * @param endSeconds       Global timer value at the settlement moment
 */
public record HudModel(
        String arenaName,
        String phase,
        String teamId,
        String teamColor,
        String teamDisplay,
        int ghastAlive,
        int ghastTotal,
        int teamPlayersAlive,
        long elapsedSeconds,
        long nextShrinkSeconds,
        long shrinkRemainingSeconds,
        long shrinkTotalSeconds,
        String winnerId,
        String winnerColor,
        String winnerDisplay,
        boolean ended,
        long endSeconds) {

    /** Whether to display the "time until next border rise" countdown */
    public boolean hasBorderCountdown() {
        return nextShrinkSeconds >= 0 && !ended;
    }

    public boolean hasResult() {
        return ended;
    }

    public boolean hasTeam() {
        return teamId != null;
    }
}
