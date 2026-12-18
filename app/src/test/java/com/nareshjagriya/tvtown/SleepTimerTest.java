package com.nareshjagriya.tvtown;

import static org.junit.Assert.*;
import org.junit.Test;

public class SleepTimerTest {
    private long now = 1_000;
    private final SleepTimer t = new SleepTimer(() -> now);
    private static final long MIN = 60_000L;

    @Test public void aNewTimerIsOffAndTicksNothing() {
        assertFalse(t.armed());
        assertEquals(-1, t.remainingMs());
        assertEquals(0, t.minutesLeft());
        assertNull(t.countdown());
        assertEquals(SleepTimer.Event.NONE, t.tick());
    }

    @Test public void aCountdownRunsDownOnTheInjectedClock() {
        t.setMinutes(30);
        assertTrue(t.armed());
        assertEquals(30 * MIN, t.remainingMs());
        now += 10 * MIN;
        assertEquals(20 * MIN, t.remainingMs());
        assertEquals(20, t.minutesLeft());
    }

    @Test public void theCountdownTextIsMinutesAndSecondsThenHours() {
        assertEquals("15:00", SleepTimer.clockText(15 * MIN));
        assertEquals("0:59", SleepTimer.clockText(58_001));
        assertEquals("1:00", SleepTimer.clockText(59_001));   // a fraction of a second counts as the whole second
        assertEquals("1:00", SleepTimer.clockText(60_000));
        assertEquals("1:05:09", SleepTimer.clockText(65 * MIN + 9_000));
        assertEquals("0:00", SleepTimer.clockText(-5));
        t.setMinutes(15);
        assertEquals("Sleep in 15:00", t.countdown());
        now += 1_500;
        assertEquals("Sleep in 14:59", t.countdown());
    }

    @Test public void aMinuteBeforeTheEndWarnsOnceAndThenExpiresOnce() {
        t.setMinutes(15);
        assertEquals(SleepTimer.Event.NONE, t.tick());
        now += 14 * MIN;
        assertEquals(SleepTimer.Event.WARN, t.tick());
        assertEquals(SleepTimer.Event.NONE, t.tick());
        now += 30_000;
        assertEquals(SleepTimer.Event.NONE, t.tick());
        now += 30_000;
        assertEquals(SleepTimer.Event.EXPIRE, t.tick());
        assertFalse(t.armed());
        assertEquals(SleepTimer.Event.NONE, t.tick());
    }

    @Test public void aTimerFirstLookedAtAfterItsEndExpiresWithoutAWarning() {
        t.setMinutes(15);
        now += 20 * MIN;
        assertEquals(SleepTimer.Event.EXPIRE, t.tick());
        assertEquals(0, t.minutesLeft());
    }

    @Test public void settingANewTimerReplacesTheOldAndRearmsTheWarning() {
        t.setMinutes(15);
        now += 14 * MIN;
        assertEquals(SleepTimer.Event.WARN, t.tick());
        t.setMinutes(60);
        assertEquals(60 * MIN, t.remainingMs());
        assertEquals(SleepTimer.Event.NONE, t.tick());
        now += 59 * MIN;
        assertEquals(SleepTimer.Event.WARN, t.tick());
    }

    @Test public void cancelAndZeroTurnItOff() {
        t.setMinutes(30);
        t.cancel();
        assertFalse(t.armed());
        t.setMinutes(30);
        t.setMinutes(0);
        assertFalse(t.armed());
        t.setMinutes(-4);
        assertFalse(t.armed());
    }

    @Test public void controlCenterCyclesTheChoicesAndBackToOff() {
        int[] seen = new int[7];
        for (int i = 0; i < 7; i++) {
            seen[i] = t.armed() ? (int) (t.remainingMs() / MIN) : 0;
            t.cycle();
        }
        assertArrayEquals(new int[]{0, 15, 30, 60, 90, 120, 0}, seen);
        // The loop's last cycle() already moved off -> 15 (the cycle wraps);
        // the recorded 0 above is the back-to-off step. Timer behavior was
        // right; the old final assertion contradicted the loop.
        assertTrue(t.armed());
        assertEquals(15, t.remainingMs() / MIN);
    }

    @Test public void cyclingFromEndOfEpisodeGoesToOff() {
        t.setEndOfEpisode();
        t.cycle();
        assertFalse(t.armed());
    }

    @Test public void endOfEpisodeFiresOnlyWhenArmedAndOnlyOnce() {
        assertFalse(t.episodeEnded());
        t.setEndOfEpisode();
        assertTrue(t.armed());
        assertTrue(t.endOfEpisode());
        assertEquals(-1, t.remainingMs());
        assertEquals("Sleep at end of episode", t.countdown());
        assertEquals(SleepTimer.Event.NONE, t.tick());
        now += 500 * MIN;
        assertEquals(SleepTimer.Event.NONE, t.tick());
        assertTrue(t.episodeEnded());
        assertFalse(t.armed());
        assertFalse(t.episodeEnded());
    }

    @Test public void aCountdownIsNotSpentByATitleEnding() {
        t.setMinutes(30);
        assertFalse(t.episodeEnded());
        assertTrue(t.armed());
    }

    @Test public void endOfEpisodeAndACountdownReplaceEachOther() {
        t.setMinutes(30);
        t.setEndOfEpisode();
        assertEquals(-1, t.remainingMs());
        t.setMinutes(15);
        assertFalse(t.endOfEpisode());
        assertEquals(15 * MIN, t.remainingMs());
    }

    @Test public void thePickerOffersEndOfEpisodeOnlyForFilmsAndEpisodes() {
        assertArrayEquals(new String[]{"Off", "15 minutes", "30 minutes", "1 hour", "90 minutes", "2 hours"},
                SleepTimer.pickerLabels(false));
        String[] vod = SleepTimer.pickerLabels(true);
        assertEquals(7, vod.length);
        assertEquals("End of episode", vod[6]);
    }

    @Test public void thePickerAppliesRowsAndHighlightsTheCurrentOne() {
        assertEquals(0, t.pickerIndex());
        t.pick(3, false);
        assertEquals(60 * MIN, t.remainingMs());
        assertEquals(3, t.pickerIndex());
        t.pick(6, true);
        assertTrue(t.endOfEpisode());
        assertEquals(6, t.pickerIndex());
        t.pick(0, true);
        assertFalse(t.armed());
    }

    @Test public void aStalePickerRowArmsNothing() {
        t.pick(6, false);   // End of episode does not exist on live
        assertFalse(t.armed());
        t.pick(99, true);
        t.pick(-1, true);
        assertFalse(t.armed());
    }

    @Test public void theMinutesLeftNeverReadsZeroWhileTimed() {
        t.setMinutes(15);
        now += 15 * MIN - 1_000;
        assertEquals(1, t.minutesLeft());
    }
}
