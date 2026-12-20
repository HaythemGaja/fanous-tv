package com.nareshjagriya.tvtown;

import java.util.Map;

/** Stable IDs and navigation indicators for the settings sheet. */
final class SettingsCatalog {
    private SettingsCatalog() { }
    static final String ACCESS = "access";
    /** #130: the direct Settings rows beside Parental controls (change/create and remove). */
    static final String CHANGE_PATTERN = "change_lock_pattern", REMOVE_PATTERN = "remove_lock_pattern";
    static final String PLAYBACK = "playback_defaults", PAUSE = "pause_live_tv",
            KIDS = "kids_mode", REMINDERS = "reminders",
            SUBTITLE_SIZE = "default_subtitle_size", SUBTITLE_BACKGROUND = "default_subtitle_background",
            SKIP_SEGMENTS = "skip_intro_outro", INTRO_LENGTH = "intro_length",
            REMOTE_SHORTCUTS = "remote_shortcuts";
    // Only actual subpages/pickers: actions that report a value or perform an operation have no arrow.
    // VALUE rows draw a capsule, but must be marked so Right opens the picker.
    /** Refresh library (#71): an action row in the Library section; runs ManualRefresh, opens no subpage. */
    static final String REFRESH_LIBRARY = "refresh_library";
    /** Not interested (#192): an action row in the Library section; lists dismissed titles to bring back. */
    static final String NOT_INTERESTED = "not_interested";
    static final String[] MORE = { "tmdbkey", "metadata", "apps", "weather", "dreamapp", "control", ACCESS,
            CHANGE_PATTERN, REMOVE_PATTERN,
            "topsource", "topleft", "topright", "iconpack", "applang", "voicelang", PLAYBACK };
    static void remember(Map<String,String> result, String tag, String label, boolean selectable) {
        // #130: the pattern rows stay out of Individual settings like ACCESS itself — they
        // are the pattern's own management entries, never individually lockable settings.
        if (selectable && tag != null && !tag.isEmpty() && !ACCESS.equals(tag)
                && !CHANGE_PATTERN.equals(tag) && !REMOVE_PATTERN.equals(tag)) result.put(tag, label);
    }
}
