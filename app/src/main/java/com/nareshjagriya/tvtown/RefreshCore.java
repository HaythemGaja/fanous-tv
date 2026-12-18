package com.nareshjagriya.tvtown;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;

/**
 * Pure manual-refresh logic (R6/R13): the generation gate that decides whether stored
 * data is served or a fetch/re-match may run, staged file replacement, and the
 * per-component outcome model the Refresh handlers report. No Android types here, so
 * every rule is unit-testable on the JVM.
 *
 * The rule (#24, completed by R6): stored data is served as-is until the user taps
 * Refresh data. A signature change (catalog generation, Access version, TMDB/language
 * setting, calendar day) is NEVER by itself a reason to fetch or re-match; only an
 * empty store (initial load) or an advanced manual-refresh generation is.
 */
final class RefreshCore {
    private RefreshCore() {}

    // ---- generation gate ----------------------------------------------------

    enum Decision { SERVE_STORED, INITIAL_LOAD, MANUAL_REFRESH }

    /**
     * @param hasStored        a stored snapshot/list exists at all
     * @param storedGeneration manual-refresh generation the stored data was saved under
     * @param manualGeneration current manual-refresh generation (bumped only by Refresh data)
     * @param storedSignature  signature the data was saved under (informational)
     * @param currentSignature signature now (informational)
     *
     * The signatures are accepted so call sites can pass what they have, and are
     * deliberately ignored: signature drift alone must not fetch or re-match (R6).
     */
    static Decision decide(boolean hasStored, long storedGeneration, long manualGeneration,
                           String storedSignature, String currentSignature) {
        if (!hasStored) return Decision.INITIAL_LOAD;
        return manualGeneration > storedGeneration ? Decision.MANUAL_REFRESH : Decision.SERVE_STORED;
    }

    static boolean mayFetchOrRematch(boolean hasStored, long storedGeneration, long manualGeneration) {
        return decide(hasStored, storedGeneration, manualGeneration, null, null) != Decision.SERVE_STORED;
    }

    // ---- immediate feedback + no stacking (#98) ------------------------------

    /** Shown on the Refresh surface from the moment OK is pressed until the refresh ends. */
    static final String REFRESHING_LABEL = "Refreshing library…";

    /**
     * One surface's refresh in flight (#98): {@link #begin} admits the first press and
     * refuses repeats while running, so rapid OKs never stack refreshes; {@link #end}
     * clears it on completion (the existing result toast and rebuild follow unchanged).
     * Pure state — each Refresh entry (Discover, Live TV, the Settings row) owns one.
     * #133: all three entries share {@link #SHARED} instead, so a refresh started on
     * one surface reads as running on the others and no second refresh can stack
     * behind it just because the user navigated; the flag also survives an activity
     * recreation that used to reset it mid-run.
     */
    static final class Feedback {
        /** The one app-wide refresh flag every Refresh entry shares (#133). */
        static final Feedback SHARED = new Feedback();

        private boolean running;

        synchronized boolean begin() {
            if (running) return false;
            running = true;
            return true;
        }

        synchronized void end() { running = false; }

        synchronized boolean running() { return running; }

        /** The label to show while running, or null when idle. */
        synchronized String label() { return running ? REFRESHING_LABEL : null; }
    }

    // ---- per-component outcome model (R13) ----------------------------------

    enum Component {
        LIVE("Live TV"), MOVIES("Movies"), SERIES("Series"), GUIDE("Guide"), DISCOVERY("Discovery");
        final String label;
        Component(String label) { this.label = label; }
    }

    enum Status {
        /** New data fetched, validated and swapped in. */
        UPDATED,
        /** Some sub-parts updated, the rest kept their previous data (detail says which). */
        PARTIAL,
        /** Refresh attempted and failed; the previous complete data is still served. */
        KEPT_PREVIOUS,
        /** Refresh attempted and failed with nothing complete to fall back on. */
        FAILED,
        /** Not attempted (hidden kind, no source configured, nothing to base it on). */
        SKIPPED
    }

    static final class Outcome {
        final Component component;
        final Status status;
        final String detail;
        Outcome(Component component, Status status, String detail) {
            this.component = component;
            this.status = status;
            this.detail = detail == null ? "" : detail;
        }
        boolean ok() { return status == Status.UPDATED || status == Status.SKIPPED; }
        String line() {
            String verb;
            switch (status) {
                case UPDATED: verb = "updated"; break;
                case PARTIAL: verb = "partially updated"; break;
                case KEPT_PREVIOUS: verb = "kept previous"; break;
                case FAILED: verb = "failed"; break;
                default: verb = "skipped"; break;
            }
            return component.label + " " + verb + (detail.isEmpty() ? "" : " (" + detail + ")");
        }
    }

    /** Collects one outcome per component; a later record for a component replaces the earlier. */
    static final class Report {
        private final Map<Component, Outcome> outcomes = new LinkedHashMap<>();

        Report record(Component component, Status status, String detail) {
            outcomes.put(component, new Outcome(component, status, detail));
            return this;
        }
        Report record(Outcome outcome) {
            outcomes.put(outcome.component, outcome);
            return this;
        }
        Outcome get(Component component) { return outcomes.get(component); }
        List<Outcome> all() { return new ArrayList<>(outcomes.values()); }

        enum Overall { ALL_UPDATED, PARTIAL, NONE_UPDATED }

        Overall overall() {
            boolean anyUpdated = false, anyNotOk = false;
            for (Outcome o : outcomes.values()) {
                if (o.status == Status.UPDATED || o.status == Status.PARTIAL) anyUpdated = true;
                if (!o.ok()) anyNotOk = true;
            }
            // #133: SKIPPED is ok() (never a failure), but a report whose every
            // component was skipped updated nothing and must not read ALL_UPDATED.
            if (!anyNotOk && anyUpdated) return Overall.ALL_UPDATED;
            return anyUpdated ? Overall.PARTIAL : Overall.NONE_UPDATED;
        }

        /** One honest sentence for the toast: every component named, failures never hidden. */
        String summary() {
            if (outcomes.isEmpty()) return "Nothing was refreshed.";
            StringBuilder out = new StringBuilder();
            for (Outcome o : outcomes.values()) {
                if (out.length() > 0) out.append("; ");
                out.append(o.line());
            }
            return out.append('.').toString();
        }
    }

    // ---- staged replacement (R13) -------------------------------------------

    /**
     * Write-then-swap for a set of files in one directory. New contents are written to
     * {@code <name>.staging} siblings (and fsynced) first; {@link #commit()} renames each
     * staging file over its target only after every staged file exists and validated.
     * Until commit, targets are untouched, so any failure while fetching, encoding or
     * validating leaves the previous complete data in place. Commit itself is a sequence
     * of same-directory renames; if one fails mid-commit the already-renamed files stay
     * (each is complete) and the rest keep their previous contents — callers must report
     * that honestly rather than claim all-or-nothing across the rename sequence.
     */
    static final class StagedFiles {
        private final File dir;
        private final Map<String, File> staged = new LinkedHashMap<>();

        StagedFiles(File dir) { this.dir = dir; }

        int stagedCount() { return staged.size(); }
        boolean isStaged(String name) { return staged.containsKey(name); }

        void stage(String name, byte[] bytes) throws IOException {
            stageValidated(name, bytes, null);
        }

        void stageValidated(String name, byte[] bytes, Predicate<byte[]> validator) throws IOException {
            if (bytes == null || bytes.length == 0) throw new IOException("Empty staged file: " + name);
            if (validator != null && !validator.test(bytes))
                throw new IOException("Staged file failed validation: " + name);
            File staging = new File(dir, name + ".staging");
            try (FileOutputStream out = new FileOutputStream(staging)) {
                out.write(bytes);
                out.getFD().sync();
            } catch (IOException failed) {
                staging.delete();
                throw failed;
            }
            staged.put(name, staging);
        }

        /**
         * Renames every staging file over its target. Throws on the first rename
         * that fails. The target is never deleted into a window with no file
         * (#129): where a plain rename-over is refused, the old target first
         * moves aside to a sibling, the staging file takes its place, and a
         * failure there puts the old target straight back — a mid-commit
         * failure keeps every previous file whole.
         */
        void commit() throws IOException {
            for (Map.Entry<String, File> entry : new ArrayList<>(staged.entrySet())) {
                File target = new File(dir, entry.getKey());
                if (!entry.getValue().renameTo(target)) {
                    File aside = new File(dir, entry.getKey() + ".previous");
                    if (target.exists() && !target.renameTo(aside))
                        throw new IOException("Could not replace " + entry.getKey());
                    if (!entry.getValue().renameTo(target)) {
                        if (aside.exists() && !target.exists()) aside.renameTo(target);   // put the old file back
                        throw new IOException("Could not replace " + entry.getKey());
                    }
                    aside.delete();
                }
                staged.remove(entry.getKey());
            }
        }

        /** Drops every staging file; targets keep their previous contents. */
        void abort() {
            for (File staging : staged.values()) staging.delete();
            staged.clear();
        }
    }
}
