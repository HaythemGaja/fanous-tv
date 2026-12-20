package com.nareshjagriya.tvtown;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * 1.3-iptv.139 (#195, pass 83): the owner's round-3 defects.
 *
 * <p>Live TV search crash/exit: every path in the .138 flow re-traced — empty
 * confirm, zero results, Arabic query, rapid confirm/clear, search over a
 * playing preview, all three entries (icon, SEARCH key, MENU), BACK during
 * the async filter, a landing after an account switch, stale category/channel
 * indexes, null channels and names. The .138 rework already closed the
 * reported .137 crash class (confirm variants, ticketed async landing, the
 * Back ladder clearing a standing search before Home); what remained were
 * latent throws and stale landings, now guarded as a class: the category read
 * clamps its index, an async landing must still belong to the account that
 * asked, one confirm press applies once even when an IME sends both a raw key
 * and an editor action, an already-empty clear still invalidates a running
 * filter, and a zero-result search says so instead of borrowing the Favorites
 * category's empty line.
 *
 * <p>Watched episodes: finishing a playback deleted the episode's resume
 * record (`item.remove`), and that record was the only per-episode watched
 * mark the title page reads — so a fully watched episode showed nothing,
 * while a part-watched one still showed Resume. The finished record now
 * stays, ended; the cards, season tabs and player pickers read it through
 * one pure decision ({@link EpisodeCard#watchOf}), gold in NoirKit's colour,
 * guest-denied records silent exactly as on the shelves.
 */
public class Iptv139Pass83Test {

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

    private static IptvProgress episode(int id, long position, long duration, boolean ended) {
        IptvProgress p = new IptvProgress("scope", "series", id, 50, "S1 E" + id, "mp4", "");
        p.position = position;
        p.duration = duration;
        p.ended = ended;
        return p;
    }

    // ---- watched/resume presentation decisions ---------------------------------------------

    @Test public void finishedRecordReadsWatchedAndReplaysFromTheStart() throws Exception {
        // The record a completion now leaves behind (saveFinished), round-tripped
        // through the same json/read the card parses.
        IptvProgress done = episode(6, 3_120_000, 3_120_000, true);
        IptvProgress back = IptvProgress.read(done.json().toString());
        assertTrue(back.ended);
        assertEquals(EpisodeCard.Watch.WATCHED, EpisodeCard.watchOf(back, false));
        assertEquals(0, IptvProgress.resumePosition(back));   // replay starts over, never at the end mark
        assertEquals(0f, EpisodeCard.resumeFraction(back), 0.001f);
    }

    @Test public void partWatchedReadsResumeWithItsFraction() {
        IptvProgress half = episode(6, 1_560_000, 3_120_000, false);
        assertEquals(EpisodeCard.Watch.RESUME, EpisodeCard.watchOf(half, false));
        assertEquals(0.5f, EpisodeCard.resumeFraction(half), 0.001f);
        assertEquals(1_560_000, IptvProgress.resumePosition(half));
        // A position past the stated duration clamps to a full bar, never beyond.
        assertEquals(1f, EpisodeCard.resumeFraction(episode(6, 9_000_000, 3_000_000, false)), 0.001f);
        // No known duration: resume still reads, with no fraction to draw.
        IptvProgress unknown = episode(6, 600_000, 0, false);
        assertEquals(EpisodeCard.Watch.RESUME, EpisodeCard.watchOf(unknown, false));
        assertEquals(0f, EpisodeCard.resumeFraction(unknown), 0.001f);
    }

    @Test public void unwatchedAndGuestDeniedReadNothing() {
        assertEquals(EpisodeCard.Watch.NONE, EpisodeCard.watchOf(null, false));
        assertEquals(EpisodeCard.Watch.NONE, EpisodeCard.watchOf(episode(6, 0, 0, false), false));
        // Guest rules (#39, as history()/shelf() apply them): a finished record the
        // guest is not approved for shows neither Watched nor Resume.
        assertEquals(EpisodeCard.Watch.NONE, EpisodeCard.watchOf(episode(6, 3_000_000, 3_000_000, true), true));
        assertEquals(EpisodeCard.Watch.NONE, EpisodeCard.watchOf(episode(6, 600_000, 3_000_000, false), true));
        assertEquals(0, IptvProgress.resumePosition(null));
        assertEquals(0f, EpisodeCard.resumeFraction(null), 0.001f);
    }

    @Test public void pickerSuffixesCarryTheCardsWords() {
        assertEquals(" ✓ Watched", EpisodeCard.watchSuffix(EpisodeCard.Watch.WATCHED, 3_120_000));
        assertEquals(" · Resume · 26 min in", EpisodeCard.watchSuffix(EpisodeCard.Watch.RESUME, 1_560_000));
        assertEquals(" · Resume · 1 min in", EpisodeCard.watchSuffix(EpisodeCard.Watch.RESUME, 5_000));   // never "0 min in"
        assertEquals("", EpisodeCard.watchSuffix(EpisodeCard.Watch.NONE, 1_560_000));
    }

    @Test public void aSeasonIsMarkedOnlyByAFinishedVisibleEpisode() {
        List<IptvProgress> records = Arrays.asList(
                episode(1, 3_000_000, 3_000_000, true), episode(2, 600_000, 3_000_000, false), null);
        assertTrue(EpisodeCard.anyWatched(records, p -> false));
        assertFalse("guest-denied finishes do not mark the season",
                EpisodeCard.anyWatched(records, p -> true));
        assertFalse(EpisodeCard.anyWatched(Arrays.asList(episode(2, 600_000, 3_000_000, false)), p -> false));
        assertFalse(EpisodeCard.anyWatched(null, p -> false));
        assertTrue("a null predicate denies nothing", EpisodeCard.anyWatched(records, null));
    }

    @Test public void completionKeepsTheFinishedRecordAndCardsReadIt() throws Exception {
        String player = source("IptvPlayback.java");
        assertTrue("completion saves the ended record instead of removing it",
                player.contains("item.saveFinished(IptvPlayback.this, player.getCurrentPosition(), player.getDuration());"));
        assertFalse("the watched-erasing removal is gone from the completion path",
                player.contains("item.remember(IptvPlayback.this);\n                    item.remove(IptvPlayback.this);"));
        assertTrue("player pickers label rows through the shared decision",
                player.contains("EpisodeCard.watchOf(saved, IptvProgress.kidsDenied(this, saved))"));
        assertTrue("player season rows carry the finished mark",
                player.contains("(watched ? \" ✓\" : \"\")"));

        String title = source("TitleActivity.java");
        assertTrue("the card badge is NoirKit gold, not a tint",
                title.contains("controlPaint.setColor(NoirKit.GOLD);"));
        assertTrue("the resume bar fills gold in both focus states",
                title.contains("// #195: NoirKit gold, readable focused or not (was lilac / near-black)"));
        assertFalse("no lilac fill remains on the episode card", title.contains("0xFFD3C3FF"));
        assertTrue("the card reads its state guest-aware",
                title.contains("EpisodeCard.watchOf(saved, IptvProgress.kidsDenied(act, saved))"));
        assertTrue("season tabs are marked from re-read records, refreshed on resume",
                title.contains("refreshWatchMarks();   // #195: a finish elsewhere marks its season here on return"));
    }

    // ---- Live TV search: the crash/exit paths, guarded as a class ---------------------------

    @Test public void filterSurvivesNullAndEmptyShapes() {
        assertTrue(LiveScreen.filter(null, "mbc").isEmpty());
        assertTrue(LiveScreen.filter(new ArrayList<>(), "mbc").isEmpty());
        Catalog.Title nameless = new Catalog.Title(9, Iptv.LIVE, null, "", "", 0);
        List<Catalog.Title> all = new ArrayList<>(Arrays.asList(
                nameless, null, new Catalog.Title(1, Iptv.LIVE, "MBC 1", "", "", 0)));
        assertEquals(1, LiveScreen.filter(all, "mbc").size());
        assertTrue(LiveScreen.filter(all, "zzz-no-match").isEmpty());   // zero results: empty, never a throw
        assertFalse(LiveScreen.matches(null, "mbc"));
        assertTrue(LiveScreen.matches("MBC 1", null));
        // Punctuation-only and Arabic-Indic queries fold without throwing.
        assertTrue(LiveScreen.filter(all, "!!!").isEmpty());
        assertTrue(LiveScreen.matches("قناة 12", "١٢"));
    }

    @Test public void backWithAStandingSearchClearsItNeverGoesHome() {
        // The .137 exit the owner saw: with words standing (applied at once, before
        // the async filter lands), BACK steps out of the search — every pane, and
        // while a filter is still running. GO_HOME only with nothing standing.
        assertEquals(LiveScreen.BackAction.CLEAR_SEARCH,
                LiveScreen.backAction(false, false, false, false, true));
        assertEquals(LiveScreen.BackAction.GO_HOME,
                LiveScreen.backAction(false, false, false, false, false));
        assertEquals(LiveScreen.BackAction.CANCEL_MOVE,
                LiveScreen.backAction(false, false, false, true, true));
    }

    @Test public void searchGuardsAreWiredAsOneClass() throws Exception {
        String live = source("LiveTvActivity.java");
        // A stale category index clamps on read instead of throwing in draw/save paths.
        assertTrue(live.contains("catIndex = Math.max(0, Math.min(catIndex, categories.size() - 1));"));
        assertTrue(live.contains("LiveScreen.Category cur = currentCategory();"));
        // An account switch kills the old search and its running filter.
        assertTrue(live.contains("final IptvAccount owner = account;"));
        assertTrue(live.contains("owner != account || owner != IptvAccount.get(act)"));
        // One confirm press applies once, whichever of the IME's paths fires first.
        assertTrue(live.contains("if (confirmed[0]) return true;"));
        assertTrue(live.contains("final boolean[] confirmed = {false};"));
        // Confirming blank words still invalidates a running filter.
        assertTrue(live.contains("if (query.isEmpty()) return;   // #195:"));
        // Zero results say so under any category, Favorites included.
        assertTrue(live.contains("\"No channels match your search.\""));
        // Nothing in the search flow finishes the screen: goHome is reached only
        // through the Back ladder's GO_HOME, never from a confirm or a landing.
        assertFalse(live.contains("applySearch(words);\n                        finish();"));
        assertTrue(live.contains("case CLEAR_SEARCH -> {"));
    }

    // ---- version -------------------------------------------------------------------

    @Test public void versionIsIptv140() throws Exception {
        String rel = "app/build.gradle";
        File found = null;
        for (String root : new String[]{".", "app", "..", "Fanous-TV"}) {
            File f = new File(root, rel);
            if (f.exists()) { found = f; break; }
        }
        assertTrue(found != null && new String(Files.readAllBytes(found.toPath()), StandardCharsets.UTF_8)
                .contains("versionName '1.3-iptv.144'"));
        assertTrue(found != null && new String(Files.readAllBytes(found.toPath()), StandardCharsets.UTF_8)
                .contains("versionCode 154"));
    }
}
