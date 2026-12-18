package com.nareshjagriya.tvtown;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * #49/#50: one search entry point in every section's top bar — an icon, never a field —
 * with the microphone beside it since .28. Pure geometry and focus-step rules, shared by
 * Home, Discover and the Live TV screen.
 */
public class TopSearchTest {

    @Test public void iconIsSquareAtFullBarHeight() {
        // The search icon is the height of the bar it sits in, flush with the right edge.
        assertEquals(72f, TopSearch.ICON, 0.001f);
        assertEquals(1768f, TopSearch.flushLeft(1840f), 0.001f);
        assertEquals(TopSearch.ICON, 1840f - TopSearch.flushLeft(1840f), 0.001f);
    }

    @Test public void searchStandsAloneLeftOfItsNeighbour() {
        // Home and Discover: the icon stands on its own, GAP left of the bar's other items.
        assertEquals(1516f, TopSearch.leftOf(1604f), 0.001f);
        assertEquals(TopSearch.GAP, 1604f - (TopSearch.leftOf(1604f) + TopSearch.ICON), 0.001f);
    }

    @Test public void slotsClampAtBothEnds() {
        // Left/Right across the top bar stops at the ends: never wraps, never traps.
        assertEquals(0, TopSearch.moveSlot(0, -1, 2));
        assertEquals(1, TopSearch.moveSlot(1, 1, 2));
        assertEquals(1, TopSearch.moveSlot(0, 1, 2));
        assertEquals(0, TopSearch.moveSlot(1, -1, 2));
        assertEquals(3, TopSearch.moveSlot(3, 1, 4));
        assertEquals(1, TopSearch.moveSlot(0, 1, 4));
    }

    @Test public void searchDownReturnsToRowsWhenBarWasEnteredFromRows() {
        // Discover focus zones: RAIL = 0, ROWS = 1. Down from the search icon goes back
        // to the covers when the bar was entered from them and they are there.
        assertEquals(1, TopSearch.searchDown(1, 1, 0, true));
    }

    @Test public void searchDownFallsBackToRailWhenRowsHaveNoCovers() {
        assertEquals(0, TopSearch.searchDown(1, 1, 0, false));
    }

    @Test public void searchDownFromRailStaysOnRail() {
        assertEquals(0, TopSearch.searchDown(0, 1, 0, true));
        assertEquals(0, TopSearch.searchDown(0, 1, 0, false));
    }

    @Test public void micStandsBesideSearchByOneGap() {
        // #50: the microphone is the search icon's pair — same size, GAP to its left,
        // wherever the search icon stands (Home's 1516, the Live TV screen's flush-right).
        assertEquals(1428f, TopSearch.micLeft(1516f), 0.001f);
        assertEquals(TopSearch.GAP, 1516f - (TopSearch.micLeft(1516f) + TopSearch.ICON), 0.001f);
        assertEquals(1680f, TopSearch.micLeft(1840f - TopSearch.ICON), 0.001f);
    }

    @Test public void micAndSearchSlotsClampAtBothEnds() {
        // The Live TV screen's two-icon bar (0 mic, 1 search): Left/Right switch across
        // the pair and stop at the ends — never wrap, never trap.
        assertEquals(0, TopSearch.moveSlot(1, -1, 2));
        assertEquals(1, TopSearch.moveSlot(0, 1, 2));
        assertEquals(0, TopSearch.moveSlot(0, -1, 2));
        assertEquals(1, TopSearch.moveSlot(1, 1, 2));
        // Discover's three-slot bar (0 search, 1 mic, 2 Options) reaches the mic from both sides.
        assertEquals(1, TopSearch.moveSlot(0, 1, 3));
        assertEquals(1, TopSearch.moveSlot(2, -1, 3));
        assertEquals(0, TopSearch.moveSlot(0, -1, 3));
        assertEquals(2, TopSearch.moveSlot(2, 1, 3));
    }

    @Test public void liveCatsUpLeavesOnlyFromFirstCategoryRow() {
        // Live TV rows are 1-based (1 is the first category): Up from there reaches the
        // top-bar search icon; Up anywhere else just moves up the list.
        assertTrue(TopSearch.catsUpLeaves(1));
        assertTrue(TopSearch.catsUpLeaves(0));
        assertFalse(TopSearch.catsUpLeaves(2));
        assertFalse(TopSearch.catsUpLeaves(9));
    }
}
