package com.nareshjagriya.tvtown;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

public class SpeedsTest {

    @Test public void cycleRunsTheWholeLadderAndWraps() {
        assertEquals(0.75f, Speeds.next(0.5f), 0f);
        assertEquals(1f, Speeds.next(0.75f), 0f);
        assertEquals(1.25f, Speeds.next(1f), 0f);
        assertEquals(1.5f, Speeds.next(1.25f), 0f);
        assertEquals(2f, Speeds.next(1.5f), 0f);
        assertEquals(0.5f, Speeds.next(2f), 0f);
    }

    @Test public void labelsMatchTheReferenceWording() {
        assertEquals("Speed (1x)", Speeds.label(1f));
        assertEquals("Speed (0.5x)", Speeds.label(0.5f));
        assertEquals("Speed (0.75x)", Speeds.label(0.75f));
        assertEquals("Speed (1.25x)", Speeds.label(1.25f));
        assertEquals("Speed (2x)", Speeds.label(2f));
    }

    @Test public void normalIsOneTimes() {
        assertEquals(1f, Speeds.NORMAL, 0f);
        assertEquals(2, Speeds.indexOf(1f));
    }
}
