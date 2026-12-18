package com.nareshjagriya.tvtown;

import java.util.ArrayList;
import java.util.List;

/**
 * #68: how each dialog is confirmed with the remote. A dialog is confirmable when OK on a
 * focused control picks/applies it, when a visible Done/apply button applies it, when a
 * list pick itself is the action, or when it asks for nothing (information only). The
 * defect class (#67, ArrowPad) is a dialog whose only button is Cancel/Back while it asks
 * the user to act, whose confirm key a focused button can swallow, or where OK silently
 * does nothing. Pure, so the inventory and the staged-choice logic can be unit-tested.
 */
final class DialogConfirm {
    private DialogConfirm() { }

    /** The visible finish control on dialogs that stage or toggle choices (#67 treatment). */
    static final String DONE = "Done";

    enum Mode {
        /** Key-sequence entry with no buttons (#120 pattern lock): arrows append, OK/auto submits, Back deletes or cancels. */
        KEY_ENTRY,
        /** Real buttons do the acting (OK clicks the focused button; focus reaches every button). */
        BUTTON,
        /** Picking a row is itself the confirm: the action runs (or the next dialog opens) at once. */
        LIST_PICK,
        /** Multi-choice toggles apply as they are ticked, and the dialog says so; Done/Back finish. */
        TOGGLE_DONE,
        /** Single-choice stages the pick; only the visible Done applies it. Back applies nothing. */
        STAGED_DONE,
        /** Information only: the dialog asks for no action, so Back is the whole job. */
        INFO_ONLY,
        /** A GlassSheet page, not an AlertDialog: the sheet's own OK handling activates the row. */
        SHEET_OK,
        /** A player overlay panel (VodPanel/LiveControls): picking a row dismisses and applies it. */
        OVERLAY_PICK
    }

    /** One inventoried dialog: where it lives, its title, and how the remote confirms it. */
    static final class Spec {
        final String id, where, title;
        final Mode mode;
        final boolean asks, told;

        Spec(String id, String where, String title, Mode mode, boolean asks, boolean told) {
            this.id = id; this.where = where; this.title = title;
            this.mode = mode; this.asks = asks; this.told = told;
        }
    }

    static boolean confirmable(Spec s) {
        if (s == null) return false;
        switch (s.mode) {
            case KEY_ENTRY:
                return true;   // OK (or reaching the stored length) submits; Back cancels on empty
            case BUTTON:
            case STAGED_DONE:
            case SHEET_OK:
            case OVERLAY_PICK:
                return true;
            case LIST_PICK:
                return true;   // the pick is the confirm; the action or next dialog runs at once
            case TOGGLE_DONE:
                return s.told; // applies-on-toggle counts only when the user is told it is immediate
            case INFO_ONLY:
                return !s.asks;
            default:
                return false;
        }
    }

    /** Every dialog reachable from Customize Fanous TV, the dialogs those open, and the
     *  long-press/title-page flows that gate on the pattern (#68 inventory). */
    static final List<Spec> INVENTORY = inventory();

    private static List<Spec> inventory() {
        List<Spec> out = new ArrayList<>();
        // Pattern prompts (#120): ArrowPad.askNew/askUnlock via Access.verify/setPin/admin/gatePlayback.
        out.add(new Spec("arrowpad", "ArrowPad.askNew/askUnlock", "Enter your pattern / Choose a pattern / Confirm your pattern", Mode.KEY_ENTRY, true, true));
        out.add(new Spec("textbox", "TextBox.ask", "caller title (weather town, fixpick title)", Mode.BUTTON, true, true));
        // Parental controls (Customize).
        out.add(new Spec("customize-menu", "Customize.menu", "Parental controls", Mode.LIST_PICK, true, true));
        // #130: the remove confirmation now lives in Access.removePatternFlow, reached from
        // both the Parental controls menu and the direct Settings row.
        out.add(new Spec("customize-remove-pattern", "Access.removePatternFlow", "Remove lock pattern and unlock everything?", Mode.BUTTON, true, true));
        out.add(new Spec("customize-rules-empty", "Customize.rules", "Content restrictions", Mode.INFO_ONLY, false, false));
        out.add(new Spec("customize-choose", "Customize.choose", "Launcher restrictions / Installed apps / Content restrictions / Individual settings / Restrictions", Mode.LIST_PICK, true, true));
        out.add(new Spec("customize-edit", "Customize.edit", "row name (feature, app, title or setting)", Mode.STAGED_DONE, true, true));
        // Playback settings subpages (HomeView).
        out.add(new Spec("pause-live", "HomeView.pauseLiveSettings", "Pause live TV", Mode.LIST_PICK, true, true));
        out.add(new Spec("sheet-pickers", "HomeView.openPicker/pickerChose + settingsPage rows", "Subtitle size / Subtitle background / Screensaver / languages / top buttons / icon pack (GlassSheet)", Mode.SHEET_OK, true, true));
        // Kids mode and reminders (HomeView).
        out.add(new Spec("kids-mode", "HomeView.kidsSettings", "Guest mode", Mode.LIST_PICK, true, true));
        out.add(new Spec("kids-categories", "HomeView.kidsCategories", "Approve categories", Mode.LIST_PICK, true, true));
        out.add(new Spec("kids-approve-empty", "HomeView.kidsCategoryKind", "Movies / Series / Live TV (no categories yet)", Mode.INFO_ONLY, false, false));
        out.add(new Spec("kids-approve-multi", "HomeView.kidsCategoryKind", "Approve · kind", Mode.TOGGLE_DONE, true, true));
        out.add(new Spec("kids-approve-readonly", "HomeView.kidsCategoryKind", "Approve · kind (in Guest mode)", Mode.LIST_PICK, true, true));
        out.add(new Spec("kids-watch-empty", "HomeView.kidsWatchListDialog", "Guest watch list (empty)", Mode.INFO_ONLY, false, false));
        out.add(new Spec("kids-watch-list", "HomeView.kidsWatchListDialog", "Guest watch list", Mode.LIST_PICK, true, true));
        out.add(new Spec("kids-watch-remove", "HomeView.kidsWatchListDialog", "entry title (remove?)", Mode.BUTTON, true, true));
        out.add(new Spec("reminders-empty", "HomeView.remindersSettings", "Reminders (none yet)", Mode.INFO_ONLY, false, false));
        out.add(new Spec("reminders-list", "HomeView.remindersSettings", "Reminders", Mode.LIST_PICK, true, true));
        out.add(new Spec("reminders-item", "HomeView.remindersSettings", "reminder name", Mode.BUTTON, true, true));
        // Library: IPTV sources and TMDB (IptvSettings).
        out.add(new Spec("iptv-manager", "IptvSettings.manager", "IPTV sources", Mode.LIST_PICK, true, true));
        out.add(new Spec("iptv-source-actions", "IptvSettings.sourceActions", "source name", Mode.LIST_PICK, true, true));
        out.add(new Spec("iptv-remove-source", "IptvSettings.removeSource", "Remove source?", Mode.BUTTON, true, true));
        out.add(new Spec("iptv-type-choice", "IptvSettings.typeChoice", "Add an IPTV source / Edit source", Mode.LIST_PICK, true, true));
        out.add(new Spec("iptv-form", "IptvSettings.form", "Xtream IPTV account / M3U and XMLTV", Mode.BUTTON, true, true));
        out.add(new Spec("iptv-tmdb", "IptvSettings.discovery", "TMDB connection", Mode.BUTTON, true, true));
        out.add(new Spec("iptv-tmdb-prompt", "IptvSettings.form", "Connect TMDB?", Mode.BUTTON, true, true));
        // Title-page and long-press flows that gate on the pattern or toggle lists.
        out.add(new Spec("library-info", "HomeView.showLibraryInfo", "title (not in library)", Mode.BUTTON, true, true));
        out.add(new Spec("availability-list", "AvailabilityList.show", "Notify me", Mode.LIST_PICK, true, true));
        out.add(new Spec("availability-item", "AvailabilityList.show", "row name", Mode.BUTTON, true, true));
        out.add(new Spec("discover-item-actions", "DiscoverActivity.itemActions", "card title (long OK)", Mode.LIST_PICK, true, true));
        out.add(new Spec("discover-channel-actions", "DiscoverActivity channel long-press menu", "card title", Mode.LIST_PICK, true, true));
        out.add(new Spec("discover-options", "DiscoverActivity.options", "Discover options", Mode.LIST_PICK, true, true));
        out.add(new Spec("discover-info", "DiscoverActivity availability info", "title (not in library)", Mode.BUTTON, true, true));
        out.add(new Spec("live-channel-actions", "LiveTvActivity channel long-press menu", "card title", Mode.LIST_PICK, true, true));
        out.add(new Spec("live-category-actions", "LiveTvActivity.categoryActions", "category name (long OK)", Mode.LIST_PICK, true, true));
        out.add(new Spec("live-options", "LiveTvActivity.optionsDialog", "Live TV", Mode.LIST_PICK, true, true));
        out.add(new Spec("live-channel-order", "LiveTvActivity.channelOrderDialog", "Channel order", Mode.STAGED_DONE, true, true));
        out.add(new Spec("live-max-options", "LiveTvActivity.maxOptions", "Playback options (maximised preview)", Mode.LIST_PICK, true, true));
        out.add(new Spec("title-item-actions", "TitleActivity.itemActions", "title (long OK)", Mode.LIST_PICK, true, true));
        out.add(new Spec("guide-select", "GuideActivity.select", "programme title", Mode.BUTTON, true, true));
        // Adjacent playback pickers and search dialogs, checked for the same defect class.
        out.add(new Spec("playback-aspect", "IptvPlayback.showAspectPicker", "Aspect Ratio", Mode.LIST_PICK, true, true));
        out.add(new Spec("playback-audio", "IptvPlayback.showAudioPicker/showVlcAudioPicker", "Audio track", Mode.LIST_PICK, true, true));
        out.add(new Spec("playback-episodes", "IptvPlayback seasons/episode dialogs", "Episodes / Season n", Mode.LIST_PICK, true, true));
        out.add(new Spec("playback-zap-group", "IptvPlayback channel-group dialog", "group name", Mode.LIST_PICK, true, true));
        out.add(new Spec("playback-subtitles", "IptvPlayback.vodSubtitles/subtitleScope", "Subtitles / Subtitle size / Subtitle background", Mode.OVERLAY_PICK, true, true));
        out.add(new Spec("vodpanel-choose", "VodPanel.choose (LiveControls.choose)", "caller title", Mode.OVERLAY_PICK, true, true));
        out.add(new Spec("browseplayer-menu", "BrowsePlayer.menu", "channel name", Mode.LIST_PICK, true, true));
        out.add(new Spec("play-error", "IptvPlayback.showPlayError", "Could not play this stream", Mode.BUTTON, true, true));
        out.add(new Spec("search-dialogs", "MainActivity.searchKeysDialog / DiscoverActivity.searchBox / LiveTvActivity channel search", "Search IPTV / Search channels", Mode.BUTTON, true, true));
        return out;
    }

    static Spec byId(String id) {
        for (Spec s : INVENTORY) if (s.id.equals(id)) return s;
        return null;
    }

    /**
     * A single-choice pick staged until Done: picking changes only the radio, Back/cancel
     * applies nothing, and Done applies the latest pick. Used by the two single-choice
     * dialogs (Customize restriction editor, Live TV channel order).
     */
    static final class StagedChoice {
        private int staged, applied;

        StagedChoice(int initial) { staged = applied = initial; }

        void pick(int i) { staged = i; }

        int staged() { return staged; }

        int applied() { return applied; }

        boolean dirty() { return staged != applied; }

        /** Done: the staged pick becomes the applied one. */
        int apply() { applied = staged; return applied; }

        /** Back/cancel: the staged pick is dropped, the applied one stands. */
        void discard() { staged = applied; }
    }

    /**
     * Pause live TV rows (#94): the toggle row is the action ("Turn buffering off" while
     * on, "Turn buffering on" while off), then the buffer sizes — no sentence posing as a row.
     */
    static String[] pauseRows(boolean on, int[] sizes, int mb) {
        int shownMb = Math.max(32, Math.min(1024, mb));   // #143: the tick compares the clamped size pauseTitle shows (was: the stored value raw — a crafted size ticked no row under a clamped title)
        String[] rows = new String[sizes.length + 1];
        rows[0] = on ? "Turn buffering off" : "Turn buffering on";
        for (int i = 0; i < sizes.length; i++)
            rows[i + 1] = "Buffer " + sizes[i] + " MB" + (sizes[i] == shownMb ? "  ✓" : "");
        return rows;
    }

    /**
     * Pause live TV title (#99): the current state rides in the title, so the choice rows
     * below it are always visible on the smallest dialog — the old three-line message
     * above the list pushed every row out of sight on the Mi Box.
     */
    static String pauseTitle(boolean on, int mb) {
        int shownMb = Math.max(32, Math.min(1024, mb));   // #142: the relay clamps the size it uses to 32-1024 (LiveRelayManager.capacityBytes); the title shows the same bounds, never a stored value verbatim
        return "Pause live TV · buffering " + (on ? "on" : "off") + " · " + shownMb + " MB";
    }

    /**
     * Pause live TV hint (#99): one short line that cannot hide the rows — when each
     * change takes effect. Turning off is immediate on the channel now playing (direct
     * mode, brief interruption); turning on and sizes apply from the next channel (#94).
     */
    static String pauseHint() {
        return "Off applies now · on and size from next channel";
    }

    /**
     * Kids mode dialog (#99): state in the title, one short hint line, rows always visible.
     * Leaving Kids mode asks for the pattern; that fact stays in the hint.
     */
    static String kidsModeTitle(boolean kids) { return "Guest mode · " + (kids ? "on" : "off"); }

    static String kidsModeHint(boolean kids) {
        return kids ? "Leaving asks for your pattern."
                : "Only approved titles show when on · turning on asks for your pattern.";
    }

    /**
     * Kids category approvals in normal mode (#99): toggles save at once, and the dialog
     * says so in one short line that cannot push the category rows out of sight.
     */
    static final String KIDS_APPROVE_MESSAGE =
            "Changes apply as you tick them · Done when finished.";

    /** Kids watch list message (#99): one short line under the title, whatever the mode. */
    static String kidsWatchMessage(boolean kids) {
        return kids ? "Read-only in Guest mode." : "Choose one to remove it.";
    }
}
