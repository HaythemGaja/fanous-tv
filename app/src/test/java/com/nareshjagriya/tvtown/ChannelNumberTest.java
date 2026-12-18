package com.nareshjagriya.tvtown;

import static org.junit.Assert.*;
import java.util.Arrays;
import java.util.List;
import org.junit.Test;

public class ChannelNumberTest {
    private final ChannelNumber n = new ChannelNumber();

    @Test public void digitsAccumulateInTheOrderTyped() {
        assertTrue(n.press(1, 0));
        assertTrue(n.press(2, 300));
        assertEquals("12", n.text());
        assertEquals(12, n.value());
        assertTrue(n.entering());
    }

    @Test public void okConfirmsAtOnceAndClearsTheEntry() {
        n.press(4, 0);
        n.press(7, 100);
        assertEquals(47, n.confirm());
        assertFalse(n.entering());
        assertEquals(-1, n.confirm());
    }

    @Test public void theTimeoutConfirmsTheNumberOnItsOwnAfterAboutTwoSeconds() {
        n.press(9, 1_000);
        assertEquals(-1, n.expire(2_999));
        assertEquals("9", n.text());
        assertEquals(9, n.expire(3_000));
        assertFalse(n.entering());
    }

    @Test public void eachDigitRestartsTheWait() {
        n.press(1, 0);
        assertEquals(1_000, n.timeLeft(1_000));
        n.press(2, 1_500);
        assertEquals(-1, n.expire(3_000));
        assertEquals(12, n.expire(3_500));
    }

    @Test public void nothingEnteredMeansNothingToExpireOrConfirm() {
        assertEquals(-1, n.expire(99_999));
        assertEquals(-1, n.confirm());
        assertEquals(0, n.timeLeft(0));
        assertEquals("", n.text());
        assertEquals(-1, n.value());
    }

    @Test public void aStaleNumberIsNotExtendedByALateDigit() {
        n.press(1, 0);
        assertTrue(n.press(5, 2_500));
        assertEquals("5", n.text());
    }

    @Test public void aLeadingZeroIsIgnoredButZeroInsideANumberIsKept() {
        assertFalse(n.press(0, 0));
        assertFalse(n.entering());
        n.press(1, 10);
        assertTrue(n.press(0, 20));
        assertEquals(10, n.value());
    }

    @Test public void entryStopsAtFourDigits() {
        for (int i = 1; i <= 4; i++) assertTrue(n.press(i, i));
        assertFalse(n.press(5, 5));
        assertEquals(1234, n.value());
    }

    @Test public void backCancelsWhatWasTyped() {
        n.press(8, 0);
        n.cancel();
        assertFalse(n.entering());
        assertEquals(-1, n.expire(10_000));
    }

    @Test public void aKeyThatIsNotADigitIsNotTaken() {
        assertFalse(n.press(-1, 0));
        assertFalse(n.press(10, 0));
        assertFalse(n.entering());
    }

    @Test public void theNumberIsThePositionInTheAllChannelsOrder() {
        List<String> all = Arrays.asList("MBC 1", "MBC 2", "BBC", "CNN");
        assertEquals("MBC 1", ChannelNumber.lookup(all, 1));
        assertEquals("CNN", ChannelNumber.lookup(all, 4));
        assertEquals(3, ChannelNumber.numberOf(all, 2));
    }

    @Test public void aNumberWithNoChannelFindsNothing() {
        List<String> all = Arrays.asList("A", "B");
        assertNull(ChannelNumber.lookup(all, 0));
        assertNull(ChannelNumber.lookup(all, 3));
        assertNull(ChannelNumber.lookup(all, -2));
        assertNull(ChannelNumber.lookup(null, 1));
        assertNull(ChannelNumber.lookup(Arrays.<String>asList(), 1));
        assertEquals(-1, ChannelNumber.numberOf(all, 2));
        assertEquals(-1, ChannelNumber.numberOf(null, 0));
    }
}
