package com.nareshjagriya.tvtown;

import android.app.Activity;
import android.content.*;
import android.os.Handler;
import android.os.Looper;
import android.widget.Toast;
import org.json.*;
import java.util.*;

/** Subscriptions survive chart rotation and are rechecked against the account's local index. */
@androidx.media3.common.util.UnstableApi
final class AvailabilityList {
    private static SharedPreferences prefs(Context c,String scope){return c.getSharedPreferences("chart_alerts_"+scope,0);}
    static boolean saved(Context c,String scope,Catalog.Title t){return prefs(c,scope).contains(t.key());}
    static void toggle(Context c,String scope,Catalog.Title t) {
        IptvAccount active = IptvAccount.get(c);
        if (active == null || !active.scope.equals(scope) || !Access.permitted(c, "launcher","list",t.type)) return;
        SharedPreferences p = prefs(c,scope);
        if (p.contains(t.key())) { p.edit().remove(t.key()).apply(); return; }
        p.edit().putString(t.key(), subscription(t)).apply();
        if (c instanceof Activity) askForNotifications((Activity)c);
        check(c);
    }

    private static String subscription(Catalog.Title t) {
        try {
            return new JSONObject().put("kind",t.type).put("year",t.year)
                    .put("name",t.title).put("tmdb",t.tmdbId).toString();
        } catch (JSONException impossible) { throw new IllegalStateException(impossible); }
    }

    private static void askForNotifications(Activity a) {
        if (android.os.Build.VERSION.SDK_INT >= 33 &&
                a.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED)
            a.requestPermissions(new String[]{android.Manifest.permission.POST_NOTIFICATIONS},8612);
    }

    static void followMissing(GuardActivity a, IptvAccount account) {
        worker.execute(() -> {
            long revision = Access.version(a);
            List<Catalog.Title> missing = new ArrayList<>();
            try {
                Iptv db = Iptv.get(a);
                if (db.account != account) return;
                for (String kind : new String[]{Iptv.MOVIE,Iptv.SERIES}) {
                    if (!Access.permitted(a, "launcher","list",kind)) continue;
                    for (Catalog.Title t : Services.chartWithAvailability(db,kind)) {
                        if (t.availability == Catalog.Availability.NO_MATCH) missing.add(t);
                    }
                }
                if (Access.permitted(a, "launcher","list",Iptv.SERIES)) {
                    try {
                        for (Catalog.Title t : Services.airingToday(db, java.time.ZonedDateTime.now()))
                            if (t.availability == Catalog.Availability.NO_MATCH) missing.add(t);
                    } catch (java.io.IOException ignored) { /* Trending charts may still be available. */ }
                }
            } catch (java.io.IOException unavailable) { return; }
            a.runOnUiThread(() -> {
                if (!a.inFront() || a.isFinishing() || IptvAccount.get(a) != account || revision != Access.version(a) ||
                        !Access.permitted(a,"launcher","list")) return;
                SharedPreferences p = prefs(a,account.scope);
                SharedPreferences.Editor editor = p.edit();
                int movies = 0, series = 0;
                Set<String> seen = new HashSet<>();
                for (Catalog.Title t : missing) {
                    if (!seen.add(t.key()) || p.contains(t.key()) || !Access.permitted(a,t.type)) continue;
                    editor.putString(t.key(),subscription(t));
                    if (t.isSeries()) series++; else movies++;
                }
                editor.apply();
                Toast.makeText(a, movies + series == 0 ? "No new confirmed missing titles to follow." :
                        "Following " + movies + " movies and " + series + " series.", Toast.LENGTH_LONG).show();
                if (movies + series > 0) { askForNotifications(a); check(a); }
            });
        });
    }
    static boolean filtered(Context c,String scope){return prefs(c,scope).getBoolean("filter",false);}
    static void filter(Context c,String scope){prefs(c,scope).edit().putBoolean("filter",!filtered(c,scope)).apply();}
    private static final java.util.concurrent.ExecutorService worker=Work.pool(1);
    static void check(Context c) {
        checkReminders(c);   // Remind me rides the same manual-Refresh/open check (#42)
        IptvAccount account=IptvAccount.get(c);if(account==null || prefs(c,account.scope).getAll().isEmpty())return;
        Context app=c.getApplicationContext();
        worker.execute(()->{
            try {
                Iptv db=Iptv.get(app);if(db.account!=account)return;
                SharedPreferences p=prefs(app,account.scope);
                for(Map.Entry<String,?> entry:p.getAll().entrySet()) {
                    if(!(entry.getValue() instanceof String))continue;
                    try {
                    JSONObject o=new JSONObject((String)entry.getValue());
                    String kind=o.getString("kind"),name=o.getString("name");
                    if(!Access.permitted(app,"launcher","list",kind))continue;
                    Services.Metadata m=new Services.Metadata(kind,o.optInt("tmdb"),name,name,o.optInt("year"));
                    String visible = db.visible(kind);
                    Catalog.Title t = db.matchIndexed(m, visible);
                    if (t == null && !visible.isEmpty() && db.matchIndexed(m, "") != null) continue;
                    if (o.optBoolean("arrived") && t == null && db.indexed(kind)) {
                        new Handler(Looper.getMainLooper()).post(() -> {
                            if (IptvAccount.get(app) != account || !entry.getValue().equals(p.getString(entry.getKey(),""))) return;
                            o.remove("arrived"); o.remove("local");
                            p.edit().putString(entry.getKey(),o.toString()).apply();
                        });
                    }
                    if(t==null || !Access.permitted(app,Access.content(t.iptvScope,t.type,t.id,t.iptvGroup)))continue;
                    new Handler(Looper.getMainLooper()).post(()->{
                        if(IptvAccount.get(app)!=account || !Access.permitted(app,"list") || !Access.permitted(app,Access.content(t.iptvScope,t.type,t.id,t.iptvGroup))
                                || !entry.getValue().equals(p.getString(entry.getKey(),"")))return;
                        boolean firstArrival = !o.optBoolean("arrived");
                        if (!firstArrival && o.optInt("local") == t.id) return;
                        try{p.edit().putString(entry.getKey(),o.put("arrived",true).put("local",t.id).toString()).apply();}
                        catch(JSONException ignored){return;}
                        if (firstArrival) notifyArrival(app,account.scope,t);
                    });
                    } catch (JSONException ignored) { }   // #153: one damaged entry skips, never aborts every later check
                }
            }catch(Exception ignored){}
        });
    }
    /**
     * Remind me checks (#42): rides {@link #check} — manual Refresh and app open,
     * stored data only, no background polling. Each transition (release date
     * reached, title landed in the library) notifies exactly once.
     */
    static void checkReminders(Context c) {
        IptvAccount account = IptvAccount.get(c);
        if (account == null || Reminders.all(c, account.scope).isEmpty()) return;
        Context app = c.getApplicationContext();
        worker.execute(() -> {
            try {
                Iptv db = Iptv.get(app);
                if (db.account != account) return;
                long now = System.currentTimeMillis();
                java.util.Map<String, List<Services.Metadata>> charts = new java.util.HashMap<>();
                for (Reminders.Entry e : Reminders.all(app, account.scope)) {
                    if (!Access.permitted(app, "launcher", "list", e.kind)) continue;
                    Services.Metadata m = new Services.Metadata(e.kind, e.tmdbId, e.name, e.name, e.year);
                    m.releaseMs = e.releaseMs;
                    Catalog.Title local = db.matchIndexed(m, db.visible(e.kind));
                    // #128 (#124(6)): a later stored TMDB move retimes an unannounced reminder
                    // (stored chart only, never a fetch); #128 (#124(1)): it fires at TV-local
                    // midnight of its date, the stored UTC date itself unchanged for display.
                    List<Services.Metadata> chart = charts.get(e.kind);
                    if (chart == null && !charts.containsKey(e.kind)) {
                        chart = ShelfSnapshot.chartMetadata(db, "availability-" + e.kind);
                        charts.put(e.kind, chart);
                    }
                    long retimed = Reminders.retimedReleaseMs(e.releaseMs, e.releasedNotified,
                            Reminders.storedReleaseMs(e.kind, e.tmdbId, e.name, e.year,
                                    local == null ? 0 : local.releaseMs, chart));
                    if (retimed != e.releaseMs) {
                        e.releaseMs = retimed;
                        Reminders.save(app, account.scope, e);
                    }
                    boolean releaseDue = Reminders.releaseDue(Reminders.firingMs(e.releaseMs), e.releasedNotified, now);
                    boolean arrived = local != null && !e.arrivedNotified
                            && Access.permitted(app, Access.content(local.iptvScope, local.type, local.id, local.iptvGroup))
                            && !(GuestMode.enabled(app) && !GuestMode.allows(app, local.iptvScope, local.type, local.iptvGroup, local.id));
                    if (!releaseDue && !arrived) continue;
                    if (releaseDue) Reminders.markReleased(e);
                    if (arrived) Reminders.markArrived(e, local.id);
                    Reminders.save(app, account.scope, e);
                    final Catalog.Title hit = arrived ? local : null;
                    final String name = e.name;
                    final boolean releasedNow = releaseDue;
                    new Handler(Looper.getMainLooper()).post(() -> {
                        if (IptvAccount.get(app) != account) return;
                        if (GuestMode.enabled(app) && hit != null
                                && !GuestMode.allows(app, hit.iptvScope, hit.type, hit.iptvGroup, hit.id)) return;
                        notifyReminder(app, account.scope, e.kind, name, releasedNow, hit);
                    });
                }
            } catch (Exception ignored) { }
        });
    }

    /**
     * The notification id one reminder posts under (#127, #124(7)): kind and name together, so a
     * same-name movie and series reminder in one scope no longer overwrite each other's notification
     * (the stored entries were always separate; only the shade entry collided). Scope rides the
     * notification tag, as before. Pure; nulls read as "".
     */
    static int reminderNotificationId(String kind, String name) {
        return stableId("reminder:" + (kind == null ? "" : kind) + ":" + (name == null ? "" : name));
    }

    /**
     * A notification/request id from the text's SHA-1 (#150), not its 32-bit
     * String.hashCode: two texts differing only where "Aa"/"BB" hashes alike
     * ("Aa title" / "BB title") shared one id and overwrote each other's shade
     * entry, as two sources shared one relay key before #149. The first eight
     * hex digits of the digest are the id; the same text keeps its id, so a
     * re-posted reminder still replaces its own entry. Pure.
     */
    static int stableId(String s) {
        String hex = Net.sha1(s == null ? "" : s);
        try {
            return (int) Long.parseLong(hex.substring(0, 8), 16);
        } catch (RuntimeException unreadable) {
            return (s == null ? "" : s).hashCode();   // sha1's hashCode fallback is itself short/negative hex, unreachable where SHA-1 exists
        }
    }

    private static void notifyReminder(Context c, String scope, String kind, String name, boolean released, Catalog.Title local) {
        String text = local != null ? name + " is now in your IPTV library"
                : released ? name + " has been released" : name;
        boolean masked = Access.hasPin(c) || GuestMode.enabled(c);   // #124: Guest mode masks the name even with no PIN left set; a release-only firing has no local title for the guest check above to refuse
        android.app.NotificationManager manager = c.getSystemService(android.app.NotificationManager.class);
        if (manager == null || !manager.areNotificationsEnabled()) {
            Toast.makeText(c, masked ? "A reminder is due." : text, Toast.LENGTH_LONG).show();
            return;
        }
        String channel = "iptv_arrivals";
        manager.createNotificationChannel(new android.app.NotificationChannel(channel, "IPTV availability", android.app.NotificationManager.IMPORTANCE_DEFAULT));
        android.content.Intent open = new android.content.Intent(c, DiscoverActivity.class).putExtra("showAlerts", scope);
        android.app.PendingIntent whenTapped = android.app.PendingIntent.getActivity(c, stableId(scope) + reminderNotificationId(kind, name), open,
                android.app.PendingIntent.FLAG_IMMUTABLE | android.app.PendingIntent.FLAG_UPDATE_CURRENT);
        android.app.Notification notice = new android.app.Notification.Builder(c, channel)
                .setSmallIcon(android.R.drawable.stat_notify_more).setContentTitle("Reminder due")
                .setContentText(masked ? "A reminder is due." : text)
                .setVisibility(android.app.Notification.VISIBILITY_PRIVATE).setContentIntent(whenTapped).setAutoCancel(true).build();
        try { manager.notify(scope, reminderNotificationId(kind, name), notice); }
        catch (SecurityException denied) { Toast.makeText(c, "A reminder is due.", Toast.LENGTH_LONG).show(); }
    }

    /** Arrived reminders as local titles, for the Home fresh shelf indication (#42). */
    static List<Catalog.Title> dueReminderTitles(Context c, Iptv db) {
        List<Catalog.Title> out = new ArrayList<>();
        if (GuestMode.enabled(c)) return out;
        long now = System.currentTimeMillis();
        for (Reminders.Entry e : Reminders.all(c, db.account.scope)) {
            if (!Access.permitted(c, "launcher", "list", e.kind)) continue;
            Services.Metadata m = new Services.Metadata(e.kind, e.tmdbId, e.name, e.name, e.year);
            Catalog.Title local = db.matchIndexed(m, db.visible(e.kind));
            if (local == null) continue;
            if (!e.due(now)) continue;   // #124: only a still-unannounced transition leads the shelf; the old test's trailing "local != null" was always true here, so every reminded in-library title led it forever
            if (!Access.permitted(c, Access.content(local.iptvScope, local.type, local.id, local.iptvGroup))) continue;
            out.add(local);
        }
        return out;
    }

    private static void notifyArrival(Context c,String scope,Catalog.Title title){
        android.app.NotificationManager manager=c.getSystemService(android.app.NotificationManager.class);
        if(manager==null || !manager.areNotificationsEnabled()){
            Toast.makeText(c,Access.hasPin(c) ? "A followed title is available." : title.title+" is now in your IPTV library",Toast.LENGTH_LONG).show();return;
        }
        String channel="iptv_arrivals";
        manager.createNotificationChannel(new android.app.NotificationChannel(channel,"IPTV availability",android.app.NotificationManager.IMPORTANCE_DEFAULT));
        android.content.Intent open=new android.content.Intent(c,DiscoverActivity.class).putExtra("showAlerts",scope);
        android.app.PendingIntent whenTapped=android.app.PendingIntent.getActivity(c,stableId(scope),open,
                android.app.PendingIntent.FLAG_IMMUTABLE|android.app.PendingIntent.FLAG_UPDATE_CURRENT);
        android.app.Notification notice=new android.app.Notification.Builder(c,channel)
                .setSmallIcon(android.R.drawable.stat_notify_more).setContentTitle("Now in your IPTV library")
                .setContentText(Access.hasPin(c)?"A followed title is available.":title.title)
                .setVisibility(android.app.Notification.VISIBILITY_PRIVATE).setContentIntent(whenTapped).setAutoCancel(true).build();
        try{manager.notify(scope,stableId(title.key()),notice);}
        catch(SecurityException denied){Toast.makeText(c,"A followed title is available.",Toast.LENGTH_LONG).show();}
    }
    private static Services.Metadata metadata(JSONObject row) {
        String name = row.optString("name");
        return new Services.Metadata(row.optString("kind"), row.optInt("tmdb"), name, name, row.optInt("year"));
    }

    static void show(Activity a, Iptv db) {
        SharedPreferences prefs = prefs(a, db.account.scope);
        long revision = Access.version(a);
        worker.execute(() -> {
            List<String> labels = new ArrayList<>(), keys = new ArrayList<>();
            List<JSONObject> rows = new ArrayList<>();
            for (Map.Entry<String,?> entry : prefs.getAll().entrySet()) {
                if (!(entry.getValue() instanceof String)) continue;
                try {
                    JSONObject row = new JSONObject((String)entry.getValue());
                    Services.Metadata m = metadata(row);
                    if (!Access.permitted(a,"launcher","list",m.kind)) continue;
                    String visible = db.visible(m.kind);
                    Catalog.Title local = db.matchIndexed(m, visible);
                    if (local == null && !visible.isEmpty() && db.matchIndexed(m,"") != null) continue;
                    if (local != null && !Access.permitted(a,Access.content(local.iptvScope,local.type,local.id,local.iptvGroup))) continue;
                    if (GuestMode.enabled(a) && (local == null || !GuestMode.allows(a,local.iptvScope,local.type,local.iptvGroup,local.id))) continue;   // #153: a waiting followed title's name is locked content in Guest mode, as #124 ruled for reminders below
                    labels.add((local == null ? "Waiting · " : "Available · ") + m.name);
                    row.put("arrived", local != null);
                    keys.add(entry.getKey());
                    rows.add(row);
                } catch (JSONException invalidEntry) { /* Other followed titles can still be shown. */ }
            }
            // Remind me rows (#42): released / arrived / waiting-for-date, same dialog.
            long now = System.currentTimeMillis();
            for (Reminders.Entry e : Reminders.all(a, db.account.scope)) {
                if (!Access.permitted(a,"launcher","list",e.kind)) continue;
                Services.Metadata m = new Services.Metadata(e.kind, e.tmdbId, e.name, e.name, e.year);
                String visible = db.visible(e.kind);
                Catalog.Title local = db.matchIndexed(m, visible);
                if (local != null && !Access.permitted(a,Access.content(local.iptvScope,local.type,local.id,local.iptvGroup))) continue;
                if (GuestMode.enabled(a) && (local == null || !GuestMode.allows(a,local.iptvScope,local.type,local.iptvGroup,local.id))) continue;   // #124: in Guest mode a waiting reminder's name is locked content too, not only an arrived title's
                boolean released = e.released(now);
                String label = local != null ? "Reminder · Available · " + e.name
                        : released ? "Reminder · Released · " + e.name
                        : "Reminder · Waiting" + (e.releaseMs > 0 ? " for " + Services.dateText(e.releaseMs) : "") + " · " + e.name;
                try {
                    JSONObject row = new JSONObject().put("name",e.name).put("kind",e.kind)
                            .put("arrived",local != null).put("reminder",e.key);
                    labels.add(label);
                    keys.add(e.key);
                    rows.add(row);
                } catch (JSONException impossible) { }
            }
            a.runOnUiThread(() -> {
                if (a.isFinishing() || a.isDestroyed() || a instanceof GuardActivity && !((GuardActivity)a).inFront() ||
                        IptvAccount.get(a) != db.account || revision != Access.version(a) || !Access.permitted(a,"launcher","list")) return;
                int available = 0;
                for (JSONObject row : rows) if (row.optBoolean("arrived")) available++;
                android.app.AlertDialog.Builder dialog = Access.dialog(a).setTitle(labels.isEmpty() ? "Notify me"
                        : "Notify me · " + available + " available · " + (labels.size()-available) + " waiting");
                if (labels.isEmpty()) dialog.setMessage("Choose Notify me on a chart title to follow it.");
                else dialog.setItems(labels.toArray(new String[0]), (unused, i) -> {
                    JSONObject row = rows.get(i);
                    if (IptvAccount.get(a) != db.account || !Access.permitted(a,"launcher","list",row.optString("kind"))) return;
                    final String reminderKey = row.optString("reminder");
                    android.app.AlertDialog.Builder item = Access.dialog(a).setTitle(row.optString("name"))
                            // #131: Back steps back to the Notify-me list, and Remove
                            // reopens it showing the new truth — both used to leave the flow.
                            .setNegativeButton("Back",(d,b) -> show(a, db))
                            .setOnCancelListener(dlg -> show(a, db))
                            .setNeutralButton("Remove",(d,b) -> {
                                if (!reminderKey.isEmpty()) Reminders.remove(a, db.account.scope, reminderKey);
                                else prefs.edit().remove(keys.get(i)).apply();
                                show(a, db);
                            });
                    if (row.optBoolean("arrived")) item.setPositiveButton("Open title",(d,b) -> {
                        Services.Metadata m = metadata(row);
                        Catalog.Title t = db.matchIndexed(m, db.visible(m.kind));
                        if (t != null && IptvAccount.get(a) == db.account) TitleActivity.open(a,t);
                    });
                    item.show();
                });
                dialog.setNegativeButton("Close",null).show();
            });
        });
    }
}
