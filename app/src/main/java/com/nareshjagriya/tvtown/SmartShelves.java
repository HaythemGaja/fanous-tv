package com.nareshjagriya.tvtown;

import java.util.*;
import java.util.regex.Pattern;

/** Conservative keyword classification of provider metadata, not a parental rating. */
final class SmartShelves {
    static final int MIN_TITLES = 5, MAX_TITLES = 47;
    enum Shelf {
        ARABIC_DRAMA("Arabic drama"), KIDS("Kids"), SPORTS("Sports");
        final String label;
        Shelf(String label) { this.label = label; }
    }
    private static final Pattern ARABIC = Pattern.compile("(?iu)(?:^|[^\\p{L}\\p{N}])(?:arabic|arab|عربي|عربية|العربية|العربي)(?:$|[^\\p{L}\\p{N}])");
    private static final Pattern DRAMA = Pattern.compile("(?iu)(?:^|[^\\p{L}\\p{N}])(?:drama|dramatic|دراما|درامي|درامية)(?:$|[^\\p{L}\\p{N}])");
    private static final Pattern KIDS_WORD = Pattern.compile("(?iu)(?:^|[^\\p{L}\\p{N}])(?:kids|kid|children|childrens|cartoon|cartoons|animation|animated|family|أطفال|اطفال|كرتون|عائلي|عائلية)(?:$|[^\\p{L}\\p{N}])");
    private static final Pattern SPORTS_WORD = Pattern.compile("(?iu)(?:^|[^\\p{L}\\p{N}])(?:sports|sport|football|soccer|رياضة|رياضه|رياضية|الرياضة|الرياضية)(?:$|[^\\p{L}\\p{N}])");

    private static String text(String s) { return s == null ? "" : s.trim(); }
    private static boolean match(Pattern p, String s) { return p.matcher(s).find(); }
    private static boolean code(String genres, String value) {
        // Tokens read in place, stopping at the match (#156): the genre string is a
        // provider field of no stated length, and splitting it whole built a piece
        // per token on every code ask of the full-catalog smart scan.
        String g = text(genres);
        int n = g.length(), i = 0;
        while (i < n) {
            while (i < n && isSep(g.charAt(i))) i++;
            if (i >= n) break;
            int start = i;
            while (i < n && !isSep(g.charAt(i))) i++;
            if (value.equals(g.substring(start, i))) return true;
        }
        return false;
    }

    /** The separator class the split ran on ([,;|/] plus \\s), one char at a time (#156). */
    private static boolean isSep(char c) {
        return c == ',' || c == ';' || c == '|' || c == '/'
                || c == ' ' || c == '\t' || c == '\n' || c == '\u000B' || c == '\f' || c == '\r';
    }
    static EnumSet<Shelf> classify(String kind, String language, String genres, String group) {
        String g = text(group), genre = text(genres), lang = text(language).toLowerCase(Locale.ROOT);
        boolean ar = lang.equals("ar") || lang.startsWith("ar-") || lang.startsWith("ar_")
                || lang.equals("ara") || match(ARABIC, lang) || match(ARABIC, g);
        boolean drama = match(DRAMA, genre) || match(DRAMA, g) || code(genre,"18");
        EnumSet<Shelf> out = EnumSet.noneOf(Shelf.class);
        if (!"live".equals(kind) && ar && drama) out.add(Shelf.ARABIC_DRAMA);
        if (match(KIDS_WORD, genre) || match(KIDS_WORD, g)
                || code(genre,"16") || code(genre,"10751") || code(genre,"10762")) out.add(Shelf.KIDS);
        if (match(SPORTS_WORD, genre) || match(SPORTS_WORD, g)) out.add(Shelf.SPORTS);
        return out;
    }
    static boolean enough(int count) { return count >= MIN_TITLES; }

    /**
     * One full-catalog scan per generation (#44): the scan itself walks every title, so it
     * runs once for a catalog generation and a restrictions revision and every smart-shelf
     * ask after that reuses it. Before this, each of the three smart shelves (and Home)
     * re-ran the whole scan, and on the TV those minutes-long scans held the shared loader
     * pool while Movies/Series builds and their fast group queries queued behind them —
     * the sections sat empty and looked broken.
     */
    static final class Cached {
        private java.util.EnumMap<Shelf,List<Catalog.Title>> map;
        private final Object scan = new Object();
        private volatile long invalidations;
        private long generation = -1, restrictions = -1, history = -1, dismissed = -1;

        java.util.EnumMap<Shelf,List<Catalog.Title>> get(long generation, long restrictions,
                java.util.function.Supplier<java.util.EnumMap<Shelf,List<Catalog.Title>>> make) {
            return get(generation, restrictions, 0, 0, make);
        }

        java.util.EnumMap<Shelf,List<Catalog.Title>> get(long generation, long restrictions,
                long history, long dismissed,
                java.util.function.Supplier<java.util.EnumMap<Shelf,List<Catalog.Title>>> make) {
            // Serialize scans, but never make a UI cache peek wait for the catalog.
            synchronized (scan) {
                long stamp = invalidations;
                java.util.EnumMap<Shelf,List<Catalog.Title>> hit = peek(generation, restrictions, history, dismissed);
                if (hit != null) return hit;
                java.util.EnumMap<Shelf,List<Catalog.Title>> made = make.get();
                synchronized (this) {
                    if (stamp != invalidations) return made;
                    map = made;
                    this.generation = generation;
                    this.restrictions = restrictions;
                    this.history = history;
                    this.dismissed = dismissed;
                }
                return made;
            }
        }

        /** Drops the scanned shelves (#192): a dismissal change re-reads the store on the next ask. */
        synchronized void invalidate() { invalidations++; map = null; generation = -1; history = -1; dismissed = -1; }

        /** The scanned shelves for this generation/revision, or null when not scanned yet (#53 fast path). */
        synchronized java.util.EnumMap<Shelf,List<Catalog.Title>> peek(long generation, long restrictions) {
            return peek(generation, restrictions, 0, 0);
        }

        synchronized java.util.EnumMap<Shelf,List<Catalog.Title>> peek(long generation, long restrictions,
                long history, long dismissed) {
            if (map == null || this.generation != generation || this.restrictions != restrictions
                    || this.history != history || this.dismissed != dismissed) return null;
            return map;
        }
    }
}
