package com.nareshjagriya.tvtown;

import org.junit.Test;
import static org.junit.Assert.*;

/** The player scrims (#63): transparent at the open edge, deepening toward the screen edge, never an opaque fill. */
public class PlayerScrimTest {
    private static int alpha(int color) { return (color >>> 24) & 0xFF; }

    private static void checkScrim(int[] stops) {
        assertTrue(stops.length >= 3);
        assertEquals("the open edge is fully transparent, so the picture shows through", 0, alpha(stops[0]));
        for (int i = 1; i < stops.length; i++)
            assertTrue("the scrim only deepens", alpha(stops[i]) >= alpha(stops[i - 1]));
        assertTrue("the deepest stop still lets the picture through", alpha(stops[stops.length - 1]) <= 0xCC);
        for (int stop : stops)
            assertTrue("no stop is the old opaque gray fill", alpha(stop) < 0xE6);
    }

    @Test public void transportScrimDeepensTowardTheBottom() {
        checkScrim(VodPanel.transportScrim());
    }

    @Test public void sheetScrimDeepensTowardTheScreenEdge() {
        checkScrim(VodPanel.sheetScrim());
    }

    @Test public void scrimsShareOneTailColour() {
        // Both scrims darken with the same near-black, so no surface reads blue-gray against another.
        for (int stop : VodPanel.transportScrim()) assertEquals(0x0A0910, stop & 0xFFFFFF);
        for (int stop : VodPanel.sheetScrim()) assertEquals(0x0B0B0E, stop & 0xFFFFFF);
    }
}
