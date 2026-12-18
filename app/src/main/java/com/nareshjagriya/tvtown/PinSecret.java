package com.nareshjagriya.tvtown;

import java.security.*;
import java.util.Base64;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;

/**
 * Salted device-local verifier for the Access lock. The secret is a D-pad arrow pattern ("UDLR…"),
 * never a numeric PIN, and is never written itself — only this salted hash is.
 *
 * <p>Stored forms:
 * <ul>
 *   <li>current {@code B.<iterations>.<salt>.<hash>} — self-describing: the iteration count rides
 *       in the string, so a verifier stays verifiable even if a later build raises its default
 *       cost (.30, #55: the old form carried no parameters, so any derivation drift between
 *       builds silently made a saved pattern unverifiable with no way to tell or recover);</li>
 *   <li>{@code A.<salt>.<hash>} — the pre-.30 arrow format, verifiable at the historical
 *       {@link #LEGACY_ITERATIONS} and upgraded to {@code B.} in place after the first
 *       successful entry (Access);</li>
 *   <li>anything else present (the six-digit PIN era, R17) — recognised as set but unusable:
 *       Access forces an explicit new-pattern setup instead of reading it as "no lock". A present
 *       value whose salt or hash does not decode to 16/32 bytes is in this class too (#118): it can
 *       never match, so it reads as legacy (migration), never as a live verifier that locks the
 *       owner out for good.</li>
 * </ul>
 *
 * <p>#120 (owner order, Lean TV method + no lockout): new setups are 4-8 arrows
 * ({@link #validNewPattern}); {@link #create} mints only those. Patterns longer than 8 written by
 * older builds (cap was {@link #MAX_PATTERN}) still verify through {@link #matches}, and the
 * {@code A.} upgrade path re-mints them at their true length via {@link #createLegacyUpgrade}.
 * Auto-submit length is never derived from the verifier string: Access stores the pattern length
 * (length only, never the pattern) beside the verifier and never backs it up.
 */
final class PinSecret {
    private static final String PREFIX_B = "B.", PREFIX_A = "A.";
    static final int MIN_PATTERN = 4, MAX_PATTERN = 128;
    /** #120: new setups (and confirmations) are 4-8 arrows; longer patterns are legacy-only. */
    static final int MAX_NEW_PATTERN = 8;
    /** Derivation cost for new verifiers. Stored in the {@code B.} form, so raising this later cannot strand a saved pattern. */
    static final int ITERATIONS = 180000;
    /** The cost the {@code A.} form was written with (it carries no count of its own). */
    static final int LEGACY_ITERATIONS = 180000;
    private static final int MAX_STORED_ITERATIONS = 4000000;

    /** A lock pattern: at least {@link #MIN_PATTERN} arrows, nothing but U/D/L/R. */
    static boolean validPattern(String pattern) {
        if (pattern == null || pattern.length() < MIN_PATTERN || pattern.length() > MAX_PATTERN) return false;
        for (int i = 0; i < pattern.length(); i++) if ("UDLR".indexOf(pattern.charAt(i)) < 0) return false;
        return true;
    }

    /** #120: a pattern a new setup may choose: {@link #MIN_PATTERN} to {@link #MAX_NEW_PATTERN} arrows. */
    static boolean validNewPattern(String pattern) {
        return validPattern(pattern) && pattern.length() <= MAX_NEW_PATTERN;
    }

    /** True only for verifiers in the current self-describing ({@code B.}) format with a usable body. */
    static boolean isCurrent(String stored) {
        if (stored == null || !stored.startsWith(PREFIX_B)) return false;
        String[] parts = stored.split("\\.", -1);
        return parts.length == 4 && iterationsOf(parts[1]) > 0
                && decodable(parts[2], 16) && decodable(parts[3], 32);
    }

    /** True for a pre-.30 {@code A.} verifier: verifiable at {@link #LEGACY_ITERATIONS}, ready to upgrade. */
    static boolean isLegacyA(String stored) {
        if (stored == null || !stored.startsWith(PREFIX_A)) return false;
        String[] parts = stored.split("\\.", -1);
        return parts.length == 3 && decodable(parts[1], 16) && decodable(parts[2], 32);
    }

    /** #118: a salt/hash field only counts when it decodes to the length {@link #matches} demands. */
    private static boolean decodable(String text, int bytes) {
        try { return Base64.getDecoder().decode(text).length == bytes; }
        catch (RuntimeException ignored) { return false; }
    }

    /** True when a pattern verifiably guards this TV: a current or an {@code A.} verifier. */
    static boolean isSet(String stored) {
        return isCurrent(stored) || isLegacyA(stored);
    }

    /**
     * True for a verifier Access cannot use at all (the old six-digit PIN format, R17): present,
     * but neither current nor {@code A.}. Such a verifier must never read as "no lock" — the owner
     * is asked to choose a new pattern instead.
     */
    static boolean isLegacy(String stored) {
        return stored != null && !stored.isEmpty() && !isSet(stored);
    }

    static String create(String pattern) throws GeneralSecurityException {
        return create(pattern, ITERATIONS);
    }

    /**
     * A fresh {@code B.} verifier for a NEW setup pattern (4-8 arrows, #120) at the given
     * derivation cost (tests pin the cost). Longer legacy patterns are refused here; only
     * {@link #createLegacyUpgrade} may re-mint one, and only after it has just verified.
     */
    static String create(String pattern, int iterations) throws GeneralSecurityException {
        if (!validNewPattern(pattern)) throw new IllegalArgumentException();
        return createB(pattern, iterations);
    }

    /** #120: re-mint a just-verified legacy pattern (4-{@link #MAX_PATTERN}) in the current form. */
    static String createLegacyUpgrade(String pattern) throws GeneralSecurityException {
        if (!validPattern(pattern)) throw new IllegalArgumentException();
        return createB(pattern, ITERATIONS);
    }

    private static String createB(String pattern, int iterations) throws GeneralSecurityException {
        if (iterations <= 0 || iterations > MAX_STORED_ITERATIONS) throw new IllegalArgumentException();
        byte[] salt = new byte[16];
        new SecureRandom().nextBytes(salt);
        return PREFIX_B + iterations + "." + Base64.getEncoder().encodeToString(salt) + "."
                + Base64.getEncoder().encodeToString(derive(pattern, salt, iterations));
    }

    static boolean matches(String pattern, String stored) {
        if (!validPattern(pattern) || stored == null) return false;
        try {
            int iterations;
            String body;
            if (stored.startsWith(PREFIX_B)) {
                String[] parts = stored.split("\\.", -1);
                if (parts.length != 4) return false;
                iterations = iterationsOf(parts[1]);
                if (iterations <= 0) return false;
                body = parts[2] + "." + parts[3];
            } else if (stored.startsWith(PREFIX_A)) {
                if (!isLegacyA(stored)) return false;
                iterations = LEGACY_ITERATIONS;
                body = stored.substring(PREFIX_A.length());
            } else return false;
            String[] pair = body.split("\\.", -1);
            if (pair.length != 2) return false;
            byte[] salt = Base64.getDecoder().decode(pair[0]), expected = Base64.getDecoder().decode(pair[1]);
            return salt.length == 16 && expected.length == 32 && MessageDigest.isEqual(expected, derive(pattern, salt, iterations));
        } catch (GeneralSecurityException | IllegalArgumentException ignored) { return false; }
    }

    private static int iterationsOf(String text) {
        try {
            int n = Integer.parseInt(text);
            return n > 0 && n <= MAX_STORED_ITERATIONS ? n : -1;
        } catch (RuntimeException ignored) { return -1; }
    }

    private static byte[] derive(String secret, byte[] salt, int iterations) throws GeneralSecurityException {
        PBEKeySpec spec = new PBEKeySpec(secret.toCharArray(), salt, iterations, 256);
        try { return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).getEncoded(); }
        finally { spec.clearPassword(); }
    }
}
