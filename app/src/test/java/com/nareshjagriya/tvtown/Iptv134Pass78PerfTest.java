package com.nareshjagriya.tvtown;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/**
 * #190 (pass 78 performance round 2): the two measured-waste fixes with pure logic.
 * Home's shelf text layouts are rebuilt only when their key changes (the shelf block
 * is drawn directly on every Home draw while the shelf is up), and Library.all's
 * per-entry tail test keeps an entry only when no check denies it — the account,
 * Guest switch and per-kind hide flag it hoisted out of the loop are call-constant
 * reads with no pure logic to pin (see the changelog).
 */
public class Iptv134Pass78PerfTest {

    // ---- HomeView.shelfLayoutsStale (shelfInfo's layout cache key) ----

    private static boolean stale(String line, String details, String cast, String story, int roomPx, float k, boolean frac,
                                 String cLine, String cDetails, String cCast, String cStory, int cRoomPx, float cK, boolean cFrac) {
        return HomeView.shelfLayoutsStale(line, details, cast, story, roomPx, k, frac,
                cLine, cDetails, cCast, cStory, cRoomPx, cK, cFrac);
    }

    @Test
    public void shelfLayoutsAreStaleOnlyWhenTheirKeyChanges() {
        // Identical key: the cached layouts are reused, nothing is re-measured.
        assertFalse(stale("line", "details", "Cast: A, B", "story", 960, 1.5f, true,
                "line", "details", "Cast: A, B", "story", 960, 1.5f, true));
        assertFalse(stale("", "", "", null, 960, 1.5f, false,
                "", "", "", null, 960, 1.5f, false));
        // Any one field moving rebuilds: a new shelf title, a wider room, a new scale,
        // or the progress line arriving/leaving (it shares the story's height budget).
        assertTrue(stale("other", "details", "Cast: A, B", "story", 960, 1.5f, true,
                "line", "details", "Cast: A, B", "story", 960, 1.5f, true));
        assertTrue(stale("line", "other", "Cast: A, B", "story", 960, 1.5f, true,
                "line", "details", "Cast: A, B", "story", 960, 1.5f, true));
        assertTrue(stale("line", "details", "Cast: C", "story", 960, 1.5f, true,
                "line", "details", "Cast: A, B", "story", 960, 1.5f, true));
        assertTrue(stale("line", "details", "Cast: A, B", "other story", 960, 1.5f, true,
                "line", "details", "Cast: A, B", "story", 960, 1.5f, true));
        assertTrue(stale("line", "details", "Cast: A, B", "story", 480, 1.5f, true,
                "line", "details", "Cast: A, B", "story", 960, 1.5f, true));
        assertTrue(stale("line", "details", "Cast: A, B", "story", 960, 2f, true,
                "line", "details", "Cast: A, B", "story", 960, 1.5f, true));
        assertTrue(stale("line", "details", "Cast: A, B", "story", 960, 1.5f, false,
                "line", "details", "Cast: A, B", "story", 960, 1.5f, true));
        // Null story against a cached empty one (and the first call ever) rebuilds.
        assertTrue(stale("line", "details", "Cast: A, B", null, 960, 1.5f, true,
                "line", "details", "Cast: A, B", "", 960, 1.5f, true));
        assertTrue(stale("line", "details", "Cast: A, B", "story", 960, 1.5f, true,
                null, null, null, null, -1, -1, false));
        assertTrue(stale("line", "details", "Cast: A, B", "story", 960, 1.5f, false,
                null, null, null, null, -1, -1, false));
    }

    // ---- Library.keepEntry (all()'s per-entry tail test) ----

    @Test
    public void libraryEntryIsKeptOnlyWhenNoCheckDeniesIt() {
        assertTrue(Library.keepEntry(false, false, false));
        assertFalse(Library.keepEntry(true, false, false));    // title locked/hidden
        assertFalse(Library.keepEntry(false, true, false));    // category hidden
        assertFalse(Library.keepEntry(false, false, true));    // Guest denies it
        assertFalse(Library.keepEntry(true, true, true));
    }
}
