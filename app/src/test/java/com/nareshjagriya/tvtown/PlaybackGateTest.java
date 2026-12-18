package com.nareshjagriya.tvtown;

import org.junit.Test;
import static org.junit.Assert.*;

public class PlaybackGateTest {
    @Test public void openTargetPlays() {
        assertEquals(PlaybackGate.Decision.ALLOW, PlaybackGate.decide(false, false, false));
    }
    @Test public void lockedWithoutGrantNeedsPattern() {
        assertEquals(PlaybackGate.Decision.NEED_PATTERN, PlaybackGate.decide(false, true, false));
    }
    @Test public void hiddenIsTerminalEvenWhenUnlocked() {
        assertEquals(PlaybackGate.Decision.DENY_HIDDEN, PlaybackGate.decide(true, false, false));
        assertEquals(PlaybackGate.Decision.DENY_HIDDEN, PlaybackGate.decide(true, true, true));
    }
    @Test public void kidsDenialBeatsPatternPrompt() {
        // A locked AND kids-unapproved channel must not even prompt: it is simply not there for a child.
        assertEquals(PlaybackGate.Decision.DENY_KIDS, PlaybackGate.decide(false, true, true));
        assertEquals(PlaybackGate.Decision.DENY_KIDS, PlaybackGate.decide(false, false, true));
    }
    @Test public void failoverSkipsDeniedButNotLocked() {
        assertTrue(PlaybackGate.skippable(PlaybackGate.Decision.DENY_HIDDEN));
        assertTrue(PlaybackGate.skippable(PlaybackGate.Decision.DENY_KIDS));
        assertFalse(PlaybackGate.skippable(PlaybackGate.Decision.NEED_PATTERN));
        assertFalse(PlaybackGate.skippable(PlaybackGate.Decision.ALLOW));
        assertTrue(PlaybackGate.allowed(PlaybackGate.Decision.ALLOW));
        assertFalse(PlaybackGate.allowed(PlaybackGate.Decision.NEED_PATTERN));
    }
}
