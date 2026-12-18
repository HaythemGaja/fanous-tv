package com.nareshjagriya.tvtown;

import android.content.ContentValues;
import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.MediaStore;

import androidx.annotation.Nullable;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * Back up the user's settings and IPTV user data in one file (tv-town-backup.json).
 * The file contains, plainly (#115):
 * <ul>
 * <li>Customize and playback settings: {@code home} (appearance, top bar, language,
 * weather place, carousel order, Lite), {@code features} (Home shortcuts),
 * {@code live_buffer} (pause buffering on/off and size), {@code subtitle_style}
 * (global subtitle size/background and per-title overrides), {@code player}
 * (remembered aspect), the content style/country in {@code home}, Random picks,
 * watched list and ratings, My Movies matches, tags, and search history;</li>
 * <li>lock state without secrets: {@code launcher_restrictions} lock/hide flags and
 * their management names only — the pattern verifier and its stored length
 * ({@code verifier}, {@code verifier_len}; #120 removed the failed-attempt lockout, and
 * its dead keys {@code failed}/{@code retry_after} are likewise never restored) and the
 * restrictions version are never written and never restored (see {@link #SKIP});</li>
 * <li>per IPTV account, scoped by the account hash so data lands back on the same
 * account and never mixes accounts: watchlist and ratings (iptv_list), favorites
 * (iptv_fav), resume points (iptv_resume), watched/history (iptv_watched), channel
 * pins, hand order and sort (iptv_channels), remembered audio-track picks
 * (iptv_audio), remembered failover sources (iptv_sources) and reminders
 * (reminders). The scoped records contain titles, ids, positions and artwork
 * addresses, but no account secrets.</li>
 * </ul>
 *
 * Never included: IPTV account credentials or playlist/guide addresses
 * ({@code xtream_account} is not read, the source registry {@code iptv_sources} is
 * not carried — re-add the same account on the new TV and this data lands by scope),
 * the sealed TMDB token ({@code discovery_metadata}), the Access pattern verifier,
 * Guest mode state/approvals/watch list, chart-alert subscriptions, cleanup/photo
 * caches, and transient UI state (live_tv category/index, manual-refresh outcome,
 * resume navigation, episode-store generations). Restore also refuses any file
 * name outside the whitelist below, so a crafted backup cannot plant credentials
 * either. Catalog and guide databases are not carried; Refresh data rebuilds them.
 *
 * The file goes on a plugged-in drive when there is one (so it moves to another TV
 * with the drive, and survives reinstalling TV Town), else in Downloads/TV Town on
 * the TV. Writes stage in a sibling temp file, sync, then rename over the old backup,
 * so a failed or interrupted write leaves the previous backup intact. Restore looks
 * in the same places, validates each candidate (parse, app, format version, and the
 * type of every value), applies the newest valid one, and falls back to older valid
 * backups when the newest is damaged. Restore merges: settings absent from the
 * backup are left as they are, so restoring onto a clean store reproduces the backed
 * up data, while restoring over existing data does not delete anything the backup
 * does not mention. Format v2 added the scoped files; v1 backups still restore.
 */
final class Backup {

    static final String FILE_NAME = "tv-town-backup.json", FOLDER = "TV Town";
    private static final String APP = "TV Town";
    static final int FORMAT_VERSION = 2;

    /** Hostile-file ceiling (#125(8), #129): candidates at or over this are never read. */
    static final int MAX_BACKUP_BYTES = 20_000_000;

    /** Deepest JSON nesting a backup or a scoped record may carry (#129): real records are shallow. */
    static final int MAX_JSON_DEPTH = 100;

    /**
     * Whether {@code s} nests JSON brackets at most {@link #MAX_JSON_DEPTH} deep,
     * ignoring brackets inside strings. org.json parses recursively, so a crafted
     * file nesting brackets without end overflows its stack (an Error no
     * {@code catch (Exception)} sees) — this scan rejects it before any parse.
     * The scan lexes as the lenient reader does (#154): both quote kinds open a
     * string (closed only by the same kind), and {@code //}, {@code /* *\/} and
     * {@code #} comments outside strings are skipped — before, a double quote
     * inside a single-quoted string or a comment switched the scan off while
     * the parser went on nesting, so the guard passed the very burst it exists
     * to refuse. Two dispatch details joined it in #157: a string or comment
     * opens only where the reader dispatches a token (the start or after
     * {@code { [ , :}), so a quote or comment marker inside an unquoted literal
     * hides nothing; and a line comment ends at a carriage return as at a
     * newline, as the reader's skip-to-end-of-line does. Pure; null reads as
     * shallow (callers guard null themselves).
     * Mismatched closers floor at zero: malformed JSON still fails the real parse.
     */
    static boolean jsonDepthOk(@Nullable String s) {
        if (s == null) return true;
        int depth = 0;
        char quote = 0;             // the quote that opened the current string; 0 outside one
        boolean escaped = false;
        char prev = 0;              // last significant char outside strings/comments; 0 at the start
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (quote != 0) {
                if (escaped) escaped = false;
                else if (c == '\\') escaped = true;
                else if (c == quote) { quote = 0; prev = c; }
                continue;
            }
            if (c <= ' ') continue;                     // the reader's skip class: prev stands
            // A string or comment opens only where the reader dispatches a
            // token (#157): at the start or after { [ , : — a quote or a
            // comment marker inside an unquoted literal ("don't", "don#t")
            // is literal text there, and the nesting after it is dispatched.
            boolean atStart = prev == 0 || prev == '{' || prev == '[' || prev == ',' || prev == ':';
            if (atStart && (c == '"' || c == '\'')) { quote = c; continue; }
            if (atStart && c == '#') {                  // line comment, as the reader skips it
                while (++i < s.length() && s.charAt(i) != '\n' && s.charAt(i) != '\r') { }
                continue;
            }
            if (atStart && c == '/' && i + 1 < s.length()) {
                char next = s.charAt(i + 1);
                if (next == '/') {                      // line comment
                    while (++i < s.length() && s.charAt(i) != '\n' && s.charAt(i) != '\r') { }
                    continue;
                }
                if (next == '*') {                      // block comment
                    int end = s.indexOf("*/", i + 2);
                    if (end < 0) return true;           // unterminated: the parse dies at EOF, shallow
                    i = end + 1;
                    continue;
                }
            }
            if (c == '{' || c == '[') { if (++depth > MAX_JSON_DEPTH) return false; }
            else if (c == '}' || c == ']') depth = Math.max(0, depth - 1);
            prev = c;
        }
        return true;
    }

    /**
     * Whether a scoped record string may be planted by a restore (#129): records
     * are JSON objects, so a value opening with a bracket must nest shallowly —
     * a deep-nested one would overflow the reader that parses it back. Plain
     * (non-record) strings are untouched. Pure.
     *
     * <p>The opening is read the way the TV's reader reads it (#155): its
     * tokenizer skips whitespace and {@code /* … *}{@code /}, {@code //} and
     * {@code #} comments before the value's first character, so a comment
     * prefix exempts nothing — the brackets after it are the value's nesting.
     * An unterminated block comment ends the read before any value, so it
     * exempts nothing either way.
     */
    static boolean recordJsonOk(@Nullable String v) {
        if (v == null) return true;
        int n = v.length(), i = 0;
        for (;;) {
            while (i < n) {
                char c = v.charAt(i);
                if (c > 0 && c <= ' ') i++;   // #156: the reader's skip is 0x01..0x20 whole (form feed, vertical tab and the other controls skip like spaces; NUL ends its input and dispatches on nothing) — four of its characters left control-prefixed nesting unscanned
                else break;
            }
            if (i >= n) return true;
            char c = v.charAt(i);
            if (c == '#') {
                while (i < n && v.charAt(i) != '\n' && v.charAt(i) != '\r') i++;
                continue;
            }
            if (c == '/' && i + 1 < n) {
                char peek = v.charAt(i + 1);
                if (peek == '*') {
                    int end = v.indexOf("*/", i + 2);
                    if (end < 0) return true;   // the parse dies at the unterminated comment, before any value
                    i = end + 2;
                    continue;
                }
                if (peek == '/') {
                    i += 2;
                    while (i < n && v.charAt(i) != '\n' && v.charAt(i) != '\r') i++;
                    continue;
                }
            }
            break;
        }
        char first = v.charAt(i);
        return !(first == '{' || first == '[') || jsonDepthOk(v);
    }

    /** The settings files kept; the rest are caches TV Town fills again by itself. */
    static final String[] FILES = {"home", "features", "keys", "launcher_restrictions", "library", "live_buffer", "my_movies", "my_music", "my_music_match", "pick_custom", "player", "save", "save_pictures", "screensaver", "subtitle_style", "picks_seen", "tvtown_search"};

    /**
     * Account-scoped IPTV user-data files, by prefix; the suffix is the account scope
     * hash (see IptvAccount). Only these prefixes are ever written or restored.
     * iptv_audio values are audio-track keys and iptv_sources values are the same
     * progress records as iptv_watched — neither carries credentials or stream
     * addresses, so both are safe to carry.
     */
    static final String[] SCOPED_PREFIXES = {"iptv_list_", "iptv_fav_", "iptv_resume_", "iptv_watched_",
            "iptv_channels_", "iptv_audio_", "iptv_sources_", "reminders_", "iptv_notinterested_"};   // #192: dismissed titles ride along like favorites

    /**
     * Never written to or restored from a backup: what belongs to this TV or this copy
     * of TV Town (update-check nags), plus the Access secrets/transients inside
     * launcher_restrictions (pattern verifier and its stored length, the dead pre-.64
     * lockout keys, restrictions version) and the stale pre-.30 phone-pairing credential
     * in the save file (#125) — lock/hide state rides along without them (#115).
     */
    private static final Set<String> SKIP = new HashSet<>(Arrays.asList(
            "update_checked", "update_announced", "verifier", "verifier_len", "failed", "retry_after", "version",
            // #125: the pre-.30 phone-pairing credential in the backed-up "save" file:
            // TvTownApp drops it on launch, and a restore must never re-plant it.
            "phone_key", "phone_files_until"));

    /** Whether a key inside a backed-up file is never written to or restored from a backup. */
    static boolean skippedKey(String key) {
        return key != null && SKIP.contains(key);
    }

    private Backup() {
    }

    /** Whether a preference file name may appear in a backup at all (write and restore whitelist). */
    static boolean restorableFile(String name) {
        if (name == null) return false;
        for (String f : FILES) if (f.equals(name)) return true;
        return scopedFile(name);
    }

    /** Whether a name is an account-scoped IPTV user-data file (prefix + scope hash). */
    static boolean scopedFile(String name) {
        if (name == null) return false;
        for (String prefix : SCOPED_PREFIXES) {
            if (!name.startsWith(prefix)) continue;
            String scope = name.substring(prefix.length());
            // Library uses iptv_list_none before any account is set up.
            if ("iptv_list_".equals(prefix) && "none".equals(scope)) return true;
            if (scope.length() < 8 || scope.length() > 40) return false;
            for (int i = 0; i < scope.length(); i++) {
                char ch = scope.charAt(i);
                if (!(ch >= '0' && ch <= '9' || ch >= 'a' && ch <= 'f')) return false;
            }
            return true;
        }
        return false;
    }

    /**
     * The scoped files to back up: every scoped file already on disk (including scopes
     * of accounts no longer active, whose data would otherwise be stranded), plus the
     * current account's files even if some are still empty. Sorted for a stable file.
     */
    static List<String> scopedFiles(Collection<String> onDisk, @Nullable String currentScope) {
        Set<String> out = new TreeSet<>();
        if (onDisk != null) for (String name : onDisk) if (scopedFile(name)) out.add(name);
        if (currentScope != null && !currentScope.isEmpty())
            for (String prefix : SCOPED_PREFIXES) {
                String name = prefix + currentScope;
                if (scopedFile(name)) out.add(name);
            }
        return new ArrayList<>(out);
    }

    private static List<String> scopedFilesOnDisk(Context ctx) {
        List<String> names = new ArrayList<>();
        try {
            File dir = new File(ctx.getDataDir(), "shared_prefs");
            String[] files = dir.list();
            if (files != null) for (String f : files)
                if (f.endsWith(".xml")) names.add(f.substring(0, f.length() - 4));
        } catch (Exception ignored) {
            // Fail open: the current account's files below are still backed up.
        }
        String scope = null;
        try {
            IptvAccount account = IptvAccount.get(ctx);
            if (account != null) scope = account.scope;
        } catch (Exception ignored) { }
        return scopedFiles(names, scope);
    }

    /** Every kept setting as JSON: {"app":"TV Town","version":2,"files":{"home":{"key":{"t":"s","v":"…"}}}}. */
    static JSONObject toJson(Context ctx) throws Exception {
        JSONObject files = new JSONObject();
        List<String> names = new ArrayList<>(Arrays.asList(FILES));
        names.addAll(scopedFilesOnDisk(ctx));
        for (String name : names) {
            JSONObject f = new JSONObject();
            for (Map.Entry<String, ?> e : ctx.getSharedPreferences(name, Context.MODE_PRIVATE).getAll().entrySet()) {
                if (skippedKey(e.getKey())) continue;
                JSONObject v = value(e.getValue());
                if (v != null) f.put(e.getKey(), v);
            }
            files.put(name, f);
        }
        return new JSONObject().put("app", APP).put("version", FORMAT_VERSION).put("build", BuildConfig.VERSION_NAME)
                .put("time", System.currentTimeMillis()).put("files", files);
    }

    @Nullable
    static JSONObject value(Object v) throws Exception {
        if (v instanceof String) return new JSONObject().put("t", "s").put("v", v);
        if (v instanceof Boolean) return new JSONObject().put("t", "b").put("v", v);
        if (v instanceof Integer) return new JSONObject().put("t", "i").put("v", v);
        if (v instanceof Long) return new JSONObject().put("t", "l").put("v", v);
        if (v instanceof Float) {
            float f = (Float) v;
            // A non-finite float has no JSON form; skipping the one setting keeps the
            // rest of the backup writable instead of failing the whole save.
            if (Float.isNaN(f) || Float.isInfinite(f)) return null;
            return new JSONObject().put("t", "f").put("v", (double) f);
        }
        if (v instanceof Set) {
            JSONArray a = new JSONArray();
            for (Object x : (Set<?>) v) a.put(String.valueOf(x));
            return new JSONObject().put("t", "set").put("v", a);
        }
        return null;
    }

    /** Sentinel for a backup value whose type tag and payload do not agree. */
    static final Object INVALID = new Object();

    /**
     * Decode one typed backup value, strictly: the payload must actually be the JSON
     * type the tag claims (a string tag carrying a number is damage, not a setting to
     * coerce). Returns the Java value (String/Boolean/Integer/Long/Float/Set&lt;String&gt;)
     * or {@link #INVALID}.
     */
    static Object decodeValue(@Nullable JSONObject v) {
        if (v == null || !v.has("t") || !v.has("v") || v.isNull("v")) return INVALID;
        Object raw = v.opt("v");
        switch (v.optString("t")) {
            case "s": return raw instanceof String ? raw : INVALID;
            case "b": return raw instanceof Boolean ? raw : INVALID;
            case "i": {
                Long n = integral(raw);
                return n != null && n >= Integer.MIN_VALUE && n <= Integer.MAX_VALUE
                        ? Integer.valueOf(n.intValue()) : INVALID;
            }
            case "l": {
                Long n = integral(raw);
                return n != null ? n : INVALID;
            }
            case "f": {
                if (!(raw instanceof Number)) return INVALID;
                // #138: check the narrowed float, not only the double — a finite
                // double past the float range (1e40) narrows to Infinity, a value
                // the writer above skips as having no JSON form.
                float f = (float) ((Number) raw).doubleValue();
                return Float.isNaN(f) || Float.isInfinite(f) ? INVALID : Float.valueOf(f);
            }
            case "set": {
                if (!(raw instanceof JSONArray)) return INVALID;
                JSONArray a = (JSONArray) raw;
                Set<String> s = new HashSet<>();
                for (int i = 0; i < a.length(); i++) {
                    Object x = a.opt(i);
                    if (!(x instanceof String)) return INVALID;
                    s.add((String) x);
                }
                return s;
            }
            default: return INVALID;
        }
    }

    @Nullable
    private static Long integral(Object raw) {
        if (raw instanceof Integer || raw instanceof Long)
            return ((Number) raw).longValue();
        if (raw instanceof Number) {
            double d = ((Number) raw).doubleValue();
            // #138: the top bound is 2^63 spelled out — (double) Long.MAX_VALUE
            // rounds up to 2^63 itself, so "d > Long.MAX_VALUE" let exactly 2^63
            // through to saturate back to Long.MAX_VALUE on the cast.
            if (Double.isNaN(d) || Double.isInfinite(d) || d != Math.floor(d)
                    || d < Long.MIN_VALUE || d >= 9223372036854775808.0) return null;
            return (long) d;
        }
        return null;
    }

    /**
     * Whether a parsed backup may be applied: our app, a format version this build
     * reads (1 or 2), a files object holding at least one whitelisted file, and every
     * value in every whitelisted file strictly typed. Unknown file names are ignored
     * rather than fatal (they are never restored), so a backup carrying an extra file
     * from a newer build still restores its known data. Scoped IPTV records are
     * checked one step further — their readers expect strings (channel sort an int) —
     * so a type-damaged scoped file is rejected here instead of crashing a reader
     * later; the record JSON inside those strings is left to the readers, which
     * already fail open per record.
     */
    static boolean validBackup(@Nullable JSONObject root) {
        if (root == null) return false;
        // #125: app and version must be the JSON types a real backup carries, not
        // merely coerce to them (a string "2" or a double 2.0 is a crafted file).
        Object rawApp = root.opt("app");
        if (!(rawApp instanceof String) || !APP.equals(rawApp)) return false;
        Object rawVersion = root.opt("version");
        if (!(rawVersion instanceof Integer) && !(rawVersion instanceof Long)) return false;
        long version = ((Number) rawVersion).longValue();
        if (version != 1 && version != FORMAT_VERSION) return false;
        JSONObject files = root.optJSONObject("files");
        if (files == null) return false;
        boolean anyKnown = false;
        for (Iterator<String> it = files.keys(); it.hasNext(); ) {
            String name = it.next();
            if (!restorableFile(name)) continue;
            JSONObject f = files.optJSONObject(name);
            if (f == null) return false;
            anyKnown = true;
            for (Iterator<String> keys = f.keys(); keys.hasNext(); ) {
                String key = keys.next();
                Object decoded = decodeValue(f.optJSONObject(key));
                if (decoded == INVALID) return false;
                if (scopedFile(name) && !scopedValueTypeOk(name, key, decoded)) return false;
                // #129: a scoped record string that nests JSON without end would
                // overflow the reader parsing it back — refuse the whole backup.
                // #153: every file, not only scoped ones — the unscoped screensaver
                // art string is parsed back by the dream the same way.
                if (decoded instanceof String
                        && !recordJsonOk((String) decoded)) return false;
                if (!scopedFile(name) && !knownValueTypeOk(name, key, decoded)) return false;
            }
        }
        return anyKnown;
    }

    private static boolean scopedValueTypeOk(String file, String key, Object decoded) {
        if (file.startsWith("iptv_channels_"))
            return "sort".equals(key) ? decoded instanceof Integer : decoded instanceof String;
        return decoded instanceof String;
    }

    /**
     * The type each known key of an unscoped backed-up file is read back as (#125,
     * the scoped check's other half): a tag-consistent but reader-wrong value (the
     * language stored as an int) would otherwise be written and crash the reader
     * that expects its own type. Keys with no reader here (unknown, newer-build, or
     * {@link #SKIP} keys, which are dropped at apply) accept any properly typed
     * value, so a newer backup's extra settings still restore their known data.
     */
    private static boolean knownValueTypeOk(String file, String key, Object decoded) {
        switch (file) {
            case "features":
                return decoded instanceof Boolean;
            case "live_buffer":
                if ("enabled".equals(key)) return decoded instanceof Boolean;
                if ("mb".equals(key)) return decoded instanceof Integer;
                return true;
            case "player":
                return "aspect".equals(key) ? decoded instanceof Integer : true;
            case "tvtown_search":
                return "recent".equals(key) ? decoded instanceof String : true;
            case "screensaver":
                if ("kind".equals(key)) return decoded instanceof Integer;
                if ("art".equals(key)) return decoded instanceof String;
                if ("pictures".equals(key)) return decoded instanceof Boolean;
                return true;
            case "subtitle_style":
                if (key.endsWith("/size")) return decoded instanceof Integer;
                if (key.endsWith("/box")) return decoded instanceof Boolean;
                return true;
            case "launcher_restrictions":
                if (key.startsWith("lock/") || key.startsWith("hide/")) return decoded instanceof Boolean;
                if (key.startsWith("name/")) return decoded instanceof String;
                return true;
            case "home":
                return homeValueTypeOk(key, decoded);
            default:
                return true;
        }
    }

    private static boolean homeValueTypeOk(String key, Object decoded) {
        if (key.startsWith("fix:")) return decoded instanceof String;
        switch (key) {
            case "weather_lat":
            case "weather_lon":
                return decoded instanceof Float;
            case "cont_hidden":
            case "wl_hidden":
                return decoded instanceof Set;
            case "top_source":
            case "top_left":
            case "top_right":
            case "icon_pack":
            case "app_lang":
            case "voice_lang":
            case "weather_place":
            case "content_style":
            case "stream_country":
            case "my_languages":
            case "home_mode":
            case "carousel":
                return decoded instanceof String;
            case "wake_home":
            case "colour_keys":
            case "random_skip_watched":
            case "lite":
            case "lite_was_lighter":
            case "lite_was_simple":
            case "appearance_lighter":
            case "appearance_simple":
            case "discover_tab":
            case "welcomed":
            case "lookups_on_drive":
                return decoded instanceof Boolean;
            default:
                return true;
        }
    }

    /** Sentinel in a {@link #snapshotOf} map: the key was absent before the restore. */
    static final Object ABSENT = new Object();

    /**
     * The value each key a backup is about to overwrite holds right now (or
     * {@link #ABSENT}), so a failed apply can put every file back as it was (#125).
     * Pure over the two maps, so the snapshot decision unit-tests off the TV.
     */
    static Map<String, Object> snapshotOf(@Nullable Map<String, ?> current, @Nullable JSONObject backupFile) {
        Map<String, Object> snap = new LinkedHashMap<>();
        if (backupFile == null) return snap;
        for (Iterator<String> it = backupFile.keys(); it.hasNext(); ) {
            String key = it.next();
            if (skippedKey(key)) continue;
            snap.put(key, current != null && current.containsKey(key) ? copyValue(current.get(key)) : ABSENT);
        }
        return snap;
    }

    private static Object copyValue(Object v) {
        return v instanceof Set ? new HashSet<>((Set<?>) v) : v;
    }

    /** Writes a {@link #snapshotOf} map back: absent keys removed, held values restored. */
    static void restoreSnapshot(SharedPreferences.Editor ed, Map<String, Object> snapshot) {
        for (Map.Entry<String, Object> e : snapshot.entrySet()) {
            String key = e.getKey();
            Object v = e.getValue();
            if (v == ABSENT) ed.remove(key);
            else if (v instanceof String) ed.putString(key, (String) v);
            else if (v instanceof Boolean) ed.putBoolean(key, (Boolean) v);
            else if (v instanceof Integer) ed.putInt(key, (Integer) v);
            else if (v instanceof Long) ed.putLong(key, (Long) v);
            else if (v instanceof Float) ed.putFloat(key, (Float) v);
            else if (v instanceof Set) {
                @SuppressWarnings("unchecked") Set<String> s = (Set<String>) v;
                ed.putStringSet(key, new HashSet<>(s));
            } else ed.remove(key);
        }
    }

    /** Whether the MediaStore Downloads copy is worth trying: only when no direct place took the backup (#125). */
    static boolean mediaStoreFallback(boolean directPlaceSaved) {
        return !directPlaceSaved;
    }

    /**
     * Puts every setting in the backup back (settings not in it are left as they are).
     * Returns how many settings were applied, -1 when the backup is not a valid one
     * (nothing applied), or -2 when a commit failed part-way. Validation runs before
     * anything is written, so -1 never leaves a half-restore; on a failed commit the
     * files attempted so far are rolled back from the snapshot taken before applying
     * (#125), and -2 still tells the caller plainly that the restore did not complete
     * (a rollback commit can itself fail on the same full disk).
     */
    static int fromJson(Context ctx, JSONObject root) {
        if (!validBackup(root)) return -1;
        JSONObject files = root.optJSONObject("files");
        List<String> names = new ArrayList<>();
        for (Iterator<String> it = files.keys(); it.hasNext(); ) {
            String name = it.next();
            if (restorableFile(name)) names.add(name);
        }
        Collections.sort(names);
        Map<String, Map<String, Object>> prior = new LinkedHashMap<>();
        for (String name : names) {
            JSONObject f = files.optJSONObject(name);
            prior.put(name, snapshotOf(ctx.getSharedPreferences(name, Context.MODE_PRIVATE).getAll(), f));
        }
        int n = 0;
        for (int at = 0; at < names.size(); at++) {
            String name = names.get(at);
            JSONObject f = files.optJSONObject(name);
            SharedPreferences.Editor ed = ctx.getSharedPreferences(name, Context.MODE_PRIVATE).edit();
            for (Iterator<String> it = f.keys(); it.hasNext(); ) {
                String key = it.next();
                if (skippedKey(key)) continue;
                Object decoded = decodeValue(f.optJSONObject(key));
                if (decoded == INVALID) continue;   // validBackup already excluded this
                if (decoded instanceof String) ed.putString(key, (String) decoded);
                else if (decoded instanceof Boolean) ed.putBoolean(key, (Boolean) decoded);
                else if (decoded instanceof Integer) ed.putInt(key, (Integer) decoded);
                else if (decoded instanceof Long) ed.putLong(key, (Long) decoded);
                else if (decoded instanceof Float) ed.putFloat(key, (Float) decoded);
                else if (decoded instanceof Set) {
                    @SuppressWarnings("unchecked") Set<String> s = (Set<String>) decoded;
                    ed.putStringSet(key, s);
                } else continue;
                n++;
            }
            if (!ed.commit()) {
                for (int done = 0; done <= at; done++) {
                    String restoreName = names.get(done);
                    SharedPreferences.Editor undo = ctx.getSharedPreferences(restoreName, Context.MODE_PRIVATE).edit();
                    restoreSnapshot(undo, prior.get(restoreName));
                    undo.commit();
                }
                return -2;
            }
        }
        return n;
    }

    /** Where a backup can go or be found, best first: the drive (its TV Town folder, then TV Town's own folder on it), then the TV. */
    static List<File> places(Context ctx) {
        List<File> out = new ArrayList<>();
        File drive = DriveStore.anyDrive(ctx);   // needs All files access
        if (drive != null) out.add(new File(new File(drive, FOLDER), FILE_NAME));
        File[] dirs = ctx.getExternalFilesDirs(null);
        for (int i = 1; dirs != null && i < dirs.length; i++) if (dirs[i] != null) out.add(new File(dirs[i], FILE_NAME));
        out.add(new File(new File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), FOLDER), FILE_NAME));
        File own = ctx.getExternalFilesDir(null);
        out.add(new File(own != null ? own : ctx.getFilesDir(), FILE_NAME));
        return out;
    }

    /**
     * Writes the backup to the best place that takes it; returns where, or null. The
     * serialized backup is parsed back and validated before anything is written, so a
     * backup that could not be restored never replaces one that could.
     */
    @Nullable
    static String save(Context ctx) {
        byte[] data;
        try {
            String text = toJson(ctx).toString(1);
            if (!validBackup(new JSONObject(text))) return null;
            data = text.getBytes(StandardCharsets.UTF_8);
        } catch (Exception e) {
            return null;
        }
        boolean directSaved = false;
        for (File f : places(ctx)) {
            File dir = f.getParentFile();
            try {
                if (dir != null && !dir.isDirectory() && !dir.mkdirs()) throw new java.io.IOException(L10n.t("no folder"));
                writeReplacement(f, data);
                directSaved = true;
                return f.getAbsolutePath();
            } catch (Exception ignored) {
                // Try the next place.
            }
        }
        // #125: the MediaStore Downloads copy is a last resort, after every direct
        // place (TV Town's own folder included) has failed. Restore reads direct
        // paths only, so accepting a MediaStore copy first could report a saved
        // backup that no later restore can find.
        if (mediaStoreFallback(directSaved)) {
            String at = saveToDownloads(ctx, data);
            if (at != null) return at;
        }
        return null;
    }

    /** The least free space in which a backup save is still worth attempting (#119). */
    static final long MIN_SAVE_ROOM = 2L * 1024 * 1024;

    /**
     * Whether every place a backup could go holds less than {@code needed}
     * bytes. Pure over the usable-space figures, so the low-storage wording
     * decision is unit-testable off the TV (#119).
     */
    static boolean everyPlaceFull(long[] usableBytes, long neededBytes) {
        if (usableBytes == null || usableBytes.length == 0) return false;
        for (long u : usableBytes) if (u >= neededBytes) return false;
        return true;
    }

    /** Usable space at (or above) a path that may not exist yet: the nearest existing ancestor's figure. */
    static long usableSpace(@Nullable File f) {
        File x = f;
        while (x != null && !x.exists()) x = x.getParentFile();
        return x == null ? 0 : x.getUsableSpace();
    }

    /** Whether a failed save failed everywhere for want of space (#119): honest wording, not a generic failure. */
    static boolean placesFull(Context ctx) {
        List<File> ps = places(ctx);
        long[] usable = new long[ps.size()];
        for (int i = 0; i < ps.size(); i++) usable[i] = usableSpace(ps.get(i).getParentFile());
        return everyPlaceFull(usable, MIN_SAVE_ROOM);
    }

    /**
     * Deletes backup-write temp siblings a killed save left in this folder
     * (#128, #119(f)): {@link #writeReplacement}'s {@code finally} reaps every
     * handled failure, so any {@code .fanous-backup-*.tmp} here is residue.
     * Returns how many were removed. Pure file work on the given folder.
     */
    static int sweepTemps(File parent) {
        if (parent == null) return 0;
        File[] files = parent.listFiles((d, name) -> name.startsWith(".fanous-backup-") && name.endsWith(".tmp"));
        if (files == null) return 0;
        int removed = 0;
        for (File f : files) {
            //noinspection ResultOfMethodCallIgnored
            if (f.delete()) removed++;
        }
        return removed;
    }

    /** The save instant embedded in a backup text (its {@code time} field), or 0 when absent/damaged. Pure. */
    static long backupTime(String text) {
        if (text == null || !jsonDepthOk(text)) return 0;   // #129: never parse a stack-burst
        try {
            return new JSONObject(text).optLong("time", 0);
        } catch (Exception | StackOverflowError | OutOfMemoryError damaged) {
            return 0;
        }
    }

    /**
     * A restore candidate's effective time (#128, #125(8)): the earlier of its
     * embedded save time and its file mtime, so a file-manager copy that
     * resets mtimes cannot outrank a genuinely newer backup, while a crafted
     * future embedded time is clamped by the mtime to harmlessness. A missing
     * side falls back to the other. Pure.
     */
    static long candidateTime(long embeddedMs, long mtimeMs) {
        if (embeddedMs <= 0) return mtimeMs;
        if (mtimeMs <= 0) return embeddedMs;
        return Math.min(embeddedMs, mtimeMs);
    }

    /** Write a sibling and rename only after a complete synced write, preserving the old file on failure. */
    static void writeReplacement(File destination, byte[] data) throws java.io.IOException {
        File parent = destination.getParentFile();
        if (parent == null || !parent.isDirectory()) throw new java.io.IOException("Missing backup directory");
        sweepTemps(parent);   // #128 (#119(f))
        File temp = File.createTempFile(".fanous-backup-", ".tmp", parent);
        try {
            try (FileOutputStream out = new FileOutputStream(temp)) {
                out.write(data);
                out.getFD().sync();
            }
            if (!temp.renameTo(destination)) throw new java.io.IOException("Could not replace backup");
        } finally {
            if (temp.exists()) temp.delete();
        }
    }

    @Nullable
    private static String saveToDownloads(Context ctx, byte[] data) {
        if (Build.VERSION.SDK_INT < 29) return null;
        Uri uri = null;
        try {
            ContentValues cv = new ContentValues();
            cv.put(MediaStore.Downloads.DISPLAY_NAME, FILE_NAME);
            cv.put(MediaStore.Downloads.MIME_TYPE, "application/json");
            cv.put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/" + FOLDER);
            uri = ctx.getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv);
            if (uri == null) return null;
            try (OutputStream o = ctx.getContentResolver().openOutputStream(uri)) {
                if (o == null) throw new java.io.IOException("no stream");
                o.write(data);
            }
            return Environment.DIRECTORY_DOWNLOADS + "/" + FOLDER + "/" + FILE_NAME;
        } catch (Exception e) {
            // #129: a failed write must not leave its half-written row in Downloads.
            try { if (uri != null) ctx.getContentResolver().delete(uri, null, null); }
            catch (Exception ignored) { }
            return null;
        }
    }

    /**
     * Restore candidates among the given places, newest first: readable regular files
     * under the size cap, de-duplicated by path, ties keeping place order.
     */
    static List<File> candidates(List<File> places) {
        List<File> out = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (File f : places) {
            if (f == null || !seen.add(f.getAbsolutePath())) continue;
            if (f.isFile() && f.canRead() && f.length() < MAX_BACKUP_BYTES) out.add(f);
        }
        // Stable sort: equal timestamps keep the better place first.
        out.sort((a, b) -> Long.compare(b.lastModified(), a.lastModified()));
        return out;
    }

    /** The newest backup found, or null. */
    @Nullable
    static File find(Context ctx) {
        List<File> found = candidates(places(ctx));
        return found.isEmpty() ? null : found.get(0);
    }

    /**
     * The first candidate text that parses as a valid backup, or null. Unparseable,
     * foreign, future-version and type-damaged candidates are skipped, so a damaged
     * newest backup falls back to an older valid one instead of failing the restore.
     */
    @Nullable
    static JSONObject firstValid(Iterator<String> texts) {
        while (texts.hasNext()) {
            String text = texts.next();
            if (text == null || !jsonDepthOk(text)) continue;   // #129
            try {
                JSONObject root = new JSONObject(text);
                if (validBackup(root)) return root;
            } catch (Exception | StackOverflowError | OutOfMemoryError damaged) {
                // Try the next candidate.
            }
        }
        return null;
    }

    /**
     * Restores the newest valid backup found, falling back to older valid backups
     * when the newest is damaged. Returns how many settings were applied, -1 when no
     * valid backup was found (nothing applied), or -2 when applying failed part-way.
     * Once a valid backup has been chosen and applying it fails with -2, older
     * backups are not applied on top of the partial restore.
     */
    /**
     * One candidate's text, read under a hard byte cap re-checked while reading
     * (#129): {@link #candidates} sized the file when listed, but a file swapped
     * or grown since must not turn the restore's allocation unbounded. Null when
     * unreadable or over the cap. Package-private for tests on real temp files.
     */
    @Nullable
    static String readBounded(@Nullable File f, int capBytes) {
        if (f == null || capBytes < 0) return null;
        try (FileInputStream in = new FileInputStream(f)) {
            java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream(Math.min(capBytes, 1 << 20));
            byte[] buf = new byte[8192];
            for (int n; (n = in.read(buf)) > 0; ) {
                if (out.size() + n > capBytes) return null;
                out.write(buf, 0, n);
            }
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        } catch (Exception unreadable) {
            return null;
        }
    }

    static int restore(Context ctx) {
        // #128 (#125(8)): order by effective candidate time (embedded save time
        // clamped by mtime), not mtime alone — a copy that resets mtimes must
        // not outrank a newer backup. Stable: equal times keep place order.
        // #129: each candidate is read once for its time and discarded, then
        // re-read in order until one validates — never every candidate's text
        // in memory at once (several 20 MB texts OOM a 32-bit TV), and never
        // the old comparator re-parsing each text per comparison.
        List<File> files = candidates(places(ctx));
        List<Long> times = new ArrayList<>(files.size());
        for (File f : files) {
            String text = readBounded(f, MAX_BACKUP_BYTES);
            times.add(candidateTime(backupTime(text), f.lastModified()));
        }
        List<Integer> order = new ArrayList<>(files.size());
        for (int i = 0; i < files.size(); i++) order.add(i);
        order.sort((a, b) -> Long.compare(times.get(b), times.get(a)));
        for (int i : order) {
            JSONObject root = firstValid(Collections.singletonList(readBounded(files.get(i), MAX_BACKUP_BYTES)).iterator());
            if (root != null) return fromJson(ctx, root);
        }
        return -1;
    }
}
