package com.nareshjagriya.tvtown;

/** Immutable, platform-independent subtitle settings and engine mappings. */
final class SubtitleStyle {
    static final int SMALL = 0, NORMAL = 1, LARGE = 2, EXTRA_LARGE = 3;
    static final String[] SIZE_NAMES = {"Small", "Normal", "Large", "Extra large"};
    static final String[] BACKGROUND_NAMES = {"None", "Dark box"};
    private static final float[] FRACTIONS = {.040f, .0533f, .067f, .080f};
    // VLC's relative size is a divisor: a smaller number means larger text.
    private static final int[] VLC_RELATIVE = {25, 19, 15, 12};
    final int size;
    final boolean darkBox;

    SubtitleStyle(int size, boolean darkBox) {
        this.size = size >= SMALL && size <= EXTRA_LARGE ? size : NORMAL;
        this.darkBox = darkBox;
    }
    static SubtitleStyle resolve(SubtitleStyle global, SubtitleStyle override) {
        if (global == null) throw new IllegalArgumentException("Missing global style");
        return override == null ? global : override;
    }
    /** Same VLC engine options (R15): size + background are baked in at engine creation. */
    boolean sameEngine(SubtitleStyle other) {
        return other != null && size == other.size && darkBox == other.darkBox;
    }
    float textFraction() { return FRACTIONS[size]; }
    int vlcRelativeSize() { return VLC_RELATIVE[size]; }
    int vlcBackgroundOpacity() { return darkBox ? 192 : 0; }
    SubtitleStyle withSize(int value) { return new SubtitleStyle(value, darkBox); }
    SubtitleStyle withBackground(boolean value) { return new SubtitleStyle(size, value); }
    static String titleKey(String scope, String kind, int id, int seriesId) {
        if (scope == null || scope.isEmpty()) return null;
        if ("series".equals(kind)) kind = "tv";   // #113: legacy episode records carry kind "series"
        if (seriesId > 0) { kind = "tv"; id = seriesId; }
        if (id <= 0 || !("movie".equals(kind) || "tv".equals(kind) || "live".equals(kind))) return null;
        return scope + "/" + kind + "/" + id;
    }
}
