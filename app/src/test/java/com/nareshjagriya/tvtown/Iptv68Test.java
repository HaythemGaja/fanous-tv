package com.nareshjagriya.tvtown;

import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.time.Instant;
import java.util.Arrays;
import java.util.Date;
import java.util.Locale;
import java.util.TimeZone;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * 1.3-iptv.68 (#124), perfecting pass 13 — time-based features.
 * Pins: reminder identity across storage-key forms (chart vs library, TMDB id
 * appearing after enrichment), release-firing boundaries on fixed instants,
 * UTC-midnight release dates vs TV-zone refresh dates across DST, every sleep
 * duration and the warn boundary, the dream clock across DST and midnight,
 * the dream film-picture Guest/PIN gate, and guide-adjacent epoch math
 * (Now/Next, behind-live, XMLTV offsets) across midnight.
 */
public class Iptv68Test {
    private static final long MIN = 60_000L;

    private static String source(String file) throws Exception {
        String rel = "src/main/java/com/nareshjagriya/tvtown/" + file;
        for (String root : new String[]{".", "app", "..", "../app", "Fanous-TV"}) {
            File f = new File(root, rel);
            if (f.exists()) return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
        }
        fail("main source not found for " + file + " from " + System.getProperty("user.dir"));
        return "";
    }

    private static long utc(String iso) { return Instant.parse(iso).toEpochMilli(); }

    // ---- reminders: identity (#42, #124) ------------------------------------

    @Test public void reminderIdentityMatchesAcrossKeyFormsByTmdbId() {
        Reminders.Entry chart = new Reminders.Entry("chart:movie:123", "movie", "Example", 2026, 123, 0, 0);
        Reminders.Entry local = new Reminders.Entry("iptv:scope:movie:45", "movie", "Example (2026)", 2026, 123, 0, 0);
        assertTrue(Reminders.sameTitle(chart, "movie", 123, "Example (2026)", 2026));
        assertTrue(Reminders.sameTitle(local, "movie", 123, "Example", 2026));
        // A namesake remake is a different film even with the same name and year.
        assertFalse(Reminders.sameTitle(chart, "movie", 124, "Example", 2026));
    }

    @Test public void reminderIdentityFallsBackToCleanedNameAndYear() {
        Reminders.Entry e = new Reminders.Entry("chart:movie:example/2026", "movie", "The Example!", 2026, 0, 0, 0);
        assertTrue(Reminders.sameTitle(e, "movie", 0, "the example", 2026));
        assertFalse(Reminders.sameTitle(e, "movie", 0, "the example", 2027));
        assertFalse(Reminders.sameTitle(e, "series", 0, "The Example!", 2026));
        assertFalse(Reminders.sameTitle(e, "movie", 0, "Another Example", 2026));
        assertFalse(Reminders.sameTitle(null, "movie", 0, "The Example!", 2026));
        assertFalse(Reminders.sameTitle(e, null, 0, "The Example!", 2026));
    }

    @Test public void reminderIdentityCrossesTmdbKnownOnOneSideOnly() {
        Reminders.Entry withId = new Reminders.Entry("k", "movie", "Example", 2026, 123, 0, 0);
        assertTrue(Reminders.sameTitle(withId, "movie", 0, "Example", 2026));
        assertFalse(Reminders.sameTitle(withId, "movie", 0, "Example", 2025));
    }

    // ---- reminders: firing boundaries (#42) ---------------------------------

    @Test public void reminderFiresExactlyAtTheReleaseInstant() {
        long release = utc("2026-12-25T00:00:00Z");
        assertFalse(Reminders.releaseDue(release, false, release - 1));
        assertTrue(Reminders.releaseDue(release, false, release));
        assertTrue(Reminders.releaseDue(release, false, release + 1));
        assertFalse(Reminders.releaseDue(0, false, Long.MAX_VALUE));
        // #128 (#124(1)): the entry fires at TV-local midnight, so the exact
        // boundary moves with the zone; two days either side is Waiting/Released
        // in every zone. Exact zone instants are pinned in Iptv72Test.
        Reminders.Entry e = new Reminders.Entry("k", "movie", "Example", 2026, 7, release, 0);
        assertEquals("Waiting", Reminders.stateOf(e, release - 2L * 86_400_000L));
        assertEquals("Released", Reminders.stateOf(e, release + 2L * 86_400_000L));
        Reminders.markReleased(e);
        assertEquals("Waiting", Reminders.stateOf(e, release + 2L * 86_400_000L + MIN));   // announced release, not yet arrived
        Reminders.markArrived(e, 42);
        assertEquals("Available", Reminders.stateOf(e, release + 2L * 86_400_000L + MIN));
    }

    @Test public void aReminderLeadsTheFreshShelfOnlyWhileUnannounced() {
        // #124: dueReminderTitles leads with e.due(now) — a transition still to announce.
        // #128: boundaries sit two days clear of the UTC date (zone-independent).
        long release = utc("2026-12-25T00:00:00Z");
        long day = 86_400_000L;
        Reminders.Entry e = new Reminders.Entry("k", "movie", "Example", 2026, 7, release, 0);
        assertFalse(e.due(release - 2 * day));
        assertTrue(e.due(release + 2 * day));       // release date reached, unannounced
        Reminders.markReleased(e);
        assertFalse(e.due(release + 2 * day + MIN));          // announced: no longer leads
        Reminders.Entry arrived = new Reminders.Entry("k", "movie", "Example", 2026, 7, release + 365L * 86_400_000L, 0);
        assertFalse(arrived.due(0));                // future date, not in library
        Reminders.markArrived(arrived, 9);
        assertEquals("Available", Reminders.stateOf(arrived, 0));
        assertFalse(arrived.due(0));                // arrival already announced
    }

    @Test public void releaseDatesStayUtcMidnightAcrossDst() {
        // 2026-03-08 is the US spring-forward day; a UTC-midnight release instant cannot move.
        assertEquals(utc("2026-03-08T00:00:00Z"), Services.dateMs("2026-03-08"));
        assertEquals("2026-03-08", Services.dateText(Services.dateMs("2026-03-08")));
        assertEquals("2026-12-25", Services.dateText(utc("2026-12-25T02:00:00Z")));   // UTC date of the instant
    }

    @Test public void refreshDateReadsInTheTvZoneAcrossDstAndMidnight() {
        TimeZone before = TimeZone.getDefault();
        try {
            TimeZone.setDefault(TimeZone.getTimeZone("America/New_York"));
            // 04:30Z on Mar 7 is still Mar 6 evening in New York (EST, pre-spring-forward).
            assertEquals("2026-03-06", Services.localDateText(utc("2026-03-07T04:30:00Z")));
            assertEquals("2026-03-07", Services.dateText(utc("2026-03-07T04:30:00Z")));
            // 02:00Z on Dec 25 is Dec 24 evening EST: the refresh ran on the 24th locally.
            assertEquals("Updated · 2026-12-24", ManualRefresh.lastValue("Updated", utc("2026-12-25T02:00:00Z")));
            // Just after the spring-forward jump: 07:30Z is 03:30 EDT on Mar 8.
            assertEquals("Updated · 2026-03-08", ManualRefresh.lastValue("Updated", utc("2026-03-08T07:30:00Z")));
            assertEquals("", Services.localDateText(0));
            assertEquals("Updated", ManualRefresh.lastValue("Updated", 0));   // no known date: outcome alone, never "not available"
        } finally {
            TimeZone.setDefault(before);
        }
    }

    // ---- sleep timer (#29-#31, #50) ------------------------------------------

    @Test public void everySleepDurationIsExactOnTheClock() {
        for (int m : SleepTimer.MINUTES) {
            long[] now = {1_000_000L};
            SleepTimer t = new SleepTimer(() -> now[0]);
            t.setMinutes(m);
            assertEquals(m + " minutes", m * MIN, t.remainingMs());
            now[0] += MIN;
            assertEquals(m - 1, t.minutesLeft());
            assertEquals(SleepTimer.Event.NONE, t.tick());
        }
    }

    @Test public void theWarningFiresExactlyInTheLastMinuteAndOnce() {
        long[] now = {0L};
        SleepTimer t = new SleepTimer(() -> now[0]);
        t.setMinutes(15);
        now[0] += 15 * MIN - SleepTimer.WARN_MS - 1;    // 60_001 ms left
        assertEquals(SleepTimer.Event.NONE, t.tick());
        now[0] += 1;                                     // exactly 60_000 left
        assertEquals(SleepTimer.Event.WARN, t.tick());
        assertEquals(SleepTimer.Event.NONE, t.tick());   // never twice
        now[0] += SleepTimer.WARN_MS - 1;                // 1 ms left
        assertEquals(1, t.minutesLeft());
        assertEquals(SleepTimer.Event.NONE, t.tick());
        now[0] += 1;                                     // 0 left
        assertEquals(SleepTimer.Event.EXPIRE, t.tick());
        assertFalse(t.armed());
        assertEquals(SleepTimer.Event.NONE, t.tick());   // expiry is spent once
    }

    @Test public void endOfEpisodeNeverExpiresOnTheCountdownTick() {
        long[] now = {0L};
        SleepTimer t = new SleepTimer(() -> now[0]);
        t.setEndOfEpisode();
        now[0] += 30L * 86_400_000L;                     // a month of monotonic time
        assertEquals(SleepTimer.Event.NONE, t.tick());
        assertTrue(t.armed());
        assertTrue(t.episodeEnded());
        assertFalse(t.episodeEnded());
    }

    @Test public void sleepPickerAndCycleCoverEveryRow() {
        long[] now = {0L};
        SleepTimer t = new SleepTimer(() -> now[0]);
        for (int i = 0; i < SleepTimer.MINUTES.length; i++) {
            t.pick(i + 1, false);
            assertEquals(SleepTimer.MINUTES[i] * MIN, t.remainingMs());
            assertEquals(i + 1, t.pickerIndex());
        }
        t.pick(SleepTimer.MINUTES.length + 1, true);
        assertTrue(t.endOfEpisode());
        assertEquals(SleepTimer.MINUTES.length + 1, t.pickerIndex());
        t.pick(0, true);
        assertFalse(t.armed());
        t.pick(SleepTimer.MINUTES.length + 1, false);    // no end-of-episode row on live
        assertFalse(t.armed());
        t.setEndOfEpisode();
        t.cycle();                                       // end of episode cycles to Off, then 15
        assertFalse(t.armed());
        t.cycle();
        assertEquals(15 * MIN, t.remainingMs());
        t.setMinutes(30);
        t.setMinutes(45);                                // an unlisted length still counts down exactly
        assertEquals(45 * MIN, t.remainingMs());
    }

    // ---- screensaver / dream (#52-#54, #116) ---------------------------------

    @Test public void dreamClockReadsTvLocalTimeAcrossDstAndMidnight() {
        TimeZone before = TimeZone.getDefault();
        try {
            TimeZone.setDefault(TimeZone.getTimeZone("America/New_York"));
            // Spring-forward morning: 07:30Z is already 03:30 EDT (02:00 never happened).
            assertEquals("3:30 am", TvTownDream.clockText(new Date(utc("2026-03-08T07:30:00Z")), Locale.US));
            assertEquals("1:30 am", TvTownDream.clockText(new Date(utc("2026-03-08T06:30:00Z")), Locale.US));
            // Fall-back repeated hour: both 01:30s read the same words.
            assertEquals("1:30 am", TvTownDream.clockText(new Date(utc("2026-11-01T05:30:00Z")), Locale.US));
            assertEquals("1:30 am", TvTownDream.clockText(new Date(utc("2026-11-01T06:30:00Z")), Locale.US));
            // Midnight and noon edges.
            assertEquals("12:00 am", TvTownDream.clockText(new Date(utc("2026-01-15T05:00:00Z")), Locale.US));
            assertEquals("12:00 pm", TvTownDream.clockText(new Date(utc("2026-07-15T16:00:00Z")), Locale.US));
            assertEquals("12:04 pm", TvTownDream.clockText(new Date(utc("2026-01-15T17:04:00Z")), Locale.US));
        } finally {
            TimeZone.setDefault(before);
        }
    }

    @Test public void storedFilmPicturesNeverShowInGuestModeOrUnderAPattern() {
        assertTrue(TvTownDream.filmPicturesAllowed(false, false));
        assertFalse(TvTownDream.filmPicturesAllowed(true, false));
        assertFalse(TvTownDream.filmPicturesAllowed(false, true));
        assertFalse(TvTownDream.filmPicturesAllowed(true, true));
    }

    // ---- guide-adjacent epoch math (verify only, #113) -----------------------

    @Test public void programmeBoundariesHoldAcrossMidnight() {
        long start = utc("2026-12-24T23:00:00Z"), end = utc("2026-12-25T01:00:00Z");
        GuideData.Program late = new GuideData.Program(start, end, "Late film", null, "");
        GuideData.Program next = new GuideData.Program(end, end + 3_600_000L, "After midnight", null, "");
        assertTrue(late.current(utc("2026-12-25T00:30:00Z")));      // past midnight, still current
        assertFalse(late.current(end));                              // half-open: the next owns the instant
        assertTrue(next.current(end));
        assertFalse(late.current(start - 1));
        assertTrue(GuideData.hasNowAndNext(Arrays.asList(late, next), utc("2026-12-25T00:30:00Z")));
        assertFalse(GuideData.hasNowAndNext(Arrays.asList(next), utc("2026-12-25T00:30:00Z")));
    }

    @Test public void behindLiveIsEpochSubtractionAcrossMidnightAndDst() {
        // A window spanning the spring-forward jump: wall words skip 02:00, epochs do not.
        long start = utc("2026-03-08T06:00:00Z"), pos = utc("2026-03-08T06:30:00Z"), edge = utc("2026-03-08T07:00:00Z");
        LiveScrub.Snapshot s = new LiveScrub.Snapshot(start, edge, pos, false);
        assertEquals(1_800_000L, s.behindMs());
        assertEquals("-30:00 behind live", LiveScrub.behindLabel(s.behindMs()));
        assertEquals("LIVE", LiveScrub.behindLabel(-1));            // never ahead of the edge reads LIVE
        long nightStart = utc("2026-12-24T23:30:00Z"), nightEdge = utc("2026-12-25T00:30:00Z");
        LiveScrub.Snapshot night = new LiveScrub.Snapshot(nightStart, nightEdge, nightStart, false);
        assertEquals(3_600_000L, night.behindMs());                // the full hour across midnight
        LiveIndex index = new LiveIndex();
        index.add(0, nightStart);
        index.add(2_000_000, nightEdge);
        assertEquals(3_600_000L, index.behindMs(2_000_000, 0));
    }

    @Test public void xmltvOffsetsResolveAcrossMidnight() {
        assertEquals(utc("2026-12-24T11:00:00Z"), PlaylistFeed.time("20261225010000 +1400"));
        assertEquals(utc("2026-12-25T01:00:00Z"), PlaylistFeed.time("20261224230000 -0200"));
        assertEquals(utc("2026-12-25T01:00:00Z"), PlaylistFeed.time("202612242300 -0200"));   // seconds appended
        assertEquals(utc("2026-12-25T01:00:00Z"), PlaylistFeed.time("20261225010000 +0000"));
        assertEquals(0, PlaylistFeed.time("junk"));
        assertEquals(0, PlaylistFeed.time(null));
    }

    // ---- source pins for the wiring the pure tests cannot reach ---------------

    @Test public void guestGatesAreWiredAtEveryReminderAndDreamSurface() throws Exception {
        String availability = source("AvailabilityList.java");
        assertTrue(availability.contains("boolean masked = Access.hasPin(c) || GuestMode.enabled(c)"));
        assertTrue(availability.contains("GuestMode.enabled(a) && (local == null"));   // waiting rows hide in Guest mode
        assertTrue(availability.contains("if (!e.due(now)) continue;"));               // fresh-shelf tautology gone
        String dream = source("TvTownDream.java");
        assertTrue(dream.contains("filmPicturesAllowed(GuestMode.enabled(this), Access.hasPin(this))"));
        assertTrue(dream.contains("setInteractive(false)"));                           // any key exits; the view handles none
        assertFalse(dream.contains("onKeyDown"));
        for (String f : new String[]{"DiscoverActivity.java", "HomeView.java", "TitleActivity.java"})
            assertTrue(f, source(f).contains("Reminders.savedTitle("));
        assertFalse(source("Reminders.java").contains("static boolean saved("));
    }

    @Test public void versionIsBumpedTo68() throws Exception {
        String gradle = null;
        for (String root : new String[]{".", "app", "..", "../app", "Fanous-TV"}) {
            File f = new File(root, "app/build.gradle");
            if (!f.exists()) f = new File(root, "build.gradle");
            if (f.exists()) { gradle = new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8); break; }
        }
        assertTrue(gradle != null && gradle.contains("versionCode 156"));
        assertTrue(gradle.contains("versionName '1.3-iptv.146'"));
    }
}
