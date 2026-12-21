package top.sparkpixel.hgw.hud;

import top.sparkpixel.hgw.game.core.GameClock;

/**
 * HUD text template rendering. Templates are MiniMessage strings, with placeholders:
 * <pre>
 *   {time}         global timer, 06:17
 *   {border_time}  border rise countdown, 0:21
 *   {end_time}     result time, 6:17
 *   {team} {team_color} {ghast_alive} {ghast_total} {team_players}
 *   {winner} {winner_color} {arena}
 * </pre>
 */
public final class HudLine {

    private HudLine() {
    }

    public static String render(String template, HudModel model) {
        if (template == null || template.isEmpty()) {
            return "";
        }
        String s = template;
        s = s.replace("{time}", GameClock.padded(model.elapsedSeconds()));
        s = s.replace("{border_time}", model.nextShrinkSeconds() < 0 ? "" : GameClock.shortForm(model.nextShrinkSeconds()));
        s = s.replace("{end_time}", GameClock.shortForm(model.endSeconds()));
        s = s.replace("{team_color}", nvl(model.teamColor()));
        s = s.replace("{team}", nvl(model.teamDisplay()));
        s = s.replace("{ghast_alive}", String.valueOf(model.ghastAlive()));
        s = s.replace("{ghast_total}", String.valueOf(model.ghastTotal()));
        s = s.replace("{team_players}", String.valueOf(model.teamPlayersAlive()));
        s = s.replace("{winner_color}", nvl(model.winnerColor()));
        s = s.replace("{winner}", nvl(model.winnerDisplay()));
        s = s.replace("{arena}", nvl(model.arenaName()));
        return s;
    }

    private static String nvl(String s) {
        return s == null ? "" : s;
    }
}
