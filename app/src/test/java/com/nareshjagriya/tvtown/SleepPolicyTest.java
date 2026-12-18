package com.nareshjagriya.tvtown;

import org.junit.Test;
import static org.junit.Assert.*;

public class SleepPolicyTest {
    @Test public void bufferedLivePausesIntoBuffer() {
        assertEquals(SleepPolicy.Action.PAUSE_INTO_BUFFER,
                SleepPolicy.decide(SleepPolicy.Surface.FOREGROUND_LIVE_BUFFERED));
    }
    @Test public void parkedSessionEndsAtSleep() {
        assertEquals(SleepPolicy.Action.STOP_AND_RELEASE,
                SleepPolicy.decide(SleepPolicy.Surface.PARKED));
    }
    @Test public void everythingElsePausesItsEngine() {
        assertEquals(SleepPolicy.Action.PAUSE_ENGINE, SleepPolicy.decide(SleepPolicy.Surface.FOREGROUND_VOD));
        assertEquals(SleepPolicy.Action.PAUSE_ENGINE, SleepPolicy.decide(SleepPolicy.Surface.FOREGROUND_LIVE_DIRECT));
        assertEquals(SleepPolicy.Action.PAUSE_ENGINE, SleepPolicy.decide(SleepPolicy.Surface.PREVIEW));
        assertEquals(SleepPolicy.Action.PAUSE_ENGINE, SleepPolicy.decide(SleepPolicy.Surface.MINIMIZED));
        assertEquals(SleepPolicy.Action.PAUSE_ENGINE, SleepPolicy.decide(null));
    }
    @Test public void foregroundOutranksPreviewMiniAndParked() {
        assertTrue(SleepPolicy.priority(SleepPolicy.Surface.FOREGROUND_VOD)
                > SleepPolicy.priority(SleepPolicy.Surface.PREVIEW));
        assertTrue(SleepPolicy.priority(SleepPolicy.Surface.PREVIEW)
                > SleepPolicy.priority(SleepPolicy.Surface.MINIMIZED));
        assertTrue(SleepPolicy.priority(SleepPolicy.Surface.MINIMIZED)
                > SleepPolicy.priority(SleepPolicy.Surface.PARKED));
        assertEquals(SleepPolicy.priority(SleepPolicy.Surface.FOREGROUND_LIVE_BUFFERED),
                SleepPolicy.priority(SleepPolicy.Surface.FOREGROUND_LIVE_DIRECT));
    }
    @Test public void everyActionSaysWhatHappensOnWake() {
        for (SleepPolicy.Action a : SleepPolicy.Action.values())
            assertFalse(SleepPolicy.wakeText(a).isEmpty());
    }
}
