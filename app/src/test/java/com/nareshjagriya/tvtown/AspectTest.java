package com.nareshjagriya.tvtown;

import org.junit.Test;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class AspectTest {

    // ---- modes -----------------------------------------------------------------------------------

    @Test public void outOfRangeModesClampToFit() {
        assertEquals(Aspect.FIT, Aspect.clamp(-1));
        assertEquals(Aspect.FIT, Aspect.clamp(99));
        assertEquals(Aspect.FILL, Aspect.clamp(Aspect.FILL));
        assertEquals("Fit", Aspect.name(-3));
        assertEquals("4:3", Aspect.name(Aspect.RATIO_4_3));
    }

    @Test public void cycleWrapsThroughEveryMode() {
        assertEquals(Aspect.FILL, Aspect.next(Aspect.FIT));
        assertEquals(Aspect.STRETCH, Aspect.next(Aspect.FILL));
        assertEquals(Aspect.RATIO_16_9, Aspect.next(Aspect.STRETCH));
        assertEquals(Aspect.RATIO_4_3, Aspect.next(Aspect.RATIO_16_9));
        assertEquals(Aspect.FIT, Aspect.next(Aspect.RATIO_4_3));
    }

    @Test public void fillShowsOnlyWhereBarsCanAppear() {
        assertTrue(Aspect.showsFill(Aspect.FIT));
        assertTrue(Aspect.showsFill(Aspect.RATIO_16_9));
        assertTrue(Aspect.showsFill(Aspect.RATIO_4_3));
        assertTrue(!Aspect.showsFill(Aspect.FILL));
        assertTrue(!Aspect.showsFill(Aspect.STRETCH));
    }

    // ---- boxes -------------------------------------------------------------------------------------

    @Test public void wideRatioInTallScreenIsWidthBound() {
        // 16:9 into 1080x1080: width binds, height 607, centred vertically.
        assertArrayEquals(new int[]{0, 236, 1080, 607}, Aspect.box(1080, 1080, 16, 9));
    }

    @Test public void narrowRatioInWideScreenIsHeightBound() {
        // 4:3 into 1920x1080: height binds, width 1440, centred horizontally.
        assertArrayEquals(new int[]{240, 0, 1440, 1080}, Aspect.box(1920, 1080, 4, 3));
    }

    @Test public void matchingRatioTakesTheWholeScreen() {
        assertArrayEquals(new int[]{0, 0, 1920, 1080}, Aspect.box(1920, 1080, 16, 9));
    }

    @Test public void fitBoxUsesTheVideoRatio() {
        // A 4:3 programme on a 16:9 screen pillarboxes: the box is the 4:3 box.
        assertArrayEquals(new int[]{240, 0, 1440, 1080}, Aspect.boxFor(Aspect.FIT, 1920, 1080, 640, 480));
        // Without a known video size, Fit keeps the full screen (the engine letterboxes).
        assertArrayEquals(new int[]{0, 0, 1920, 1080}, Aspect.boxFor(Aspect.FIT, 1920, 1080, 0, 0));
    }

    @Test public void fillAndStretchAlwaysTakeTheWholeScreen() {
        assertArrayEquals(new int[]{0, 0, 1920, 1080}, Aspect.boxFor(Aspect.FILL, 1920, 1080, 640, 480));
        assertArrayEquals(new int[]{0, 0, 1920, 1080}, Aspect.boxFor(Aspect.STRETCH, 1920, 1080, 640, 480));
    }

    // ---- the crop zoom ------------------------------------------------------------------------------

    @Test public void fillScaleIsOneWhenRatiosAgree() {
        assertEquals(1f, Aspect.fillScale(1920, 1080, 1920, 1080), 0.001f);
    }

    @Test public void fillScaleZoomsNarrowVideoToFillWidth() {
        // 4:3 in 16:9: zoom 4/3 so the width fills (top and bottom crop).
        assertEquals(4f / 3f, Aspect.fillScale(640, 480, 1920, 1080), 0.001f);
    }

    @Test public void fillScaleZoomsWideVideoToFillHeight() {
        // 21:9 in 16:9: zoom (21/9)/(16/9) so the height fills (sides crop).
        assertEquals((21f / 9f) / (16f / 9f), Aspect.fillScale(2520, 1080, 1920, 1080), 0.001f);
    }

    @Test public void fillScaleIsZeroWithoutSizes() {
        assertEquals(0f, Aspect.fillScale(0, 0, 1920, 1080), 0f);
        assertEquals(0f, Aspect.fillScale(640, 480, 0, 0), 0f);
    }

    // ---- VLC ratio strings ----------------------------------------------------------------------------

    @Test public void vlcRatios() {
        assertEquals("16:9", Aspect.vlcRatio(Aspect.RATIO_16_9, 1920, 1080));
        assertEquals("4:3", Aspect.vlcRatio(Aspect.RATIO_4_3, 1920, 1080));
        assertEquals("16:9", Aspect.vlcRatio(Aspect.STRETCH, 1920, 1080));   // the screen's own ratio, reduced
        assertEquals("4:3", Aspect.vlcRatio(Aspect.STRETCH, 1440, 1080));
        assertNull(Aspect.vlcRatio(Aspect.FIT, 1920, 1080));
        assertNull(Aspect.vlcRatio(Aspect.FILL, 1920, 1080));
    }
}
