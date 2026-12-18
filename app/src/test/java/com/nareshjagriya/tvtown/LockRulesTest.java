package com.nareshjagriya.tvtown;

import org.junit.Test;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * #56 key shapes and the effective-lock rule, pure half: every playback path (stepping, lists,
 * number entry, Last, previews, mini-player, title page, failover) decides through
 * Access.playbackDecision, which feeds PlaybackGate from these keys — item OR category OR
 * containing list. The Android-bound half (prefs reads, membership) is exercised on the TV;
 * what must never drift is the identity rules pinned here.
 */
public class LockRulesTest {

    @Test public void categoryNamesCleanToOneIdentity() {
        assertEquals("bein sports hd", LockRules.cleanCategoryName("  BeIN   Sports HD "));
        assertEquals("movies", LockRules.cleanCategoryName("MOVIES"));
        assertEquals("", LockRules.cleanCategoryName(null));
        assertEquals("", LockRules.cleanCategoryName("   "));
        // The same category under refresh spelling noise (case, spacing) is the same lock.
        assertEquals(LockRules.groupNameKey("scope", "live", "BeIN Sports"),
                LockRules.groupNameKey("scope", "live", "  bein   sports "));
    }

    @Test public void categoryKeyNeverCarriesCatalogId() {
        String key = LockRules.groupNameKey("abc123", "movie", "Action Movies");
        assertEquals("groupname/abc123/movie/action movies", key);
        // Different kinds and scopes are different categories; the name alone never collides across them.
        assertFalse(key.equals(LockRules.groupNameKey("abc123", "tv", "Action Movies")));
        assertFalse(key.equals(LockRules.groupNameKey("xyz", "movie", "Action Movies")));
        assertFalse(key.equals(LockRules.groupNameKey("abc123", "movie", "Comedy Movies")));
    }

    @Test public void listKeysArePerScopeAndPerList() {
        assertEquals("list/s1/watchlist", LockRules.listKey("s1", LockRules.WATCHLIST));
        assertEquals("list/s1/mychannels", LockRules.listKey("s1", LockRules.MYCHANNELS));
        assertFalse(LockRules.listKey("s1", LockRules.WATCHLIST).equals(LockRules.listKey("s2", LockRules.WATCHLIST)));
        assertEquals("My List (watchlist)", LockRules.listLabel(LockRules.WATCHLIST));
        assertEquals("My Channels", LockRules.listLabel(LockRules.MYCHANNELS));
    }

    /** Effective lock is the OR of the scopes: any one locked scope gates, unlocking one never clears another. */
    @Test public void effectiveLockIsAnyScope() {
        assertFalse(LockRules.anyLocked(false, false, false));
        assertTrue(LockRules.anyLocked(true, false, false));    // item only
        assertTrue(LockRules.anyLocked(false, true, false));    // category only
        assertTrue(LockRules.anyLocked(false, false, true));    // containing list only
        assertTrue(LockRules.anyLocked(true, true, true));
        assertFalse(LockRules.anyLocked());
    }

    /** The gate's three facts compose as before, with category/list locks arriving as locked-ungranted (#56). */
    @Test public void gateComposesWithCategoryAndListLocks() {
        // category locked, item free, kids allowing -> pattern prompt (not a silent play)
        boolean categoryLockedUngranted = LockRules.anyLocked(false, true, false);
        assertEquals(PlaybackGate.Decision.NEED_PATTERN,
                PlaybackGate.decide(false, categoryLockedUngranted, false));
        // list locked, item free -> prompt
        boolean listLockedUngranted = LockRules.anyLocked(false, false, true);
        assertEquals(PlaybackGate.Decision.NEED_PATTERN,
                PlaybackGate.decide(false, listLockedUngranted, false));
        // kids denial still wins over a lock prompt, and a grant of every key still plays
        assertEquals(PlaybackGate.Decision.DENY_KIDS, PlaybackGate.decide(false, true, true));
        assertEquals(PlaybackGate.Decision.ALLOW, PlaybackGate.decide(false, false, false));
        // a by-name category hide denies outright, prompt or not
        assertEquals(PlaybackGate.Decision.DENY_HIDDEN, PlaybackGate.decide(true, false, false));
    }
}
