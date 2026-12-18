package com.nareshjagriya.tvtown;

/**
 * Who the Live TV preview belongs to (.24, #34). The preview is started by OK and by OK only, and
 * browsing never touches it: moving between categories, searching, clearing a search or a list
 * reloading leave the stream playing. A preview ends only when another channel is started, the
 * screen goes quiet, the account changes, or Access no longer permits the channel. These rules are
 * pure and unit-tested; the screen only asks them.
 */
final class PreviewRule {
    private PreviewRule() { }

    /**
     * Is the highlighted channel the one already previewing? Compared by account and channel id —
     * never by list position — so a second OK means "enlarge" only on the channel actually playing,
     * wherever it now sits in whichever category is showing.
     */
    static boolean sameChannel(String previewScope, int previewId, String scope, int id) {
        return previewScope != null && previewScope.equals(scope) && previewId == id;
    }

    /**
     * Should the running preview carry on? Only while the account is still the one it was started
     * under and Access still permits the channel. Everything else (browsing, searching) is not a
     * reason to stop, so it is not an input.
     */
    static boolean keep(boolean previewing, String previewScope, String activeScope, boolean permitted) {
        if (!previewing) return false;
        return previewScope != null && previewScope.equals(activeScope) && permitted;
    }

    /** What OK in the preview pane itself does (#126): enlarge the playing preview, or start one. */
    enum PaneOk { ENLARGE, PREVIEW }

    /**
     * OK with the focus in the preview pane. Right into the pane (or a restored pane,
     * #109) before anything plays used to land on a dead OK under an "OK to enlarge"
     * hint; with nothing playing the first OK now previews the highlighted channel,
     * exactly the two-OK contract the channel list already promises (#20).
     */
    static PaneOk paneOk(boolean previewing) {
        return previewing ? PaneOk.ENLARGE : PaneOk.PREVIEW;
    }

    /** The hint line for the preview pane, saying only what OK there will do. */
    static String paneHint(boolean previewing) {
        return previewing ? "OK to enlarge · ◀ to channels" : "OK to preview · ◀ to channels";
    }

    /** The line under the pane when the highlighted channel is not the one playing. */
    static String playingHint(String playingTitle) {
        String name = playingTitle == null ? "" : playingTitle.trim();
        return name.isEmpty() ? "OK to preview" : "Playing \u00b7 " + name + " \u00b7 OK to switch";
    }
}
