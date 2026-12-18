package com.nareshjagriya.tvtown;

import org.junit.Test;
import static org.junit.Assert.*;

public class RemindersTest {
    @Test public void releaseDueOnlyAtOrAfterReleaseInstant() {
        assertFalse(Reminders.releaseDue(0, false, Long.MAX_VALUE));
        assertFalse(Reminders.releaseDue(2_000, false, 1_999));
        assertTrue(Reminders.releaseDue(2_000, false, 2_000));
        assertTrue(Reminders.releaseDue(2_000, false, 5_000));
    }
    @Test public void notifiedReleaseNeverFiresTwice() {
        assertFalse(Reminders.releaseDue(2_000, true, 5_000));
    }
    @Test public void entryDueCombinesReleaseAndArrival() {
        Reminders.Entry e = new Reminders.Entry("k", "movie", "Example", 2026, 7, 5_000, 0);
        assertFalse(e.due(4_999));
        assertTrue(e.due(5_000));
        Reminders.markReleased(e);
        assertFalse(e.due(9_000));
        Reminders.markArrived(e, 42);
        assertFalse(e.due(9_000));   // both transitions consumed: never fires again
        Reminders.Entry arrived = new Reminders.Entry("k", "movie", "Example", 2026, 7, 5_000, 0);
        Reminders.markReleased(arrived);
        Reminders.markArrived(arrived, 42);
        assertFalse(arrived.due(9_000));
    }
    @Test public void tmdbDatesRoundTrip() {
        long ms = Services.dateMs("2026-12-25");
        assertTrue(ms > 0);
        assertEquals("2026-12-25", Services.dateText(ms));
        assertEquals(0, Services.dateMs("2026"));
        assertEquals(0, Services.dateMs("2026-13-40"));
        assertEquals(0, Services.dateMs(null));
        assertEquals("", Services.dateText(0));
    }
}
