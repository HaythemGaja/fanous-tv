package com.nareshjagriya.tvtown;

import org.junit.Test;
import static org.junit.Assert.*;

public class BufferWindowTest {
    @Test public void behindLiveAndJumpAreBasedOnMediaTime() {
        BufferWindow w = new BufferWindow(10_000, 200_000, 125_000);
        assertEquals(75_000, w.behindLiveMs());
        assertEquals(200_000, w.liveTargetMs());
        assertEquals(125_000, w.positionMs()); // selecting a target is not a completed seek
        assertEquals(0, w.confirmedPosition(w.liveTargetMs()).behindLiveMs());
    }
    @Test public void backOneMinuteClampsAtStartButDoesNotSeek() {
        BufferWindow w = new BufferWindow(100_000, 300_000, 250_000);
        assertEquals(190_000, w.backOneMinuteTargetMs());
        assertEquals(250_000, w.positionMs());
        assertEquals(100_000, w.confirmedPosition(120_000).backOneMinuteTargetMs());
        assertEquals(100_000, w.confirmedPosition(100_000).backOneMinuteTargetMs());
    }
    @Test public void pausedPositionFallsBehindAsWindowGrows() {
        BufferWindow w = new BufferWindow(0, 100_000, 100_000).advance(10_000, 140_000);
        assertFalse(w.expired());
        assertEquals(40_000, w.behindLiveMs());
        assertEquals(40_000, w.backOneMinuteTargetMs());
    }
    @Test public void evictionIsExplicitAndNeverJumpsToLive() {
        BufferWindow w = new BufferWindow(0, 100_000, 20_000).advance(30_000, 200_000);
        assertTrue(w.expired());
        assertEquals(20_000, w.positionMs());
        assertThrows(IllegalStateException.class, w::behindLiveMs);
        assertThrows(IllegalStateException.class, w::backOneMinuteTargetMs);
        assertEquals(200_000, w.liveTargetMs());
        assertFalse(w.confirmedPosition(30_000).expired());
        assertFalse(w.confirmedPosition(w.liveTargetMs()).expired());
        assertTrue(w.advance(40_000, 210_000).expired());
    }
    @Test public void validatesMonotonicRangesAndConfirmedPositions() {
        assertThrows(IllegalArgumentException.class, () -> new BufferWindow(-1, 5, 0));
        assertThrows(IllegalArgumentException.class, () -> new BufferWindow(2, 1, 1));
        assertThrows(IllegalArgumentException.class, () -> new BufferWindow(1, 2, 3));
        BufferWindow w = new BufferWindow(10, 20, 15);
        assertThrows(IllegalArgumentException.class, () -> w.advance(9, 21));
        assertThrows(IllegalArgumentException.class, () -> w.advance(10, 19));
        assertThrows(IllegalArgumentException.class, () -> w.advance(30, 25));
        assertThrows(IllegalArgumentException.class, () -> w.confirmedPosition(9));
        assertThrows(IllegalArgumentException.class, () -> w.confirmedPosition(21));
    }
    @Test public void boundaryArithmeticDoesNotOverflow() {
        BufferWindow w = new BufferWindow(0, Long.MAX_VALUE, Long.MAX_VALUE);
        assertEquals(Long.MAX_VALUE - 60_000, w.backOneMinuteTargetMs());
        assertEquals(Long.MAX_VALUE, w.confirmedPosition(0).behindLiveMs());
        assertEquals(0, w.confirmedPosition(0).backOneMinuteTargetMs());
    }
}
