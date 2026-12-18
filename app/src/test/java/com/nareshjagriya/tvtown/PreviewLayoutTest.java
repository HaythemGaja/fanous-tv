package com.nareshjagriya.tvtown;

import static org.junit.Assert.*;
import org.junit.Test;

public class PreviewLayoutTest {
    private static final int[] PANE = {1210, 126, 650, 366};

    @Test public void thePaneScalesFromTheDesignCanvasToTheScreen() {
        assertArrayEquals(new int[]{1210, 126, 650, 366}, PreviewLayout.pane(1f, 1210, 126, 650, 366));
        assertArrayEquals(new int[]{605, 63, 325, 183}, PreviewLayout.pane(0.5f, 1210, 126, 650, 366));
    }

    @Test public void maximizedTakesTheWholeScreenAndNormalKeepsThePane() {
        assertArrayEquals(new int[]{0, 0, 1920, 1080}, PreviewLayout.container(true, PANE, 1920, 1080));
        assertArrayEquals(PANE, PreviewLayout.container(false, PANE, 1920, 1080));
    }

    @Test public void anUnmeasuredScreenNeverMaximizesToNothing() {
        assertArrayEquals(PANE, PreviewLayout.container(true, PANE, 0, 0));
        assertArrayEquals(PANE, PreviewLayout.container(true, PANE, 1920, 0));
    }

    @Test public void theContainerIsACopyNotTheCallersArray() {
        int[] got = PreviewLayout.container(false, PANE, 1920, 1080);
        got[0] = 5;
        assertEquals(1210, PANE[0]);
    }

    @Test public void aSixteenByNinePictureFillsTheSixteenByNinePane() {
        int[] box = PreviewLayout.fitted(new int[]{1210, 126, 640, 360}, 1920, 1080);
        assertArrayEquals(new int[]{1210, 126, 640, 360}, box);
    }

    @Test public void aFourByThreePictureIsPillarboxedAndCentredInThePane() {
        int[] box = PreviewLayout.fitted(new int[]{1210, 126, 640, 360}, 640, 480);
        assertEquals(480, box[2]);
        assertEquals(360, box[3]);
        assertEquals(1210 + 80, box[0]);
        assertEquals(126, box[1]);
    }

    @Test public void aWidePictureIsLetterboxedAndCentred() {
        int[] box = PreviewLayout.fitted(new int[]{0, 0, 1920, 1080}, 2400, 1000);
        assertEquals(1920, box[2]);
        assertEquals(800, box[3]);
        assertEquals(0, box[0]);
        assertEquals(140, box[1]);
    }

    @Test public void theSamePictureStaysTheSameShapeWhenMaximized() {
        int[] small = PreviewLayout.fitted(new int[]{1210, 126, 640, 360}, 640, 480);
        int[] big = PreviewLayout.fitted(new int[]{0, 0, 1920, 1080}, 640, 480);
        assertEquals(small[2] * 1000L / small[3], big[2] * 1000L / big[3]);
        assertEquals(1440, big[2]);
        assertEquals(1080, big[3]);
        assertEquals(240, big[0]);
    }

    // ---- aspect modes in the maximized container (#46) -----------------------------------------

    @Test public void fitUsesTheWholeContainerForAKnownPicture() {
        // Default Fit on a 16:9 screen with a 16:9 picture fills it; 4:3 fits full-height.
        assertArrayEquals(new int[]{0, 0, 1920, 1080},
                PreviewLayout.aspectBoxed(new int[]{0, 0, 1920, 1080}, Aspect.FIT, 1280, 720));
        assertArrayEquals(new int[]{240, 0, 1440, 1080},
                PreviewLayout.aspectBoxed(new int[]{0, 0, 1920, 1080}, Aspect.FIT, 640, 480));
        // Unknown size yet: the whole container, and the engine fits inside it meanwhile.
        assertArrayEquals(new int[]{1210, 126, 650, 366},
                PreviewLayout.aspectBoxed(PANE, Aspect.FIT, 0, 0));
    }

    @Test public void fillAndStretchTakeTheWholeContainer() {
        assertArrayEquals(new int[]{0, 0, 1920, 1080},
                PreviewLayout.aspectBoxed(new int[]{0, 0, 1920, 1080}, Aspect.FILL, 640, 480));
        assertArrayEquals(new int[]{0, 0, 1920, 1080},
                PreviewLayout.aspectBoxed(new int[]{0, 0, 1920, 1080}, Aspect.STRETCH, 640, 480));
    }

    @Test public void fixedRatiosCentreTheirOwnBoxInTheContainer() {
        assertArrayEquals(new int[]{0, 0, 1920, 1080},
                PreviewLayout.aspectBoxed(new int[]{0, 0, 1920, 1080}, Aspect.RATIO_16_9, 640, 480));
        assertArrayEquals(new int[]{240, 0, 1440, 1080},
                PreviewLayout.aspectBoxed(new int[]{0, 0, 1920, 1080}, Aspect.RATIO_4_3, 1280, 720));
    }

    @Test public void anUnknownPictureSizeLeavesTheWholeContainerToTheEngine() {
        assertArrayEquals(PANE, PreviewLayout.fitted(PANE, 0, 0));
        assertArrayEquals(PANE, PreviewLayout.fitted(PANE, -1, 480));
        assertArrayEquals(PANE, PreviewLayout.fitted(PANE, 640, 0));
    }
}
