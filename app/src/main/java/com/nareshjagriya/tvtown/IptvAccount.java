package com.nareshjagriya.tvtown;

import android.content.Context;
import android.content.SharedPreferences;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;

import org.json.JSONObject;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Comparator;
import java.util.List;
import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/**
 * The saved IPTV sources (.30, #59): several Xtream accounts and/or M3U playlists, switchable
 * in Settings → IPTV sources. Credentials stay Keystore-sealed per source in xtream_account
 * ({@code sealed_<id>}); the registry in iptv_sources carries only non-secret display data
 * (name, type, server host, scope hash, order) and is never backed up. Each source keeps its
 * own catalog database and scoped stores by scope, so switching changes the active account
 * and nothing else — another source's data is neither mixed nor destroyed, and switching back
 * restores it exactly as left (Refresh stays manual, per source). The pre-.30 single source
 * migrates to source #1 on first use, sealed blob copied verbatim, all data intact.
 */
final class IptvAccount {
    final XtreamWire client;
    final String scope, liveExtension, playlistUrl, guideUrl;
    boolean playlist() { return client == null; }

    static final String XTREAM = "xtream", PLAYLIST = "m3u";

    /** One saved source's non-secret registry row. */
    static final class SourceInfo {
        final String id, name, type, host, scope;
        final int seq;
        SourceInfo(String id, String name, String type, String host, String scope, int seq) {
            this.id = id; this.name = name; this.type = type; this.host = host; this.scope = scope; this.seq = seq;
        }
        boolean xtream() { return XTREAM.equals(type); }
        /** The list line: name, kind and server host — never a username or password. */
        String line() { return name + " · " + (xtream() ? "Xtream" : "M3U") + (host.isEmpty() ? "" : " · " + host); }
    }

    private IptvAccount(String playlist, String guide) {
        client = null;
        playlistUrl = feedAddress(playlist);
        guideUrl = guide == null || guide.trim().isEmpty() ? "" : feedAddress(guide);   // #129: a missing guide is no guide
        liveExtension = "";
        scope = Net.sha1("m3u\n" + playlistUrl);
    }
    private static final String KEY = "tv_town_xtream";
    private static IptvAccount current;
    private static boolean loaded;

    private IptvAccount(XtreamWire client, String liveExtension) {
        this.client = client;
        playlistUrl = guideUrl = "";
        this.liveExtension = liveExtension;
        scope = Net.sha1(client.server + "\n" + client.user);
    }

    private static String feedAddress(String value) {
        android.net.Uri uri=android.net.Uri.parse(value.trim());
        if ("content".equals(uri.getScheme()) && uri.getAuthority()!=null) return uri.toString();
        return PlaylistFeed.address(value).toASCIIString();
    }

    static <T> T readFeed(Context c,String source,PlaylistFeed.Reader<T> reader) throws IOException {
        if (source == null || source.isEmpty()) throw new IOException("Enter an HTTP or HTTPS address.");   // #129
        if (!source.startsWith("content:")) return PlaylistFeed.fetch(source,reader);
        try (java.io.InputStream raw = c.getContentResolver().openInputStream(android.net.Uri.parse(source))) {
            if (raw==null) throw new IOException();
            try (java.io.InputStream body=PlaylistFeed.unpack(raw)) {
                return reader.read(body,java.net.URI.create(source));
            }
        } catch (Exception e) { throw new IOException("Could not read the selected file."); }
    }

    private static SecretKey key() throws Exception {
        KeyStore store = KeyStore.getInstance("AndroidKeyStore");
        store.load(null);
        if (store.containsAlias(KEY)) return (SecretKey) store.getKey(KEY, null);
        KeyGenerator gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
        gen.init(new KeyGenParameterSpec.Builder(KEY, KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build());
        return gen.generateKey();
    }

    private static SharedPreferences prefs(Context c) { return c.getSharedPreferences("xtream_account", 0); }
    private static SharedPreferences registry(Context c) { return c.getSharedPreferences("iptv_sources", 0); }

    // ---- the source registry (pure shapes first, so they unit-test) ----------------------------

    static String sourceJson(String name, String type, String host, String scope, int seq) {
        try {
            return new JSONObject().put("name", name == null ? "" : name).put("type", type)
                    .put("host", host == null ? "" : host).put("scope", scope).put("seq", seq).toString();
        } catch (org.json.JSONException impossible) { return "{}"; }
    }

    static SourceInfo sourceFromJson(String id, String json) {
        try {
            JSONObject o = new JSONObject(json);
            return new SourceInfo(id, o.optString("name", ""), o.optString("type", XTREAM),
                    o.optString("host", ""), o.optString("scope", ""), o.optInt("seq", seqOf(id)));
        } catch (Exception damaged) { return null; }
    }

    /** The numeric order inside a source id ("src12" → 12), or -1 when the id carries none. */
    static int seqOf(String id) {
        if (id == null || !id.startsWith("src")) return -1;
        try { return Integer.parseInt(id.substring(3)); } catch (RuntimeException bad) { return -1; }
    }

    /** The saved source already holding this scope (the same account added twice), or null. */
    static String idForScope(List<SourceInfo> sources, String scope) {
        if (sources == null || scope == null || scope.isEmpty()) return null;
        for (SourceInfo s : sources) if (scope.equals(s.scope)) return s.id;
        return null;
    }

    /**
     * The source to activate after removing one (#115): the first remaining source in
     * list order (sources() is seq-sorted), or null when none remain. Removing the
     * active source must not strand the others with no active source while the
     * Settings row claims setup is still needed.
     */
    static String firstRemaining(List<SourceInfo> sources, String removedId) {
        if (sources == null) return null;
        for (SourceInfo s : sources) if (s != null && !s.id.equals(removedId)) return s.id;
        return null;
    }

    /** Whether the pre-.30 single sealed source still needs migrating into the registry (#59). */
    static boolean needsMigration(boolean registryReady, String legacySealed) {
        return !registryReady && legacySealed != null && !legacySealed.isEmpty();
    }

    /** The server host for display (never user://pass@host userinfo), or "" when none can be read. */
    static String hostOf(String address) {
        try {
            java.net.URI uri = java.net.URI.create(address.trim());
            if ("content".equals(uri.getScheme())) return "";   // a picked file: no server to show
            String host = uri.getHost();
            return host == null ? "" : host;
        } catch (Exception unreadable) { return ""; }
    }

    static String defaultName(IptvAccount account, String host) {
        if (!host.isEmpty()) return host;
        return account.playlist() ? "Playlist" : "Xtream";
    }

    // ---- registry access -------------------------------------------------------------------------

    private static boolean registryReady(Context c) {
        SharedPreferences r = registry(c);
        if (r.getString("active", null) != null) return true;
        for (String k : r.getAll().keySet()) if (k.startsWith("src/")) return true;
        return false;
    }

    /** One-time .30 migration: the single legacy sealed source becomes source #1, blob copied verbatim. */
    private static synchronized void migrateLegacy(Context c) {
        String legacy = prefs(c).getString("sealed", null);
        if (!needsMigration(registryReady(c), legacy)) return;
        try {
            IptvAccount account = accountFromSealed(legacy);
            if (account == null) return;   // unreadable as before: stay source-less, legacy left untouched
            int n = registry(c).getInt("next", 1);
            String id = "src" + n;
            String type = account.playlist() ? PLAYLIST : XTREAM;
            String host = hostOf(account.playlist() ? account.playlistUrl : account.client.server);
            if (!prefs(c).edit().putString("sealed_" + id, legacy).commit()) return;
            // #115: the legacy blob is dropped only after the registry commit succeeds.
            // A failed registry write retries idempotently next launch (same next id,
            // same blob) instead of stranding the only copy of the credentials.
            if (!registry(c).edit().putInt("next", n + 1).putString("active", id)
                    .putString("src/" + id, sourceJson(defaultName(account, host), type, host, account.scope, n))
                    .commit()) return;
            prefs(c).edit().remove("sealed").commit();
        } catch (Exception ignored) { /* get() reads the legacy slot as before */ }
    }

    static synchronized List<SourceInfo> sources(Context c) {
        migrateLegacy(c);
        List<SourceInfo> out = new ArrayList<>();
        for (java.util.Map.Entry<String, ?> e : registry(c).getAll().entrySet()) {
            if (!e.getKey().startsWith("src/") || !(e.getValue() instanceof String)) continue;
            SourceInfo info = sourceFromJson(e.getKey().substring(4), (String) e.getValue());
            if (info != null) out.add(info);
        }
        out.sort(Comparator.comparingInt(s -> s.seq));
        return out;
    }

    static synchronized SourceInfo sourceInfo(Context c, String id) {
        if (id == null) return null;
        for (SourceInfo s : sources(c)) if (id.equals(s.id)) return s;
        return null;
    }

    static synchronized String activeId(Context c) {
        migrateLegacy(c);
        String id = registry(c).getString("active", null);
        return id != null && sourceInfo(c, id) != null ? id : null;
    }

    /** The active source's registry row, or null when no source is saved. */
    static synchronized SourceInfo activeSource(Context c) {
        String id = activeId(c);
        return id == null ? null : sourceInfo(c, id);
    }

    /** Makes a saved source active in one action; its data is exactly as it was left. */
    @androidx.annotation.OptIn(markerClass = androidx.media3.common.util.UnstableApi.class)   // #129: BrowsePlayer.recheck
    static synchronized boolean switchTo(Context c, String id) {
        if (sourceInfo(c, id) == null) return false;
        if (id.equals(activeId(c)) && current != null) return true;
        if (!registry(c).edit().putString("active", id).commit()) return false;
        current = null;
        loaded = false;   // get() loads this source's sealed credentials next call
        Access.forget();  // grants named the old source's scopes
        BrowsePlayer.recheck(c);   // #129: a mini-player on the old source stops now, not at its next attach
        return true;
    }

    private static IptvAccount accountFromSealed(String sealed) throws Exception {
        JSONObject o = new JSONObject(unseal(sealed));
        return o.has("playlist") ? new IptvAccount(o.getString("playlist"), o.optString("guide"))
                : new IptvAccount(new XtreamWire(o.getString("server"), o.getString("user"), o.getString("pass")), o.getString("live"));
    }

    /** One saved source's account without switching to it (the edit form's prefill), or null. */
    static synchronized IptvAccount forSource(Context c, String id) {
        try {
            String sealed = prefs(c).getString("sealed_" + id, null);
            return sealed == null || sealed.isEmpty() ? null : accountFromSealed(sealed);
        } catch (Exception ignored) { return null; }
    }

    static synchronized IptvAccount get(Context c) {
        if (!loaded) {
            loaded = true;
            try {
                migrateLegacy(c);
                String id = registry(c).getString("active", null);
                String sealed = id != null ? prefs(c).getString("sealed_" + id, null) : prefs(c).getString("sealed", null);
                if (sealed == null || sealed.isEmpty()) { current = null; return null; }
                current = accountFromSealed(sealed);
            } catch (Exception ignored) { current = null; }
        }
        return current;
    }

    static String seal(String value) throws Exception {
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE,key());
        return Base64.getEncoder().encodeToString(cipher.getIV()) + "." +
                Base64.getEncoder().encodeToString(cipher.doFinal(value.getBytes(StandardCharsets.UTF_8)));
    }

    static String unseal(String value) throws Exception {
        String[] parts = value.split("\\.", -1);
        if (parts.length != 2) throw new IOException("Invalid saved credential.");
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE,key(),new GCMParameterSpec(128,Base64.getDecoder().decode(parts[0])));
        return new String(cipher.doFinal(Base64.getDecoder().decode(parts[1])),StandardCharsets.UTF_8);
    }

    static void connect(Context c, String server, String user, String pass) throws IOException {
        connect(c, server, user, pass, null);
    }

    static void connect(Context c, String server, String user, String pass, String name) throws IOException {
        XtreamWire client = new XtreamWire(server, user, pass);
        JSONObject data = Iptv.object(client, "");
        JSONObject info = data.optJSONObject("user_info");
        if (info == null || info.optInt("auth", 0) != 1 || !"Active".equalsIgnoreCase(info.optString("status", "Active")))
            throw new IOException("The server did not accept this account. Check your login and subscription.");
        org.json.JSONArray formats = info.optJSONArray("allowed_output_formats");
        String ext = "ts";
        for (int i = 0; formats != null && i < formats.length(); i++) if ("m3u8".equalsIgnoreCase(formats.optString(i))) ext = "m3u8";
        try {
            persistSource(c, new JSONObject().put("server",client.server).put("user",client.user).put("pass",pass).put("live",ext),
                    new IptvAccount(client,ext), name);
        } catch (org.json.JSONException e) { throw new IOException("Could not store the account."); }
    }

    static void connectPlaylist(Context c, String url, String guide) throws IOException {
        connectPlaylist(c, url, guide, null);
    }

    static void connectPlaylist(Context c, String url, String guide, String name) throws IOException {
        IptvAccount account = new IptvAccount(url,guide);
        try {
            Iptv.indexPlaylist(c,account);
        } catch (RuntimeException storage) {
            // R15: SQLite failures are unchecked; translate to an honest IOException
            // so no caller thread dies silently with the dialog left "Connecting…".
            throw new IOException(Secrets.setupError(storage));
        }
        try {
            persistSource(c, new JSONObject().put("playlist",account.playlistUrl).put("guide",account.guideUrl), account, name);
        } catch (org.json.JSONException e) { throw new IOException("Could not store the playlist."); }
    }

    /**
     * Saves (or, for the same account scope, updates) one source and makes it active.
     * Reconnecting an existing account keeps its id, name (unless a new one is given) and
     * every byte of its scoped data; a genuinely new account gets the next id.
     */
    @androidx.annotation.OptIn(markerClass = androidx.media3.common.util.UnstableApi.class)   // #129: BrowsePlayer.recheck
    private static synchronized void persistSource(Context c, JSONObject data, IptvAccount account, String name) throws IOException {
        try {
            String sealed = seal(data.toString());
            String id = idForScope(sources(c), account.scope);
            String type = account.playlist() ? PLAYLIST : XTREAM;
            String host = hostOf(account.playlist() ? account.playlistUrl : account.client.server);
            String shown;
            if (name != null && !name.trim().isEmpty()) shown = name.trim();
            else {
                SourceInfo old = id == null ? null : sourceInfo(c, id);
                shown = old != null && !old.name.isEmpty() ? old.name : defaultName(account, host);
            }
            SharedPreferences.Editor reg = registry(c).edit();
            if (id == null) {
                int n = registry(c).getInt("next", 1);
                id = "src" + n;
                reg.putInt("next", n + 1);
            }
            reg.putString("src/" + id, sourceJson(shown, type, host, account.scope, seqOf(id)))
               .putString("active", id);
            if (!prefs(c).edit().putString("sealed_" + id, sealed).commit() || !reg.commit())
                throw new IOException("This TV could not save the source.");
            current = account;
            loaded = true;
            Access.forget();   // grants named the previously active source's scopes
            BrowsePlayer.recheck(c);   // #129: connecting (activating) a source re-checks any playing mini-player
        } catch (IOException e) { throw e; }
          catch (Exception e) { throw new IOException("This TV could not save the source."); }
    }

    /** Scoped preference files a removed source takes with it (every "<prefix><scope>" store). */
    private static final String[] SCOPED_PREFIXES = {"iptv_list_", "iptv_fav_", "iptv_resume_", "iptv_watched_",
            "iptv_channels_", "iptv_audio_", "iptv_sources_", "guest_approvals_", "guest_watch_",
            "reminders_", "live_tv_", "chart_alerts_", "iptv_notinterested_"};   // #192: wiped with its source

    /** The database files a scope owns (#125 pin): catalog and guide, both wiped on removal. */
    static List<String> scopeDatabases(String scope) {
        List<String> out = new ArrayList<>();
        if (scope != null && !scope.isEmpty()) {
            out.add("iptv-" + scope);
            out.add("guide-" + scope);
        }
        return out;
    }

    /**
     * Whether removing a source may wipe its scope's data (#125 pin): only once the
     * registry removal itself committed, no other saved source shares the scope, and
     * the scope names something. A failed registry commit deletes nothing, so the
     * removal can simply be tried again.
     */
    static boolean shouldWipeScope(boolean registryCommitted, boolean sharedScope, String scope) {
        return registryCommitted && !sharedScope && scope != null && !scope.isEmpty();
    }

    /**
     * Removes one source: its sealed credentials, its registry row, and — when no other saved
     * source shares its scope — its local data (catalog and guide databases, scoped stores,
     * episode and shelf files, and its restriction keys). The pattern verifier itself is
     * app-level and stays (#55).
     */
    @androidx.annotation.OptIn(markerClass = androidx.media3.common.util.UnstableApi.class)   // #129: BrowsePlayer.recheck
    static synchronized boolean remove(Context c, String id) {
        SourceInfo info = sourceInfo(c, id);
        if (info == null) return false;
        boolean wasActive = id.equals(activeId(c));
        String next = wasActive ? firstRemaining(sources(c), id) : null;   // #115: never strand saved sources
        // #128 (#125(6)): the sealed credential goes first, checked — a failed
        // commit deletes nothing yet, so the removal retries as-is instead of
        // stranding an orphan credential no retry could ever reach.
        String sealed = prefs(c).getString("sealed_" + id, null);
        if (!prefs(c).edit().remove("sealed_" + id).commit()) return false;
        SharedPreferences.Editor reg = registry(c).edit().remove("src/" + id);
        if (wasActive) { if (next != null) reg.putString("active", next); else reg.remove("active"); }
        boolean committed = reg.commit();
        if (!committed) {
            // Put the credential back (best effort) so the still-listed source
            // is exactly as it was; the removal can simply be tried again.
            if (sealed != null) prefs(c).edit().putString("sealed_" + id, sealed).commit();
            return false;
        }
        boolean shared = false;
        for (SourceInfo s : sources(c)) if (info.scope.equals(s.scope)) shared = true;
        if (wasActive) { current = null; loaded = false; Access.forget(); BrowsePlayer.recheck(c); }   // get() loads the promoted source; #129: the removed source's mini-player stops at once
        if (shouldWipeScope(committed, shared, info.scope)) wipeScopeData(c, info.scope);
        return true;
    }

    private static void wipeScopeData(Context c, String scope) {
        Iptv.evict(scope);   // close the helper before its files go
        for (String prefix : SCOPED_PREFIXES) {
            try { c.deleteSharedPreferences(prefix + scope); } catch (Exception ignored) { }
        }
        // #113: the shelf-generation key is the scope itself; the refresh-outcome keys sit under it.
        try {
            SharedPreferences refresh = c.getSharedPreferences("manual_refresh", 0);
            SharedPreferences.Editor refreshEdit = refresh.edit().remove(scope);
            for (String k : refresh.getAll().keySet()) if (k.startsWith(scope + "/")) refreshEdit.remove(k);
            refreshEdit.commit();
        } catch (Exception ignored) { }
        try { EpisodeStore.wipeScope(c, scope); } catch (Exception ignored) { }   // #113: episode files + generations
        try { ShelfSnapshot.wipeScope(c, scope); } catch (Exception ignored) { }   // #125: shelf snapshot files
        try {
            // #125: the guide database is the scope's too — it used to survive removal
            // and be served again when the same account was re-added.
            for (String name : scopeDatabases(scope)) {
                java.io.File db = c.getDatabasePath(name);
                c.deleteDatabase(name);
                if (db != null) for (String suffix : new String[]{"-wal", "-shm", "-journal"}) {
                    try { new java.io.File(db.getPath() + suffix).delete(); } catch (Exception ignored) { }
                }
            }
        } catch (Exception ignored) { }
        try {
            String segment = "/" + scope + "/";
            SharedPreferences.Editor e = Access.prefs(c).edit();
            for (String k : Access.prefs(c).getAll().keySet()) if (k.contains(segment)) e.remove(k);
            e.commit();
        } catch (Exception ignored) { }
    }

}
