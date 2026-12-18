package com.nareshjagriya.tvtown;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.Assert.assertEquals;

public class ChannelZapTest {

    private static final List<Integer> GROUP = Arrays.asList(101, 102, 103, 104);

    @Test public void stepsWithinTheGroup() {
        assertEquals(102, ChannelZap.stepId(GROUP, 101, 1));
        assertEquals(103, ChannelZap.stepId(GROUP, 102, 1));
        assertEquals(102, ChannelZap.stepId(GROUP, 103, -1));
    }

    @Test public void wrapsAtBothEnds() {
        assertEquals(101, ChannelZap.stepId(GROUP, 104, 1));    // last → first
        assertEquals(104, ChannelZap.stepId(GROUP, 101, -1));   // first → last
    }

    @Test public void singleChannelGroupStaysPut() {
        List<Integer> one = Collections.singletonList(7);
        assertEquals(7, ChannelZap.stepId(one, 7, 1));
        assertEquals(7, ChannelZap.stepId(one, 7, -1));
    }

    @Test public void emptyGroupHasNowhereToGo() {
        assertEquals(-1, ChannelZap.stepId(Collections.emptyList(), 101, 1));
        assertEquals(-1, ChannelZap.stepId(null, 101, 1));
        assertEquals(-1, ChannelZap.step(0, 0, 1));
    }

    @Test public void unknownChannelStepsInFromTheNearestEnd() {
        // The playing channel is not in this list: forward starts at the first, back at the last.
        assertEquals(101, ChannelZap.stepId(GROUP, 999, 1));
        assertEquals(104, ChannelZap.stepId(GROUP, 999, -1));
    }

    @Test public void indexMath() {
        assertEquals(2, ChannelZap.indexOfId(GROUP, 103));
        assertEquals(-1, ChannelZap.indexOfId(GROUP, 555));
        assertEquals(0, ChannelZap.step(4, 3, 1));
        assertEquals(3, ChannelZap.step(4, 0, -1));
        assertEquals(1, ChannelZap.step(4, 0, 1));
    }
}
