package com.nareshjagriya.tvtown;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;

/**
 * 1.3-iptv.97 (#153): perfecting pass 42 — fresh eyes over the whole app.
 * Pins: locks restored without a pattern fail closed (a pattern is created
 * first, never a patternless grant, and the migration cancel reaches its
 * caller); a damaged membership record still gates under its list lock; a
 * deep-nested screensaver string is
 * refused by backup validation and read as empty by the dream; the watched
 * import refuses a deep-nested file and caps a record's genres; the Notify
 * me dialog hides waiting names in Guest mode and one damaged followed
 * entry no longer aborts the rest; a damaged membership record still gates
 * under its list lock; the sleep clock saturates instead of wrapping; the
 * credential scrubber drops a quoted label's value; the live index rebases
 * on a backward clock step instead of freezing; the screensaver pictures
 * refresh after a backward clock step; the relay answers a bounded range
 * the retained window cannot honour with the stream itself. Findings in
 * CHANGELOG #153.
 */
public class Iptv97Test {

    @Rule public TemporaryFolder tmp = new TemporaryFolder();

    // ---- patternless restored locks fail closed ------------------------------------------------

    @Test public void locksWithoutAPatternForcePatternSetup() throws Exception {
        // A backup carries lock flags but never the verifier (SKIPped both ways):
        // on a TV with no pattern, locks>0 alone must force creating one.
        // The migration branch likewise carries the caller's cancel through.
        String access = readSource("Access.java");
        assertTrue(access.contains("migrate(a,yes,no)"));
        assertTrue(access.contains("migrate(a,done,cancelled)"));
        Map<String, Object> all = new HashMap<>();
        all.put("lock/title/s/m/1", Boolean.TRUE);
        all.put("lock/list/s/watchlist", Boolean.TRUE);
        all.put("hide/title/s/m/2", Boolean.TRUE);
        assertEquals(2, Access.countLocks(all));
        assertTrue(Access.patternSetupFirst(false, false, Access.countLocks(all)));
        assertFalse(Access.patternSetupFirst(false, false, 0));   // nothing locked: no pattern demanded
        assertFalse(Access.patternSetupFirst(true, false, 3));    // a pattern exists: verify normally
        assertFalse(Access.patternSetupFirst(false, true, 3));    // migration pending: its own setup path
    }

    // ---- backup depth guard covers unscoped strings ---------------------------------------------

    private static String nested(int depth) {
        StringBuilder b = new StringBuilder(depth * 2);
        for (int i = 0; i < depth; i++) b.append('[');
        for (int i = 0; i < depth; i++) b.append(']');
        return b.toString();
    }

    private static JSONObject backupWithArt(String art) throws Exception {
        JSONObject screensaver = new JSONObject().put("art", Backup.value(art));
        JSONObject files = new JSONObject().put("screensaver", screensaver);
        return new JSONObject().put("app", "TV Town").put("version", Backup.FORMAT_VERSION).put("files", files);
    }

    @Test public void deepScreensaverArtIsRefusedAndReadsEmpty() throws Exception {
        // screensaver is unscoped, so the scoped-only depth clause never saw its
        // art string; the dream then parsed it back and overflowed its stack.
        assertTrue(Backup.validBackup(backupWithArt("[{\"u\":\"x\",\"n\":\"y\"}]")));
        assertFalse(Backup.validBackup(backupWithArt(nested(5000))));
        assertTrue(TvTownDream.parseKeptPictures("[{\"u\":\"x\",\"n\":\"y\"}]").size() == 1);
        assertTrue(TvTownDream.parseKeptPictures(nested(5000)).isEmpty());
    }

    // ---- watched import: depth guard and genre bound -----------------------------------------------

    @Test public void watchedImportRefusesDeepNesting() throws Exception {
        // importFrom parses the drive file whole; the depth scan is the same one
        // Backup applies before any parse (#129), now also applied there.
        String deep = "{\"titles\":" + nested(5000) + "}";
        assertFalse(Backup.jsonDepthOk(deep));
        assertTrue(readSource("Library.java").contains("jsonDepthOk"));
    }

    @Test public void watchlistGenresAreBounded() throws Exception {
        JSONArray genres = new JSONArray();
        for (int i = 0; i < 500; i++) genres.put("g" + i);
        JSONObject row = new JSONObject().put("key", "iptv:s:movie:1").put("type", "movie")
                .put("title", "T").put("scope", "s").put("stream_id", 1).put("genres", genres);
        assertEquals(128, Library.Entry.from(row).genres.size());
    }

    // ---- Notify me: Guest waiting names, one damaged entry -------------------------------------------

    @Test public void notifyMeWiringHidesWaitingNamesInGuestMode() throws Exception {
        String src = readSource("AvailabilityList.java");
        // Both loops of show() carry the #124 Guest guard (waiting rows included),
        // and check() parses each followed entry inside its own try.
        int guards = src.split("GuestMode\\.enabled\\(a\\) && \\(local == null", -1).length - 1;
        assertTrue("guest guard in both show() loops, found " + guards, guards >= 2);
        assertTrue(src.contains("catch (JSONException ignored) { }"));
    }

    // ---- damaged membership still gates --------------------------------------------------------------

    @Test public void damagedMembershipRecordsReadAsDamaged() throws Exception {
        assertTrue(Library.unreadable("{not json"));
        assertTrue(Library.unreadable("[1,2]"));
        assertFalse(Library.unreadable(null));
        assertFalse(Library.unreadable("{\"key\":\"iptv:s:movie:1\"}"));
        assertTrue(ChannelOrder.pinsDamaged("{not json"));
        assertFalse(ChannelOrder.pinsDamaged(null));
        assertFalse(ChannelOrder.pinsDamaged(""));
        assertFalse(ChannelOrder.pinsDamaged("[]"));
        String access = readSource("Access.java");
        assertTrue(access.contains("recordDamaged"));
        assertTrue(access.contains("pinsDamaged"));
    }

    // ---- sleep clock saturation ---------------------------------------------------------------------------

    @Test public void sleepClockAtTheLongCeilingDoesNotWrap() {
        assertEquals("2562047788015:12:56", SleepTimer.clockText(Long.MAX_VALUE));
        assertEquals("0:00", SleepTimer.clockText(0));
        assertEquals("0:01", SleepTimer.clockText(1));
        assertEquals("1:00", SleepTimer.clockText(60_000));
    }

    // ---- the scrubber drops a quoted label's value ------------------------------------------------------

    @Test public void quotedLabelCredentialValuesAreScrubbed() {
        String dbl = Secrets.scrub("\"password\"=\"s3cret\"");
        assertFalse(dbl.contains("s3cret"));
        assertTrue(dbl.contains("\"password\"=\"***\""));
        assertFalse(Secrets.scrub("'password'='s3cret'").contains("s3cret"));
        assertFalse(Secrets.scrub("\"user_name\" = \"alice\"").contains("alice"));
        assertFalse(Secrets.scrub("\"token\"=\"abc123\"").contains("abc123"));
        assertFalse(Secrets.scrub("{\"api_key\"=\"abc123\"}").contains("abc123"));
        // Ordinary quoted prose with no separator and value still passes untouched.
        assertEquals("\"password\" is required", Secrets.scrub("\"password\" is required"));
        assertEquals("Enter your username and password.", Secrets.scrub("Enter your username and password."));
    }

    // ---- the live index survives a backward clock step -----------------------------------------------------

    @Test public void backwardClockStepRebasesTheLiveIndex() {
        LiveIndex ix = new LiveIndex();
        ix.add(0, 100_000);
        ix.add(2_000_000, 110_000);
        ix.add(4_000_000, 120_000);
        // The TV clock steps back 70 s (NTP/manual) while recording advances: the
        // index rebases onto the new clock instead of rejecting every later sample.
        ix.add(6_000_000, 50_000);
        assertEquals(50_000, ix.wallAtOffset(6_000_000));
        assertEquals(20_000, ix.behindMs(6_000_000, 0));
        ix.add(8_000_000, 60_000);
        assertEquals(60_000, ix.wallAtOffset(8_000_000));
        assertEquals(10_000, ix.behindMs(8_000_000, 6_000_000));
        // An offset going backwards is still a foreign timeline, ignored as before.
        ix.add(1_000, 99_000);
        assertEquals(60_000, ix.wallAtOffset(8_000_000));
    }

    // ---- screensaver pictures after a backward clock step ------------------------------------------------------

    @Test public void picturesRefreshAfterAClockStepBack() {
        long at = 1_000_000_000_000L;
        // The extracted reader first carried the old rule unchanged: a negative
        // age read as fresh forever, so the pictures never refreshed again.
        assertTrue(Photos.picturesDue(at, at - 3_600_000, true));
        assertFalse(Photos.picturesDue(at, at + 3_600_000, true));
        assertTrue(Photos.picturesDue(at, at + 24 * 3600_000L, true));
        assertTrue(Photos.picturesDue(at, at, false));
        assertTrue(Photos.picturesDue(0, at, true));
    }

    // ---- the relay survives a bounded range its window cannot honour ---------------------------------------------

    /** TS-packet-shaped bytes: 0x47 sync every 188 bytes. */
    private static byte[] tsBytes(int length) {
        byte[] out = new byte[length];
        for (int i = 0; i < length; i++) out[i] = i % 188 == 0 ? (byte) 0x47 : (byte) (i % 251);
        return out;
    }

    private static int portOf(LiveRelay relay) {
        String url = relay.url();
        int colon = url.lastIndexOf(':');
        int slash = url.indexOf('/', colon);
        return Integer.parseInt(url.substring(colon + 1, slash));
    }

    private static String pathOf(LiveRelay relay) {
        String url = relay.url();
        return url.substring(url.indexOf('/', url.indexOf("://") + 3));
    }

    private static final class HttpResponse {
        final String head;
        final byte[] body;
        HttpResponse(String head, byte[] body) { this.head = head; this.body = body; }
    }

    private static HttpResponse httpGet(int port, String pathAndQuery, String range) throws Exception {
        try (Socket s = new Socket("127.0.0.1", port)) {
            s.setSoTimeout(10_000);
            OutputStream out = s.getOutputStream();
            String req = "GET " + pathAndQuery + " HTTP/1.1\r\nHost: 127.0.0.1\r\n"
                    + (range == null ? "" : "Range: bytes=" + range + "\r\n") + "Connection: close\r\n\r\n";
            out.write(req.getBytes(StandardCharsets.UTF_8));
            out.flush();
            InputStream in = s.getInputStream();
            ByteArrayOutputStream all = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) >= 0) all.write(buf, 0, n);
            byte[] raw = all.toByteArray();
            int headEnd = -1;
            for (int i = 0; i + 3 < raw.length; i++)
                if (raw[i] == '\r' && raw[i + 1] == '\n' && raw[i + 2] == '\r' && raw[i + 3] == '\n') { headEnd = i + 4; break; }
            assertTrue("response has headers", headEnd > 0);
            return new HttpResponse(new String(raw, 0, headEnd, StandardCharsets.UTF_8),
                    Arrays.copyOfRange(raw, headEnd, raw.length));
        }
    }

    @Test public void boundedRangeBeforeTheWindowFailsOpenToTheStream() throws Exception {
        byte[] upstream = tsBytes(20_000);
        File dir = tmp.newFolder();
        // A 1,880-byte window retains bytes 18,120..20,000; the next TS sync is at 18,236.
        try (LiveRelay relay = new LiveRelay(dir, 1880, () -> new ByteArrayInputStream(upstream))) {
            relay.start();
            httpGet(portOf(relay), pathOf(relay), null);   // warm: record the whole stream
            byte[] retained = Arrays.copyOfRange(upstream, 18_236, upstream.length);
            // Entirely before the window: answered 206 with Content-Range ending before
            // it starts and no body. Now the retained stream itself (fail-open, #152).
            HttpResponse before = httpGet(portOf(relay), pathOf(relay), "0-100");
            assertTrue(before.head.contains("200 OK"));
            assertArrayEquals(retained, before.body);
            // The aligned start passes this range's end the same way.
            HttpResponse aligned = httpGet(portOf(relay), pathOf(relay), "18120-18200");
            assertTrue(aligned.head.contains("200 OK"));
            assertArrayEquals(retained, aligned.body);
            // A bounded range inside the window still earns its exact 206 slice.
            HttpResponse inside = httpGet(portOf(relay), pathOf(relay), "18236-18300");
            assertTrue(inside.head.contains("206 Partial Content"));
            assertArrayEquals(Arrays.copyOfRange(upstream, 18_236, 18_301), inside.body);
        }
    }

    // ---- unknown weather codes are not clear sky -------------------------------------------------------------------

    @Test public void unknownWeatherCodesReadCloudy() {
        assertEquals("☁️", Weather.symbol(-1, true));
        assertEquals("☁️", Weather.symbol(-9999, false));
        assertEquals("☀️", Weather.symbol(0, true));
        assertEquals("🌤️", Weather.symbol(2, true));
    }

    // ---- a long space run cannot hang episode classification -------------------------------------------------------

    @Test(timeout = 5_000) public void longSpaceRunDoesNotHangEpisodeMatching() throws Exception {
        StringBuilder name = new StringBuilder("Show");
        for (int i = 0; i < 2000; i++) name.append(' ');
        name.append('S');
        String list = "#EXTM3U\n#EXTINF:-1," + name + "\nhttps://media.example/live/x\n"
                + "#EXTINF:-1,Example Show S02E03 - Arrival\nhttps://media.example/series/4.mp4\n";
        java.util.List<PlaylistFeed.Entry> entries = new java.util.ArrayList<>();
        PlaylistFeed.parse(new ByteArrayInputStream(list.getBytes(StandardCharsets.UTF_8)),
                java.net.URI.create("https://tv.example/lists/main.m3u"), entries::add);
        assertEquals(2, entries.size());
        assertEquals("live", entries.get(0).kind);   // over-long name: type/path fallback, never the regex
        assertEquals("tv", entries.get(1).kind);     // ordinary numbered names still classify
        assertEquals(2, entries.get(1).season);
        assertEquals(3, entries.get(1).episode);
    }

    // ---- name cleaning passes are bounded -----------------------------------------------------------------------------

    @Test public void nameCleaningPassesAreBounded() {
        // Twenty stripping passes were needed pre-fix (one prefix per pass); the
        // bound leaves the tail untouched instead of scanning per prefix.
        Services.Name many = new Services.Name("EN|".repeat(20) + "Title", 0);
        assertEquals("EN|".repeat(4) + "Title", many.text);
        Services.Name ordinary = new Services.Name("EN| AR| Example 2024 [4K]", 0);
        assertEquals("Example", ordinary.text);
        assertEquals(2024, ordinary.year);
    }

    // ---- plain one-word guide titles are not Base64 ---------------------------------------------------------------------

    @Test public void plainGuideWordsAreNotDecodedAsBase64() {
        for (String word : new String[]{"Kids", "City", "Will", "Wild", "Snow", "Like", "Lion", "Hide", "Hill", "Idea", "Only", "Risk", "Side", "Sign", "Tick", "Tide", "Wide", "Wiki", "Milk", "Miss", "Nice", "Nick", "Rice", "Wild"})
            assertEquals(word, XtreamWire.guideText(word));
        assertEquals("Evening News", XtreamWire.guideText("RXZlbmluZyBOZXdz"));
        assertEquals("أخبار", XtreamWire.guideText("2KPYrtio2KfYsQ=="));
    }

    // ---- credit lists are bounded without splitting the whole string ------------------------------------------------------

    @Test public void creditNamesStopAtTheBound() {
        assertEquals(128, Services.creditNames("a,".repeat(100_000)).size());
        assertEquals(Arrays.asList("A", " B", "C", "D"), Services.creditNames("A, B;C|D"));
        assertTrue(Services.creditNames(null).isEmpty());
        assertEquals(1, Services.creditNames("").size());
    }

    // ---- episode saves refuse oversize maps before encoding ------------------------------------------------------------------

    @Test public void episodeSaveCapsAreCheckedBeforeEncoding() {
        java.util.SortedMap<Integer, java.util.List<IptvProgress>> seasons = new java.util.TreeMap<>();
        seasons.put(1, new java.util.ArrayList<>(java.util.Collections.nCopies(5001, null)));
        assertFalse(EpisodeStore.withinCaps(seasons));
        seasons.put(1, new java.util.ArrayList<>(java.util.Collections.nCopies(5000, null)));
        assertTrue(EpisodeStore.withinCaps(seasons));
        java.util.SortedMap<Integer, java.util.List<IptvProgress>> manySeasons = new java.util.TreeMap<>();
        for (int s = 1; s <= 101; s++) manySeasons.put(s, java.util.Collections.singletonList(null));
        assertFalse(EpisodeStore.withinCaps(manySeasons));
        assertTrue(readSourceQuiet("EpisodeStore.java").contains("withinCaps(seasons)"));
    }

    private static String readSourceQuiet(String name) {
        try { return readSource(name); } catch (Exception e) { throw new AssertionError(e); }
    }

    // ---- wiring pins and version --------------------------------------------------------------------------------

    private static String readSource(String name) throws Exception {
        for (String root : new String[]{".", "app", "..", "../app"}) {
            File f = new File(root, "src/main/java/com/nareshjagriya/tvtown/" + name);
            if (f.exists()) return new String(java.nio.file.Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
            File g = new File(root, "main/java/com/nareshjagriya/tvtown/" + name);
            if (g.exists()) return new String(java.nio.file.Files.readAllBytes(g.toPath()), StandardCharsets.UTF_8);
        }
        throw new AssertionError("source not found: " + name);
    }

    @Test public void versionIsIptv140() throws Exception {
        String gradle = null;
        for (String root : new String[]{".", "app", "..", "../app"}) {
            File f = new File(root, "build.gradle");
            if (f.exists()) { gradle = new String(java.nio.file.Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8); break; }
        }
        assertTrue(gradle != null && gradle.contains("versionCode 151"));
        assertTrue(gradle != null && gradle.contains("versionName '1.3-iptv.141'"));
    }
}
