package top.sparkpixel.hgw.game.core;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** Timer formatting (V1 pure-logic test): HUD examples 06:17 and 6:17. */
class GameClockTest {

    @Test
    void paddedUsesTwoDigitMinutesAndSeconds() {
        assertEquals("00:00", GameClock.padded(0));
        assertEquals("00:09", GameClock.padded(9));
        assertEquals("06:17", GameClock.padded(377));
        assertEquals("12:34", GameClock.padded(754));
        assertEquals("60:00", GameClock.padded(3600), "超过一小时也按分钟累计");
    }

    @Test
    void shortFormDropsTheLeadingZeroOfMinutes() {
        assertEquals("0:21", GameClock.shortForm(21));
        assertEquals("6:17", GameClock.shortForm(377));
        assertEquals("12:34", GameClock.shortForm(754));
        assertEquals("0:00", GameClock.shortForm(0));
    }

    @Test
    void negativeInputIsTreatedAsZero() {
        assertEquals("00:00", GameClock.padded(-5));
        assertEquals("0:00", GameClock.shortForm(-1));
    }
}
