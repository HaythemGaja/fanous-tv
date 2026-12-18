package com.nareshjagriya.tvtown;

import static org.junit.Assert.*;
import org.junit.Test;

public class LastChannelTest {
    private final LastChannel last = new LastChannel();

    @Test public void thereIsNoLastUntilASecondChannelPlays() {
        assertFalse(last.available());
        last.played(5);
        assertFalse(last.available());
        assertEquals(-1, last.recall());
        assertEquals(5, last.current());
    }

    @Test public void recallGoesBackAndASecondPressReturns() {
        last.played(5);
        last.played(9);
        assertEquals(5, last.recall());
        last.played(last.recall());      // the player tunes to it
        assertEquals(9, last.recall());  // the second press returns
        last.played(last.recall());
        assertEquals(5, last.recall());
    }

    @Test public void replayingTheSameChannelDoesNotLoseTheLast() {
        last.played(5);
        last.played(9);
        last.played(9);
        assertEquals(5, last.recall());
    }

    @Test public void aWalkThroughSeveralChannelsRemembersOnlyTheOneBefore() {
        last.played(1);
        last.played(2);
        last.played(3);
        assertEquals(2, last.recall());
    }

    @Test public void anInvalidIdIsIgnored() {
        last.played(4);
        last.played(-1);
        assertEquals(4, last.current());
        assertFalse(last.available());
    }
}
