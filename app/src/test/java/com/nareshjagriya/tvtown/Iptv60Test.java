package com.nareshjagriya.tvtown;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Calendar;
import java.util.Locale;

import org.json.JSONObject;
import org.junit.Test;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * 1.3-iptv.60 (#116), perfecting pass 6: visual polish within the NoirKit design.
 * Pure helpers are tested directly; canvas/widget wiring (which has no device
 * here) is pinned by source assertions, the repo pattern.
 */
public class Iptv60Test {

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

    private static String res(String file) throws Exception {
        String rel = "src/main/res/" + file;
        for (String root : new String[]{".", "app", "..", "../app"}) {
            File f = new File(root, rel);
            if (f.exists()) return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
        }
        fail("resource not found for " + file);
        return "";
    }

    @Test public void versionIs60() throws Exception {
        String gradle = null;
        for (String root : new String[]{".", "app", "..", "../app", "Fanous-TV/app"}) {
            File f = new File(root, "build.gradle");
            if (f.exists()) { gradle = new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8); break; }
        }
        assertTrue(gradle != null && gradle.contains("versionCode 154"));
        assertTrue(gradle.contains("versionName '1.3-iptv.144'"));
    }

    // ---- artwork: suit the surface, never a stretched thumbnail ----------------

    @Test public void castProfilesAreAskedAtTheLargeSize() throws Exception {
        // #116: w185 profiles went soft in the 112*k heads on a 4K set (224 wide shown).
        JSONObject details = new JSONObject("{\"id\":1,\"title\":\"X\",\"poster_path\":\"/abc.jpg\","
                + "\"credits\":{\"cast\":[{\"name\":\"Ada Lovelace\",\"profile_path\":\"/ada.jpg\",\"id\":7}]}}");
        Services.Metadata m = Tmdb.parse(details, Iptv.MOVIE);
        assertEquals("https://image.tmdb.org/t/p/h632/ada.jpg", m.people.get(0).photo);
        // and sharpen never downgrades it back down for a smaller card
        assertEquals(m.people.get(0).photo, Artwork.sharpen(m.people.get(0).photo, 300));
        String tmdb = source("Tmdb.java");
        assertFalse(tmdb.contains("\"w185\""));
        assertTrue(source("HomeView.java").contains("Math.round(140 * k)"));   // heads decode at their rendered width
    }

    @Test public void largeSurfacesAskAtTheirOwnSize() throws Exception {
        // ChannelLoading's logo box is a third of the screen wide (was a fixed 300 decode).
        String loading = source("ChannelLoading.java");
        assertTrue(loading.contains("getWidth() / 3"));
        assertTrue(loading.contains("Artwork.sharpen(address, w)"));
        // The title page's live loading card (was poster() at a fixed 360).
        assertTrue(source("TitleActivity.java").contains("t.posterSharp(logoNeed)"));
        // The Live TV preview pane and its logo card (URLs were never sharpened).
        String art = source("ChannelArt.java");
        assertTrue(art.contains("Artwork.sharpen(channel.backdropLarge()"));
        assertTrue(art.contains("Artwork.sharpen(channel.poster()"));
        assertTrue(art.contains("gradientWidth/54f"));   // the card corner scales with the pane
        // Home's see-all strip cards sharpen like posterCard (were decoded from the stored thumbnail size).
        String home = source("HomeView.java");
        assertTrue(home.contains("Artwork.sharpen(img, need)"));
        assertTrue(home.contains("Artwork.sharpen(ct.image, need)"));
        // The pause screensaver prefetches at its load decode (1920), and its logo at its 120dp box.
        String saver = source("PauseSaverView.java");
        assertTrue(saver.contains("ImageCache.get(next, null, null, 1920)"));
        assertFalse(saver.contains("ImageCache.prefetch(next)"));
        assertTrue(saver.contains("int want = dp(120)"));
        // The live player's logo box (78dp) decoded at its own width too.
        assertTrue(source("LiveControls.java").contains("int want = dp(78)"));
    }

    // ---- focus and accents: one gold language -----------------------------------

    @Test public void titlePageFocusIsTheGoldDoubleFrame() throws Exception {
        String title = source("TitleActivity.java");
        assertTrue(title.contains("focusFrame(c, r, 14*k)"));
        assertTrue(title.contains("focusFrame(c, r, 16*k)"));
        assertTrue(title.contains("NoirKit.GOLD"));
        assertFalse(title.contains("0xffc6aaff"));      // cast plate
        assertFalse(title.contains("0xFF333337"));      // neutral-gray placeholders
        assertFalse(title.contains("setColor(on ? Color.WHITE"));   // white-fill focus inversion
        assertFalse(title.contains("0xFF4A4458"));      // purple-gray chosen tab
    }

    @Test public void searchAndOpeningAccentsAreGoldNotViolet() throws Exception {
        String opening = source("VodOpening.java");
        assertFalse(opening.contains("0xffcfb7ff"));
        assertFalse(opening.contains("0xffe5e1eb"));
        assertTrue(opening.contains("NoirKit.GOLD"));
    }

    @Test public void everyDialogWearsTheSharedClothes() throws Exception {
        String access = source("Access.java");
        assertTrue(access.contains("styleDialog(a, d)"));
        assertTrue(access.contains("DoubleFrameDrawable(density, 12)"));
        assertTrue(access.contains("R.color.vod_action_ink"));
        assertTrue(access.contains("NoirKit.PANEL"));
        assertTrue(access.contains("NoirKit.LINE"));
        // Callers that replace the OnShow listener chain the styling first.
        for (String f : new String[]{"TextBox.java", "DiscoverActivity.java", "LiveTvActivity.java", "MainActivity.java"})
            assertTrue(f, source(f).contains("Access.styleDialog("));
        // A disabled pill's ink dims instead of falling through to full ivory.
        assertTrue(res("color/vod_action_ink.xml").contains("android:state_enabled=\"false\""));
    }

    // ---- text: clocks and captions ----------------------------------------------

    @Test public void screensaverClockSaysAmAndPm() {
        Calendar afternoon = Calendar.getInstance(Locale.US);
        afternoon.set(2026, 0, 1, 15, 4, 0);
        assertEquals("3:04 pm", TvTownDream.clockText(afternoon.getTime(), Locale.US));
        Calendar morning = Calendar.getInstance(Locale.US);
        morning.set(2026, 0, 1, 3, 4, 0);
        assertEquals("3:04 am", TvTownDream.clockText(morning.getTime(), Locale.US));
    }

    @Test public void dreamClockHasAScrimAndLiveDateFollowsLang() throws Exception {
        String dream = source("TvTownDream.java");
        assertTrue(dream.contains("clockText(new Date(), Lang.dates())"));   // #120: app locale, both halves
        assertTrue(dream.contains("blockPaint"));   // the scrim plate behind the small clock
        String live = source("LiveTvActivity.java");
        assertTrue(live.contains("Lang.datePattern(), Lang.dates()"));
        assertFalse(live.contains("\"MMMM d, yyyy\""));
    }

    @Test public void coverflowTagIsReadable() throws Exception {
        String home = source("HomeView.java");
        assertTrue(home.contains("nk.inter(13, 800"));   // was 11, the smallest live text in the app
        assertFalse(home.contains("nk.inter(11,"));
    }

    // ---- motion: no allocation in the hot draw paths ------------------------------

    @Test public void heroRectFillsTheCallersArray() {
        float[] out = new float[4];
        float[] got = ArtStage.heroRect(1920, 1080, out);
        assertTrue(got == out);
        float[] want = ArtStage.heroRect(1920, 1080);
        for (int i = 0; i < 4; i++) assertEquals(want[i], got[i], 0.001f);
    }

    @Test public void hotDrawPathsReuseTheirRects() throws Exception {
        assertFalse(source("DoubleFrameDrawable.java").contains("new RectF(getBounds())"));
        assertFalse(source("ArtStage.java").contains("new RectF(s.left + hr[0]"));
        assertFalse(source("ToggleSwitch.java").contains("new RectF(inset"));
        assertTrue(source("Frost.java").contains("liftRect"));
    }
}
