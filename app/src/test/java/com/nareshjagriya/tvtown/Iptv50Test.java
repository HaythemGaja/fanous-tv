package com.nareshjagriya.tvtown;

import android.view.KeyEvent;

import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * 1.3-iptv.50 (#95–#100): channel history from previews, randomized home suggestions,
 * keep-awake only while playing, Refresh feedback with a no-stack guard, dialog rows
 * that cannot be hidden by their message, and a pattern dialog whose Done/Cancel are
 * reachable by D-pad. Pure logic is driven directly; Android wiring is source-checked
 * in the same style as DialogConfirmTest/ManualRefreshTest. Nothing is started on a TV.
 */
public class Iptv50Test {

    private static String source(String file) throws Exception {
        String rel = "src/main/java/com/nareshjagriya/tvtown/" + file;
        for (String root : new String[]{".", "app", "..", "../app"}) {
            File f = new File(root, rel);
            if (f.exists()) return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
        }
        File alt = new File("Fanous-TV/" + rel);
        if (alt.exists()) return new String(Files.readAllBytes(alt.toPath()), StandardCharsets.UTF_8);
        fail("main source not found for " + file + " from " + System.getProperty("user.dir"));
        return "";
    }

    // ---- #95 channel history -------------------------------------------------

    private static Catalog.Title live(int id, String scope, String group) {
        Catalog.Title t = new Catalog.Title(id, Iptv.LIVE, "Channel " + id, "", "", 0);
        t.iptvScope = scope;
        t.iptvGroup = group;
        t.extension = "ts";
        t.posterUrl = "http://img/" + id + ".png";
        return t;
    }

    @Test public void liveHistoryRecordRoundTripsScopeGroupAndName() {
        IptvProgress p = IptvProgress.liveProgress(live(42, "scope-a", "News"));
        p.updated = 123_456L;
        p.watches = 3;
        IptvProgress back = IptvProgress.read(p.json().toString());
        assertNotNull(back);
        assertEquals("scope-a", back.scope);
        assertEquals(Iptv.LIVE, back.kind);
        assertEquals(42, back.id);
        assertEquals("News", back.category);
        assertEquals("Channel 42", back.name);
        assertEquals(3, back.watches);
        assertEquals(123_456L, back.updated);
    }

    @Test public void liveHistoryReadsNewestFirstDeduplicatedAndScoped() {
        IptvProgress a = IptvProgress.liveProgress(live(1, "s", "g"));
        IptvProgress b = IptvProgress.liveProgress(live(2, "s", "g"));
        IptvProgress aAgain = IptvProgress.liveProgress(live(1, "s", "g"));
        IptvProgress otherScope = IptvProgress.liveProgress(live(3, "other", "g"));
        IptvProgress movie = new IptvProgress("s", Iptv.MOVIE, 9, 0, "Film", "mp4", "");
        a.updated = 100; b.updated = 300; aAgain.updated = 200;
        otherScope.updated = 999; movie.updated = 999;
        List<IptvProgress> rows = IptvProgress.newestLiveFirst(
                Arrays.asList(a, b, aAgain, otherScope, movie), "s", 100);
        assertEquals(2, rows.size());
        assertEquals(2, rows.get(0).id);          // newest first
        assertEquals(1, rows.get(1).id);          // once, at its newest watch
        assertEquals(200L, rows.get(1).updated);
        assertEquals(1, IptvProgress.newestLiveFirst(Arrays.asList(a, b), "s", 1).size());
    }

    @Test public void previewsRecordHistoryFullScreenAdoptionDoesNotDoubleCount() throws Exception {
        String live = source("LiveTvActivity.java");
        // Both preview engines record when the picture actually plays, never on highlight.
        assertTrue(live.contains("if (p.hasOutput()) recordPreviewWatch(t);"));
        assertTrue(live.contains("if (previewPlayer == player) recordPreviewWatch(t);"));
        assertTrue(live.contains("active.scope.equals(t.iptvScope)"));
        assertTrue(live.contains("IptvProgress.rememberLive(act, IptvProgress.liveProgress(t))"));
        // Opening History (and returning to the screen) re-reads the list.
        assertTrue(live.contains("LiveScreen.HISTORY.equals(cat.id) && loaded) refreshHistoryList()"));
        // Full screen: an adopted preview stream was already recorded by its preview.
        String play = source("IptvPlayback.java");
        assertTrue(play.contains("if (!warmedStart || adoptedPendingUnrecorded) IptvProgress.rememberLive(this, item);"));
        // The mini-player only ever continues a stream full screen already recorded.
        assertFalse(source("BrowsePlayer.java").contains("rememberLive"));
    }

    // ---- #96 randomized suggestions ------------------------------------------

    private static Catalog.Title sugg(int tmdb, String type) {
        Catalog.Title t = new Catalog.Title(1000 + tmdb, type, "Title " + tmdb, "", "2020-01-01", 7.0);
        t.tmdbId = tmdb;
        t.iptvScope = "scope";
        return t;
    }

    @Test public void suggestionOrderVariesButTheSetAndAlternationStay() {
        List<Catalog.Title> movies = new ArrayList<>(), shows = new ArrayList<>();
        for (int i = 1; i <= 6; i++) { movies.add(sugg(i, Iptv.MOVIE)); shows.add(sugg(100 + i, Iptv.SERIES)); }
        List<Catalog.Title> plain = Spotlight.fullRotation(movies, shows);
        List<Catalog.Title> one = Spotlight.randomizedRotation(movies, shows, new Random(1L));
        List<Catalog.Title> two = Spotlight.randomizedRotation(movies, shows, new Random(2L));
        Set<String> keys = new HashSet<>();
        for (Catalog.Title t : plain) keys.add(t.key());
        assertEquals(12, one.size());
        for (Catalog.Title t : one) assertTrue(keys.contains(t.key()));   // same set, shuffled
        assertFalse("seeded orders differ", keysOf(one).equals(keysOf(two)) && one.get(0) == two.get(0)
                && one.equals(two));
        assertFalse("a shuffled entry differs from the fixed interleave somewhere",
                one.equals(plain) && two.equals(plain));
        for (int i = 1; i < one.size(); i++)   // movie/show alternation survives the shuffle
            assertFalse(one.get(i - 1).type.equals(one.get(i).type));
        assertEquals(6, movies.size());        // caller's cached charts are never reordered
        assertEquals(1001, movies.get(0).id);
    }

    private static List<String> keysOf(List<Catalog.Title> titles) {
        List<String> out = new ArrayList<>();
        for (Catalog.Title t : titles) out.add(t.key());
        return out;
    }

    @Test public void loadedRotationReshufflesOnReEntryWithSameSet() {
        List<Catalog.Title> movies = new ArrayList<>(), shows = new ArrayList<>();
        for (int i = 1; i <= 5; i++) { movies.add(sugg(i, Iptv.MOVIE)); shows.add(sugg(100 + i, Iptv.SERIES)); }
        List<Catalog.Title> loaded = Spotlight.fullRotation(movies, shows);
        List<Catalog.Title> again = Spotlight.reshuffle(loaded, new Random(7L));
        assertEquals(loaded.size(), again.size());
        assertEquals(new HashSet<>(keysOf(loaded)), new HashSet<>(keysOf(again)));
        for (int i = 1; i < again.size(); i++)
            assertFalse(again.get(i - 1).type.equals(again.get(i).type));
    }

    @Test public void onlyTheSpotlightRotationShufflesNotContinueWatching() throws Exception {
        String home = source("HomeView.java");
        assertTrue(home.contains("Spotlight.randomizedRotation(movies, series,"));
        String progress = source("IptvProgress.java");
        // Continue Watching/history order is by watch time and is never shuffled.
        assertTrue(progress.contains("rows.sort((a,b) -> Long.compare(b.updated,a.updated));"));
        assertFalse(progress.contains("Collections.shuffle"));
    }

    // ---- #97 keep-awake -------------------------------------------------------

    @Test public void keepAwakeHeldExactlyWhilePlaying() {
        KeepAwake.Gate gate = new KeepAwake.Gate();
        assertFalse(gate.held());
        assertFalse(gate.update(false));        // idle: nothing to change, stays released
        assertTrue(gate.update(true));          // playing: held (one window-flag change)
        assertTrue(gate.held());
        assertFalse(gate.update(true));         // still playing: no repeated flag work
        assertTrue(gate.update(false));         // paused: released
        assertFalse(gate.held());
        assertTrue(gate.update(true));          // resumed: held again
        assertTrue(gate.release());             // stopped/minimized: released once
        assertFalse(gate.release());
        assertTrue(KeepAwake.shouldHold(true));
        assertFalse(KeepAwake.shouldHold(false));
    }

    @Test public void keepAwakeCoversEveryPlayingSurface() throws Exception {
        // Full screen: ExoPlayer state and libVLC Playing/Paused both drive the hold.
        String play = source("IptvPlayback.java");
        assertTrue(play.contains("KeepAwake.drive(getWindow(), awake, playing)"));
        assertTrue(play.contains("KeepAwake.drive(getWindow(), awake, true)"));
        assertTrue(play.contains("public void onPaused()"));
        assertFalse(play.contains("screen.setKeepScreenOn(playing)"));   // Exo-only path replaced
        assertTrue(source("VlcLive.java").contains("case MediaPlayer.Event.Paused:"));
        // Live TV preview (pane and enlarged share the same players and gate).
        String live = source("LiveTvActivity.java");
        assertTrue(live.contains("KeepAwake.drive(act.getWindow(), awake, playing)"));
        assertTrue(live.contains("KeepAwake.drive(act.getWindow(), awake, true)"));
        assertTrue(live.contains("KeepAwake.drive(act.getWindow(), awake, false)"));
        // Mini-player: its listener drives whichever host window currently shows it.
        String browse = source("BrowsePlayer.java");
        assertTrue(browse.contains("onIsPlayingChanged(boolean playing)"));
        assertTrue(browse.contains("KeepAwake.drive(host.getWindow(),awake,playing)"));
        assertTrue(browse.contains("KeepAwake.apply(host.getWindow(),false)"));
        // The flag itself: held only while playing, fail open.
        String keep = source("KeepAwake.java");
        assertTrue(keep.contains("FLAG_KEEP_SCREEN_ON"));
        assertTrue(keep.contains("catch (RuntimeException ignored)"));
    }

    // ---- #98 Refresh feedback --------------------------------------------------

    @Test public void refreshFeedbackAdmitsOneAndLabelsItUntilDone() {
        RefreshCore.Feedback feedback = new RefreshCore.Feedback();
        assertFalse(feedback.running());
        assertEquals(null, feedback.label());
        assertTrue(feedback.begin());
        assertTrue(feedback.running());
        assertEquals("Refreshing library…", feedback.label());
        assertEquals(RefreshCore.REFRESHING_LABEL, feedback.label());
        assertFalse(feedback.begin());          // repeat OKs do not stack
        assertTrue(feedback.running());
        feedback.end();
        assertFalse(feedback.running());
        assertEquals(null, feedback.label());
        assertTrue(feedback.begin());           // a later refresh runs again
        feedback.end();
    }

    @Test public void everyRefreshEntryShowsFeedbackAndRefusesRepeats() throws Exception {
        String discover = source("DiscoverActivity.java");
        assertTrue(discover.contains("if (!refreshing.begin()) return;"));
        assertTrue(discover.contains("RefreshCore.REFRESHING_LABEL"));
        assertTrue(discover.contains("refreshing.end()"));
        String live = source("LiveTvActivity.java");
        assertTrue(live.contains("if (!refreshFeedback.begin()) return;"));
        assertTrue(live.contains("head + \" · \" + RefreshCore.REFRESHING_LABEL"));
        assertTrue(live.contains("refreshFeedback.end()"));   // both completion paths
        String home = source("HomeView.java");
        assertTrue(home.contains("if (!refreshFeedback.begin()) return;"));
        assertTrue(home.contains("refreshFeedback.running() ? RefreshCore.REFRESHING_LABEL"));
        assertTrue(home.contains("refreshFeedback.end()"));
        // One shared refresh underneath, unchanged (ManualRefreshTest pins the sequence).
        assertTrue(source("ManualRefresh.java").contains("db.forceRefreshAll(report)"));
    }

    // ---- #99 dialog rows visible ------------------------------------------------

    @Test public void messageHintsCannotHideDialogRows() {
        assertFalse(DialogConfirm.pauseHint().contains("\n"));
        assertFalse(DialogConfirm.kidsModeHint(true).contains("\n"));
        assertFalse(DialogConfirm.kidsModeHint(false).contains("\n"));
        assertFalse(DialogConfirm.KIDS_APPROVE_MESSAGE.contains("\n"));
        assertEquals(1, DialogConfirm.KIDS_APPROVE_MESSAGE.length() > 0
                ? DialogConfirm.KIDS_APPROVE_MESSAGE.split("\n").length : 0);
        assertFalse(DialogConfirm.kidsWatchMessage(true).contains("\n"));
        assertFalse(DialogConfirm.kidsWatchMessage(false).contains("\n"));
        assertTrue(DialogConfirm.kidsModeHint(true).contains("pattern"));
        assertTrue(DialogConfirm.pauseTitle(true, 256).contains("buffering on"));
        assertTrue(DialogConfirm.pauseTitle(false, 256).contains("buffering off"));
    }

    @Test public void auditedDialogsUseTitleStateAndShortHints() throws Exception {
        String home = source("HomeView.java");
        // #102: both dialogs are now custom-view switch dialogs; state still rides in the
        // title (#99) and the one-line hints still ride above the rows.
        assertTrue(home.contains("setTitle(DialogConfirm.pauseTitle(sw.isOn(), p.getInt(\"mb\", 256)))"));
        assertTrue(home.contains("toggleHint(a, DialogConfirm.pauseHint()"));
        assertFalse(home.contains("pauseMessage("));
        assertTrue(home.contains("setTitle(DialogConfirm.kidsModeTitle(guest))"));
        assertFalse(home.contains("setMessage(\"Read-only in Guest mode.\")"));
        assertTrue(home.contains("setCustomTitle(Access.listTitle(a, \"Guest watch list\", DialogConfirm.kidsWatchMessage(kids)))"));
        // The long messages that could push rows off the Mi Box dialog are gone.
        assertFalse(home.contains("Approvals can only change in normal mode. Leave Kids mode to change them."));
        assertFalse(home.contains("These titles lead the kid home. In Kids mode this list cannot be changed"));
        assertFalse(home.contains("On: only approved categories, channels and titles are visible or playable."));
        String customize = source("Customize.java");
        assertFalse(customize.contains("not a system-wide parental boundary"));
        assertTrue(customize.contains("Protects this app only, not the TV home screen."));
        // Single-line Source hints on the options dialogs cannot hide their few rows.
        assertTrue(source("DiscoverActivity.java").contains("\"Source: \" + activeSource.name"));
        assertTrue(source("LiveTvActivity.java").contains("\"Source: \" + activeSource.name"));
    }

    // ---- #100 pattern dialog navigation, as replaced by #101 ---------------------
    // #120: the #100/#101 buttons machinery is gone (owner order, Lean TV method). What
    // still holds from those drops: arrows append, Back deletes, held keys never count,
    // ENTER follows the same path as OK, and every prompt shares the one entry machine.

    private static ArrowPad.Entry drawn(int... arrows) {
        ArrowPad.Entry entry = ArrowPad.Entry.forNewSetup();
        for (int code : arrows) ArrowPad.dispatch(entry, code, true, 0);
        return entry;
    }

    private static final int HOLD_OK = 1;   // repeat count of a held OK press

    @Test public void patternArrowsAppendAndOkSubmitsAtOnce() {
        ArrowPad.Entry entry = drawn(KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN,
                KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT);
        // #120: no buttons mode to enter; the first OK itself submits.
        assertEquals(ArrowPad.Entry.Outcome.CONFIRMED,
                ArrowPad.dispatch(entry, KeyEvent.KEYCODE_DPAD_CENTER, true, 0));
        assertEquals("UDLR", entry.pattern());
        assertEquals(4, entry.length());
    }

    @Test public void patternOkSubmitsAndTooShortKeepsTheEntry() {
        ArrowPad.Entry done = drawn(KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN,
                KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT);
        assertEquals(ArrowPad.Entry.Outcome.CONFIRMED,
                ArrowPad.dispatch(done, KeyEvent.KEYCODE_DPAD_CENTER, true, 0));
        assertEquals("UDLR", done.pattern());
        // Too short: OK refuses with TOO_SHORT and the arrows entered so far are kept.
        ArrowPad.Entry shortEntry = drawn(KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN);
        assertEquals(ArrowPad.Entry.Outcome.TOO_SHORT,
                ArrowPad.dispatch(shortEntry, KeyEvent.KEYCODE_DPAD_CENTER, true, 0));
        assertEquals(2, shortEntry.length());
        assertEquals("UD", shortEntry.pattern());
    }

    @Test public void patternBackDeletesAndHeldKeysDoNothing() {
        ArrowPad.Entry entry = drawn(KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN,
                KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT);
        assertEquals(ArrowPad.Entry.Outcome.DELETED,
                ArrowPad.dispatch(entry, KeyEvent.KEYCODE_BACK, true, 0));
        assertEquals(3, entry.length());
        assertEquals(ArrowPad.Entry.Outcome.IGNORED,
                ArrowPad.dispatch(entry, KeyEvent.KEYCODE_DPAD_LEFT, true, 2));   // held repeats never append
        assertEquals(ArrowPad.Entry.Outcome.IGNORED,
                ArrowPad.dispatch(entry, KeyEvent.KEYCODE_DPAD_CENTER, true, HOLD_OK));   // held OK never submits
        assertEquals(3, entry.length());
        // Deleting below the minimum: OK refuses (entry kept), drawing continues, and
        // ENTER follows the same submit path as OK.
        assertEquals(ArrowPad.Entry.Outcome.DELETED,
                ArrowPad.dispatch(entry, KeyEvent.KEYCODE_BACK, true, 0));
        ArrowPad.dispatch(entry, KeyEvent.KEYCODE_DPAD_RIGHT, true, 0);
        assertEquals(ArrowPad.Entry.Outcome.TOO_SHORT,
                ArrowPad.dispatch(entry, KeyEvent.KEYCODE_DPAD_CENTER, true, 0));
        assertEquals(ArrowPad.Entry.Outcome.APPENDED,
                ArrowPad.dispatch(entry, KeyEvent.KEYCODE_DPAD_RIGHT, true, 0));
        assertEquals("UDRR", entry.pattern());
        assertEquals(ArrowPad.Entry.Outcome.CONFIRMED,
                ArrowPad.dispatch(entry, KeyEvent.KEYCODE_ENTER, true, 0));
    }

    @Test public void patternHintsDotsAndNoButtonsMatchTheRealInteraction() throws Exception {
        assertTrue(ArrowPad.newSetupHint().contains("4 to 8 arrows"));
        assertFalse(ArrowPad.newSetupHint().contains("hold OK"));
        assertTrue(ArrowPad.newSetupHint().contains("Back deletes the last arrow"));
        assertTrue(ArrowPad.unlockHint(true).contains("Back deletes the last arrow"));
        assertTrue(ArrowPad.unlockHint(false).contains("OK when finished"));
        String pad = source("ArrowPad.java");
        assertTrue(pad.contains("NoirKit.GOLD"));            // dots wear the #63 gold
        assertFalse(pad.contains("setPositiveButton"));      // #120: no Done button
        assertFalse(pad.contains("setNegativeButton"));      // #120: no Cancel button
        assertFalse(pad.contains("requestFocus()"));
        assertFalse(pad.contains("ENTER_BUTTONS"));
        assertTrue(pad.contains("AUTO_SUBMIT"));
        // Every caller goes through the one entry machine (verify unlock, set/confirm new).
        String access = source("Access.java");
        assertTrue(access.contains("ArrowPad.askUnlock(a,\"Enter your pattern\""));
        assertTrue(access.contains("ArrowPad.askNew(a,\"Choose a pattern\""));
        assertTrue(access.contains("ArrowPad.askNew(a,\"Confirm your pattern\""));
    }
}
