package com.nareshjagriya.tvtown;

import android.content.Context;
import android.content.SharedPreferences;

/**
 * The one manual library refresh (#71): the IPTV catalog and guide are fetched
 * now, episodes are marked stale, and the TMDB/discovery side is cleared with
 * them (chart cache dropped, shelf snapshots rebuilt into staging) — R13 staged
 * per-component reporting, with the previous complete data kept wherever a
 * fetch fails. Discover options ("Refresh data"), the Live TV options, and the
 * Customize Fanous TV Library row ("Refresh library") all call {@link #run}:
 * one implementation, one report. Manual-only (#24): nothing here schedules,
 * polls, or runs on app open; only a user tap on one of those entries calls it.
 *
 * The last outcome is stored (short text plus when it ran) so the Settings row
 * can show it (#66): a stored value re-reads on every draw, and a row with
 * nothing stored shows nothing — never "Not available". Call on a worker thread.
 */
final class ManualRefresh {
    private ManualRefresh() {}

    static final String PREFS = "manual_refresh";
    private static final String KEY_OUTCOME = "outcome";
    private static final String KEY_AT = "at_ms";

    /** Runs the full manual refresh and records its outcome for the Settings row. */
    static RefreshCore.Report run(Context act) {
        RefreshCore.Report report = new RefreshCore.Report();
        Iptv db = null;
        // #134: each step reports into its own component, so a step that throws
        // (a full disk in the guide's generation bump, say) reads as that
        // component's failure instead of vanishing from the report — and can
        // no longer skip the steps after it in silence. Before, one throw
        // after the catalog left the toast and the Settings row reading
        // "Updated" with no Guide or Discovery line at all.
        try {
            db = Iptv.get(act);
            db.forceRefreshAll(report);
            EpisodeStore.markAllStale(act, db.account.scope);
        } catch (Exception error) {
            // #136: a throw after the database was obtained (markAllStale is the
            // plain case: every kind already recorded, then the episode-stale
            // mark fails) must not skip Guide and Discovery in silence either —
            // the same vanishing the #134 per-step catches removed below. Only
            // a failure to obtain the database ends the refresh here; with one
            // in hand the later steps still run and report their own lines,
            // beside whatever catalog outcomes were recorded.
            if (report.all().isEmpty()) report.record(RefreshCore.Component.LIVE,
                    RefreshCore.Status.FAILED, "catalog unavailable");
            if (db == null) {
                recordLast(act, report, System.currentTimeMillis());
                return report;
            }
        } catch (StackOverflowError | OutOfMemoryError burst) {
            // #129: last-resort guard behind the per-kind conversions — a burst
            // still ends as a reported failure, never as a dead refresh thread.
            if (report.all().isEmpty()) report.record(RefreshCore.Component.LIVE,
                    RefreshCore.Status.FAILED, "catalog unavailable");
            if (db == null) {
                recordLast(act, report, System.currentTimeMillis());
                return report;
            }
        }
        try {
            report.record(db.guide.reportOutcome(db, db.guide.refresh(db, true)));
        } catch (Exception guideError) {
            report.record(RefreshCore.Component.GUIDE, RefreshCore.Status.FAILED, "guide unavailable");
        } catch (StackOverflowError | OutOfMemoryError burst) {
            report.record(RefreshCore.Component.GUIDE, RefreshCore.Status.FAILED, "could not be read");
        }
        try {
            report.record(Services.refreshDiscovery(db));
        } catch (Exception discoveryError) {
            report.record(RefreshCore.Component.DISCOVERY, RefreshCore.Status.FAILED, "discovery unavailable");
        } catch (StackOverflowError | OutOfMemoryError burst) {
            report.record(RefreshCore.Component.DISCOVERY, RefreshCore.Status.FAILED, "could not be read");
        }
        recordLast(act, report, System.currentTimeMillis());
        return report;
    }

    // #113: the outcome is this source's, stored under its scope like ShelfSnapshot's
    // generation in the same file — switching sources must never show the other
    // source's last refresh on the Settings row.
    private static String scopedOutcomeKey(Context c) {
        IptvAccount a = c == null ? null : IptvAccount.get(c);
        return a == null || a.scope == null ? null : a.scope + "/" + KEY_OUTCOME;
    }

    private static String scopedAtKey(Context c) {
        IptvAccount a = c == null ? null : IptvAccount.get(c);
        return a == null || a.scope == null ? null : a.scope + "/" + KEY_AT;
    }

    /** Stores the short outcome of a finished refresh. Fail open: never breaks the refresh. */
    static void recordLast(Context c, RefreshCore.Report report, long atMs) {
        if (c == null || report == null) return;
        String outcomeKey = scopedOutcomeKey(c), atKey = scopedAtKey(c);
        if (outcomeKey == null || atKey == null) return;
        try {
            c.getSharedPreferences(PREFS, 0).edit()
                    .putString(outcomeKey, shortOutcome(report))
                    .putLong(atKey, atMs)
                    .apply();
        } catch (RuntimeException ignored) { }
    }

    /** The stored last-refresh outcome for the row's right-hand value, or null when none. */
    static String lastValue(Context c) {
        if (c == null) return null;
        String outcomeKey = scopedOutcomeKey(c), atKey = scopedAtKey(c);
        if (outcomeKey == null || atKey == null) return null;
        try {
            SharedPreferences p = c.getSharedPreferences(PREFS, 0);
            return lastValue(p.getString(outcomeKey, null), p.getLong(atKey, 0));
        } catch (RuntimeException ignored) {
            return null;
        }
    }

    /**
     * Pure row value (#66): the stored short outcome, with its date when one is
     * known, or null (nothing drawn) when nothing is stored. Never reads
     * "Not available".
     */
    static String lastValue(String outcome, long atMs) {
        if (outcome == null || outcome.trim().isEmpty()) return null;
        String date = Services.localDateText(atMs);   // #113: the day the refresh ran, local
        return date.isEmpty() ? outcome.trim() : outcome.trim() + " · " + date;
    }

    /** Pure short form of a report, sized for one settings row: the full detail stays in the toast. */
    static String shortOutcome(RefreshCore.Report report) {
        if (report == null || report.all().isEmpty()) return "Nothing refreshed";
        boolean anyUpdated = false, anyKept = false, anyNotOk = false;
        for (RefreshCore.Outcome o : report.all()) {
            if (o.status == RefreshCore.Status.UPDATED || o.status == RefreshCore.Status.PARTIAL)
                anyUpdated = true;
            if (o.status == RefreshCore.Status.KEPT_PREVIOUS) anyKept = true;
            if (!o.ok()) anyNotOk = true;
        }
        // #133: SKIPPED never fails a report, but one where nothing was even
        // attempted must not read "Updated" on the Settings row.
        if (!anyNotOk) return anyUpdated ? "Updated" : "Nothing refreshed";
        if (anyUpdated) {
            // #196: name what did not update, so the row is actionable —
            // "Partially updated" alone told the viewer nothing to retry.
            StringBuilder lagging = new StringBuilder();
            for (RefreshCore.Outcome o : report.all()) {
                if (o.ok() || o.status == RefreshCore.Status.PARTIAL && o.detail.isEmpty()) continue;
                if (o.status == RefreshCore.Status.UPDATED) continue;
                if (lagging.length() > 0) lagging.append(", ");
                lagging.append(o.component.label);
            }
            return lagging.length() == 0 ? "Partially updated"
                    : "Partially updated — " + lagging + " not fully updated";
        }
        if (anyKept) return "Kept previous";
        return "Failed";
    }
}
