package com.nareshjagriya.tvtown;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import org.junit.Test;
import static org.junit.Assert.*;

/** #66: each settings row that opens a subpage shows the state its subpage reads. */
public class SettingsValuesTest {

    @Test public void pauseLiveTvValueMatchesTheStoredBufferState() {
        // The live_buffer prefs pauseLiveSettings reads: enabled (default on) and mb (default 256).
        assertEquals("On · Buffer 256 MB", SettingsValues.pause(true, 256));
        assertEquals("On · Buffer 64 MB", SettingsValues.pause(true, 64));
        assertEquals("On · Buffer 1024 MB", SettingsValues.pause(true, 1024));
        assertEquals("Off", SettingsValues.pause(false, 256));
        assertEquals("Off", SettingsValues.pause(false, 512));   // off hides the size, like the subpage title state
    }

    @Test public void kidsModeValueMatchesGuestModeState() {
        assertEquals("On", SettingsValues.kids(true));
        assertEquals("Off", SettingsValues.kids(false));
    }

    @Test public void remindersStateMatchesTheSubpageLabels() {
        long now = 10_000;
        Reminders.Entry waiting = new Reminders.Entry("w", "movie", "Waiting Film", 2026, 1, 20_000, 0);
        Reminders.Entry released = new Reminders.Entry("r", "movie", "Released Film", 2026, 2, 5_000, 0);
        Reminders.Entry notified = new Reminders.Entry("n", "movie", "Notified Film", 2026, 3, 5_000, 0);
        Reminders.markReleased(notified);   // announced already, never arrived: the subpage still calls it Waiting
        Reminders.Entry available = new Reminders.Entry("a", "movie", "Available Film", 2026, 4, 0, 0);
        Reminders.markArrived(available, 42);
        Reminders.Entry arrivedDue = new Reminders.Entry("d", "movie", "Arrived Film", 2026, 5, 5_000, 0);
        Reminders.markArrived(arrivedDue, 43);   // due and arrived, release never announced: subpage leads with Released

        assertEquals("Waiting", Reminders.stateOf(waiting, now));
        assertEquals("Released", Reminders.stateOf(released, now));
        assertEquals("Waiting", Reminders.stateOf(notified, now));
        assertEquals("Available", Reminders.stateOf(available, now));
        assertEquals("Released", Reminders.stateOf(arrivedDue, now));

        int[] counts = Reminders.stateCounts(
                Arrays.asList(waiting, released, notified, available, arrivedDue), now);
        assertArrayEquals(new int[]{2, 2, 1}, counts);
        assertArrayEquals(new int[]{0, 0, 0}, Reminders.stateCounts(new ArrayList<>(), now));
        assertArrayEquals(new int[]{0, 0, 0}, Reminders.stateCounts(null, now));
    }

    @Test public void remindersValueSummarizesTheStoredReminders() {
        assertEquals("None yet", SettingsValues.reminders(0, 0, 0));
        assertEquals("2 waiting", SettingsValues.reminders(2, 0, 0));
        assertEquals("1 released", SettingsValues.reminders(0, 1, 0));
        assertEquals("1 available", SettingsValues.reminders(0, 0, 1));
        assertEquals("2 waiting · 1 released · 1 available", SettingsValues.reminders(2, 1, 1));
        assertEquals("None yet", SettingsValues.reminders(-1, 0, 0));
    }

    @Test public void parentalControlsValueMatchesPatternAndLockState() {
        assertEquals("Off", SettingsValues.parental(false, false, 0));
        assertEquals("Pattern set", SettingsValues.parental(true, false, 0));
        assertEquals("Pattern set · 1 lock", SettingsValues.parental(true, false, 1));
        assertEquals("Pattern set · 3 locks", SettingsValues.parental(true, false, 3));
        assertEquals("New pattern needed", SettingsValues.parental(false, true, 0));
        assertEquals("New pattern needed · 2 locks", SettingsValues.parental(true, true, 2));
        assertEquals("Off · 1 lock", SettingsValues.parental(false, false, 1));
    }

    @Test public void parentalLockCountCountsOnlyActiveLocks() {
        Map<String, Object> all = new HashMap<>();
        all.put("lock/setting/live", Boolean.TRUE);
        all.put("lock/title/scope/movie/7", Boolean.TRUE);
        all.put("lock/setting/apps", Boolean.FALSE);        // cleared flags do not count
        all.put("hide/setting/apps", Boolean.TRUE);          // hides are not locks
        all.put("name/title/scope/movie/7", "Some title");   // names are not locks
        all.put("verifier", "not-a-credential-check");       // the verifier is never read as a value
        assertEquals(2, Access.countLocks(all));
        assertEquals(0, Access.countLocks(new HashMap<>()));
        assertEquals(0, Access.countLocks(null));
    }

    @Test public void noSettingsRowValueSaysNotAvailable() {
        List<String> values = new ArrayList<>(Arrays.asList(
                SettingsValues.pause(true, 256), SettingsValues.pause(true, 64), SettingsValues.pause(false, 256),
                SettingsValues.kids(true), SettingsValues.kids(false),
                SettingsValues.reminders(0, 0, 0), SettingsValues.reminders(1, 0, 0),
                SettingsValues.reminders(0, 1, 0), SettingsValues.reminders(0, 0, 1),
                SettingsValues.reminders(3, 2, 1),
                SettingsValues.parental(false, false, 0), SettingsValues.parental(true, false, 0),
                SettingsValues.parental(true, false, 4), SettingsValues.parental(false, true, 1)));
        for (String v : values) {
            assertNotNull(v);
            assertFalse("row value must never say Not available: " + v,
                    v.toLowerCase(Locale.ROOT).contains("not available"));
        }
    }
}
