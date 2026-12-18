package com.nareshjagriya.tvtown;

import android.content.Context;
import android.content.SharedPreferences;

import java.io.UnsupportedEncodingException;
import java.net.URLDecoder;
import java.net.URLEncoder;

/**
 * Where the viewer last was, kept on disk so leaving the app and coming back is a
 * resume, not a restart (#109). The catalog itself was already persisted (the
 * per-account SQLite index, served as-is until a manual Refresh — see
 * {@link RefreshCore}); what died with the process was only this: the last browse
 * screen, Home's row and selections, and Discover's section/focus (whose queue
 * already had a bundle form, {@link PositionMemory}, that a Back-finish discards).
 *
 * <p>Scope and rules:
 * <ul>
 *   <li>Only browse screens are resume targets (Home, Discover, Live TV). The title
 *       page is a transient detail over one of them and the player is never
 *       relaunched or kept alive on return — playback progress is persisted
 *       separately and resumes through the usual Continue flow, on a tap.</li>
 *   <li>Access grants are never stored here (they stay RAM-only in {@link Access}):
 *       restoring a place can only land where the re-entry gate already passed, and
 *       a locked Home row falls back to the app bar instead of being shown (#109:
 *       resuming must never bypass a lock).</li>
 *   <li>Everything is scoped to the active account: another account's place is
 *       never restored into this one.</li>
 *   <li>Nothing here fetches. The saved place only indexes into data the launch
 *       already loaded from the stored catalog; stale data is shown at once and
 *       replaced only by the manual Refresh ({@link ManualRefresh}).</li>
 * </ul>
 *
 * <p>The encode/decode and the two decisions are pure (no Android), so the
 * round-trip and the fail-closed fallbacks are unit-testable; the SharedPreferences
 * shell below is the only Android part.
 */
final class ResumeNav {
    private ResumeNav() { }

    static final String SCREEN_HOME = "home";
    static final String SCREEN_DISCOVER = "discover";
    static final String SCREEN_LIVE = "live";

    /** Home's focus place: the row showing, and where focus sits in it. */
    static final class Home {
        String row = "APPS";
        int topSel = 5;          // Discover tab, as Home starts today
        int actSel, randSel, freshPos, contAt, listAtW, smartPage, smartAt, carouselPos;
    }

    /** One saved place: the browse screen, its account scope, and Home's focus. */
    static final class Saved {
        String screen = SCREEN_HOME;
        String scope = "";
        final Home home = new Home();
    }

    // ---- encode / decode (one record per line, tab-separated, like PositionMemory) ----

    static String encode(Saved s) {
        if (s == null) s = new Saved();
        Home h = s.home;
        StringBuilder out = new StringBuilder();
        out.append("S\t").append(enc(screenOrHome(s.screen))).append('\t')
                .append(enc(s.scope == null ? "" : s.scope)).append('\n');
        out.append("H\t").append(enc(h.row == null ? "" : h.row))
                .append('\t').append(Math.max(0, h.topSel))
                .append('\t').append(Math.max(0, h.actSel))
                .append('\t').append(Math.max(0, h.randSel))
                .append('\t').append(Math.max(0, h.freshPos))
                .append('\t').append(Math.max(0, h.contAt))
                .append('\t').append(Math.max(0, h.listAtW))
                .append('\t').append(Math.max(0, h.smartPage))
                .append('\t').append(Math.max(0, h.smartAt))
                .append('\t').append(Math.max(0, h.carouselPos))
                .append('\n');
        return out.toString();
    }

    /** A saved place read back; anything unreadable comes back as a fresh Home place. */
    static Saved decode(String text) {
        Saved s = new Saved();
        if (text == null) return s;
        try {
            for (String line : text.split("\n")) {
                String[] f = line.split("\t", -1);
                if (f.length == 3 && f[0].equals("S")) {
                    s.screen = screenOrHome(dec(f[1]));
                    s.scope = dec(f[2]);
                } else if (f.length == 11 && f[0].equals("H")) {
                    Home h = s.home;
                    String row = dec(f[1]);
                    h.row = row.isEmpty() ? "APPS" : row;
                    h.topSel = nonNeg(f[2], 5);
                    h.actSel = nonNeg(f[3], 0);
                    h.randSel = nonNeg(f[4], 0);
                    h.freshPos = nonNeg(f[5], 0);
                    h.contAt = nonNeg(f[6], 0);
                    h.listAtW = nonNeg(f[7], 0);
                    h.smartPage = nonNeg(f[8], 0);
                    h.smartAt = nonNeg(f[9], 0);
                    h.carouselPos = nonNeg(f[10], 0);
                }
            }
        } catch (Exception ignored) {
            return new Saved();
        }
        return s;
    }

    private static String screenOrHome(String screen) {
        return SCREEN_DISCOVER.equals(screen) || SCREEN_LIVE.equals(screen) ? screen : SCREEN_HOME;
    }

    private static int nonNeg(String v, int fallback) {
        try {
            return Math.max(0, Integer.parseInt(v));
        } catch (Exception ignored) {
            return fallback;
        }
    }

    private static String enc(String s) {
        try {
            return URLEncoder.encode(s, "UTF-8");
        } catch (UnsupportedEncodingException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String dec(String s) {
        try {
            return URLDecoder.decode(s, "UTF-8");
        } catch (Exception ignored) {
            return s;
        }
    }

    // ---- the decisions (pure) ---------------------------------------------------

    /**
     * Which browse screen a cold launch resumes into. {@code SCREEN_HOME} means
     * "stay on Home". An explicit Home-key arrival (the helper's Home press), a
     * missing account, or a place saved under another account never forwards —
     * the saved place is only ever honoured for the account that saved it.
     * Voice/Random arrivals are suppressed by the caller (they name their own
     * destination), as an explicit Home press is here.
     */
    static String decideScreen(String savedScreen, String savedScope, String activeScope,
                               boolean explicitHome) {
        if (explicitHome) return SCREEN_HOME;
        if (activeScope == null || activeScope.isEmpty()) return SCREEN_HOME;
        if (!activeScope.equals(savedScope)) return SCREEN_HOME;
        return screenOrHome(savedScreen);
    }

    /**
     * The route a cold launch lands on, resolved before any functional screen is
     * shown (#109 addendum): the restored browse screen directly — Discover or
     * Live TV when that is where he left off, Home when nothing was saved — with
     * no intermediate screen and no later forward. {@code targetPermitted} is
     * whether the re-entry gate already permits the restored screen's keys right
     * now (grants are RAM-only, so on a cold launch this is the stored lock/hide
     * state): when it blocks the restored screen the route falls back to Home,
     * whose own gate then shows as it always has, and locked content is never
     * shown or forwarded to. Home itself is unaffected by the flag — its gate
     * is the one that runs on Home.
     */
    static String initialRoute(String savedScreen, String savedScope, String activeScope,
                               boolean explicitHome, boolean targetPermitted) {
        String route = decideScreen(savedScreen, savedScope, activeScope, explicitHome);
        if (!SCREEN_HOME.equals(route) && !targetPermitted) return SCREEN_HOME;
        return route;
    }

    /**
     * Which Home row a restored place may land on. The shelf rows are gated by the
     * same keys {@code HomeView.setRow} gates with: a row the viewer may not open
     * right now (hidden, or locked with no grant — grants never survive a restart)
     * falls back to the app bar rather than being shown locked-open or prompting
     * unasked on launch. Rows computed from the data (NOTHING) and unknown names
     * also fall back; SMART passes through and Home's own guest handling bounces
     * it to the app bar whenever Guest mode is on, exactly as a live navigation to
     * it would.
     */
    static String decideHomeRow(String row, boolean featuredOk, boolean resumeOk, boolean listOk) {
        if (row == null) return "APPS";
        switch (row) {
            case "CONT":
                return resumeOk ? "CONT" : "APPS";
            case "LIST":
                return listOk ? "LIST" : "APPS";
            case "NEW":
            case "ACTIONS":
                return featuredOk ? row : "APPS";
            case "TOP":
            case "APPS":
            case "RANDOM":
            case "SIDE":
            case "SMART":
                return row;
            default:
                return "APPS";
        }
    }

    // ---- the on-disk shell (the only Android part) ------------------------------

    private static final String PREFS = "resume_nav";
    private static final String KEY_NAV = "nav";
    private static final String KEY_DISCOVER_POS = "discover_pos";
    private static final String KEY_DISCOVER_SCOPE = "discover_scope";

    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    private static String activeScope(Context c) {
        try {
            IptvAccount a = IptvAccount.get(c);
            return a == null || a.scope == null ? "" : a.scope;
        } catch (Exception ignored) {
            return "";
        }
    }

    private static Saved read(Context c) {
        try {
            return decode(prefs(c).getString(KEY_NAV, null));
        } catch (Exception ignored) {
            return new Saved();
        }
    }

    private static void write(Context c, Saved s) {
        try {
            prefs(c).edit().putString(KEY_NAV, encode(s)).apply();
        } catch (Exception ignored) {
            // A place that could not be saved only costs the resume, never the launch.
        }
    }

    /** The saved place, or a fresh Home place when nothing was ever saved. */
    static Saved load(Context c) {
        return c == null ? new Saved() : read(c);
    }

    /** Records which browse screen is showing (its Home focus is kept as it was). */
    static void saveScreen(Context c, String screen) {
        if (c == null) return;
        Saved s = read(c);
        s.screen = screenOrHome(screen);
        s.scope = activeScope(c);
        write(c, s);
    }

    /** Records Home as the showing screen together with its focus place. */
    static void saveHome(Context c, Home home) {
        if (c == null) return;
        Saved s = read(c);
        s.screen = SCREEN_HOME;
        s.scope = activeScope(c);
        if (home != null) {
            s.home.row = home.row;
            s.home.topSel = home.topSel;
            s.home.actSel = home.actSel;
            s.home.randSel = home.randSel;
            s.home.freshPos = home.freshPos;
            s.home.contAt = home.contAt;
            s.home.listAtW = home.listAtW;
            s.home.smartPage = home.smartPage;
            s.home.smartAt = home.smartAt;
            s.home.carouselPos = home.carouselPos;
        }
        write(c, s);
    }

    /** Records Discover's section/focus (a {@link PositionMemory} encoding) for its scope. */
    static void saveDiscoverPosition(Context c, String position) {
        if (c == null || position == null) return;
        try {
            prefs(c).edit()
                    .putString(KEY_DISCOVER_POS, position)
                    .putString(KEY_DISCOVER_SCOPE, activeScope(c))
                    .apply();
        } catch (Exception ignored) { }
    }

    /** Discover's saved position when it belongs to the active account, else null. */
    static String loadDiscoverPosition(Context c) {
        if (c == null) return null;
        try {
            String scope = activeScope(c);
            if (scope.isEmpty() || !scope.equals(prefs(c).getString(KEY_DISCOVER_SCOPE, null))) return null;
            return prefs(c).getString(KEY_DISCOVER_POS, null);
        } catch (Exception ignored) {
            return null;
        }
    }
}
