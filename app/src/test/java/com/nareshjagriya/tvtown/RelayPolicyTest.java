package com.nareshjagriya.tvtown;

import org.junit.Test;

import static org.junit.Assert.*;

/**
 * The relay fail-open memory (#61): a channel that failed through the relay
 * before proving itself plays direct for the rest of the session (no repeated
 * relay attempts per zap), a proven channel keeps its relay attempts, and the
 * memory is bounded for low-RAM TVs.
 */
public class RelayPolicyTest {

    private static String key(int id) { return "scope/live/" + id + "/hash" + id; }

    @Test public void failureIsRememberedPerChannelOnly() {
        RelayPolicy policy = new RelayPolicy();
        assertFalse(policy.useDirect(key(1)));
        assertTrue(policy.markFailure(key(1), "nope"));
        assertTrue(policy.useDirect(key(1)));
        assertFalse("other channels still relay", policy.useDirect(key(2)));
        assertEquals(1, policy.directCount());
    }

    @Test public void provenChannelIsNotBlacklistedByLaterFailure() {
        RelayPolicy policy = new RelayPolicy();
        policy.markProven(key(1));
        assertFalse("a proven channel keeps buffering on the next zap",
                policy.markFailure(key(1), "late hiccup"));
        assertFalse(policy.useDirect(key(1)));
        assertNull(policy.reasonFor(key(1)));
    }

    @Test public void provingAfterFailureClearsTheDirectVerdict() {
        RelayPolicy policy = new RelayPolicy();
        policy.markFailure(key(1), "first attempt failed");
        assertTrue(policy.useDirect(key(1)));
        policy.markProven(key(1));
        assertFalse(policy.useDirect(key(1)));
        assertNull(policy.reasonFor(key(1)));
    }

    @Test public void reasonIsKeptForTheStatusLineWithADefault() {
        RelayPolicy policy = new RelayPolicy();
        policy.markFailure(key(1), "Live buffering is not available for encrypted streams.");
        assertEquals("Live buffering is not available for encrypted streams.", policy.reasonFor(key(1)));
        policy.markFailure(key(2), null);
        assertEquals("Live buffering is not available for this channel.", policy.reasonFor(key(2)));
        policy.markFailure(key(3), "");
        assertEquals("Live buffering is not available for this channel.", policy.reasonFor(key(3)));
        assertNull(policy.reasonFor(key(99)));
    }

    @Test public void failureMemoryIsBounded() {
        RelayPolicy policy = new RelayPolicy();
        int extra = 5;
        for (int i = 0; i < RelayPolicy.MAX_DIRECT + extra; i++) policy.markFailure(key(i), "x");
        assertEquals("never more than the cap retained", RelayPolicy.MAX_DIRECT, policy.directCount());
        assertTrue("the newest failures are remembered",
                policy.useDirect(key(RelayPolicy.MAX_DIRECT + extra - 1)));
        assertFalse("the oldest was evicted", policy.useDirect(key(0)));
    }

    @Test public void clearForgetsEverythingAndNullKeysAreSafe() {
        RelayPolicy policy = new RelayPolicy();
        policy.markFailure(key(1), "x");
        policy.markProven(key(2));
        policy.clear();
        assertFalse(policy.useDirect(key(1)));
        assertFalse(policy.proven(key(2)));
        assertEquals(0, policy.directCount());
        assertFalse(policy.useDirect(null));
        assertFalse(policy.markFailure(null, "x"));
        policy.markProven(null);   // must not throw
        assertNull(policy.reasonFor(null));
    }
}
