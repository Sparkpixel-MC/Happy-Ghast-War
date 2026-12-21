package top.sparkpixel.hgw.game.core;

/**
 * Match timer formatting. Pure logic, no Bukkit dependency.
 * <p>
 * Formats follow the textual examples in the requirements: global timer {@code 06:17} (minutes zero-padded);
 * border countdown {@code 0:21} and times in result text {@code 6:17} (minutes not zero-padded).
 */
public final class GameClock {

    private GameClock() {
    }

    /** Minutes zero-padded: {@code 06:17} */
    public static String padded(long totalSeconds) {
        long s = Math.max(0, totalSeconds);
        return String.format("%02d:%02d", s / 60, s % 60);
    }

    /** Minutes not zero-padded: {@code 6:17} */
    public static String shortForm(long totalSeconds) {
        long s = Math.max(0, totalSeconds);
        return (s / 60) + ":" + String.format("%02d", s % 60);
    }
}
