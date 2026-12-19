package com.nareshjagriya.tvtown;

import android.app.*;
import android.content.*;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.view.View;
import android.widget.Button;
import android.widget.ListView;
import android.widget.TextView;
import android.widget.Toast;
import java.util.*;

/** Restrictions are local to this launcher. Only RAM holds grants for the current foreground visit. */
final class Access {
    static final String[][] FEATURES = {{"launcher","Whole launcher"},{"settings","Launcher settings"},{"system","Android settings and stock home"},
        {"account","Xtream account"},{"discover","Discover"},{"search","Search"},{"featured","Featured titles"},{"movie","Movies"},
        {"tv","Series"},{"live","Live TV"},{"guide","Programme guide"},{"resume","Continue watching"},{"list","My Watchlist"},
        {"random","Surprise me"},{"apps","Application launcher"},{"inputs","TV inputs"},{"sports","Sports"},{"control","Control Center"}};
    private static final Set<String> grants = java.util.concurrent.ConcurrentHashMap.newKeySet();
    private static final AccessRevision ramRevision = new AccessRevision();
    private static int started;
    private static final java.util.concurrent.ExecutorService crypto = java.util.concurrent.Executors.newSingleThreadExecutor();
    static SharedPreferences prefs(Context c) { return c.getSharedPreferences("launcher_restrictions",0); }
    /**
     * A lock counts as set when its verifier is usable: the current self-describing format,
     * or the pre-.30 {@code A.} form (upgraded to current in place after the first successful
     * entry, {@link #verify}). A verifier left by the old six-digit PIN is NOT "no lock" (R17):
     * {@link #migrationPending} flags it and every gate forces an explicit new-pattern setup
     * before granting anything, so an upgrade can never silently disarm the parental lock.
     */
    static boolean hasPin(Context c) { return PinSecret.isSet(prefs(c).getString("verifier",null)); }
    /** An old-format verifier is stored: a new arrow pattern must be chosen before any grant. */
    static boolean migrationPending(Context c) { return PinSecret.isLegacy(prefs(c).getString("verifier",null)); }
    /** Either a current pattern or a pending migration means this TV is PIN-protected. */
    static boolean protected_(Context c) { return hasPin(c) || migrationPending(c); }
    static boolean locked(Context c,String id) { return prefs(c).getBoolean("lock/"+id,false); }
    /** Active locks (every {@code lock/} flag set true) for the Parental controls row (#66). Counts only — never a credential. */
    static int lockedCount(Context c) { return countLocks(prefs(c).getAll()); }
    /**
     * Whether locks exist but no pattern guards them, so creating one comes first
     * (#153): a backup carries lock flags but never the verifier, so a restored
     * TV (or a fresh install) held locks with nothing to verify against — and
     * {@code verify} fell through to yes, playing locked titles patternless and
     * opening Parental controls to anyone. Gating fails closed: the pattern is
     * created first, as #118 already forced for Guest-sensitive surfaces. Pure.
     */
    static boolean patternSetupFirst(boolean hasPin, boolean migrationPending, int locks) {
        return !hasPin && !migrationPending && locks > 0;
    }
    static int countLocks(Map<String,?> all) {
        int n = 0;
        if (all != null) for (Map.Entry<String,?> e : all.entrySet())
            if (e.getKey().startsWith("lock/") && Boolean.TRUE.equals(e.getValue())) n++;
        return n;
    }
    static boolean hidden(Context c,String id) { return prefs(c).getBoolean("hide/"+id,false); }
    private static final Map<Activity,List<android.app.Dialog>> dialogs = new WeakHashMap<>();
    // AlertDialog gives a message precedence over the list. Keep instructions in the title panel.
    static TextView listTitle(Activity a, String title, String note) {
        TextView view = new TextView(a);
        int pad = Math.round(20 * a.getResources().getDisplayMetrics().density);
        view.setPadding(pad, pad, pad, pad / 2);
        view.setTextColor(NoirKit.IVORY);
        view.setTextSize(18);
        view.setMaxLines(3);
        view.setEllipsize(android.text.TextUtils.TruncateAt.END);
        view.setText(note == null || note.isEmpty() ? title : title + "\n" + note);
        return view;
    }

    static AlertDialog.Builder dialog(Activity a) {
        return new AlertDialog.Builder(a) {
            @Override public AlertDialog create() {
                AlertDialog d = super.create();
                // #116: every dialog in the one NoirKit look — warm panel, ivory words,
                // the player pills' ink on its buttons and the gold double frame on a
                // focused list row (was the stock Material clothes: gray panel, theme
                // accent, gray list highlight). Applied on show, when the decor exists;
                // a caller that replaces the OnShow listener must call styleDialog first
                // (the four search dialogs do). Fail-open: any miss leaves the stock dialog.
                d.setOnShowListener(x -> styleDialog(a, d));
                List<android.app.Dialog> list = dialogs.computeIfAbsent(a,k -> new ArrayList<>());
                list.removeIf(x -> !x.isShowing()); list.add(d);
                return d;
            }
        };
    }

    /** #116: the shared dialog clothes. Idempotent; null-guarded throughout. */
    static void styleDialog(Activity a, AlertDialog d) {
        try {
            float density = a.getResources().getDisplayMetrics().density;
            if (d.getWindow() != null) {
                GradientDrawable bg = new GradientDrawable();
                bg.setShape(GradientDrawable.RECTANGLE);
                bg.setColor(NoirKit.PANEL);
                bg.setCornerRadius(24 * density);
                bg.setStroke(Math.max(1, Math.round(density)), NoirKit.LINE);
                d.getWindow().setBackgroundDrawable(bg);
            }
            TextView title = d.findViewById(android.R.id.title);
            if (title != null) title.setTextColor(NoirKit.IVORY);
            TextView message = d.findViewById(android.R.id.message);
            if (message != null) message.setTextColor(NoirKit.IVORY_SOFT);
            android.content.res.ColorStateList ink = a.getColorStateList(R.color.vod_action_ink);
            for (int which : new int[]{AlertDialog.BUTTON_POSITIVE, AlertDialog.BUTTON_NEGATIVE, AlertDialog.BUTTON_NEUTRAL}) {
                Button b = d.getButton(which);
                if (b != null) b.setTextColor(ink);
            }
            View list = d.findViewById(android.R.id.list);
            if (list instanceof ListView) {
                ListView lv = (ListView) list;
                lv.setSelector(new DoubleFrameDrawable(density, 12));
                lv.setDivider(new ColorDrawable(NoirKit.LINE));
                lv.setDividerHeight(Math.max(1, Math.round(density)));
            }
        } catch (RuntimeException ignored) { }   // fail open: the stock dialog stands
    }
    static void closeDialogs(Activity a) {
        List<android.app.Dialog> list = dialogs.remove(a);
        if (list != null) for (android.app.Dialog d : list) if (d.isShowing()) d.dismiss();
    }
    /**
     * The restriction version cache keys compare (R15): the persisted lock/hide
     * version combined with the RAM grant revision, so a grant, a forget/relock
     * or a Kids-mode switch invalidates Access-filtered shelves at once.
     */
    static long version(Context c) {
        return AccessRevision.combined(prefs(c).getLong("version",0), ramRevision.value());
    }
    /** The persisted restriction version on its own: the value a restriction write bumps by one (.30, #55). */
    static long persistedVersion(Context c) { return prefs(c).getLong("version",0); }
    static long ramRevision() { return ramRevision.value(); }
    static void bumpRevision() { ramRevision.bump(); }
    static boolean active(Activity a) { return !(a instanceof GuardActivity) || ((GuardActivity)a).inFront(); }
    static void started() { started++; }
    static void stopped(boolean changing) { if (--started<=0 && !changing) forget(); }
    static void forget() { grants.clear(); ramRevision.bump(); }
    static boolean permitted(Context c,String... keys) {
        for (String k : keys) if (hidden(c,k) || locked(c,k) && !grants.contains(k)) return false;
        return true;
    }
    static String group(String scope,String kind,String cat) { return "group/"+scope+"/"+kind+"/"+cat; }
    static String groupName(String scope,String kind,String name) { return LockRules.groupNameKey(scope,kind,name); }
    static String list(String scope,String listId) { return LockRules.listKey(scope,listId); }
    static String title(String scope,String kind,int id) { return "title/"+scope+"/"+kind+"/"+id; }
    static String[] content(String scope,String kind,int id,String cat) {
        return new String[]{"launcher",kind,group(scope,kind,cat),title(scope,kind,id)};
    }

    // ---- category and list locks (.30, #56) ---------------------------------------------------
    // A whole category locks by its cleaned name (survives a refresh that renumbers provider
    // groups); locks older builds wrote under the catalog id keep gating alongside it. A user
    // list (watchlist, My Channels) locks by list key. Effective lock = item OR category OR
    // containing list; the scopes unlock independently. The playback gate below is the only
    // place these decide playback — shelf filtering (permitted/content) is unchanged.

    /** True when the category is locked under either its cleaned name or its legacy catalog-id key. */
    static boolean categoryLocked(Context c,String scope,String kind,String catId,String catName) {
        if (locked(c,group(scope,kind,catId))) return true;
        return catName != null && !catName.isEmpty() && locked(c,groupName(scope,kind,catName));
    }
    /** True when the category is hidden under either key (the by-name hide rides Iptv.visible()). */
    static boolean categoryHidden(Context c,String scope,String kind,String catId,String catName) {
        if (hidden(c,group(scope,kind,catId))) return true;
        return catName != null && !catName.isEmpty() && hidden(c,groupName(scope,kind,catName));
    }
    /** The cleaned-name source for one category id, read straight from the local groups table (never a sync). */
    private static String categoryNameOf(Context c,String scope,String kind,String catId) {
        try {
            IptvAccount active = IptvAccount.get(c);
            if (active == null || !active.scope.equals(scope)) return "";
            return Iptv.get(c).groupNameOf(kind,catId);
        } catch (Exception ignored) { return ""; }
    }
    /** The locked-list keys containing this one target (the parent series for an episode). */
    private static List<String> lockedListKeys(Context c,String scope,String kind,int id) {
        List<String> out = new ArrayList<>();
        String watch = list(scope,LockRules.WATCHLIST);
        if (locked(c,watch)) {
            try {
                Library.Entry e = Library.get(c,"iptv:"+scope+":"+kind+":"+id);
                if (e != null && e.status == Library.WANT) out.add(watch);
                else if (e == null && Library.recordDamaged(c,"iptv:"+scope+":"+kind+":"+id)) out.add(watch);   // #153: a destroyed membership record gates closed, never open
            } catch (Exception ignored) { }
        }
        if (Iptv.LIVE.equals(kind)) {
            String mine = list(scope,LockRules.MYCHANNELS);
            if (locked(c,mine)) {
                try {
                    Catalog.Title t = Iptv.get(c).cachedTitle(Iptv.LIVE,id);
                    if (t != null && ChannelOrder.pinned(c,scope,t)) out.add(mine);
                    else if (t != null && ChannelOrder.pinsDamaged(c,scope)) out.add(mine);   // #153: a destroyed pins store gates closed, never open
                } catch (Exception ignored) { }
            }
        }
        return out;
    }
    /**
     * Every key whose lock gates this target: the content keys, the by-name category key,
     * its locked lists, its episode key. Package-visible (#115): the GuardActivity entry
     * gates (TitleActivity, IptvPlayback) ask for exactly these keys, so a by-name category
     * lock/hide or a containing-list lock prompts (or hides) on the title/player path too,
     * not only through gatePlayback.
     */
    static List<String> gateKeys(Context c,String scope,String kind,int id,String cat,int episodeId) {
        List<String> keys = new ArrayList<>(Arrays.asList(content(scope,kind,id,cat)));
        String name = categoryNameOf(c,scope,kind,cat);
        if (!name.isEmpty()) keys.add(groupName(scope,kind,name));
        keys.addAll(lockedListKeys(c,scope,kind,id));
        if (episodeId > 0) keys.add(title(scope,"episode",episodeId));
        return keys;
    }
    /**
     * The same effective-lock question for a target known only by its keys (a resume record, a
     * watchlist entry): item lock, category lock under either encoding — the by-name key
     * resolved from the local groups table when no name rides along — or a containing locked
     * list. Home's card marks read through here; the gate itself stays in playbackDecision.
     */
    static boolean effectivelyLocked(Context c,String scope,String kind,int id,String cat,String catName) {
        if (scope == null || kind == null) return false;
        String stamp = lockMemoStamp(c);
        String key = lockMemoKey(scope,kind,id,cat,catName);
        synchronized (lockMemo) {
            if (!stamp.equals(lockMemoStampValue)) { lockMemo.clear(); lockMemoStampValue = stamp; }
            Boolean hit = lockMemo.get(key);
            if (hit != null) return hit;
        }
        boolean value = effectivelyLockedUncached(c,scope,kind,id,cat,catName);
        synchronized (lockMemo) {
            if (stamp.equals(lockMemoStampValue)) lockMemo.put(key, value);
        }
        return value;
    }

    private static boolean effectivelyLockedUncached(Context c,String scope,String kind,int id,String cat,String catName) {
        if (locked(c,title(scope,kind,id))) return true;
        String name = catName != null && !catName.isEmpty() ? catName : categoryNameOf(c,scope,kind,cat);
        if (categoryLocked(c,scope,kind,cat,name)) return true;
        return !lockedListKeys(c,scope,kind,id).isEmpty();
    }

    /** True when any lock scope (item, category, containing list) covers this title — the lists' lock mark. */
    static boolean effectivelyLocked(Context c,Catalog.Title t) {
        if (t == null || t.iptvScope == null) return false;
        String stamp = lockMemoStamp(c);
        String key = lockMemoTitleKey(t.iptvScope,t.type,t.id,t.iptvGroup,t.iptvGroupName);
        synchronized (lockMemo) {
            if (!stamp.equals(lockMemoStampValue)) { lockMemo.clear(); lockMemoStampValue = stamp; }
            Boolean hit = lockMemo.get(key);
            if (hit != null) return hit;
        }
        boolean value = effectivelyLockedUncached(c,t);
        synchronized (lockMemo) {
            if (stamp.equals(lockMemoStampValue)) lockMemo.put(key, value);
        }
        return value;
    }

    private static boolean effectivelyLockedUncached(Context c,Catalog.Title t) {
        if (locked(c,title(t.iptvScope,t.type,t.id))) return true;
        if (categoryLocked(c,t.iptvScope,t.type,t.iptvGroup,t.iptvGroupName)) return true;
        String watch = list(t.iptvScope,LockRules.WATCHLIST);
        if (locked(c,watch)) {
            Library.Entry e = Library.get(c,t);
            if (e != null && e.status == Library.WANT) return true;
            if (e == null && Library.recordDamaged(c,Library.keyOf(t))) return true;   // #153: as lockedListKeys — fail closed
        }
        if (Iptv.LIVE.equals(t.type) && locked(c,list(t.iptvScope,LockRules.MYCHANNELS))
                && (ChannelOrder.pinned(c,t.iptvScope,t) || ChannelOrder.pinsDamaged(c,t.iptvScope))) return true;   // #153
        return false;
    }

    // ---- lock-mark memo (#62) -------------------------------------------------------------------
    // The 🔒 marks are read on every card and row draw. Unmemoized, each read re-did several
    // SharedPreferences lookups — and, once a list lock exists, a Library JSON parse and a
    // pins re-parse per card, plus a groups-table query per Home progress card — all on the
    // drawing thread of a 2 GB TV. The memo is stamped by everything the answer depends on:
    // the restrictions version (every lock write and grant), the catalog change counter
    // (group names), and the watchlist/pins revisions (list membership). Bounded LRU-style:
    // access-ordered, at most 512 titles, cleared whole whenever the stamp moves.
    private static final java.util.LinkedHashMap<String,Boolean> lockMemo =
            new java.util.LinkedHashMap<String,Boolean>(16, 0.75f, true) {
                @Override protected boolean removeEldestEntry(Map.Entry<String,Boolean> eldest) {
                    return size() > 512;
                }
            };
    private static String lockMemoStampValue = "";

    private static String lockMemoStamp(Context c) {
        return version(c) + "/" + Iptv.changes.get() + "/" + Library.revision() + "/" + ChannelOrder.revision();
    }

    /**
     * The lock-mark memo key for one target by its keys (#151): every segment is
     * percent-encoded, as in {@code Iptv.pageKey} — provider group names carry "/" of
     * their own, and joined bare, (cat "a/b", name "c") and (cat "a", name "b/c") built
     * one key, so the second target read the first one's lock mark; a missing category
     * and one named "null" collided too. The memo is RAM-only, so the key shape is free.
     */
    static String lockMemoKey(String scope,String kind,int id,String cat,String catName) {
        return "k/" + enc(scope) + "/" + enc(kind) + "/" + id + "/" + enc(cat) + "/" + enc(catName);
    }

    /** The lock-mark memo key for one catalog title (#151, the same encoding). Pure; RAM-only. */
    static String lockMemoTitleKey(String scope,String type,int id,String group,String groupName) {
        return "t/" + enc(scope) + "/" + enc(type) + "/" + id + "/" + enc(group) + "/" + enc(groupName);
    }

    private static String enc(String s) {
        try { return java.net.URLEncoder.encode(s == null ? "" : s, "UTF-8"); }
        catch (java.io.UnsupportedEncodingException e) { throw new IllegalStateException(e); }
    }
    /**
     * Locks a whole category by its cleaned name, or unlocks it under both encodings (the legacy
     * catalog-id key older builds wrote is cleared too — one scope, unlocked once). Naming it
     * puts it in the Parental-controls management list while locked.
     */
    @androidx.annotation.OptIn(markerClass = androidx.media3.common.util.UnstableApi.class)
    static void setCategoryLock(Context c,String scope,String kind,String catId,String catName,boolean lock) {
        String legacy = group(scope,kind,catId), named = groupName(scope,kind,catName);
        SharedPreferences.Editor e = prefs(c).edit();
        if (lock) {
            e.putBoolean("lock/"+named,true)
             .putString("name/"+named,Iptv.label(kind) + " · " + (catName == null ? "" : catName));
        } else {
            e.remove("lock/"+legacy).remove("lock/"+named).remove("name/"+legacy).remove("name/"+named);
        }
        e.putLong("version",persistedVersion(c)+1).commit();
        forget();
        BrowsePlayer.recheck(c);   // #128 (#118(b)): a stream already playing re-checks at once
    }
    /**
     * Locks or unlocks one title (the #56 item scope), naming it for the management list.
     * The long-press menu (#65) writes through here — the same keys, persisted-version bump
     * and grant forget as the Restrictions editor in Customize — but the pattern proof stays
     * with the caller: setting or clearing a lock is only ever applied behind
     * {@link #verify} (or a first pattern setup), never from the menu alone.
     */
    @androidx.annotation.OptIn(markerClass = androidx.media3.common.util.UnstableApi.class)
    static void setItemLock(Context c,String scope,String kind,int id,String name,boolean lock) {
        String key = title(scope,kind,id);
        SharedPreferences.Editor e = prefs(c).edit();
        if (lock) {
            e.putBoolean("lock/"+key,true);
            if (name != null && !name.isEmpty()) e.putString("name/"+key,name);
        } else {
            e.remove("lock/"+key).remove("name/"+key);
        }
        e.putLong("version",persistedVersion(c)+1).commit();
        forget();
        BrowsePlayer.recheck(c);   // #128 (#118(b)): a stream already playing re-checks at once
    }

    /**
     * The long-press menu's Lock row (#65): toggles one title's item lock behind the pattern.
     * Locking with no pattern set creates one first (as the Restrictions editor always has);
     * with a pattern stored — including a pending migration — the change waits for
     * {@link #verify}, so the menu alone can neither set nor clear a lock. The playback
     * gate is untouched: a locked favorite still prompts there exactly as before.
     */
    static void toggleItemLock(Activity a,Catalog.Title t,Runnable after) {
        boolean lock = !itemLocked(a,t);
        Runnable apply = () -> {
            setItemLock(a,t.iptvScope,t.type,t.id,t.title,lock);
            after.run();
        };
        if (lock && !hasPin(a) && !migrationPending(a)) setPin(a,apply);
        else verify(a,apply,() -> { });
    }

    /** True when this title's own item lock (#56) is set, regardless of category or list locks. */
    static boolean itemLocked(Context c,Catalog.Title t) {
        return t != null && t.iptvScope != null && locked(c,title(t.iptvScope,t.type,t.id));
    }

    /** Locks or unlocks a whole user list, naming it for the management list. */
    @androidx.annotation.OptIn(markerClass = androidx.media3.common.util.UnstableApi.class)
    static void setListLock(Context c,String scope,String listId,boolean lock) {
        String key = list(scope,listId);
        SharedPreferences.Editor e = prefs(c).edit();
        if (lock) e.putBoolean("lock/"+key,true).putString("name/"+key,LockRules.listLabel(listId));
        else e.remove("lock/"+key).remove("name/"+key);
        e.putLong("version",persistedVersion(c)+1).commit();
        forget();
        BrowsePlayer.recheck(c);   // #128 (#118(b)): a stream already playing re-checks at once
    }

    // ---- the common playback boundary (R1 + #39) ---------------------------------------------
    // Every route that can start a stream — channel stepping, the Channels List,
    // number entry, Last, preview, failover sources, mini-player, episodes —
    // decides through here. For an episode, kind/id/category name the PARENT
    // series and episodeId its episode key (Kids approval resolves to the parent).

    private static PlaybackGate.Decision playbackDecision(Context c,String scope,String kind,int id,String cat,int episodeId) {
        IptvAccount active = IptvAccount.get(c);
        if (active == null || scope == null || !active.scope.equals(scope)) return PlaybackGate.Decision.DENY_HIDDEN;
        // #56: the item keys, the by-name category key, any containing locked list and the
        // episode key all gate together — effective lock is their OR, and a grant of every
        // key (gatePlayback) is what one pattern entry buys, exactly as for an item lock.
        boolean hid = false, lockedUngranted = false;
        for (String k : gateKeys(c,scope,kind,id,cat,episodeId)) {
            if (hidden(c,k)) hid = true;
            if (locked(c,k) && !grants.contains(k)) lockedUngranted = true;
        }
        boolean kidsDenied = GuestMode.enabled(c) && !GuestMode.allows(c,scope,kind,cat,id);
        return PlaybackGate.decide(hid,lockedUngranted,kidsDenied);
    }

    /** True only when this exact target may play right now (no prompt offered). */
    static boolean playbackAllowed(Context c,String scope,String kind,int id,String cat,int episodeId) {
        return PlaybackGate.allowed(playbackDecision(c,scope,kind,id,cat,episodeId));
    }

    static PlaybackGate.Decision playbackCheck(Context c,String scope,String kind,int id,String cat,int episodeId) {
        return playbackDecision(c,scope,kind,id,cat,episodeId);
    }

    /**
     * Gates one playback target. Denied targets never run {@code yes}. A locked
     * target prompts for the pattern; when the prompt completes, account and
     * decision are rechecked before anything plays (R1), so a permission change
     * or account switch during the prompt cannot leak a stream.
     */
    static void gatePlayback(Activity a,String scope,String kind,int id,String cat,int episodeId,Runnable yes) {
        PlaybackGate.Decision d = playbackDecision(a,scope,kind,id,cat,episodeId);
        if (PlaybackGate.allowed(d)) { yes.run(); return; }
        if (d == PlaybackGate.Decision.DENY_HIDDEN) {
            Toast.makeText(a,"This title is hidden.",Toast.LENGTH_SHORT).show(); return;
        }
        if (d == PlaybackGate.Decision.DENY_KIDS) {
            Toast.makeText(a,"Not available in Guest mode.",Toast.LENGTH_SHORT).show(); return;
        }
        final String[] promptKeys = gateKeys(a,scope,kind,id,cat,episodeId).toArray(new String[0]);
        verify(a,() -> {
            grants.addAll(Arrays.asList(promptKeys));
            ramRevision.bump();
            IptvAccount active = IptvAccount.get(a);
            if (active == null || !active.scope.equals(scope)) return;
            if (!PlaybackGate.allowed(playbackDecision(a,scope,kind,id,cat,episodeId))) return;
            yes.run();
        },() -> { });
    }
    static void gate(Activity a,Runnable yes,String... keys) { gate(a,yes,() -> {},keys); }
    /**
     * Management surfaces a guest may never open without the pattern (#115): settings,
     * Control Center, the system rows, the app launcher, inputs and the account/source
     * manager. Pure predicate; {@link #gate} forces the verify while Guest mode is on.
     */
    static boolean guestSensitiveKey(String key) {
        return "settings".equals(key) || "control".equals(key) || "system".equals(key)
                || "apps".equals(key) || "inputs".equals(key) || "account".equals(key);
    }
    static void gate(Activity a,Runnable yes,Runnable no,String... keys) {
        for (String k : keys) if (hidden(a,k)) {
            Toast.makeText(a,"This feature is hidden.",Toast.LENGTH_SHORT).show(); no.run(); return;
        }
        // #115: in Guest mode a sensitive key always verifies, grants or not (the same
        // rule GuestMode.change applies to leaving). Hidden already refused above.
        // #118: with Guest mode on but no usable pattern (the pattern was removed
        // while Guest stayed on), verify would fall through to yes — force creating
        // a pattern instead, so a sensitive surface never opens patternless in Guest mode.
        if (GuestMode.enabled(a)) for (String k : keys) if (guestSensitiveKey(k)) {
            if (protected_(a)) verify(a,yes,no); else setPin(a,yes,no);
            return;
        }
        if (permitted(a,keys)) { yes.run(); return; }
        verify(a,() -> { grants.addAll(Arrays.asList(keys)); ramRevision.bump(); yes.run(); },no);
    }
    static void admin(Activity a,Runnable yes) {
        if (hasPin(a)) verify(a,yes,() -> {});
        else if (migrationPending(a)) migrate(a,yes);
        else if (patternSetupFirst(hasPin(a), migrationPending(a), lockedCount(a))) setPin(a,yes);   // #153: restored locks with no pattern re-arm first
        else if (GuestMode.enabled(a)) setPin(a,yes);   // #118: Guest on with no pattern re-arms first
        else yes.run();
    }

    /**
     * #120 (owner order): the stored pattern length beside the verifier (length only, never
     * the pattern), or 0 when none is stored — verifiers written before #120 have none and
     * stay OK-submit only until the pattern is next set or changed. Never backed up.
     */
    static int patternLength(Context c) {
        int n = prefs(c).getInt("verifier_len", 0);
        return n >= PinSecret.MIN_PATTERN && n <= PinSecret.MAX_PATTERN ? n : 0;
    }
    /** R17: an old-format verifier must be replaced by an explicit new pattern before any grant. */
    static void migrate(Activity a, Runnable yes) { migrate(a, yes, () -> { }); }

    /** As {@link #migrate(Activity, Runnable)}, but cancelling the setup runs {@code no} (#153: the caller's cancel was dropped). */
    static void migrate(Activity a, Runnable yes, Runnable no) {
        Toast.makeText(a,"Your old PIN format cannot be used. Choose a new arrow pattern.",Toast.LENGTH_LONG).show();
        setPin(a,yes,no);
    }
    /**
     * #120: unlock through the Lean TV arrow lock, with no lockout (owner order): a wrong
     * full sequence clears inside the still-open dialog and retries at once; nothing is
     * counted or persisted. The PBKDF2 check itself is unchanged (#118 hardening kept).
     */
    static void verify(Activity a,Runnable yes,Runnable no) {
        if (migrationPending(a)) { migrate(a,yes,no); return; }
        if (patternSetupFirst(hasPin(a), migrationPending(a), lockedCount(a))) { setPin(a,yes,no); return; }   // #153: locks without a pattern (restored) fail closed
        if (!hasPin(a)) { yes.run(); return; }   // no lock set at all: nothing to verify
        SharedPreferences p = prefs(a);
        ArrowPad.askUnlock(a,"Enter your pattern",patternLength(a),(pattern,result) -> crypto.execute(() -> {
            String stored = p.getString("verifier","");
            boolean match = PinSecret.matches(pattern,stored);
            if (match) {
                // Scrub dead pre-.64 lockout keys if an older install left them behind.
                SharedPreferences.Editor edit = p.edit().remove("failed").remove("retry_after");
                // #55: a pre-.30 A. verifier that just proved itself is rewritten in the current
                // self-describing form at once, so a saved pattern can never be stranded again by
                // a later change of derivation defaults. Best effort: a failed rewrite keeps the
                // working A. verifier (the entry already matched) rather than failing the unlock.
                // #120: a rewrite is a fresh verifier, so its length is stored beside it.
                if (PinSecret.isLegacyA(stored)) {
                    try {
                        edit.putString("verifier",PinSecret.createLegacyUpgrade(pattern))
                            .putInt("verifier_len",pattern.length());
                    }
                    catch (Exception ignored) { }
                }
                edit.commit();
            }
            result.accept(match);
        }),yes,no);
    }
    static void setPin(Activity a,Runnable done) { setPin(a, done, () -> { }); }

    /**
     * #102: as {@link #setPin(Activity, Runnable)}, but cancelling either prompt runs
     * {@code cancelled} (a settings switch that asked for the pattern must be able to revert).
     * #120: both entries are the dot-only Lean TV lock (4-8 arrows, OK submits, never
     * auto-submits: {@code Entry.forNewSetup} carries no auto-submit length); a mismatch
     * restarts the whole flow, and the length is stored beside the new verifier.
     * #130: each step carries its own hint text, so the confirming ask is unmistakable in the
     * dialog body and not only in its title; the mismatch toast is long and restarts plainly.
     * Every path that sets or changes a pattern funnels through here (first locks included).
     */
    static void setPin(Activity a,Runnable done,Runnable cancelled) {
        ArrowPad.askNew(a,"Choose a pattern",ArrowPad.newSetupHint(),first -> ArrowPad.askNew(a,"Confirm your pattern",ArrowPad.confirmSetupHint(),second -> {
            if (!first.equals(second)) { Toast.makeText(a,"The patterns differed. Start again: choose a pattern, then confirm it.",Toast.LENGTH_LONG).show(); setPin(a,done,cancelled); return; }
            crypto.execute(() -> {
                try {
                    String value = PinSecret.create(first);
                    if (!prefs(a).edit().putString("verifier",value).putInt("verifier_len",first.length()).remove("failed").remove("retry_after").commit()) throw new java.io.IOException();
                    // #55: never report success on faith — the verifier just committed must read
                    // back from the store and match the pattern just chosen, or nothing proceeds
                    // and the owner is told plainly instead of discovering a dead pattern later.
                    if (!PinSecret.matches(first,prefs(a).getString("verifier",null))) throw new java.io.IOException();
                    a.runOnUiThread(() -> { forget(); if (!a.isDestroyed() && !a.isFinishing() && active(a)) done.run(); });
                } catch (Exception e) { a.runOnUiThread(() -> Toast.makeText(a,"Could not save the pattern.",Toast.LENGTH_LONG).show()); }
            });
        },cancelled),cancelled);
    }

    /**
     * #130: the one change-a-pattern flow, shared by the Parental controls menu and the
     * Settings rows that now sit beside it: verify the current pattern, then choose +
     * confirm a new one through {@link #setPin}. With no usable pattern a first pattern is
     * created (a pending migration forces the new-pattern setup its gate already demands).
     * Cancelling the verify (or either new-pattern entry) runs {@code cancelled} and stores
     * nothing.
     */
    static void changePattern(Activity a,Runnable done,Runnable cancelled) {
        if (hasPin(a)) verify(a,() -> setPin(a,done,cancelled),cancelled);
        else if (migrationPending(a)) migrate(a,done,cancelled);   // #153: the caller's cancel rides through migration too
        else setPin(a,done,cancelled);
    }

    /**
     * #130: the store keys a pattern removal clears — the verifier and its stored length,
     * the dead pre-.64 lockout keys, and every {@code lock/} flag — and nothing else (hide
     * flags and management names stand, exactly as the old menu removal left them). Pure,
     * so the removal set itself is unit-testable without a store.
     */
    static List<String> patternRemovalKeys(Map<String,?> all) {
        List<String> keys = new ArrayList<>(Arrays.asList("verifier","verifier_len","retry_after","failed"));
        if (all != null) for (String k : all.keySet()) if (k.startsWith("lock/")) keys.add(k);
        return keys;
    }

    /**
     * #130: removes the pattern and unlocks everything (the old Parental-menu semantics,
     * factored out so the Settings row removes through the same code): verifier, length and
     * every lock flag cleared, the persisted version bumped once, RAM grants forgotten.
     * Callers own the proof before this runs — never call it from a menu row alone.
     */
    static boolean removePattern(Context c) {
        SharedPreferences.Editor edit = prefs(c).edit();
        for (String k : patternRemovalKeys(prefs(c).getAll())) edit.remove(k);
        boolean saved = edit.putLong("version",persistedVersion(c)+1).commit();
        forget();
        return saved;
    }

    /**
     * #130: the one remove-a-pattern flow, shared by the Parental controls menu and the
     * Settings row: verify the current pattern, then an explicit confirmation dialog, then
     * {@link #removePattern} and {@code removed}. Cancelling the verify or the confirmation
     * runs {@code cancelled} with nothing cleared. With no pattern set there is nothing to
     * verify or remove, so {@code removed} runs at once (the caller just re-reads state).
     */
    static void removePatternFlow(Activity a,Runnable removed,Runnable cancelled) {
        if (!hasPin(a)) { removed.run(); return; }
        boolean[] settled = {false};
        Runnable cancelOnce = () -> { if (!settled[0]) { settled[0] = true; cancelled.run(); } };
        verify(a,() -> Access.dialog(a).setTitle("Remove lock pattern and unlock everything?")
                .setMessage("Your pattern and every lock will be cleared. This cannot be undone.")
                .setNegativeButton("Cancel",(x,y) -> cancelOnce.run())
                .setPositiveButton("Remove pattern",(x,y) -> {
                    if (settled[0]) return;
                    settled[0] = true;
                    // #133: a commit the disk refuses must say so and run cancelled —
                    // it used to run removed anyway, leaving a still-set pattern that
                    // looked exactly like a successful removal from the rebuilt page.
                    if (!removePattern(a)) {
                        Toast.makeText(a,"Could not remove the pattern.",Toast.LENGTH_LONG).show();
                        cancelled.run();
                        return;
                    }
                    removed.run();
                }).setOnCancelListener(x -> cancelOnce.run()).show(),cancelOnce);
    }
}
