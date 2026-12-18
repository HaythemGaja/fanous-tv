package com.nareshjagriya.tvtown;

/**
 * Where the Live TV screen's preview sits (.24, #33): in its pane, or maximized over the whole
 * screen, and where the picture sits inside either. Pure arithmetic, unit-tested; the screen only
 * hands the answers to its views. A rectangle is {left, top, width, height} in pixels.
 *
 * <p>The picture is always fitted — the whole of it visible, centred, never cropped or bent — in
 * the pane and maximized alike, so a 4:3 channel keeps its shape in the 16:9 pane. Maximizing
 * only changes the rectangle the same views occupy: the stream is never restarted or handed over.
 */
final class PreviewLayout {
    private PreviewLayout() { }

    /** The pane's rectangle, from its 1920x1080 design position and the screen's scale. */
    static int[] pane(float scale, float x, float y, float w, float h) {
        return new int[]{Math.round(x * scale), Math.round(y * scale), Math.round(w * scale), Math.round(h * scale)};
    }

    /** The rectangle the preview's views occupy: the whole screen when maximized, else the pane. */
    static int[] container(boolean maximized, int[] pane, int screenW, int screenH) {
        if (maximized && screenW > 0 && screenH > 0) return new int[]{0, 0, screenW, screenH};
        return pane.clone();
    }

    /**
     * The largest box of the picture's own ratio that fits the container, centred in it. While the
     * picture's size is not yet known the whole container is returned: the engine then fits the
     * picture inside it by itself until the size arrives.
     */
    /**
     * The picture's box inside a container under an Aspect mode (#46): Fit as {@link #fitted},
     * Fill/Stretch the whole container, 16:9 / 4:3 that fixed ratio centred. The pane always
     * uses Fit; the maximized preview and the full-screen player use the chosen mode.
     */
    static int[] aspectBoxed(int[] container, int mode, int videoW, int videoH) {
        int[] box = Aspect.boxFor(mode, container[2], container[3], videoW, videoH);
        return new int[]{container[0] + box[0], container[1] + box[1], box[2], box[3]};
    }

    static int[] fitted(int[] container, int videoW, int videoH) {
        if (videoW <= 0 || videoH <= 0 || container[2] <= 0 || container[3] <= 0) return container.clone();
        int[] box = Aspect.box(container[2], container[3], videoW, videoH);
        return new int[]{container[0] + box[0], container[1] + box[1], box[2], box[3]};
    }
}
