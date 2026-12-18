package com.nareshjagriya.tvtown;

import org.junit.Test;
import static org.junit.Assert.*;

public class LiveIndexTest {
    private LiveIndex seeded() {
        LiveIndex ix = new LiveIndex();
        ix.add(0, 0);
        ix.add(2_000_000, 10_000);
        ix.add(4_000_000, 20_000);
        ix.add(6_000_000, 30_000);
        return ix;
    }
    @Test public void offsetAtOrBeforeFindsTheSample() {
        LiveIndex ix = seeded();
        assertEquals(2_000_000, ix.offsetAtOrBefore(15_000));
        assertEquals(-1, ix.offsetAtOrBefore(-1));
        assertEquals(0, ix.offsetAtOrBefore(0));
    }
    @Test public void wallTimeInterpolatesBetweenSamples() {
        LiveIndex ix = seeded();
        assertEquals(15_000, ix.wallAtOffset(3_000_000));
        assertEquals(0, ix.wallAtOffset(0));
        assertEquals(30_000, ix.wallAtOffset(99_000_000));
    }
    @Test public void behindLiveIsWallClockDistance() {
        LiveIndex ix = seeded();
        assertEquals(10_000, ix.behindMs(6_000_000, 4_000_000));
        assertEquals(0, ix.behindMs(6_000_000, 6_000_000));
        assertEquals(0, ix.behindMs(6_000_000, 7_000_000));
    }
    @Test public void sparseSamplingKeepsEndpoints() {
        LiveIndex ix = new LiveIndex();
        ix.add(0, 0);
        ix.add(100, 100);          // too soon/small: skipped
        ix.add(5_000_000, 5_000);  // far enough: kept
        assertEquals(2, ix.size());
        assertEquals(5_000_000, ix.offsetAtOrBefore(9_999));
    }
    @Test public void backwardSamplesAreIgnoredAfterReset() {
        LiveIndex ix = seeded();
        ix.add(1_000, 99_000);     // offset went backwards: a new timeline, not this index
        assertEquals(30_000, ix.wallAtOffset(6_000_000));
    }
}
