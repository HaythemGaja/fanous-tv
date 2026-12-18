package com.nareshjagriya.tvtown;

import android.content.Context;
import java.io.IOException;
import java.text.Normalizer;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Relate public chart entries to the active account while keeping public and playable IDs separate. */
final class Services {
    private Services() {}
    private static final String TAG = "(?:2160p|1080[pi]|720p|480p|4k|uhd|fhd|hd|sd|hdr(?:10\\+?)?|dv|hevc|x26[45]|h[.]?26[45]|web[ .-]?dl|blu[ .-]?ray|multi|dubbed|dual[ .-]?audio|remux)";
    private static final Pattern QUALITY = Pattern.compile("(?i)(?:[\\s._|·:-]+|\\s*[\\[(])" + TAG + "[\\])]?$");
    private static final String LANGUAGE = "(?:EN|ENG|US|UK|AR|ARA|FR|FRA|DE|DEU|ES|IT|PT|TR|NL|HI|MULTI)";
    private static final Pattern PREFIX = Pattern.compile("(?i)^\\s*(?:\\|"+LANGUAGE+"\\||\\["+LANGUAGE+"\\]|"+LANGUAGE+"\\s*[|:])\\s*");
    private static final Pattern YEAR = Pattern.compile("(?:\\s*[\\[(]((?:19|20)\\d{2})[\\])]|[\\s._-]+((?:19|20)\\d{2}))$");
    private static final int NEXT_YEAR = Calendar.getInstance().get(Calendar.YEAR) + 1;
    /** Longest name the two $-anchored cleaning patterns run on (#155): both retry at every
     *  position of a long separator run, so a crafted 12,000-space name took ~15 s on this
     *  host (longer, minutes) inside the sync transaction. Real names stay far under it —
     *  the same bound the episode patterns take (#153). */
    private static final int MAX_REGEX_NAME = 512;
    private static final Pattern MARKS = Pattern.compile("\\p{M}+");
    private static final Pattern BREAKS = Pattern.compile("[^\\p{L}\\p{N}]+");

    static final class Name {
        final String text, key, literal, literalText;
        final int year;
        Name(String label, int releaseYear) {
            String clean = label == null ? "" : label.trim();   // #127 sweep: NULL legacy names index here
            String previous;
            int passes = 0;
            do {
                previous = clean;
                String stripped = clean.length() <= MAX_REGEX_NAME ? QUALITY.matcher(clean).replaceFirst("") : clean;
                clean = PREFIX.matcher(stripped.trim()).replaceFirst("").trim();
                // #153: one pass strips one prefix, so a name of repeated prefixes
                // ("EN|" x 16,000) made cleaning quadratic inside the sync
                // transaction. Real chains need a handful; sixteen is generous.
            } while (!clean.equals(previous) && ++passes < 16);
            literalText = clean;
            literal = normalize(clean);
            Matcher match = clean.length() <= MAX_REGEX_NAME ? YEAR.matcher(clean) : null;
            if (match != null && match.find() && match.start() > 0) {
                int candidate = Integer.parseInt(match.group(1) != null ? match.group(1) : match.group(2));
                if (candidate <= NEXT_YEAR && (releaseYear == 0 || releaseYear == candidate)) {
                    if (releaseYear == 0) releaseYear = candidate;
                    clean = clean.substring(0, match.start()).trim();
                }
            }
            text = clean;
            key = normalize(clean);
            year = releaseYear;
        }
    }

    /**
     * The credit names in a provider cast/director string (#153): at most 128
     * pieces, scanned without splitting the whole string first — a crafted
     * 8 MB cast split into millions of objects on the sync and title-open
     * paths. Pieces are raw (callers trim/normalize as before); a trailing
     * separator yields a trailing empty piece, which both callers skip.
     * Pure.
     */
    static List<String> creditNames(String credits) {
        List<String> out = new ArrayList<>();
        if (credits == null) return out;
        int start = 0;
        for (int i = 0; i <= credits.length() && out.size() < 128; i++) {
            if (i == credits.length() || credits.charAt(i) == ',' || credits.charAt(i) == ';' || credits.charAt(i) == '|') {
                out.add(credits.substring(start, i));
                start = i + 1;
            }
        }
        return out;
    }

    /**
     * Longest provider/restored string that may ride in an Intent extra or a
     * stored record whole (#157): {@link #capField} cuts past it. A Binder
     * transaction caps at ~1 MB, so one MB-class title/group/cast field from a
     * crafted catalog, backup or panel document crashed the launch that
     * carried it; real names, groups and addresses are far under the bound.
     */
    static final int MAX_FIELD_CHARS = 4096;

    /** {@code s} cut to {@link #MAX_FIELD_CHARS}, null staying null. Pure. */
    static String capField(String s) {
        return s == null || s.length() <= MAX_FIELD_CHARS ? s : s.substring(0, MAX_FIELD_CHARS);
    }

    static boolean distinctive(String key) {
        return key.length() >= 9 && key.indexOf(' ') > 0;
    }

    private static final Pattern PUBLIC_ID = Pattern.compile("(?:https?://(?:www[.])?themoviedb[.]org/(movie|tv)/)?([1-9][0-9]{0,8})(?:[-/?#].*)?");
    static int publicId(String kind, String... values) {
        for (String value : values) {
            if (value == null) continue;   // #129: a missing field is skipped, never a crash
            Matcher m = PUBLIC_ID.matcher(value);
            if (m.matches() && (m.group(1) == null || m.group(1).equals(kind))) return Integer.parseInt(m.group(2));
        }
        return 0;
    }

    static String normalize(String name) {
        if (name == null) return "";   // #127 sweep: a NULL catalog cell reaches here through legacy rows
        // NFKD, not NFD (#123): the same compatibility folding SearchMatch.plain applies, so an
        // Arabic presentation form or a ligature tokenizes identically on the SQL path and on
        // the keyboard path instead of drifting apart (#117 shared the Arabic fold; this shares
        // the decomposition too). Stored match/literal names re-fold on the next catalog sync.
        String plain = Normalizer.normalize(name, Normalizer.Form.NFKD).toLowerCase(Locale.ROOT);
        // Arabic-letter folding is shared with SearchMatch.plain (#117: the chain once
        // lived in both and drifted, #113). Folding here covers the SQL search path
        // (FTS tokens, match/literal names, credits) and every cleaned-name identity
        // (failover keys, channel pins) alike.
        plain = SearchMatch.foldArabic(plain);
        return BREAKS.matcher(MARKS.matcher(plain).replaceAll("")).replaceAll(" ").trim();
    }

    /** Metadata has no player URL, IPTV account, provider ID or episode identity. */
    static final class Person {
        final String name, photo;
        final int id;
        Person(String name,String photo) { this(name,photo,0); }
        Person(String name,String photo,int id) { this.name=capField(name);this.photo=photo;this.id=id; }   // #157: a cast name rides in the person-search Intent extra
    }

    static final class Metadata {
        final String kind, name, original;
        final int tmdbId, year;
        String plot = "", poster, backdrop, genres = "", cast = "";
        /** #86: a real widescreen scene for the background when no distinct backdrop is held. */
        String scene;
        /** #86 logos: TMDB's transparent title graphic, preferred over typed type on the hero. */
        String logo;
        boolean allowUndated = true;
        String chartSource = "";
        int runtime;
        /** Full release instant (epoch ms, 0 = unknown) for Remind me (#42). */
        long releaseMs;
        double rating;
        final List<String> genreCodes=new ArrayList<>();
        final List<Person> people = new ArrayList<>();
        Metadata(String kind, int tmdbId, String name, String original, int year) {
            this.kind = kind;
            this.tmdbId = tmdbId;
            this.name = name;
            this.original = original;
            this.year = year;
        }
        void fill(Catalog.Title t) {
            if (t.tmdbId == 0) t.tmdbId = tmdbId;
            if (t.releaseMs == 0) t.releaseMs = releaseMs;
            if (t.overview.isEmpty()) t.overview = plot;
            if (t.runtime == 0) t.runtime = runtime;
            if (t.rating <= 0 && rating > 0 && rating <= 10) t.rating = rating;
            if (t.genres.isEmpty()) t.genres = genres;
            if (t.cast.isEmpty()) t.cast = cast;
            if (!people.isEmpty()) t.people = Collections.unmodifiableList(new ArrayList<>(people));
            if (backdrop != null && (t.backdropUrl == null || t.backdropUrl.equals(t.posterUrl))) t.backdropUrl = backdrop;
            if (t.posterUrl == null) t.posterUrl = poster;
            if (poster != null) t.extraPoster = poster;
            if (backdrop != null) t.extraArt = backdrop;
            if (scene != null) t.sceneArt = scene;   // #86: fallback only — heroBackdrop ranks it last
            if (logo != null && t.logoUrl == null) t.logoUrl = logo;   // #86: title art for the hero
        }
    }

    static Metadata match(List<Metadata> candidates, String kind, int providerTmdbId, Name name) {
        Metadata found = null;
        for (Metadata m : candidates) {
            if (!kind.equals(m.kind)) continue;
            if (providerTmdbId > 0) {
                if (m.tmdbId == providerTmdbId) return m;
                continue;
            }
            String primary = normalize(m.name), original = normalize(m.original);
            boolean equal = !name.key.isEmpty() && (name.key.equals(primary) || name.key.equals(original));
            boolean literal = distinctive(name.literal) && (name.literal.equals(primary) || name.literal.equals(original));
            // #123: the literal spelling carries the year the key stripped, so it may only
            // vouch for a candidate of that same year — a namesake whose name happens to end
            // in the same digits is a different release, and wrong art is worse than none.
            if (!(equal && (name.year == m.year && name.year > 0 || name.year == 0 && distinctive(name.key))
                    || literal && !name.literal.equals(name.key) && name.year == m.year)) continue;
            if (found != null && (m.tmdbId == 0 || found.tmdbId != m.tmdbId)) return null;
            found = m;
        }
        return found;
    }

    private static String chartKey = "";
    private static volatile int settingsVersion;
    private static final Map<String, List<Metadata>> chartsByKind = new HashMap<>();

    static void clearCharts() { settingsVersion++; }

    /**
     * The fetched charts, held for the life of the process. Manual-only (#24): the
     * cache used to expire after three hours and quietly re-fetch TMDB/JustWatch —
     * now nothing re-fetches until Refresh data (or a TMDB/language setting change)
     * bumps the version through clearCharts(). The first fetch in a process is the
     * shelves' initial load, reached only when no stored snapshot exists.
     */
    private static synchronized List<Metadata> charts(Context c, String requestedKind) {
        String key = Lang.tmdb() + "/" + Style.country() + "/" + settingsVersion;
        if (!key.equals(chartKey)) {
            chartsByKind.clear();
            chartKey = key;
        }
        List<Metadata> result = new ArrayList<>();
        for (String kind : new String[]{Iptv.MOVIE, Iptv.SERIES}) {
            if (requestedKind != null && !kind.equals(requestedKind)) continue;
            List<Metadata> entries = chartsByKind.get(kind);
            if (entries == null) {
                String token = Tmdb.token(c);
                entries = Collections.emptyList();
                String source = "TMDB";
                if (!token.isEmpty()) {
                    try { entries = Tmdb.trending(c, token, kind); } catch (IOException ignored) { }
                }
                if (entries.isEmpty()) {
                    source = "JustWatch";
                    try { entries = JustWatch.fetch(null, kind); } catch (IOException ignored) { }
                }
                for (Metadata m : entries) m.chartSource = source;
                if (!entries.isEmpty()) {
                    guardRemakes(entries);
                    chartsByKind.put(kind, entries);
                }
            }
            result.addAll(entries);
        }
        return result;
    }

    static void guardRemakes(List<Metadata> chart) {
        Map<String, Set<String>> editions = new HashMap<>();
        for (Metadata m : chart) {
            for (String key : new String[]{normalize(m.name),normalize(m.original)}) {
                if (!key.isEmpty()) editions.computeIfAbsent(m.kind + "/" + key, k -> new HashSet<>())
                        .add(m.tmdbId > 0 ? "id/" + m.tmdbId : "year/" + m.year);
            }
        }
        for (Metadata m : chart) {
            for (String name : new String[]{m.name,m.original}) {
                Set<String> ids = editions.get(m.kind + "/" + normalize(name));
                if (ids != null && ids.size() > 1) m.allowUndated = false;
            }
        }
    }

    /**
     * One rebuild attempt per shelf per manual-refresh generation while browsing:
     * if the rebuild after a Refresh data fails (offline), the stored shelf is served
     * and browsing does not re-request until the next Refresh data. Process-lifetime
     * only — a restart may retry once, as an initial load would.
     */
    private static final Set<String> rebuildAttempted = Collections.synchronizedSet(new HashSet<>());

    private static boolean claimRebuildAttempt(Iptv db, String shelf, long generation) {
        return rebuildAttempted.add(db.account.scope + "/" + shelf + "/" + generation);
    }

    static List<Catalog.Title> trending(Iptv db, int limit) {
        return trending(db, null, limit);
    }

    static List<Catalog.Title> trending(Iptv db, String kind, int limit) {
        String shelf = "trend-" + kind + "-" + limit;
        String signature = ShelfSnapshot.signature(db);
        ShelfSnapshot saved = ShelfSnapshot.readAny(db, shelf);
        long manual = ShelfSnapshot.manualGeneration(db);
        // Stored data as-is (#24/R6): signature drift alone never re-matches or
        // re-fetches; only an empty store or an advanced manual generation rebuilds.
        RefreshCore.Decision decision = RefreshCore.decide(saved != null,
                saved == null ? 0 : saved.generation, manual,
                null, signature);
        if (decision == RefreshCore.Decision.SERVE_STORED) return withoutSuggestions(db, saved.titles);   // #192: dismissed/watched titles leave a stored shelf on read
        if (decision == RefreshCore.Decision.MANUAL_REFRESH
                && !claimRebuildAttempt(db, shelf, manual)) return withoutSuggestions(db, saved.titles);
        List<Catalog.Title> result = buildTrending(db, kind, limit);
        if (result.isEmpty()) return saved != null ? withoutSuggestions(db, saved.titles) : result;
        ShelfSnapshot.save(db, shelf, signature, result);
        return result;
    }

    /** Fetches the chart and matches it locally; empty means the fetch produced nothing usable. */
    private static List<Catalog.Title> buildTrending(Iptv db, String kind, int limit) {
        List<Catalog.Title> result = new ArrayList<>();
        if (limit <= 0) return result;   // #136: a limit of nothing asks for nothing (was: one title)
        Set<String> seen = new HashSet<>(), unavailable = new HashSet<>();
        Set<String> watched = watchedKeys(db.context, db.account.scope);   // #192: watched/dismissed titles never trend here
        Set<String> hiddenKeys = NotInterested.keys(db.context), hiddenTmdb = NotInterested.tmdbKeys(db.context);
        for (Metadata m : charts(db.context, kind)) {
            if ((kind != null && !m.kind.equals(kind)) || unavailable.contains(m.kind)) continue;
            if (m.tmdbId > 0 && hiddenTmdb.contains(m.kind + "/" + m.tmdbId)) continue;
            try {
                Catalog.Title local = db.match(m);
                if (local == null || !seen.add(local.key())) continue;
                if (NotInterested.matchesHidden(local, hiddenKeys, hiddenTmdb)
                        || watched.contains(local.type + "/" + local.id)) continue;
                m.fill(local);
                result.add(local);
                if (result.size() >= limit) break;
            } catch (IOException offline) { unavailable.add(m.kind); }
        }
        return result;
    }

    /** One chart shelf build: titles plus whether availability was actually checked locally. */
    private static final class ChartBuild {
        final List<Catalog.Title> titles;
        final boolean checked;
        /** True when the chart itself came from the stored snapshot (fetch failed, re-matched locally). */
        final boolean rematchedStored;
        ChartBuild(List<Catalog.Title> titles, boolean checked, boolean rematchedStored) {
            this.titles = titles;
            this.checked = checked;
            this.rematchedStored = rematchedStored;
        }
    }

    /**
     * Builds a chart shelf from a fresh fetch. When the fetch yields nothing and a
     * stored chart exists, the stored chart metadata is re-matched against the current
     * catalog instead — only ever called on initial load or manual refresh, never on
     * signature drift (R6). Returns null when neither source produced a chart.
     */
    private static ChartBuild buildChart(Iptv db, String kind, String shelf) {
        List<Metadata> feed = charts(db.context, kind);
        boolean rematched = false;
        if (feed.isEmpty()) {
            feed = ShelfSnapshot.chartMetadata(db, shelf);
            rematched = feed != null;
        }
        if (feed == null || feed.isEmpty()) return null;
        return matchChart(db, kind, feed, rematched);
    }

    /** Discover shows the fetched chart in source order, including metadata-only entries. */
    static List<Catalog.Title> chartWithAvailability(Iptv db, String kind) {
        if (Access.hidden(db.context, kind)) return Collections.emptyList();
        String shelf = "availability-" + kind;
        String signature = ShelfSnapshot.signature(db);
        ShelfSnapshot saved = ShelfSnapshot.readAny(db, shelf);
        long manual = ShelfSnapshot.manualGeneration(db);
        RefreshCore.Decision decision = RefreshCore.decide(saved != null,
                saved == null ? 0 : saved.generation, manual, null, signature);
        // #192: the trending charts are suggestion shelves — dismissed and watched
        // titles leave on every read, stored snapshot or fresh build alike.
        if (decision == RefreshCore.Decision.SERVE_STORED) return withoutSuggestions(db, saved.titles);
        if (decision == RefreshCore.Decision.MANUAL_REFRESH
                && !claimRebuildAttempt(db, shelf, manual)) return withoutSuggestions(db, saved.titles);
        ChartBuild built = buildChart(db, kind, shelf);
        if (built == null || built.titles.isEmpty())
            return saved != null ? withoutSuggestions(db, saved.titles) : Collections.emptyList();
        // Unchecked availability (catalog unreachable) is shown honestly as UNKNOWN
        // but never persisted over a checked snapshot.
        if (built.checked) ShelfSnapshot.save(db, shelf, signature, built.titles);
        else if (saved != null) return withoutSuggestions(db, saved.titles);
        return withoutSuggestions(db, built.titles);
    }

    /** "yyyy-MM-dd" (TMDB) → UTC-midnight epoch ms; 0 for anything else. Pure. */
    static long dateMs(String date) {
        if (date == null || !date.matches("[0-9]{4}-[0-9]{2}-[0-9]{2}")) return 0;
        try {
            return java.time.LocalDate.parse(date).atStartOfDay(java.time.ZoneOffset.UTC).toInstant().toEpochMilli();
        } catch (java.time.DateTimeException invalid) { return 0; }
    }

    /** Epoch ms → "yyyy-MM-dd" (UTC); "" when unknown. UTC pairs with {@link #dateMs} release dates. */
    static String dateText(long epochMs) {
        if (epochMs <= 0) return "";
        java.time.LocalDate date = java.time.LocalDate.ofInstant(
                java.time.Instant.ofEpochMilli(epochMs), java.time.ZoneOffset.UTC);
        // #142: an instant outside dateMs's four-digit years renders verbatim
        // ("+273792670-09-13") — a crafted reminder date displayed exactly that.
        // No long overflows LocalDate, so this refuses the display, never a crash.
        return date.getYear() > 9999 ? "" : date.toString();
    }

    /**
     * The TV-local start (midnight in {@code zone}) of the calendar date a
     * UTC-midnight release instant carries (#128, #124(1)): a reminder for a
     * TMDB date fires when that date begins on this TV, not at UTC midnight —
     * a UTC− TV was told the evening before its local date, a UTC+ TV late on
     * the day. Only an exact UTC-midnight instant (the shape {@link #dateMs}
     * always produces) is re-read this way; any other instant is returned
     * unchanged, so the stored/displayed release date keeps its UTC pairing
     * ({@link #dateText}) and only the firing instant moves. A DST gap at
     * midnight resolves the way {@code LocalDate.atStartOfDay} resolves it.
     * Pure; 0 stays 0.
     */
    static long localStartMs(long utcMidnightMs, java.time.ZoneId zone) {
        if (utcMidnightMs <= 0 || zone == null) return utcMidnightMs;
        if (utcMidnightMs % 86_400_000L != 0) return utcMidnightMs;
        java.time.LocalDate date = java.time.LocalDate.ofInstant(
                java.time.Instant.ofEpochMilli(utcMidnightMs), java.time.ZoneOffset.UTC);
        try {
            return date.atStartOfDay(zone).toInstant().toEpochMilli();
        } catch (ArithmeticException overflow) {
            // #144: a crafted midnight within one zone shift of the long ceiling
            // (the largest midnight multiple sits 7.2 h below it) retimes past
            // Long.MAX_VALUE in a western zone and overflowed out of
            // released()/due() — saturate instead: the firing instant stays
            // unreachable, exactly as the honest huge date never fired (#142).
            return Long.MAX_VALUE;
        }
    }

    /** Epoch ms → "yyyy-MM-dd" in the TV's own zone (#113): wall-clock moments (a refresh
     *  that just ran) read as the day they happened, not the UTC day. Release-date
     *  instants stay on {@link #dateText}. "" when unknown. */
    static String localDateText(long epochMs) {
        if (epochMs <= 0) return "";
        java.time.LocalDate date = java.time.LocalDate.ofInstant(java.time.Instant.ofEpochMilli(epochMs),
                java.util.TimeZone.getDefault().toZoneId());
        return date.getYear() > 9999 ? "" : date.toString();   // #142: as dateText — four-digit years only
    }

    static String airDateKey(java.time.ZonedDateTime day) {
        return day.toLocalDate() + "/" + day.getZone().getId();
    }

    static List<Catalog.Title> airingToday(Iptv db, java.time.ZonedDateTime day) throws IOException {
        if (Access.hidden(db.context, Iptv.SERIES)) return Collections.emptyList();
        String shelf = "availability-airing-today";
        String signature = ShelfSnapshot.signature(db) + "/" + airDateKey(day);
        ShelfSnapshot saved = ShelfSnapshot.readAny(db, shelf);
        long manual = ShelfSnapshot.manualGeneration(db);
        // Stored shelf served as-is until Refresh data — a new calendar day (signature
        // drift) does not refetch or re-match on its own (R6).
        RefreshCore.Decision decision = RefreshCore.decide(saved != null,
                saved == null ? 0 : saved.generation, manual, null, signature);
        if (decision == RefreshCore.Decision.SERVE_STORED) return saved.titles;
        if (decision == RefreshCore.Decision.MANUAL_REFRESH
                && !claimRebuildAttempt(db, shelf, manual)) return saved.titles;
        ChartBuild built;
        try {
            built = buildAiring(db, day);
        } catch (IOException unavailable) {
            if (saved != null) return saved.titles;   // offline refresh keeps the old shelf (R13)
            throw unavailable;
        }
        if (built == null) return saved != null ? saved.titles : Collections.emptyList();
        if (built.titles.isEmpty()) return saved != null ? saved.titles : built.titles;
        if (built.checked) ShelfSnapshot.save(db, shelf, signature, built.titles);
        else if (saved != null) return saved.titles;
        return built.titles;
    }

    /** Fetches today's airing feed and matches it; null when no TMDB connection is configured. */
    private static ChartBuild buildAiring(Iptv db, java.time.ZonedDateTime day) throws IOException {
        String token = Tmdb.token(db.context);
        if (token.isEmpty()) return null;
        List<Metadata> feed = Tmdb.airingToday(db.context, token, day);
        for (Metadata m : feed) m.chartSource = "TMDB";
        guardRemakes(feed);
        return matchChart(db, Iptv.SERIES, feed, false);
    }

    private static ChartBuild matchChart(Iptv db, String kind, List<Metadata> feed, boolean rematchedStored) {
        List<Catalog.Title> result = new ArrayList<>();
        String visibility = db.visible(kind);
        boolean checked = true;
        try { db.prepareChart(kind); }
        catch (IOException offline) { checked = false; }
        Set<String> seen = new HashSet<>();
        for (Metadata m : feed) {
            if (!kind.equals(m.kind) || m.name.isEmpty()) continue;
            Catalog.Title local = checked ? db.matchIndexed(m, visibility) : null;
            if (local == null && !visibility.isEmpty()) {
                // A hidden title must not reappear through its public metadata.
                if (!checked || db.matchIndexed(m, "") != null) continue;
            }
            // Kids mode (#39): unapproved public chart cards never appear.
            if (local == null && GuestMode.enabled(db.context)) continue;
            Catalog.Title card = chartCard(m, local, checked);
            String publicKey = m.tmdbId > 0 ? String.valueOf(m.tmdbId) : normalize(m.name) + "/" + m.year;
            if (seen.add(publicKey)) result.add(card);
        }
        return new ChartBuild(result, checked, rematchedStored);
    }

    static Catalog.Title chartCard(Metadata m, Catalog.Title local, boolean checked) {
        Catalog.Title card = local;
        if (card == null) {
            String fullDate = dateText(m.releaseMs);
            card = new Catalog.Title(0, m.kind, m.name, m.plot, !fullDate.isEmpty() ? fullDate : m.year > 0 ? String.valueOf(m.year) : "", m.rating);
            card.releaseMs = m.releaseMs;
            card.availability = checked ? Catalog.Availability.NO_MATCH : Catalog.Availability.UNKNOWN;
            card.detailed = true;
        } else {
            card.availability = Catalog.Availability.IN_LIBRARY;
        }
        card.chartSource = m.chartSource;
        m.fill(card);
        return card;
    }

    static List<Catalog.Title> forYou(Iptv db, int limit) throws IOException {
        return forYou(db,limit,false);
    }

    /**
     * For You (R6): the snapshot is persisted and served whether or not an Access
     * pattern is set. Storing is not leaking — the stored list is filtered on every
     * read (hidden kinds/titles/groups in {@link ShelfSnapshot#readAny}, locked or
     * since-watched titles here), exactly as a fresh build filters its picks. Remote
     * suggestions are fetched only on the initial load (no snapshot) or on manual
     * refresh (advanced generation); browsing and history changes never re-request.
     */
    static List<Catalog.Title> forYou(Iptv db, int limit, boolean localOnly) throws IOException {
        ShelfSnapshot stored = ShelfSnapshot.readAny(db, "for-you");
        long manual = ShelfSnapshot.manualGeneration(db);
        RefreshCore.Decision decision = RefreshCore.decide(stored != null,
                stored == null ? 0 : stored.generation, manual, null, ShelfSnapshot.signature(db));
        if (stored != null && (localOnly || decision == RefreshCore.Decision.SERVE_STORED)) {
            List<Catalog.Title> served = filterStoredForYou(db, stored, limit);
            if (!served.isEmpty()) return served;
            // Everything stored is now restricted or watched: re-rank locally from the
            // stored catalog (no fetch, and the snapshot is not overwritten).
            return buildForYou(db, limit, localOnly, false, false, stored);
        }
        if (stored != null && decision == RefreshCore.Decision.MANUAL_REFRESH
                && !claimRebuildAttempt(db, "for-you", manual))
            return filterStoredForYou(db, stored, limit);
        List<Catalog.Title> built = buildForYou(db, limit, localOnly, !localOnly, !localOnly, stored);
        if (built.isEmpty() && stored != null) return filterStoredForYou(db, stored, limit);
        return built;
    }

    /** Stored For You picks as they may be shown now: permitted, unwatched, not dismissed, capped. */
    private static List<Catalog.Title> filterStoredForYou(Iptv db, ShelfSnapshot stored, int limit) {
        Context c = db.context;
        List<IptvProgress> history = IptvProgress.history(c, db.account.scope);
        Set<String> watched = new HashSet<>();
        for (IptvProgress entry : history) {
            String kind = entry.seriesId > 0 ? Iptv.SERIES : entry.kind;
            int id = entry.seriesId > 0 ? entry.seriesId : entry.id;
            watched.add(kind + "/" + id);
        }
        Set<String> hiddenKeys = NotInterested.keys(c), hiddenTmdb = NotInterested.tmdbKeys(c);   // #192
        List<Catalog.Title> out = new ArrayList<>();
        for (Catalog.Title t : stored.titles) {
            if (watched.contains(t.type + "/" + t.id)) continue;
            if (NotInterested.matchesHidden(t, hiddenKeys, hiddenTmdb)) continue;
            if (!Access.permitted(c, Access.content(t.iptvScope, t.type, t.id, t.iptvGroup))) continue;
            out.add(t);
        }
        // #192: rank before the cap, so a boosted stored pick can take a slot.
        List<Catalog.Title> profile = profileTitles(db, history);
        Set<String> skipGenres = new HashSet<>(), skipCast = new HashSet<>();
        skipProfiles(c, skipGenres, skipCast);
        out = rankedSuggestions(out, watched, hiddenKeys, hiddenTmdb,
                genreProfile(profile), skipGenres, castProfile(profile), skipCast);
        return out.size() > limit ? new ArrayList<>(out.subList(0, Math.max(0, limit))) : out;
    }

    /**
     * Builds For You picks. {@code fetchSuggestions} is true only for the initial load
     * and manual refresh; {@code saveResult} persists the snapshot (never for the
     * local-only preview or a local re-rank). {@code previous} is the stored snapshot
     * being replaced, used to rank local picks when no remote feed is fetched.
     */
    private static List<Catalog.Title> buildForYou(Iptv db, int limit, boolean localOnly,
                                                   boolean fetchSuggestions, boolean saveResult,
                                                   ShelfSnapshot previous) throws IOException {
        Context c = db.context;
        String token = Tmdb.token(c);
        List<Catalog.Title> out = new ArrayList<>();
        if (limit <= 0) return out;   // #137: a limit of nothing asks for nothing (the no-seeds branch below broke on out.size() == limit, which a negative limit never reaches)

        List<IptvProgress> history = IptvProgress.history(c, db.account.scope);
        Set<String> hiddenKeys = NotInterested.keys(c), hiddenTmdb = NotInterested.tmdbKeys(c);   // #192
        List<Catalog.Title> profile = profileTitles(db, history);   // #192: the watched profile (genres/cast)
        Set<String> skipGenres = new HashSet<>(), skipCast = new HashSet<>();
        skipProfiles(c, skipGenres, skipCast);   // #192: the not-interested demotion profile
        Set<String> visited = new HashSet<>(), watched = new HashSet<>(), publicIds = new HashSet<>();
        List<Catalog.Title> seeds = new ArrayList<>();
        for (IptvProgress entry : history) {
            String kind = entry.seriesId > 0 ? Iptv.SERIES : entry.kind;
            int id = entry.seriesId > 0 ? entry.seriesId : entry.id;
            if (!(Iptv.MOVIE.equals(kind) || Iptv.SERIES.equals(kind))) continue;
            if (!watched.add(kind + "/" + id)) continue;
            if (Access.hidden(c,kind)) continue;
            Catalog.Title t = db.cachedTitle(kind, id);
            if (t == null) continue;
            if (t.tmdbId > 0) publicIds.add(kind + "/" + t.tmdbId);
            if (seeds.size() < 3 && Access.permitted(c, Access.content(t.iptvScope,kind,id,t.iptvGroup))) seeds.add(t);
        }
        if (seeds.isEmpty()) {
            int sample = Math.max(60, limit * 3);
            List<Catalog.Title> starter = db.localPreview("popular", sample);
            if (!localOnly && starter.stream().noneMatch(t -> !Iptv.LIVE.equals(t.type))) {
                starter = new ArrayList<>();
                for (String kind : new String[]{Iptv.MOVIE, Iptv.SERIES}) {
                    try { starter.addAll(db.page(kind,null,null,"popular",0,sample)); }
                    catch (IOException unavailable) { /* The other catalogue may still be cached. */ }
                }
                starter.sort(Comparator.comparingDouble((Catalog.Title t) -> t.rating).reversed());
            }
            Set<String> picked = new HashSet<>();
            for (Catalog.Title t : starter) {
                if (out.size() == limit) break;
                addLocalPick(c, t, watched, publicIds, picked, out, hiddenKeys, hiddenTmdb);
            }
            return rankedSuggestions(out, watched, hiddenKeys, hiddenTmdb,   // #192
                    genreProfile(profile), skipGenres, castProfile(profile), skipCast);
        }
        StringBuilder seedKeys = new StringBuilder();
        for (Catalog.Title t : seeds) seedKeys.append(t.key()).append(';');
        String signature = ShelfSnapshot.signature(db) + "/local-3/" + Net.sha1(seedKeys + "/" + new TreeSet<>(watched));
        fetchSuggestions = fetchSuggestions && !localOnly;
        List<List<Metadata>> feeds = new ArrayList<>();
        if (fetchSuggestions && !token.isEmpty()) for (Catalog.Title t : seeds) {
            try {
                int id = Tmdb.resolveId(c, token, t);
                if (id > 0) {
                    publicIds.add(t.type + "/" + id);
                    List<Metadata> matches = Tmdb.recommendations(c, token, t.type, id);
                    if (!matches.isEmpty()) feeds.add(matches);
                }
            } catch (IOException ignored) { }
        }
        if (fetchSuggestions && feeds.isEmpty() && Net.online(c)) {
            Set<String> asked=new HashSet<>();
            for(Catalog.Title seed:seeds){
                Name name=new Name(seed.title,seed.year);
                if(!searchable(name))continue;
                try{
                    Metadata original=match(JustWatch.fetch(name.text,seed.type),seed.type,seed.tmdbId,name);
                    if(original!=null && !original.genreCodes.isEmpty() && asked.add(seed.type+original.genreCodes))
                        feeds.add(JustWatch.fetch(null,seed.type,original.genreCodes));
                } catch (IOException unavailable) { break; } // Keep the local picks if the feed is unavailable.
            }
        }
        List<Metadata> candidates = new ArrayList<>();
        for (List<Metadata> feed : feeds) candidates.addAll(feed);
        guardRemakes(candidates);
        // Interleave seeds in recency order so a single show cannot fill the entire shelf.
        for (int rank = 0; rank < 20 && out.size() < limit; rank++) {
            for (List<Metadata> feed : feeds) {
                if (rank >= feed.size()) continue;
                Metadata m = feed.get(rank);
                String key = m.kind + "/" + (m.tmdbId>0?String.valueOf(m.tmdbId):normalize(m.name)+"/"+m.year);
                if (publicIds.contains(key) || !visited.add(key)) continue;
                Catalog.Title t;
                try { t = db.match(m); } catch (IOException missingCatalog) { continue; }
                if (t != null && !watched.contains(t.type + "/" + t.id)
                        && !NotInterested.matchesHidden(t, hiddenKeys, hiddenTmdb)   // #192
                        && Access.permitted(c,Access.content(t.iptvScope,t.type,t.id,t.iptvGroup))) {
                    m.fill(t);
                    out.add(t);
                    if (out.size() == limit) break;
                }
            }
        }
        Set<String> picked = new HashSet<>();
        for (Catalog.Title t : out) {
            picked.add(t.key());
            if (t.tmdbId > 0) publicIds.add(t.type + "/" + t.tmdbId);
        }
        // Prefer the viewer's provider categories. JustWatch supplies a popularity signal within each category.
        Map<String,Integer> ranks = new HashMap<>();
        if (previous != null) {
            for (Catalog.Title t : previous.titles)
                ranks.putIfAbsent(t.type + "/" + new Name(t.title, t.year).key, ranks.size());
        } else {
            for (Metadata m : candidates)
                ranks.putIfAbsent(m.kind + "/" + normalize(m.name), ranks.size());
        }
        int sample = Math.max(60, limit * 3);
        List<List<Catalog.Title>> groups = new ArrayList<>();
        Set<String> seenGroups = new HashSet<>();
        for (Catalog.Title seed : seeds) {
            if (localOnly && !db.indexed(seed.type)) continue;
            if (!seenGroups.add(seed.type + "/" + seed.iptvGroup)) continue;
            try {
                List<Catalog.Title> group = new ArrayList<>(db.page(seed.type, seed.iptvGroup, null, "popular", 0, sample));
                group.sort(Comparator.comparingInt(t -> ranks.getOrDefault(t.type + "/" + new Name(t.title, t.year).key, Integer.MAX_VALUE)));
                groups.add(group);
            } catch (IOException unavailable) { /* Another watched category may be indexed. */ }
        }
        for (int i = 0; i < sample && out.size() < limit; i++) {
            for (List<Catalog.Title> group : groups) {
                if (i < group.size() && out.size() < limit)
                    addLocalPick(c, group.get(i), watched, publicIds, picked, out, hiddenKeys, hiddenTmdb);
            }
        }
        if (out.size() < limit) {
            for (Catalog.Title t : db.localPreview("popular", sample)) {
                if (out.size() == limit) break;
                addLocalPick(c, t, watched, publicIds, picked, out, hiddenKeys, hiddenTmdb);
            }
        }
        // #192: extend, don't replace — the picks above keep their order except that
        // watched genres/cast boost and not-interested genres/cast demote, stably.
        out = rankedSuggestions(out, watched, hiddenKeys, hiddenTmdb,
                genreProfile(profile), skipGenres, castProfile(profile), skipCast);
        // Persisted with or without an Access pattern (R6); reads filter restricted titles.
        if (saveResult && !localOnly) ShelfSnapshot.save(db,"for-you",signature,out);
        return out;
    }

    private static final Object discoveryLock = new Object();

    /**
     * Manual Refresh data, discovery half (R13): rebuilds every discovery shelf into
     * staging first and swaps in only what was proven. Shelves that fail (offline, no
     * usable chart, no matches) keep their previous snapshot untouched; the outcome
     * names what updated and what was kept, never claiming a refresh that did not
     * happen. The manual-refresh generation advances only when every non-skipped
     * shelf staged, so kept shelves are retried by the next Refresh data and browsing
     * never re-requests in between.
     *
     * Call on a worker thread, after the IPTV catalog refresh, from the Refresh data
     * handlers. Also clears the in-process chart cache so the rebuild fetches fresh.
     */
    static RefreshCore.Outcome refreshDiscovery(Iptv db) {
        synchronized (discoveryLock) {
            clearCharts();
            ShelfSnapshot.Staging staging = new ShelfSnapshot.Staging(db);
            List<String> updated = new ArrayList<>(), kept = new ArrayList<>(), skipped = new ArrayList<>();
            String signature = ShelfSnapshot.signature(db);

            for (String kind : new String[]{Iptv.MOVIE, Iptv.SERIES}) {
                String shelf = "availability-" + kind;
                String label = Iptv.MOVIE.equals(kind) ? "trending movies" : "trending series";
                if (Access.hidden(db.context, kind)) { skipped.add(label); continue; }
                ChartBuild built = buildChart(db, kind, shelf);
                if (built != null && built.checked && !built.titles.isEmpty()
                        && staging.stage(shelf, signature, built.titles))
                    updated.add(label + (built.rematchedStored ? " (chart kept, availability re-matched)" : ""));
                else kept.add(label);
            }

            if (Access.hidden(db.context, Iptv.SERIES) || Tmdb.token(db.context).isEmpty()) {
                skipped.add("airing today");
            } else {
                java.time.ZonedDateTime day = java.time.ZonedDateTime.now();
                try {
                    ChartBuild built = buildAiring(db, day);
                    if (built != null && built.checked && !built.titles.isEmpty()
                            && staging.stage("availability-airing-today",
                                    signature + "/" + airDateKey(day), built.titles))
                        updated.add("airing today");
                    else kept.add("airing today");
                } catch (IOException offline) {
                    kept.add("airing today");
                }
            }

            if (IptvProgress.history(db.context, db.account.scope).isEmpty()) {
                skipped.add("for you (no viewing history yet)");
            } else {
                try {
                    ShelfSnapshot previous = ShelfSnapshot.readAny(db, "for-you");
                    // 47 = Discover's For You shelf size (CHUNK - 1 there).
                    List<Catalog.Title> picks = buildForYou(db, 47, false, true, false, previous);
                    if (!picks.isEmpty() && staging.stage("for-you", signature, picks))
                        updated.add("for you");
                    else kept.add("for you");
                } catch (IOException offline) {
                    kept.add("for you");
                }
            }

            List<Catalog.Title> trend = buildTrending(db, null, 24);
            if (!trend.isEmpty() && staging.stage("trend-null-24", signature, trend))
                updated.add("featured trending");
            else kept.add("featured trending");

            boolean complete = kept.isEmpty() && staging.stagedCount() > 0;
            boolean committed = staging.stagedCount() == 0 || staging.commit(complete);
            if (!committed) {
                return new RefreshCore.Outcome(RefreshCore.Component.DISCOVERY,
                        RefreshCore.Status.PARTIAL,
                        "some shelves could not be written; previous shelves kept where not replaced");
            }
            if (updated.isEmpty() && kept.isEmpty())
                return new RefreshCore.Outcome(RefreshCore.Component.DISCOVERY,
                        RefreshCore.Status.SKIPPED, String.join(", ", skipped));
            if (kept.isEmpty())
                return new RefreshCore.Outcome(RefreshCore.Component.DISCOVERY,
                        RefreshCore.Status.UPDATED, String.join(", ", updated));
            if (updated.isEmpty())
                return new RefreshCore.Outcome(RefreshCore.Component.DISCOVERY,
                        RefreshCore.Status.KEPT_PREVIOUS,
                        "could not fetch " + String.join(", ", kept) + "; previous shelves kept");
            return new RefreshCore.Outcome(RefreshCore.Component.DISCOVERY,
                    RefreshCore.Status.PARTIAL,
                    "updated " + String.join(", ", updated)
                            + "; kept previous " + String.join(", ", kept));
        }
    }

    private static void addLocalPick(Context c, Catalog.Title t, Set<String> watched, Set<String> publicIds,
                                     Set<String> picked, List<Catalog.Title> out,
                                     Set<String> hiddenKeys, Set<String> hiddenTmdb) {
        String publicKey = t.type + "/" + t.tmdbId;
        if (Iptv.LIVE.equals(t.type) || watched.contains(t.type + "/" + t.id) ||
                NotInterested.matchesHidden(t, hiddenKeys, hiddenTmdb) ||   // #192: dismissed titles never return
                t.tmdbId > 0 && publicIds.contains(publicKey) || !Access.permitted(c, Access.content(t.iptvScope,t.type,t.id,t.iptvGroup)) ||
                !picked.add(t.key())) return;
        if (t.tmdbId > 0) publicIds.add(publicKey);
        out.add(t);
    }

    // ---- suggestion ranking (#192): hidden/watched out, watched signals boost, dismissed demote ----

    /** The genre tokens a title carries: its genre words plus its genre codes, normalized. Pure. */
    static Set<String> genreTokens(String genres, java.util.Collection<String> codes) {
        Set<String> out = new HashSet<>();
        if (genres != null) {
            int n = genres.length(), i = 0;
            while (i < n && out.size() < 128) {
                while (i < n && !Character.isLetterOrDigit(genres.charAt(i))) i++;
                int start = i;
                while (i < n && (Character.isLetterOrDigit(genres.charAt(i)) || genres.charAt(i) == '-')) i++;
                if (i > start) {
                    String token = normalize(genres.substring(start, i));
                    if (!token.isEmpty()) out.add(token);
                }
            }
        }
        if (codes != null) for (String code : codes) {
            if (out.size() >= 128) break;
            if (code == null) continue;
            String token = normalize(code);
            if (!token.isEmpty()) out.add(token);
        }
        return out;
    }

    static Set<String> genreTokens(Catalog.Title t) {
        return t == null ? Collections.emptySet() : genreTokens(t.genres, t.genreCodes);
    }

    /** The cast names a title carries, normalized whole-name tokens. Pure. */
    static Set<String> castTokens(String cast) {
        Set<String> out = new HashSet<>();
        for (String name : creditNames(cast)) {
            String token = normalize(name == null ? "" : name.trim());
            if (!token.isEmpty()) out.add(token);
        }
        return out;
    }

    static Set<String> castTokens(Catalog.Title t) {
        if (t == null) return Collections.emptySet();
        Set<String> out = castTokens(t.cast);
        if (t.people != null) for (Person p : t.people) {
            if (p == null || p.name == null) continue;
            String token = normalize(p.name.trim());
            if (!token.isEmpty()) out.add(token);
        }
        return out;
    }

    /** The union of genre tokens over seed titles (the watched profile). Pure. */
    static Set<String> genreProfile(java.util.Collection<Catalog.Title> titles) {
        Set<String> out = new HashSet<>();
        if (titles != null) for (Catalog.Title t : titles) out.addAll(genreTokens(t));
        return out;
    }

    /** The union of cast tokens over seed titles (the watched profile). Pure. */
    static Set<String> castProfile(java.util.Collection<Catalog.Title> titles) {
        Set<String> out = new HashSet<>();
        if (titles != null) for (Catalog.Title t : titles) out.addAll(castTokens(t));
        return out;
    }

    private static int overlap(Set<String> tokens, Set<String> profile) {
        if (tokens.isEmpty() || profile == null || profile.isEmpty()) return 0;
        int n = 0;
        for (String token : tokens) if (profile.contains(token)) n++;
        return n;
    }

    /**
     * One candidate's suggestion score (#192), pure: watched genres and cast boost
     * (+3 / +2 a term), not-interested genres and cast demote (−2 / −1 a term) —
     * the demotion is deliberately weaker than the direct hide, which removes.
     */
    static int suggestionScore(Catalog.Title t, Set<String> watchGenres, Set<String> skipGenres,
                               Set<String> watchCast, Set<String> skipCast) {
        if (t == null) return 0;
        Set<String> genres = genreTokens(t), cast = castTokens(t);
        return 3 * overlap(genres, watchGenres) + 2 * overlap(cast, watchCast)
                - 2 * overlap(genres, skipGenres) - overlap(cast, skipCast);
    }

    /**
     * The suggestion shelves' one ranking (#192), pure and deterministic: hidden
     * and watched titles never appear; the rest sort by {@link #suggestionScore}
     * descending, ties keeping the incoming order (the sort is stable). Watched
     * keys are the history's {@code type/id} (a series by its parent id); hidden
     * keys are {@link NotInterested}'s title keys and TMDB bridges.
     */
    static List<Catalog.Title> rankedSuggestions(List<Catalog.Title> in, Set<String> watched,
                                                 Set<String> hiddenKeys, Set<String> hiddenTmdb,
                                                 Set<String> watchGenres, Set<String> skipGenres,
                                                 Set<String> watchCast, Set<String> skipCast) {
        List<Catalog.Title> out = new ArrayList<>();
        if (in == null) return out;
        Map<Catalog.Title, Integer> scores = new IdentityHashMap<>();
        for (Catalog.Title t : in) {
            if (t == null) continue;
            if (NotInterested.matchesHidden(t, hiddenKeys, hiddenTmdb)) continue;   // hidden never appears
            if (t.id > 0 && watched != null && watched.contains(t.type + "/" + t.id)) continue;   // watched never re-suggested
            scores.put(t, suggestionScore(t, watchGenres, skipGenres, watchCast, skipCast));
            out.add(t);
        }
        out.sort((a, b) -> Integer.compare(scores.getOrDefault(b, 0), scores.getOrDefault(a, 0)));
        return out;
    }

    /** The history's watched keys for one source ({@code type/id}, a series by its parent). */
    static Set<String> watchedKeys(Context c, String scope) {
        Set<String> watched = new HashSet<>();
        for (IptvProgress entry : IptvProgress.history(c, scope)) {
            String kind = entry.seriesId > 0 ? Iptv.SERIES : entry.kind;
            int id = entry.seriesId > 0 ? entry.seriesId : entry.id;
            watched.add(kind + "/" + id);
        }
        return watched;
    }

    /** The titles a watched profile reads: recent permitted history, resolved, capped, each once. */
    private static List<Catalog.Title> profileTitles(Iptv db, List<IptvProgress> history) {
        List<Catalog.Title> out = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        Context c = db.context;
        for (IptvProgress entry : history) {
            if (out.size() >= 20) break;
            String kind = entry.seriesId > 0 ? Iptv.SERIES : entry.kind;
            int id = entry.seriesId > 0 ? entry.seriesId : entry.id;
            if (!(Iptv.MOVIE.equals(kind) || Iptv.SERIES.equals(kind))) continue;
            if (Access.hidden(c, kind)) continue;
            Catalog.Title t = db.cachedTitle(kind, id);
            if (t != null && seen.add(t.key())
                    && Access.permitted(c, Access.content(t.iptvScope, kind, id, t.iptvGroup))) out.add(t);
        }
        return out;
    }

    /** Stored/staged shelf titles as they may be shown now: unwatched, not dismissed (#192). */
    static List<Catalog.Title> withoutSuggestions(Iptv db, List<Catalog.Title> titles) {
        return rankedSuggestions(titles, watchedKeys(db.context, db.account.scope),
                NotInterested.keys(db.context), NotInterested.tmdbKeys(db.context),
                null, null, null, null);
    }

    /** The not-interested demotion profile: its stored genres and cast, unioned. */
    private static void skipProfiles(Context c, Set<String> genres, Set<String> cast) {
        for (NotInterested.Entry e : NotInterested.all(c)) {
            genres.addAll(NotInterested.genreTokens(e));
            cast.addAll(NotInterested.castTokens(e));
        }
    }

    static boolean searchable(Name name) {
        return name.text.length() <= 180 && !name.key.isEmpty() && !name.text.contains("://") && !name.text.contains("@");
    }

    /**
     * Per-title enrichment, ONLY for a title the user opened (R6): the sole caller is
     * {@link Catalog#details}, whose sole caller is TitleActivity. Browsing/focus code
     * must never call this — cards render stored data.
     */
    static void enrich(Context c, Catalog.Title t) {
        Name name = new Name(t.title, t.year);
        boolean searchable = searchable(name);
        if (!Iptv.MOVIE.equals(t.type) && !Iptv.SERIES.equals(t.type)) return;
        if (t.tmdbId <= 0 && (!searchable || name.year == 0 && !distinctive(name.key))) return;
        String token = Tmdb.token(c);
        if (!token.isEmpty()) {
            try {
                Metadata m = Tmdb.details(c, token, t.type, t.tmdbId, name);
                if (m != null) { m.fill(t); return; }
            } catch (IOException ignored) {}
        }
        if (!searchable) return;
        try {
            Metadata m = match(JustWatch.fetch(name.text, t.type), t.type, t.tmdbId, name);
            if (m != null) m.fill(t);
        } catch (IOException ignored) {}
    }
}
