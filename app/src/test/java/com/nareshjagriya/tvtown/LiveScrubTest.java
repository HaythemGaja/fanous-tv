package com.nareshjagriya.tvtown;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import static org.junit.Assert.*;

/**
 * The live playing line's window math (#89): position across the buffered span,
 * the behind-live label, clamping at both edges, pausing past the window's
 * start, the direct-play no-bar case, and the movie player's scrub steps.
 */
public class LiveScrubTest {
    @Rule public TemporaryFolder tmp = new TemporaryFolder();

    @Test public void positionSpanAndBehindAcrossTheWindow() {
        LiveScrub.Snapshot s = new LiveScrub.Snapshot(10_000, 200_000, 125_000, false);
        assertEquals(190_000, s.spanMs());
        assertEquals(75_000, s.behindMs());
        assertEquals(115_000.0 / 190_000.0, s.fraction(), 0.0001);
        assertFalse(s.atLive());
        assertFalse(s.expired);
    }

    @Test public void atTheLiveEdgeTheLineReadsLiveAtFullFraction() {
        LiveScrub.Snapshot s = new LiveScrub.Snapshot(10_000, 200_000, 200_000, false);
        assertEquals(0, s.behindMs());
        assertEquals(1f, s.fraction(), 0.0001);
        assertTrue(s.atLive());
    }

    @Test public void behindLiveLabelMatchesTheExampleWording() {
        assertEquals("LIVE", LiveScrub.behindLabel(0));
        assertEquals("LIVE", LiveScrub.behindLabel(LiveScrub.LIVE_THRESHOLD_MS));
        assertEquals("-00:05 behind live", LiveScrub.behindLabel(LiveScrub.LIVE_THRESHOLD_MS + 1));
        assertEquals("-04:32 behind live", LiveScrub.behindLabel(272_000));
        assertEquals("-1:00:05 behind live", LiveScrub.behindLabel(3_605_000));
    }

    @Test public void spanLabelNamesWhatTheLineOffers() {
        assertEquals("12:05 buffered", LiveScrub.spanLabel(725_000));
        assertEquals("00:30 buffered", LiveScrub.spanLabel(30_000));
        assertEquals("1:01:01 buffered", LiveScrub.spanLabel(3_661_000));
    }

    @Test public void scrubTargetsClampAtBothEdges() {
        LiveScrub.Snapshot s = new LiveScrub.Snapshot(100_000, 300_000, 250_000, false);
        assertEquals(200_000, s.scrubTargetMs(-50_000));
        assertEquals(100_000, s.scrubTargetMs(-999_999_999L));
        assertEquals(300_000, s.scrubTargetMs(999_999_999L));
        assertEquals(200_000, s.targetAtFraction(0.5f));
        assertEquals(100_000, s.targetAtFraction(-0.5f));
        assertEquals(300_000, s.targetAtFraction(1.5f));
        assertEquals(300_000, s.targetAtFraction(1f));
        assertEquals(100_000, s.targetAtFraction(0f));
    }

    @Test public void scrubStepsAreTheMoviePlayersSteps() {
        assertEquals(10_000, LiveScrub.step(0));
        assertEquals(10_000, LiveScrub.step(2));
        assertEquals(30_000, LiveScrub.step(3));   // held: the step accelerates, as in the movie player
        assertEquals(30_000, LiveScrub.step(20));
        LiveScrub.Snapshot s = new LiveScrub.Snapshot(0, 300_000, 100_000, false);
        assertEquals(90_000, s.scrubTargetMs(-LiveScrub.step(0)));
        assertEquals(70_000, s.scrubTargetMs(-LiveScrub.step(3)));
        assertEquals(130_000, s.scrubTargetMs(LiveScrub.step(3)));
        // A held step near an edge still lands inside the window, never outside it.
        assertEquals(0, new LiveScrub.Snapshot(0, 300_000, 5_000, false).scrubTargetMs(-LiveScrub.step(3)));
        assertEquals(300_000, new LiveScrub.Snapshot(0, 300_000, 295_000, false).scrubTargetMs(LiveScrub.step(3)));
    }

    @Test public void pausingPastTheWindowStartExpiresToTheOldestEdge() {
        // The playhead's bytes were evicted while paused: position clamps to the
        // oldest retained edge, behind reads the full span, and only forward
        // moves off that floor — never below it (#91: no Jump to live button).
        LiveScrub.Snapshot s = new LiveScrub.Snapshot(30_000, 200_000, 20_000, true);
        assertTrue(s.expired);
        assertEquals(30_000, s.positionMs);
        assertEquals(0f, s.fraction(), 0.0001);
        assertEquals(170_000, s.behindMs());
        assertEquals("-02:50 behind live", LiveScrub.behindLabel(s.behindMs()));
        assertEquals(30_000, s.scrubTargetMs(-60_000));
        assertEquals(40_000, s.scrubTargetMs(10_000));
        assertEquals(200_000, s.targetAtFraction(1f));
    }

    @Test public void aDegenerateWindowHasNoSpanAndReadsAtTheEdge() {
        LiveScrub.Snapshot s = new LiveScrub.Snapshot(50_000, 40_000, 50_000, false);
        assertEquals(0, s.spanMs());
        assertEquals(1f, s.fraction(), 0.0001);   // the no-bar case: callers hide the line at span 0
        assertTrue(s.atLive());
    }

    @Test public void relaySnapshotIsNullBeforeAnyByteRecorded() throws Exception {
        // Direct play's shape (#61 fallback, and a relay that has not recorded yet):
        // no index, no window — the transport shows no bar rather than a dead one.
        LiveByteWindow window = new LiveByteWindow(tmp.getRoot(), 1 << 20);
        try {
            assertNull(LiveScrub.relaySnapshot(new LiveIndex(), window, -1));
        } finally {
            window.close();
        }
    }

    @Test public void relaySnapshotReadsSpanPositionAndExpiryFromTheIndex() throws Exception {
        LiveByteWindow window = new LiveByteWindow(tmp.getRoot(), 4_000_000);
        LiveIndex index = new LiveIndex();
        byte[] chunk = new byte[2_000_000];
        try {
            window.append(chunk, 0, chunk.length);
            index.add(window.end(), 0);
            window.append(chunk, 0, chunk.length);
            index.add(window.end(), 10_000);
            window.append(chunk, 0, chunk.length);
            index.add(window.end(), 20_000);
            // Capacity 4M over 6M recorded: the oldest 2M was evicted, start sits at 2M.
            assertEquals(2_000_000, window.start());
            assertEquals(6_000_000, window.end());

            LiveScrub.Snapshot mid = LiveScrub.relaySnapshot(index, window, 4_000_000);
            assertNotNull(mid);
            assertFalse(mid.expired);
            assertEquals(20_000, mid.spanMs());
            assertEquals(10_000, mid.behindMs());
            assertEquals(0.5f, mid.fraction(), 0.0001);

            // Served offset evicted while paused: expired at the oldest edge.
            LiveScrub.Snapshot gone = LiveScrub.relaySnapshot(index, window, 1_000_000);
            assertNotNull(gone);
            assertTrue(gone.expired);
            assertEquals(0f, gone.fraction(), 0.0001);
            assertEquals(gone.spanMs(), gone.behindMs());
        } finally {
            window.close();
        }
    }

    @Test public void scrubbingToTheRightEndReachesLiveAndReadsLive() {
        // #91: with the Jump to live button gone, scrubbing forward to the line's
        // right end is how the viewer returns to live. The clamped target is
        // exactly endMs (never past it), and a snapshot at that target is at live.
        LiveScrub.Snapshot s = new LiveScrub.Snapshot(100_000, 300_000, 180_000, false);
        assertEquals(300_000, s.targetAtFraction(1f));
        assertEquals(300_000, s.scrubTargetMs(999_999_999L));
        assertEquals(300_000, s.scrubTargetMs(LiveScrub.step(20) * 100));
        long target = s.targetAtFraction(1f);
        LiveScrub.Snapshot there = new LiveScrub.Snapshot(s.startMs, s.endMs, target, false);
        assertEquals(0, there.behindMs());
        assertEquals(1f, there.fraction(), 0.0001);
        assertTrue(there.atLive());
        assertEquals("LIVE", LiveScrub.behindLabel(there.behindMs()));
        // The wall target resolves inside the retained window at the edge offset.
        LiveIndex index = new LiveIndex();
        index.add(0, 0);
        index.add(2_000_000, 100_000);
        index.add(4_000_000, 300_000);
        assertEquals(4_000_000, LiveScrub.offsetAtWall(index, target, 0, 4_000_000));
    }

    @Test public void offsetAtWallResolvesAndClampsInsideTheWindow() {
        LiveIndex index = new LiveIndex();
        index.add(0, 0);
        index.add(2_000_000, 10_000);
        index.add(4_000_000, 20_000);
        index.add(6_000_000, 30_000);
        assertEquals(2_000_000, LiveScrub.offsetAtWall(index, 15_000, 0, 6_000_000));
        assertEquals(6_000_000, LiveScrub.offsetAtWall(index, 99_000, 0, 6_000_000));
        // Before the first sample (or a target the eviction already passed): the oldest edge.
        assertEquals(1_000_000, LiveScrub.offsetAtWall(index, -1, 1_000_000, 6_000_000));
        assertEquals(3_000_000, LiveScrub.offsetAtWall(index, 5_000, 3_000_000, 6_000_000));
    }
}
