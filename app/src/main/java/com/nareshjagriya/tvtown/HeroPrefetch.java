package com.nareshjagriya.tvtown;

import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

/**
 * Prefetching the next hero title's art during the dwell (#84), as a pure
 * decision mirroring the bake in {@code HomeView.homeBackdropKey}: while one
 * featured title shows, the next title in the rotation has its background
 * requested at {@link #BACKDROP_WIDTH} and its card at the card width through
 * {@code ImageCache.get} — fire and forget, no callback, no bake — so the
 * common rotation swaps the art with the text instead of dissolving it in a
 * second later.
 *
 * <p>The keys planned are exactly the keys the bake will ask for when that
 * title's turn comes: {@code backdropKey} sharp at 1280 when a distinct wide
 * backdrop is held; otherwise — the blurred-poster background (#76) — the
 * poster itself at 1280, which is the bake's background source and is reused
 * there as the card, so one request covers both. A distinct card at
 * {@code cardWidthPx} is requested only when it is a different address from
 * the background source. Each (title, keys) plan is handed out exactly once:
 * repeated draws during the dwell return nothing, the current title is never
 * planned as its own next, and a title with no art plans nothing (and is not
 * marked done, so art that arrives later in the dwell — enrichment — is still
 * prefetched once it exists). One instance per {@code HomeView}; the guard is
 * the last plan handed out, which is all a dwell needs: the next title only
 * changes when the hero turns.
 */
final class HeroPrefetch {

    /** The width the hero background is fetched at, in the bake and here (#84). */
    static final int BACKDROP_WIDTH = 1280;

    /** One fire-and-forget {@code ImageCache.get(url, null, null, width)} to make. */
    static final class Request {
        final String url;
        final int width;

        Request(String url, int width) {
            this.url = url;
            this.width = width;
        }

        @Override
        public boolean equals(Object o) {
            if (!(o instanceof Request)) return false;
            Request r = (Request) o;
            return width == r.width && Objects.equals(url, r.url);
        }

        @Override
        public int hashCode() {
            return Objects.hash(url, width);
        }

        @Override
        public String toString() {
            return url + "@" + width;
        }
    }

    /** The (title, keys, widths) identity of the last plan handed out; repeated draws plan nothing again. */
    private String doneFor;

    /**
     * The requests to fire for {@code nextKey} showing after {@code currentKey},
     * or empty when they were already handed out for this title and keys, when
     * next is the current title itself, or when next holds no art yet.
     * {@code backdropKey}/{@code cardKey}/{@code blurBg} are the next title's
     * bake inputs, exactly as {@code HomeView} computes them for display.
     */
    List<Request> plan(@Nullable String currentKey, @Nullable String nextKey,
                       @Nullable String backdropKey, @Nullable String cardKey,
                       boolean blurBg, int cardWidthPx) {
        if (nextKey == null || nextKey.equals(currentKey)) return Collections.emptyList();
        // Mirror homeBackdropKey: no distinct backdrop with a poster held means
        // the blurred poster is the background source.
        boolean useBlur = blurBg || (backdropKey == null && cardKey != null);
        String bgSource = useBlur ? cardKey : backdropKey;
        if (bgSource == null && cardKey == null) return Collections.emptyList();
        String identity = nextKey + '' + bgSource + '' + cardKey + '' + cardWidthPx;
        if (identity.equals(doneFor)) return Collections.emptyList();
        doneFor = identity;
        List<Request> out = new ArrayList<>(2);
        if (bgSource != null) out.add(new Request(bgSource, BACKDROP_WIDTH));
        if (cardKey != null && !cardKey.equals(bgSource)) out.add(new Request(cardKey, cardWidthPx));
        return out;
    }
}
