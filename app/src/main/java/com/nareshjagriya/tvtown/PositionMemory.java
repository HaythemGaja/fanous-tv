package com.nareshjagriya.tvtown;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * A snapshot of where the user is in Discover — the section, and for every section its row, its
 * vertical scroll, and each shelf's focused card and horizontal scroll — taken before a rebuild so
 * the rebuild can hand the place back. Plain data with no Android in it, so the clamping is testable:
 * a snapshot is only ever applied against lists that may have shrunk since it was taken.
 */
final class PositionMemory {
    static final class ShelfPos {
        int sel;
        float fromX, toX;
    }

    static final class EntryPos {
        int row;
        float fromY, toY;
        final Map<String, ShelfPos> shelves = new LinkedHashMap<>();
    }

    String kindId;
    int focus = -1;
    /**
     * The search being browsed when this was taken (#126), with its person-only form:
     * the results section exists only while a query stands, so without the words a
     * restored search place resolved to no section at all and landed on Highlights.
     * Null when no search was standing; older encodings carry no Q record and decode
     * as null, exactly as a build that predates this reads a Q record as nothing.
     */
    String query;
    boolean personOnly;
    int personId;
    final Map<String, EntryPos> entries = new LinkedHashMap<>();

    EntryPos entry(String id) {
        EntryPos e = entries.get(id);
        if (e == null) {
            e = new EntryPos();
            entries.put(id, e);
        }
        return e;
    }

    /** The saved position of one shelf in one entry, or null when it was never captured. */
    ShelfPos shelf(String entryId, String shelfName) {
        EntryPos e = entries.get(entryId);
        return e == null ? null : e.shelves.get(shelfName);
    }

    /**
     * Fills this snapshot's gaps from an older one that is still waiting to be applied. A capture
     * taken while a rebuild is mid-flight cannot see shelves whose rows have not landed yet — it
     * records the entry but no shelf — and handing that capture back as the whole truth used to
     * reset exactly those shelves' focused cards to the first one. Anything this snapshot does
     * hold wins: it is the newer word. Copied, never shared, so the two snapshots stay independent.
     */
    void absorb(PositionMemory older) {
        if (older == null || older == this) return;
        if (query == null) { query = older.query; personOnly = older.personOnly; personId = older.personId; }
        for (Map.Entry<String, EntryPos> e : older.entries.entrySet()) {
            EntryPos mine = entries.get(e.getKey());
            if (mine == null) {
                mine = new EntryPos();
                mine.row = e.getValue().row;
                mine.fromY = e.getValue().fromY;
                mine.toY = e.getValue().toY;
                entries.put(e.getKey(), mine);
            }
            for (Map.Entry<String, ShelfPos> s : e.getValue().shelves.entrySet()) {
                if (mine.shelves.containsKey(s.getKey())) continue;
                ShelfPos sp = new ShelfPos();
                sp.sel = s.getValue().sel;
                sp.fromX = s.getValue().fromX;
                sp.toX = s.getValue().toX;
                mine.shelves.put(s.getKey(), sp);
            }
        }
    }

    /** Drops one shelf's saved place, or the whole entry's when `shelfName` is null. */
    void forget(String entryId, String shelfName) {
        if (shelfName == null) {
            entries.remove(entryId);
            return;
        }
        EntryPos e = entries.get(entryId);
        if (e != null) e.shelves.remove(shelfName);
    }

    /** Where the saved section sits in `ids`, or -1 when it is not there any more. */
    int kindIndex(java.util.List<String> ids) {
        if (kindId == null) return -1;
        for (int i = 0; i < ids.size(); i++) if (kindId.equals(ids.get(i))) return i;
        return -1;
    }

    /**
     * This snapshot as one string, fit for a saved-state bundle: one record a line, tab-separated,
     * every name percent-encoded so spaces, pipes and non-Latin scripts survive. A snapshot kept only
     * in the page dies with it — when the system destroys Discover under a title page and recreates it
     * on Back, this string is the only way the place survives.
     */
    String encode() {
        StringBuilder out = new StringBuilder();
        out.append("K\t").append(enc(kindId == null ? "" : kindId)).append('\t').append(focus).append('\n');
        if (query != null) out.append("Q\t").append(enc(query)).append('\t').append(personOnly ? 1 : 0)
                .append('\t').append(personId).append('\n');
        for (Map.Entry<String, EntryPos> e : entries.entrySet()) {
            EntryPos p = e.getValue();
            out.append("E\t").append(enc(e.getKey())).append('\t').append(p.row)
                    .append('\t').append(p.fromY).append('\t').append(p.toY).append('\n');
            for (Map.Entry<String, ShelfPos> s : p.shelves.entrySet()) {
                ShelfPos sp = s.getValue();
                out.append("S\t").append(enc(e.getKey())).append('\t').append(enc(s.getKey()))
                        .append('\t').append(sp.sel).append('\t').append(sp.fromX).append('\t').append(sp.toX).append('\n');
            }
        }
        return out.toString();
    }

    /** A snapshot read back from encode(); anything unreadable comes back as an empty snapshot. */
    static PositionMemory decode(String text) {
        if (text == null) return new PositionMemory();
        try {
            PositionMemory m = new PositionMemory();
            for (String line : text.split("\n")) {
                String[] f = line.split("\t", -1);
                if (f.length == 3 && f[0].equals("K")) {
                    String id = dec(f[1]);
                    m.kindId = id.isEmpty() ? null : id;
                    m.focus = Integer.parseInt(f[2]);
                } else if (f.length == 4 && f[0].equals("Q")) {
                    String q = dec(f[1]);
                    m.query = q.isEmpty() ? null : q;
                    m.personOnly = "1".equals(f[2]);
                    m.personId = Integer.parseInt(f[3]);
                } else if (f.length == 5 && f[0].equals("E")) {
                    EntryPos p = m.entry(dec(f[1]));
                    p.row = Integer.parseInt(f[2]);
                    p.fromY = Float.parseFloat(f[3]);
                    p.toY = Float.parseFloat(f[4]);
                } else if (f.length == 6 && f[0].equals("S")) {
                    ShelfPos sp = new ShelfPos();
                    sp.sel = Integer.parseInt(f[3]);
                    sp.fromX = Float.parseFloat(f[4]);
                    sp.toX = Float.parseFloat(f[5]);
                    m.entry(dec(f[1])).shelves.put(dec(f[2]), sp);
                }
            }
            return m;
        } catch (Exception ignored) {
            return new PositionMemory();
        }
    }

    private static String enc(String s) {
        try { return java.net.URLEncoder.encode(s, "UTF-8"); }
        catch (java.io.UnsupportedEncodingException e) { throw new IllegalStateException(e); }
    }

    private static String dec(String s) {
        try { return java.net.URLDecoder.decode(s, "UTF-8"); }
        catch (java.io.UnsupportedEncodingException e) { throw new IllegalStateException(e); }
    }

    /** A focused-card index that fits a list of `size` (0 when the list is empty). */
    static int clampSel(int sel, int size) {
        return size <= 0 ? 0 : Math.max(0, Math.min(sel, size - 1));
    }

    /** A row index that fits a list of `size` (0 when the list is empty). */
    static int clampRow(int row, int size) {
        return size <= 0 ? 0 : Math.max(0, Math.min(row, size - 1));
    }

    /** A horizontal scroll offset that keeps a window of `cols` inside a list of `size`. */
    static float clampScroll(float x, int size, int cols) {
        return Float.isNaN(x) ? 0f : Math.max(0, Math.min(x, Math.max(0, size - cols)));   // #144: Math.max/min propagate NaN — a decoded "NaN" offset (a spelling encode never writes) reads as the start
    }

    /** A vertical scroll offset that fits a list of `size` rows. */
    static float clampRowScroll(float y, int size) {
        return Float.isNaN(y) ? 0f : Math.max(0, Math.min(y, Math.max(0, size - 1)));   // #144: as clampScroll
    }
}
