package com.nareshjagriya.tvtown;

import org.json.JSONObject;
import org.junit.After;
import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.Base64;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.TimeZone;

import static org.junit.Assert.*;

/**
 * 1.3-iptv.61 (#117), perfecting pass 7: code health and test gaps. Pins the pure
 * rules that had no tests (Style regions, Net gates, scrub fractions), the shared
 * Arabic fold, failover/guest/pin/backup edges, and the dead-code removals.
 */
public class Iptv61Test {

    @After public void restoreStatics() {
        Style.use(Style.INDIAN, "IN");
        Net.savedOnly(false);
    }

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

    private static File mainFile(String name) {
        String rel = "src/main/java/com/nareshjagriya/tvtown/" + name;
        for (String root : new String[]{".", "app", "..", "../app", "Fanous-TV"}) {
            File f = new File(root, rel);
            if (f.exists()) return f;
        }
        return new File("Fanous-TV/" + rel);
    }

    // ---- Style: style/country pure rules (previously untested) -----------------------------

    @Test public void styleKeyAndLocaleRulesFollowStyleAndCountry() {
        Style.use(Style.INDIAN, "IN");
        assertEquals("picks", Style.key("picks"));            // Indian keeps the original keys
        assertEquals("en-IN", Style.englishLocale());
        assertTrue(Style.indian());
        assertFalse(Style.global());

        Style.use(Style.GLOBAL, "GB");
        assertEquals("picks@global", Style.key("picks"));
        assertEquals("en-GB", Style.englishLocale());
        assertTrue(Style.global());

        Style.use(Style.MIXED, "DE");
        assertEquals("picks@mixed", Style.key("picks"));
        assertEquals("en-US", Style.englishLocale());          // unlisted countries read en-US
        assertFalse(Style.indian());
        assertFalse(Style.global());
    }

    @Test public void styleDatePatternNamesAndLanguageNames() {
        Style.use(Style.INDIAN, "US");
        assertEquals("EEEE, MMMM d", Style.datePattern());
        Style.use(Style.INDIAN, "CA");
        assertEquals("EEEE, MMMM d", Style.datePattern());
        Style.use(Style.INDIAN, "IN");
        assertEquals("EEEE d MMMM", Style.datePattern());

        assertTrue(Style.name(Style.GLOBAL).contains("Global"));
        assertTrue(Style.name(Style.MIXED).contains("Mixed"));
        assertTrue(Style.name("bogus").contains("Indian"));    // unknown falls back to Indian

        assertEquals("India", Style.countryName("IN"));
        assertEquals("XX", Style.countryName("XX"));           // unknown codes show as themselves
        assertEquals("", Style.countryName(""));

        assertEquals("English", Style.languageName("en"));
        assertEquals("Hindi + English", Style.languagesName(Arrays.asList("hi", "en")));
        assertEquals("xx-unknown", Style.languageName("xx-unknown"));
        assertEquals("", Style.languagesName(Collections.emptyList()));
    }

    @Test public void autoCountryFollowsTimeZoneThenLanguageThenUS() {
        TimeZone tz0 = TimeZone.getDefault();
        Locale loc0 = Locale.getDefault();
        try {
            TimeZone.setDefault(TimeZone.getTimeZone("Asia/Kolkata"));
            Locale.setDefault(Locale.US);
            assertEquals("IN", Style.autoCountry());           // India's zone wins over the language

            TimeZone.setDefault(TimeZone.getTimeZone("UTC"));
            Locale.setDefault(Locale.GERMANY);
            assertEquals("DE", Style.autoCountry());           // else the language's country

            Locale.setDefault(Locale.ROOT);                    // no country to read
            assertEquals("US", Style.autoCountry());
        } finally {
            TimeZone.setDefault(tz0);
            Locale.setDefault(loc0);
        }
    }

    // ---- Net: address gate, digest, text, saved-only (previously untested) ------------------

    @Test public void netRejectsCleartextApiAddressesBeforeAnyNetwork() throws Exception {
        // Non-HTTPS API addresses fail at the gate (status 0), before any socket is opened.
        try {
            Net.get("http://example.com/api", null, 200, 0);
            fail("cleartext API address must be rejected");
        } catch (Net.Failure f) {
            assertEquals(0, f.status);
        }
        // Even a provider-art host is refused once headers are sent (the art exception
        // is for bare image GETs only).
        try {
            Net.get("http://example.com/poster.jpg", Collections.singletonMap("X-Test", "1"), 200, 0);
            fail("cleartext with headers must be rejected");
        } catch (Net.Failure f) {
            assertEquals(0, f.status);
        }
        try {
            Net.get("ftp://example.com/api", null, 200, 0);
            fail("non-http(s) address must be rejected");
        } catch (Net.Failure f) {
            assertEquals(0, f.status);
        }
    }

    @Test public void netSha1VectorsAndUtf8Text() {
        assertEquals("da39a3ee5e6b4b0d3255bfef95601890afd80709", Net.sha1(""));
        assertEquals("a9993e364706816aba3e25717850c26c9cd0d89d", Net.sha1("abc"));
        assertEquals(40, Net.sha1("ünïcode ✓").length());
        assertEquals("héllo ✓", Net.text("héllo ✓".getBytes(StandardCharsets.UTF_8)));
        // Damaged bytes decode to the replacement char, never throw.
        assertEquals("�", Net.text(new byte[]{(byte) 0xFF}));
    }

    @Test public void netSavedOnlyIsPerThread() throws Exception {
        assertFalse(Net.savedOnly());
        Net.savedOnly(true);
        try {
            assertTrue(Net.savedOnly());
            final boolean[] otherThread = new boolean[1];
            Thread t = new Thread(() -> otherThread[0] = Net.savedOnly());
            t.start();
            t.join(5000);
            assertFalse(otherThread[0]);                       // saved-only never leaks across threads
        } finally {
            Net.savedOnly(false);
        }
        assertFalse(Net.savedOnly());
    }

    // ---- Arabic folding: one helper, both search paths (#117 consolidation) -----------------

    @Test public void arabicFoldAgreesOnBothSearchPaths() {
        // ة/ه and ى/ي interchangeables fold identically through plain() and normalize().
        assertEquals(SearchMatch.plain("مدرسة"), SearchMatch.plain("مدرسه"));
        assertEquals(Services.normalize("مدرسة"), Services.normalize("مدرسه"));
        assertEquals(SearchMatch.plain("على"), SearchMatch.plain("علي"));
        assertEquals(Services.normalize("على"), Services.normalize("علي"));
        // Tatweel stretches a word without changing it, on both paths.
        assertEquals(Services.normalize("مدرسة"), Services.normalize("مــدرسة"));
        assertEquals(SearchMatch.plain("مدرسة"), SearchMatch.plain("مــدرسة"));
        // Hamza spellings of ا agree (decomposed away, then the same folded ا).
        assertEquals(Services.normalize("إسلام"), Services.normalize("اسلام"));
        assertEquals(SearchMatch.plain("إسلام"), SearchMatch.plain("اسلام"));
        // Shared helper, byte for byte.
        assertEquals("ه ي ا ا ا ا ", SearchMatch.foldArabic("ة ى إ أ آ ٱ ـ"));
        // Each pipeline keeps its own mark handling around the shared fold.
        assertEquals("cafe", Services.normalize("Café"));
        assertEquals("cafe", SearchMatch.plain("Café"));
    }

    // ---- Failover edges ----------------------------------------------------------------------

    private static IptvProgress named(String name) {
        return new IptvProgress("scope", "series", 1, 7, name, "mp4", "");
    }

    @Test public void failoverPrefixParsingBoundsAndPrecedence() {
        // Recorded fields win over the name prefix; the prefix fills what is missing.
        IptvProgress p = named("S9 E8 · Episode");
        p.season = 4;
        assertEquals(4, Failover.seasonOf(p));
        assertEquals(8, Failover.episodeOf(p));

        // Overflow, lowercase, missing space and empty names are simply unknown (0), never a throw.
        // Each accessor parses only its own group: an overflowing season still leaves
        // the episode number readable (sameEpisode rejects the pair wholesale regardless).
        assertEquals(0, Failover.seasonOf(named("S99999999999 E1 · Episode")));
        assertEquals(1, Failover.episodeOf(named("S99999999999 E1 · Episode")));
        assertEquals(0, Failover.seasonOf(named("s1 e2 · Episode")));
        assertEquals(0, Failover.seasonOf(named("S1E2 Episode")));
        assertEquals(0, Failover.episodeOf(named("")));
        IptvProgress noName = new IptvProgress("scope", "series", 1, 7, null, "mp4", "");
        assertEquals(0, Failover.seasonOf(noName));
        assertEquals(0, Failover.seasonOf(null));
        assertEquals(0, Failover.episodeOf(null));
    }

    @Test public void failoverOrderAndLabelsEdgeCases() {
        assertTrue(Failover.order(null, null, null).isEmpty());
        IptvProgress one = new IptvProgress("scope", "movie", 5, 0, "A Film", "mp4", "");
        List<IptvProgress> chain = Failover.order(one, null, Arrays.asList(one, null));
        assertEquals(1, chain.size());                         // same source once, nulls skipped
        assertEquals("Trying source 1 · A Film", Failover.firstLabel("A Film", 0));
        assertEquals("Trying source 1 of 4 · A Film", Failover.firstLabel("A Film", 4));
        assertEquals("Source 1 didn't work — trying source 2…", Failover.nextLabel(2, 0));
        assertEquals("Source 2 didn't work — trying source 3 of 8…", Failover.nextLabel(3, 8));
        assertEquals("Trying source 3…", Failover.tryingLabel(3, -1));
        assertEquals("", Failover.movieKey(null));   // #141: a nameless film has no content key (was "movie::0", shared by every nameless title)
        assertEquals("", Failover.liveKey(null));
    }

    // ---- GuestPolicy parity ------------------------------------------------------------------

    @Test public void guestPolicyAllowsAndSqlAgreeOnOddApprovals() {
        GuestPolicy policy = new GuestPolicy(
                new HashSet<>(Arrays.asList("Kid's", null)),
                new HashSet<>(Arrays.asList("0", "01", "-3", " 5", "7", null)));
        assertTrue(policy.allows("Kid's", 0));
        assertTrue(policy.allows(null, 7));
        assertFalse(policy.allows("Other", 1));
        assertFalse(policy.allows(null, 0));                   // id 0 is never an approved title
        assertFalse(policy.allows("Other", 0));
        // SQL keeps only the well-formed approvals: quote doubled, junk ids dropped whole.
        assertEquals(" AND (t.category IN ('Kid''s') OR t.id IN ('7'))", policy.sql());

        GuestPolicy empty = new GuestPolicy(null, null);
        assertEquals(" AND 0", empty.sql());
        assertFalse(empty.allows("Anything", 42));
    }

    // ---- PinSecret bounds --------------------------------------------------------------------

    @Test public void pinSecretPatternAndVerifierShapeBounds() {
        assertTrue(PinSecret.validPattern("UDLR"));
        assertFalse(PinSecret.validPattern("UDL"));
        assertFalse(PinSecret.validPattern(null));
        assertFalse(PinSecret.validPattern("UDLRx"));
        char[] longest = new char[PinSecret.MAX_PATTERN];
        Arrays.fill(longest, 'U');
        assertTrue(PinSecret.validPattern(new String(longest)));
        assertFalse(PinSecret.validPattern(new String(longest) + "U"));

        // #118: the body must decode to a 16-byte salt and a 32-byte hash to read as current —
        // a B.-shaped string with an unusable body can never match, so it migrates (legacy)
        // instead of reading as set and locking the owner out for good. Tightening as decided.
        String salt16 = Base64.getEncoder().encodeToString(new byte[16]);
        String hash32 = Base64.getEncoder().encodeToString(new byte[32]);
        assertTrue(PinSecret.isCurrent("B.180000." + salt16 + "." + hash32));
        assertTrue(PinSecret.isCurrent("B.4000000." + salt16 + "." + hash32));
        assertFalse(PinSecret.isCurrent("B.4000001." + salt16 + "." + hash32));     // over the stored-cost ceiling
        assertFalse(PinSecret.isCurrent("B.0.x.y"));
        assertFalse(PinSecret.isCurrent("B.-1.x.y"));
        assertFalse(PinSecret.isCurrent("B.abc.x.y"));
        assertFalse(PinSecret.isCurrent("B.1.x"));             // too few parts
        assertFalse(PinSecret.isCurrent("B.1.x.y.z"));         // too many parts
        assertFalse(PinSecret.isCurrent(null));

        assertTrue(PinSecret.isLegacyA("A." + salt16 + "." + hash32));
        assertFalse(PinSecret.isLegacyA("A.x"));
        assertTrue(PinSecret.isSet("A." + salt16 + "." + hash32));
        assertFalse(PinSecret.isSet("B.180000.x.y"));          // dead body: migrates, never "set"
        assertTrue(PinSecret.isLegacy("B.180000.x.y"));
        assertTrue(PinSecret.isLegacy("123456"));              // old PIN era: present, unusable
        assertFalse(PinSecret.isLegacy(""));
        assertFalse(PinSecret.isLegacy(null));
    }

    @Test public void pinSecretOverCostOrShortVerifierNeverMatches() {
        String salt = Base64.getEncoder().encodeToString(new byte[16]);
        String hash = Base64.getEncoder().encodeToString(new byte[32]);
        // Over-ceiling cost is refused before any derivation runs.
        assertFalse(PinSecret.matches("UDLR", "B.4000001." + salt + "." + hash));
        assertFalse(PinSecret.matches("UDLR", "B.0." + salt + "." + hash));
        // Wrong salt/hash lengths never match, even at a sane cost.
        String shortSalt = Base64.getEncoder().encodeToString(new byte[8]);
        assertFalse(PinSecret.matches("UDLR", "B.1000." + shortSalt + "." + hash));
        assertFalse(PinSecret.matches("UDLR", "B.1000." + salt + "." + salt));
    }

    // ---- Backup validation edges -------------------------------------------------------------

    @Test public void backupScopedSortMustBeIntAndDamagePoisonsWholeFile() throws Exception {
        String head = "{\"app\":\"TV Town\",\"version\":2,\"files\":{";
        // Channel sort is read as an int by its reader: a long-typed sort rejects the backup.
        // (The scope suffix must look like a scope hash: 8-40 lower-case hex chars.)
        assertTrue(Backup.validBackup(new JSONObject(head
                + "\"iptv_channels_0123abcd\":{\"sort\":{\"t\":\"i\",\"v\":3},\"profile\":{\"t\":\"s\",\"v\":\"x\"}}}}")));
        assertFalse(Backup.validBackup(new JSONObject(head
                + "\"iptv_channels_0123abcd\":{\"sort\":{\"t\":\"l\",\"v\":3}}}}")));
        // One damaged value in a known file rejects the whole backup (nothing half-applied by stealth).
        assertFalse(Backup.validBackup(new JSONObject(head
                + "\"home\":{\"theme\":{\"t\":\"s\",\"v\":\"noir\"}},\"features\":{\"x\":{\"t\":\"s\",\"v\":3}}}}")));
    }

    @Test public void backupUnknownFutureFilesAreIgnoredAndIntegralDoublesReadExactly() throws Exception {
        // A newer build's extra file (even with damaged values inside) never blocks known data.
        assertTrue(Backup.validBackup(new JSONObject(
                "{\"app\":\"TV Town\",\"version\":2,\"files\":{"
                        + "\"home\":{\"theme\":{\"t\":\"s\",\"v\":\"noir\"}},"
                        + "\"future_file\":{\"x\":{\"t\":\"s\",\"v\":3}}}}")));
        // Integral doubles decode to their exact int (JSON text round-trips); fractions do not.
        assertEquals(Integer.valueOf(5), Backup.decodeValue(new JSONObject("{\"t\":\"i\",\"v\":5.0}")));
        assertEquals(Long.valueOf(-7), Backup.decodeValue(new JSONObject("{\"t\":\"l\",\"v\":-7}")));
        assertSame(Backup.INVALID, Backup.decodeValue(new JSONObject("{\"t\":\"i\",\"v\":5.5}")));
    }

    // ---- LiveScrub fraction edges --------------------------------------------------------------

    @Test public void scrubFractionClampsAndNaNLandsAtStart() {
        LiveScrub.Snapshot s = new LiveScrub.Snapshot(10_000, 200_000, 50_000, false);
        assertEquals(10_000, s.targetAtFraction(-1f));
        assertEquals(200_000, s.targetAtFraction(2f));
        assertEquals(10_000, s.targetAtFraction(Float.NaN));   // no honest target: the oldest edge
        assertEquals(10_000, s.targetAtFraction(0f));
        assertEquals(200_000, s.targetAtFraction(1f));
    }

    // ---- Dead code stays deleted (#117 removals) -----------------------------------------------

    @Test public void deadClassesStayDeleted() {
        for (String gone : new String[]{"FileOps.java", "MoodArt.java", "Roman.java", "SearchBox.java", "Tags.java"})
            assertFalse(gone + " must stay deleted", mainFile(gone).exists());
    }

    @Test public void deadSettingsBranchesStayDeleted() throws Exception {
        String home = source("HomeView.java");
        assertFalse(home.contains("\"glassbg\""));
        assertFalse(home.contains("\"wakehome\""));
        assertFalse(home.contains("BG_NAMES"));
        assertFalse(home.contains("bgChoice"));
        assertFalse(home.contains("case \"style\":"));
        assertFalse(home.contains("case \"country\":"));
        assertFalse(home.contains("void poster(Canvas"));
        assertFalse(home.contains("nClock"));
        String features = source("Features.java");
        assertFalse(features.contains("watchapps"));
        assertFalse(features.contains("APPS"));
    }

    @Test public void stringsXmlKeepsOnlyReferencedStrings() throws Exception {
        String rel = "src/main/res/values/strings.xml";
        File found = null;
        for (String root : new String[]{".", "app", "..", "../app", "Fanous-TV"}) {
            File f = new File(root, rel);
            if (f.exists()) { found = f; break; }
        }
        assertNotNull(found);
        String xml = new String(Files.readAllBytes(found.toPath()), StandardCharsets.UTF_8);
        int count = 0;
        for (int at = 0; (at = xml.indexOf("<string ", at)) >= 0; at++) count++;
        assertEquals(80, count);                               // 89 (#131) − 9 (#132: the dead classic-tile labels random_movie/random_series/random_song/extras families + my_movies_sub)
        assertTrue(xml.contains("name=\"app_name\""));         // still referenced (manifest)
        assertFalse(xml.contains("name=\"wake_tvtown\""));     // only the dead wake-home row read it
        assertFalse(xml.contains("name=\"content_style\""));   // only the dead style picker read it
        assertFalse(xml.contains("name=\"streaming_country\""));
        assertFalse(xml.contains("name=\"random_song\""));        // #132: only the dead classic tiles read it
        assertFalse(xml.contains("name=\"extras\""));            // #132: only the dead classic tiles read it
    }
}
