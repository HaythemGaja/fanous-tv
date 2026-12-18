package com.nareshjagriya.tvtown;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

/** R10 one-stream ownership + R8 pending lookup surviving preview handoff. */
public class StreamOwnershipTest {

    @Test public void secondClaimDisplacesFirstOwner() {
        StreamOwnership o = new StreamOwnership();
        Object preview = new Object(), fullscreen = new Object();
        assertNull(o.claim(preview, "s", "live", 1).displaced);
        StreamOwnership.Claim c = o.claim(fullscreen, "s", "live", 2);
        assertSame(preview, c.displaced);
        assertTrue(o.isActive(fullscreen));
        assertFalse(o.isActive(preview));
    }

    @Test public void reclaimingSamePlayerDisplacesNobodyButBumpsGeneration() {
        StreamOwnership o = new StreamOwnership();
        Object p = new Object();
        long g1 = o.claim(p, "s", "live", 1).generation;
        StreamOwnership.Claim c = o.claim(p, "s", "live", 2); // zap
        assertNull(c.displaced);
        assertTrue(c.generation > g1);
    }

    @Test public void pendingLookupDeliversToPreviewWhenItLandsInUse() {
        StreamOwnership o = new StreamOwnership();
        Object p = new Object();
        o.claim(p, "s", "live", 1);
        List<String> got = new ArrayList<>();
        long g = o.beginPending(p, got::add);
        assertEquals(StreamOwnership.Resolve.DELIVERED, o.resolve(p, g, "http://x/1"));
        assertEquals(List.of("http://x/1"), got);
        assertFalse(o.hasPending(p));
    }

    @Test public void lookupLandingWhileParkedIsHeldAndDeliveredToAdopter() {
        // R8: fast second OK parks the preview before its URL lookup returns.
        StreamOwnership o = new StreamOwnership();
        Object p = new Object();
        o.claim(p, "s", "live", 1);
        List<String> previewGot = new ArrayList<>(), adopterGot = new ArrayList<>();
        long g = o.beginPending(p, previewGot::add);
        o.park(p);
        assertEquals(StreamOwnership.Resolve.HELD_FOR_ADOPTER, o.resolve(p, g, "http://x/1"));
        assertTrue(previewGot.isEmpty());
        assertTrue(o.adopt(p, adopterGot::add));
        assertEquals(List.of("http://x/1"), adopterGot);
        assertFalse(o.hasPending(p));
    }

    @Test public void lookupLandingAfterAdoptionStartsOnAdopter() {
        StreamOwnership o = new StreamOwnership();
        Object p = new Object();
        o.claim(p, "s", "live", 1);
        List<String> previewGot = new ArrayList<>(), adopterGot = new ArrayList<>();
        long g = o.beginPending(p, previewGot::add);
        o.park(p);
        assertTrue(o.adopt(p, adopterGot::add)); // still unresolved: rebound
        assertEquals(StreamOwnership.Resolve.DELIVERED, o.resolve(p, g, "http://x/1"));
        assertTrue(previewGot.isEmpty());
        assertEquals(List.of("http://x/1"), adopterGot);
    }

    @Test public void staleLookupAfterZapIsDropped() {
        StreamOwnership o = new StreamOwnership();
        Object p = new Object();
        o.claim(p, "s", "live", 1);
        List<String> got = new ArrayList<>();
        long g = o.beginPending(p, got::add);
        o.claim(p, "s", "live", 2); // zapped before the lookup landed
        assertEquals(StreamOwnership.Resolve.DROPPED, o.resolve(p, g, "http://x/1"));
        assertTrue(got.isEmpty());
    }

    @Test public void lookupForDisplacedOrReleasedPlayerIsDropped() {
        StreamOwnership o = new StreamOwnership();
        Object a = new Object(), b = new Object();
        o.claim(a, "s", "live", 1);
        List<String> got = new ArrayList<>();
        long g = o.beginPending(a, got::add);
        o.claim(b, "s", "live", 2); // newer preview displaces a
        assertEquals(StreamOwnership.Resolve.DROPPED, o.resolve(a, g, "http://x/1"));
        assertEquals(-1, o.beginPending(a, got::add)); // non-owner cannot start a stream
        o.release(b);
        assertNull(o.activePlayer());
        assertTrue(got.isEmpty());
    }

    @Test public void reclaimingSameContentKeepsPendingLookupValid() {
        // Full-screen adoption re-claims the preview player for the same channel.
        StreamOwnership o = new StreamOwnership();
        Object p = new Object();
        o.claim(p, "s", "live", 1);
        List<String> got = new ArrayList<>();
        long g = o.beginPending(p, got::add);
        o.park(p);
        o.claim(p, "s", "live", 1);
        assertTrue(o.adopt(p, got::add));
        assertEquals(StreamOwnership.Resolve.DELIVERED, o.resolve(p, g, "http://x/1"));
        assertEquals(List.of("http://x/1"), got);
    }

    @Test public void adoptWithoutPendingReportsNone() {
        StreamOwnership o = new StreamOwnership();
        Object p = new Object();
        o.claim(p, "s", "live", 1);
        o.park(p);
        assertFalse(o.adopt(p, url -> { })); // healthy playing preview: adopter starts nothing
        assertTrue(o.isActive(p));
        assertFalse(o.isParked(p));
    }

    @Test public void atMostOneOwnerAcrossLifecycle() {
        // startup -> park -> adopt -> minimize(park) -> new preview displaces -> stop
        StreamOwnership o = new StreamOwnership();
        Object preview = new Object(), mini = new Object(), next = new Object();
        o.claim(preview, "s", "live", 1);
        o.park(preview);
        assertSame(preview, o.activePlayer());
        o.adopt(preview, url -> { });
        assertSame(preview, o.activePlayer());
        // minimize on another engine: claim displaces the fullscreen player
        assertSame(preview, o.claim(mini, "s", "live", 1).displaced);
        o.park(mini);
        assertSame(mini, o.claim(next, "s", "live", 3).displaced);
        o.release(next);
        assertNull(o.activePlayer());
    }
}
