package com.nareshjagriya.tvtown;

import android.graphics.Bitmap;

import androidx.annotation.Nullable;

/**
 * #78: is a backdrop candidate the same picture as the poster, judged by its
 * content rather than its file address? The URL check
 * ({@link Artwork#samePicture}) cannot catch the same key art served under a
 * different file name — for "The Man with the Bag 2026" on .41 that candidate
 * passed as distinct wide art and was drawn sharp behind the very poster it
 * duplicated. So beside the URL check, both pictures are downscaled to small
 * thumbnails and compared pixel by pixel: when they match within
 * {@link #SAME_MEAN_DIFF}, the candidate is the poster and is never used sharp
 * as the background. The pixel comparison is pure (ARGB arrays), so it is
 * unit-tested off the View, exactly like {@link HeroLayout}.
 */
final class ArtworkContent {

    private ArtworkContent() {
    }

    /** The thumbnail size both pictures are downscaled to (16:9, as the hero frame is). */
    static final int THUMB_W = 32, THUMB_H = 18;

    /**
     * The stated match threshold: the mean per-channel absolute difference
     * (0–255 scale, alpha ignored) at or below which two thumbnails are the
     * same picture. Identical, resized or recompressed copies average only a
     * few units apart once downscaled to 32x18 (the downscale averages the
     * compression noise out); different art differs by tens. 10 sits between
     * the two, well clear of recompression noise and well below a different
     * scene.
     */
    static final double SAME_MEAN_DIFF = 10.0;

    /**
     * The mean per-channel absolute difference between two ARGB pixel arrays,
     * or -1 when they cannot be compared (null, empty, or different lengths).
     * Pure, so the threshold is unit-tested; {@link #sameContent} feeds it
     * thumbnails.
     */
    static double meanDiff(@Nullable int[] a, @Nullable int[] b) {
        if (a == null || b == null || a.length == 0 || a.length != b.length) return -1;
        long sum = 0;
        for (int i = 0; i < a.length; i++) {
            int pa = a[i], pb = b[i];
            sum += Math.abs(((pa >> 16) & 0xFF) - ((pb >> 16) & 0xFF));
            sum += Math.abs(((pa >> 8) & 0xFF) - ((pb >> 8) & 0xFF));
            sum += Math.abs((pa & 0xFF) - (pb & 0xFF));
        }
        return sum / (double) (a.length * 3);
    }

    /** True when two thumbnails match within {@link #SAME_MEAN_DIFF}: the same picture. */
    static boolean looksSame(@Nullable int[] a, @Nullable int[] b) {
        double diff = meanDiff(a, b);
        return diff >= 0 && diff <= SAME_MEAN_DIFF;
    }

    /**
     * The #78 background decision: the blurred-poster background whenever the
     * caller already asks for it, or when the content check just found the
     * sharp candidate to be the poster. A distinct backdrop (different file
     * AND different content, so neither flag set) stays sharp.
     */
    static boolean useBlurredBackground(boolean callerBlur, boolean sameContent) {
        return callerBlur || sameContent;
    }

    /**
     * True when two loaded pictures have the same content: both downscaled to
     * {@link #THUMB_W}x{@link #THUMB_H} (stretched, whatever their aspect) and
     * compared within {@link #SAME_MEAN_DIFF}. Fails open: a null picture, or
     * any failure to thumbnail or compare, is not the same picture — a
     * genuinely distinct backdrop is never rejected on a comparison that
     * could not be made.
     */
    static boolean sameContent(@Nullable Bitmap a, @Nullable Bitmap b) {
        if (a == null || b == null) return false;
        if (a == b) return true;
        try {
            return looksSame(thumb(a), thumb(b));
        } catch (RuntimeException | OutOfMemoryError e) {
            return false;
        }
    }

    /** Both pictures at thumbnail size, so a resize or recompression cannot hide the match. */
    private static int[] thumb(Bitmap picture) {
        Bitmap small = picture.getWidth() == THUMB_W && picture.getHeight() == THUMB_H
                ? picture : Bitmap.createScaledBitmap(picture, THUMB_W, THUMB_H, true);
        int[] px = new int[THUMB_W * THUMB_H];
        small.getPixels(px, 0, THUMB_W, 0, 0, THUMB_W, THUMB_H);
        if (small != picture) small.recycle();
        return px;
    }
}
