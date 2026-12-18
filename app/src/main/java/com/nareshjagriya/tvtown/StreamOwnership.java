package com.nareshjagriya.tvtown;

import java.util.IdentityHashMap;
import java.util.Map;
import java.util.function.Consumer;

/**
 * R10/R8: the one-stream rule as an explicit state machine, instead of a set of
 * player objects nobody owned. Exactly one player may hold the provider stream
 * at a time — preview, full-screen, mini-player and parked-for-handoff are
 * phases of the same ownership, not separate stores that can each start a
 * stream. Claiming ownership for a new player displaces the old one, which the
 * caller releases before the new stream starts, so the account never sees two
 * connections from us (it answers extras with HTTP 503).
 *
 * <p>A playlist URL lookup is a pending start attached to its player. It
 * survives parking: if the lookup lands while the player is parked for
 * handoff, the resolved URL is held, not dropped, and the adopter receives it
 * when it rebinds. If it lands after adoption, the adopter's consumer runs.
 * Generation checks drop completions from superseded claims (zap, failover,
 * a newer preview). Pure logic, main-thread confined by callers.
 */
final class StreamOwnership {

    enum Resolve { DELIVERED, HELD_FOR_ADOPTER, DROPPED }

    static final class Claim {
        final long generation;
        /** The previously owning player, to release before starting; null if none/same. */
        final Object displaced;
        Claim(long generation, Object displaced) { this.generation = generation; this.displaced = displaced; }
    }

    private static final class Pending {
        final long generation;
        Consumer<String> consumer;
        boolean resolved;
        String url;
        Pending(long generation, Consumer<String> consumer) {
            this.generation = generation;
            this.consumer = consumer;
        }
    }

    private Object active;
    private String scope, kind;
    private int id;
    private boolean parked;
    private long generation;
    private final Map<Object, Pending> pending = new IdentityHashMap<>();

    /**
     * Makes {@code player} the one stream owner for this content. Any other
     * owning player is displaced and returned for release. Re-claiming the
     * same player (zap/failover to a new source) bumps the generation, which
     * invalidates its earlier pending lookups.
     */
    Claim claim(Object player, String scope, String kind, int id) {
        Object displaced = (active != null && active != player) ? active : null;
        if (displaced != null) pending.remove(displaced);
        // Re-claiming the same player for the same content (preview adopted
        // full-screen) keeps the generation, so its pending lookup stays valid.
        boolean sameContent = active == player && id == this.id
                && java.util.Objects.equals(scope, this.scope)
                && java.util.Objects.equals(kind, this.kind);
        active = player;
        this.scope = scope;
        this.kind = kind;
        this.id = id;
        parked = false;
        return new Claim(sameContent ? generation : ++generation, displaced);
    }

    boolean isActive(Object player) { return active == player; }
    boolean isParked(Object player) { return active == player && parked; }
    Object activePlayer() { return active; }
    long generation() { return generation; }

    /** The owning player is parked for handoff: still the one stream, awaiting its adopter. */
    void park(Object player) {
        if (active == player) parked = true;
    }

    /** Ownership ends (player released/stopped): pending lookups for it are dropped. */
    void release(Object player) {
        pending.remove(player);
        if (active == player) {
            active = null;
            scope = null;
            kind = null;
            id = 0;
            parked = false;
            generation++;
        }
    }

    /**
     * Registers a pending URL lookup for the owning player. Returns its
     * generation, or -1 when the player does not own the stream (the lookup
     * must not start a stream at all).
     */
    long beginPending(Object player, Consumer<String> consumer) {
        if (active != player) return -1;
        pending.put(player, new Pending(generation, consumer));
        return generation;
    }

    boolean hasPending(Object player) { return pending.containsKey(player); }

    /**
     * A lookup landed. Delivered to the current consumer when the player is
     * in use; held for the adopter when parked; dropped when superseded.
     */
    Resolve resolve(Object player, long pendingGeneration, String url) {
        Pending p = pending.get(player);
        if (p == null || p.generation != pendingGeneration || active != player
                || pendingGeneration != generation) {
            return Resolve.DROPPED;
        }
        if (parked) {
            p.resolved = true;
            p.url = url;
            return Resolve.HELD_FOR_ADOPTER;
        }
        pending.remove(player);
        p.consumer.accept(url);
        return Resolve.DELIVERED;
    }

    /**
     * The adopter takes the parked player over and supplies its own start
     * consumer. A held resolution is delivered immediately; an unresolved
     * lookup is rebound so its landing starts the stream on the adopter.
     * Returns true when a pending start existed (the adopter must not start
     * the source again itself).
     */
    boolean adopt(Object player, Consumer<String> consumer) {
        if (active != player) return false;
        parked = false;
        Pending p = pending.get(player);
        if (p == null) return false;
        if (p.resolved) {
            pending.remove(player);
            consumer.accept(p.url);
        } else {
            p.consumer = consumer;
        }
        return true;
    }
}
