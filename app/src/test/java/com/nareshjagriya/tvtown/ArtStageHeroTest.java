package com.nareshjagriya.tvtown;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * #51: Discover's Movies/Series hero background — the highlighted item's artwork as the
 * section's full-screen background. Pure frame geometry: aspect-filled (never stretched),
 * covering the screen, focal centre lifted above the poster row.
 */
public class ArtStageHeroTest {

    @Test public void heroFrameKeepsThePicturesOwnRatio() {
        // Aspect-filled, never stretched: the frame is 16:9 on a 16:9 screen, on a wider
        // screen, and on a taller one alike.
        for (float[] screen : new float[][]{{1920, 1080}, {2560, 1080}, {1920, 1440}}) {
            float[] r = ArtStage.heroRect(screen[0], screen[1]);
            assertEquals(16 / 9f, (r[2] - r[0]) / (r[3] - r[1]), 0.001f);
        }
    }

    @Test public void heroFrameCoversTheScreenAndLiftsTheFocalCentre() {
        float[] r = ArtStage.heroRect(1920, 1080);
        // Covers edge to edge: nothing of the dark page shows at the corners.
        assertTrue(r[0] <= 0);
        assertTrue(r[2] >= 1920);
        assertTrue(r[1] <= 0);
        assertTrue(r[3] >= 1080);
        // Lifted: the frame's centre — where a backdrop's subject sits — is above the
        // screen's middle, clear of the poster row that starts at the middle (#51).
        assertTrue((r[1] + r[3]) / 2 < 1080 / 2f);
        // Enlarged past the screen, centred across.
        assertEquals(960f, (r[0] + r[2]) / 2, 0.001f);
        assertTrue(r[2] - r[0] > 1920);
    }

    @Test public void portraitArtIsNeverTreatedAsLandscape() {
        // A poster standing in for a backdrop is drawn whole (ArtStage.drawHero leaves it
        // to draw()), so the portrait test that guards the shift must classify truly.
        assertTrue(ArtStage.portrait(720, 1280));
        assertFalse(ArtStage.portrait(1280, 720));
        assertFalse(ArtStage.portrait(1000, 1000));
    }
}
