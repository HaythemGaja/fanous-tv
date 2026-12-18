package com.nareshjagriya.tvtown;

import java.util.regex.Pattern;

/**
 * Credential scrubbing for anything that can reach a log, a toast, a status
 * line or a diagnostics surface (R17). The provider is HTTP-only and its
 * stream/API URLs carry the account by design — playback needs them in
 * memory — but they must never be written down. Anything unrecognized that
 * looks like a credential value is dropped rather than passed through.
 */
final class Secrets {
    private Secrets() { }

    // #150: the underscore/hyphen spellings included — "user_name=…" and "pass_word=…"
    // read as credentials to any reader, and passed this scrubber whole before.
    // #151: the colon and spaced spellings too ("password: …", "user_name = …") — the same
    // label-and-value shape a log line or an echoed error carries, likewise passed whole.
    // #152: a quoted value too ("password=\"…\"") — a quote right after the separator left
    // the value pattern nothing to take, and the credential passed whole.
    // #153: a quoted label too ("\"password\"=\"…\"") — the separator after a closing
    // quote matched nothing, and the credential passed whole.
    // #162 (pass 50): a quoted value holding a space too ("password=\"hunter 2\"") — the
    // value pattern stopped at the space and the credential's tail passed whole
    // ("password=\"*** 2\""). The quoted alternative now takes up to the closing quote;
    // an unquoted value still stops at '&' or whitespace, as before.
    // #163 (pass 51): an escaped quote too — a credential carried inside a JSON string
    // ("password=\"hunter 2\"" as escaped chars): the value pattern took the backslash for
    // the value and left the credential standing whole. Each structural quote below now
    // also takes an optional backslash; plain shapes stay byte-identical (Iptv107Test).
    // #164 (pass 52): the other quote inside a quoted value, an unterminated quoted
    // value, and a slash-escaped credential URL likewise passed whole - the shapes
    // #162/#163 disclosed and left. The quoted content now runs to its own closing
    // quote (or end of text), and the stream/userinfo patterns take an optional
    // backslash before each structural slash; plain shapes stay byte-identical.
    // #172 (pass 60): an escaped quote inside the quoted value (a password
    // holding a quote character) likewise leaked its tail: the content
    // stopped at the escaped quote and left the rest of the value standing.
    // Each quoted content now also takes an escaped quote when a value
    // character follows it; a structural follower (quote, backslash, close
    // brace, comma, colon) keeps it as the carriage closer, so the plain
    // and carriage shapes stay byte-identical (Iptv116Pass60Test).
    // #175 (pass 63): the passphrase label likewise passed whole — the pass
    // alternative stops at the separator check in the middle of the word, so
    // passphrase=, pass_phrase: and "passphrase":"…" all leaked. The
    // pass[_-]?phrase spelling joins the family in the password patterns and
    // the JSON credential pair; plain shapes stay byte-identical.
    // #176 (pass 64): the same stop mid-word leaks the plural labels and
    // passcode (passwords=, usernames=, tokens=, api_keys=, passcode= all
    // passed whole in this pass's probe), the colon scheme spellings
    // (Bearer: ..., Basic: ...) passed whole, and the stream-path pattern was
    // the one family without case folding (/LIVE/... passed whole). The
    // plurals and pass[_-]?code join their families, the scheme separators
    // take ":"/"=", and the stream kinds fold case; plain shapes stay
    // byte-identical.
    // #177 (pass 65): the short settled labels stop mid-word in their
    // plurals (passwds=, pwds=, users= passed whole in this pass's probe),
    // the Bearer alphabet stops at ~ and % (a token tail passed whole),
    // and userinfo stopped at the first @ (a password holding @ leaked
    // its tail, and the // spelling had no match at all). The plurals
    // join their families, the Bearer class takes ~ and %, and userinfo
    // runs to the last @ in the authority segment, // spelling included;
    // plain shapes stay byte-identical.
    // #178 (pass 66): an apostrophe inside a credential value stops every
    // value class (the param values, the stream segments and the userinfo
    // authority alike) and the tail past it passes whole — password=hunt'er2
    // read password=***'er2, /movie/user1/p@ss'word/123.mkv read
    // the starred form with the tail standing past the apostrophe, and
    // an apostrophe in the user segment passed the whole stream path. A
    // single quote is an ordinary password character URL builders leave raw;
    // a double quote stays the structural boundary (a URL carries it
    // percent-encoded, and the quoted patterns own the quoted shapes). The
    // apostrophe joins the three value classes; plain shapes stay
    // byte-identical.
    private static final Pattern PASSWORD_PARAM = Pattern.compile("(?i)(\\\\?[\"']?(?:pass[_-]?words?|pass[_-]?phrases?|pass[_-]?codes?|passwds?|pass|pwds?)\\\\?[\"']?\\s*[:=]\\s*)(?!\\\\?[\"'])[^&\\s\\\"]+");
    private static final Pattern PASSWORD_DQ = Pattern.compile("(?i)(\\\\?[\"']?(?:pass[_-]?words?|pass[_-]?phrases?|pass[_-]?codes?|passwds?|pass|pwds?)\\\\?[\"']?\\s*[:=]\\s*\\\\?\")(?:\\\\(?!\\\")|\\\\\"(?=[^\"\\\\},:])|[^\\\"\\\\])*\\\\?(?=\\\"|\\z)");
    private static final Pattern PASSWORD_SQ = Pattern.compile("(?i)(\\\\?[\"']?(?:pass[_-]?words?|pass[_-]?phrases?|pass[_-]?codes?|passwds?|pass|pwds?)\\\\?[\"']?\\s*[:=]\\s*\\\\?')(?:\\\\(?!\\')|\\\\'(?=[^'\\\\},:])|[^\\'\\\\])*\\\\?(?=\\'|\\z)");
    private static final Pattern USER_PARAM = Pattern.compile("(?i)(\\\\?[\"']?(?:user[_-]?names?|users?)\\\\?[\"']?\\s*[:=]\\s*)(?!\\\\?[\"'])[^&\\s\\\"]+");
    private static final Pattern USER_DQ = Pattern.compile("(?i)(\\\\?[\"']?(?:user[_-]?names?|users?)\\\\?[\"']?\\s*[:=]\\s*\\\\?\")(?:\\\\(?!\\\")|\\\\\"(?=[^\"\\\\},:])|[^\\\"\\\\])*\\\\?(?=\\\"|\\z)");
    private static final Pattern USER_SQ = Pattern.compile("(?i)(\\\\?[\"']?(?:user[_-]?names?|users?)\\\\?[\"']?\\s*[:=]\\s*\\\\?')(?:\\\\(?!\\')|\\\\'(?=[^'\\\\},:])|[^\\'\\\\])*\\\\?(?=\\'|\\z)");
    private static final Pattern API_KEY_PARAM = Pattern.compile("(?i)(\\\\?[\"']?(?:api[_-]?keys?|access[_-]?tokens?|tokens?)\\\\?[\"']?\\s*[:=]\\s*)(?!\\\\?[\"'])[^&\\s\\\"]+");
    private static final Pattern API_KEY_DQ = Pattern.compile("(?i)(\\\\?[\"']?(?:api[_-]?keys?|access[_-]?tokens?|tokens?)\\\\?[\"']?\\s*[:=]\\s*\\\\?\")(?:\\\\(?!\\\")|\\\\\"(?=[^\"\\\\},:])|[^\\\"\\\\])*\\\\?(?=\\\"|\\z)");
    private static final Pattern API_KEY_SQ = Pattern.compile("(?i)(\\\\?[\"']?(?:api[_-]?keys?|access[_-]?tokens?|tokens?)\\\\?[\"']?\\s*[:=]\\s*\\\\?')(?:\\\\(?!\\')|\\\\'(?=[^'\\\\},:])|[^\\'\\\\])*\\\\?(?=\\'|\\z)");
    private static final Pattern BEARER = Pattern.compile("(?i)(Bearer[\\s:=]+\\\\?[\"']?)(?:[A-Za-z0-9._\\-+/=%~]|\\\\/)+");
    private static final Pattern BASIC = Pattern.compile("(?i)(Basic[\\s:=]+\\\\?[\"']?)(?:[A-Za-z0-9+/=_\\-]|\\\\/)+");
    /** URL userinfo: scheme://user[:password]@host — a port (no "@") is not matched; a password-less userinfo (#150) is a credential too. */
    private static final Pattern USERINFO = Pattern.compile("((?::\\\\/\\\\/|://)|//)[^/@\\s\\\"]+(?:[^/\\s\\\"]*)@");
    /** JSON credential fields, as an account reply echoed into a failure carries them (#150: the underscore spellings too; #151: single-quoted fields too). */
    // (The former single JSON_CRED pattern is replaced by the DQ/SQ pair: a fallback
    // re-match ate the closing backslash of an escaped scrubbed value, #164.)
    private static final Pattern JSON_CRED_DQ = Pattern.compile("(?i)(\\\\?[\"'](?:pass[_-]?words?|pass[_-]?phrases?|pass[_-]?codes?|passwds?|pass|pwds?|user[_-]?names?|users?|tokens?|access[_-]?tokens?|api[_-]?keys?)\\\\?[\"']\\s*:\\s*\\\\?\")(?:\\\\(?!\\\")|\\\\\"(?=[^\"\\\\},:])|[^\\\"\\\\])*\\\\?(?=\\\"|\\z)");
    private static final Pattern JSON_CRED_SQ = Pattern.compile("(?i)(\\\\?[\"'](?:pass[_-]?words?|pass[_-]?phrases?|pass[_-]?codes?|passwds?|pass|pwds?|user[_-]?names?|users?|tokens?|access[_-]?tokens?|api[_-]?keys?)\\\\?[\"']\\s*:\\s*\\\\?')(?:\\\\(?!\\')|\\\\'(?=[^'\\\\},:])|[^\\'\\\\])*\\\\?(?=\\'|\\z)");
    /** Xtream stream path: /<kind>/<user>/<password>/<id>.<ext> — user/password segments. */
    private static final Pattern STREAM_CREDS = Pattern.compile("(?i)(\\\\?/movie\\\\?/|\\\\?/series\\\\?/|\\\\?/live\\\\?/|\\\\?/timeshift\\\\?/)[^/\\s\\\"]+\\\\?/[^/\\s\\\"]+");

    static String scrub(String text) {
        if (text == null) return "";
        String out = text;
        out = USERINFO.matcher(out).replaceAll("$1***@");
        out = STREAM_CREDS.matcher(out).replaceAll("$1***/***");
        out = PASSWORD_DQ.matcher(out).replaceAll("$1***");
        out = PASSWORD_SQ.matcher(out).replaceAll("$1***");
        out = PASSWORD_PARAM.matcher(out).replaceAll("$1***");
        out = USER_DQ.matcher(out).replaceAll("$1***");
        out = USER_SQ.matcher(out).replaceAll("$1***");
        out = USER_PARAM.matcher(out).replaceAll("$1***");
        out = API_KEY_DQ.matcher(out).replaceAll("$1***");
        out = API_KEY_SQ.matcher(out).replaceAll("$1***");
        out = API_KEY_PARAM.matcher(out).replaceAll("$1***");
        out = BEARER.matcher(out).replaceAll("$1***");
        out = BASIC.matcher(out).replaceAll("$1***");
        out = JSON_CRED_DQ.matcher(out).replaceAll("$1***");
        out = JSON_CRED_SQ.matcher(out).replaceAll("$1***");
        return out;
    }

    /**
     * Whether this failure is the TV being out of (or nearly out of) storage:
     * an SQLite failure at any depth in the cause chain, or a message saying
     * so. Case-insensitive because the OS words a full disk "No space left
     * on device" with a capital N, which a lower-case match misses (#119).
     */
    static boolean isStorageFailure(Throwable t) {
        for (Throwable x = t; x != null; x = x.getCause()) {
            String kind = x.getClass().getSimpleName();
            String msg = x.getMessage() == null ? "" : x.getMessage().toLowerCase(java.util.Locale.ROOT);
            if (kind.contains("SQLite") || msg.contains("no space") || msg.contains("disk")
                    || msg.contains("database is locked"))
                return true;
        }
        return false;
    }

    // ---- failure classification (#121) -------------------------------------
    // One pure reading of "what actually went wrong", shared by the connect
    // form, the Refresh report and the browse banners: no internet-side
    // failure (timeout, DNS, refused connection, secure-connection failure),
    // a provider refusal (401/403), a busy/provider HTTP status, provider
    // junk (unreadable data), storage, or unknown. Classification walks the
    // whole cause chain by exception type first, then by the plain-word
    // sentences the fetchers throw; raw exception text is never classified
    // by substring guessing.

    enum FailureKind { STORAGE, TIMEOUT, UNREACHABLE, SECURE, REFUSED, BUSY, HTTP, JUNK, UNKNOWN }

    private static final String[] PASS_THROUGH = {
            "Check your Xtream account.",
            "The server did not accept this account. Check your login and subscription.",
            "Expected an extended M3U playlist.",
            "Enter the channel playlist, rather than an individual HLS stream.",
            "Playlist contains no supported streams.",
            "Too many feed redirects.",
            "The IPTV feed redirected from HTTPS to HTTP, which Fanous TV does not follow.",
            "Could not read the selected file.",
            "Could not read this IPTV server response.",
            "Could not store the account.",
            "Could not store the playlist.",
            "This TV could not save the source.",
    };

    private static final String[] JUNK_SENTENCES = {
            "Could not read this IPTV server response.",
            "Unreadable TMDB response",
            "Unreadable JustWatch response",
            "Expected an extended M3U playlist.",
            "Enter the channel playlist, rather than an individual HLS stream.",
            "Playlist contains no supported streams.",
            "Could not read the IPTV feed. The provider sent unreadable data.",
    };

    /** The HTTP status a failure carries, if any: a Net failure's own, or one named in an authored sentence. */
    static int httpStatus(Throwable t) {
        for (Throwable x = t; x != null; x = x.getCause()) {
            if (x instanceof Net.Failure && ((Net.Failure) x).status > 0) return ((Net.Failure) x).status;
            String m = x.getMessage();
            int code = m == null ? 0 : authoredHttpCode(m);
            if (code > 0) return code;
        }
        return 0;
    }

    private static int authoredHttpCode(String m) {
        String[] prefixes = {"IPTV server returned HTTP ", "The IPTV feed returned HTTP "};
        for (String p : prefixes) {
            if (!m.startsWith(p)) continue;
            int end = m.indexOf('.', p.length());
            try {
                int code = Integer.parseInt(m.substring(p.length(), end < 0 ? m.length() : end).trim());
                return code >= 100 && code <= 599 ? code : 0;
            } catch (NumberFormatException bad) {
                return 0;
            }
        }
        return 0;
    }

    static FailureKind classify(Throwable t) {
        if (t == null) return FailureKind.UNKNOWN;
        if (isStorageFailure(t)) return FailureKind.STORAGE;
        boolean timeout = false, secure = false, unreachable = false, junk = false, refused = false;
        int status = httpStatus(t);
        for (Throwable x = t; x != null; x = x.getCause()) {
            if (x instanceof java.net.SocketTimeoutException) timeout = true;
            else if (x instanceof javax.net.ssl.SSLException) secure = true;
            else if (x instanceof java.net.UnknownHostException || x instanceof java.net.ConnectException
                    || x instanceof java.net.NoRouteToHostException) unreachable = true;
            if ("JSONException".equals(x.getClass().getSimpleName())) junk = true;
            String m = x.getMessage();
            if (m == null) continue;
            if (m.equals("Check your Xtream account.")) refused = true;
            else if (m.equals("The server took too long to respond.")) timeout = true;
            else if (m.equals("The secure connection to the IPTV server failed.")
                    || m.equals("The secure connection to the IPTV feed failed.")) secure = true;
            else if (m.equals("The IPTV server could not be reached.")
                    || m.equals("The IPTV feed could not be reached.")) unreachable = true;
            else {
                for (String s : JUNK_SENTENCES) if (m.equals(s)) { junk = true; break; }
                if (m.startsWith("Expected ") && m.contains(" at line ")) junk = true;   // stream-JSON parse errors
            }
        }
        if (timeout) return FailureKind.TIMEOUT;
        if (secure) return FailureKind.SECURE;
        if (unreachable) return FailureKind.UNREACHABLE;
        if (status == 429) return FailureKind.BUSY;
        if (status == 401 || status == 403 || refused) return FailureKind.REFUSED;
        if (status >= 400) return FailureKind.HTTP;
        if (junk) return FailureKind.JUNK;
        return FailureKind.UNKNOWN;
    }

    /** Short plain phrase for a Refresh report parenthesis; "" when nothing honest can be said. */
    static String detail(Throwable t) {
        int code = httpStatus(t);
        switch (classify(t)) {
            case STORAGE: return "TV low on space";
            case TIMEOUT: return "timed out waiting for the provider";
            case SECURE: return "the secure connection to the provider failed";
            case UNREACHABLE: return "the provider could not be reached";
            case REFUSED: return code > 0 ? "provider refused the account (HTTP " + code + ")"
                    : "provider refused the account";
            case BUSY: return code > 0 ? "provider is busy right now (HTTP " + code + ")"
                    : "provider is busy right now";
            case HTTP:
                if (code == 404) return "provider has no such address (HTTP 404)";
                if (code >= 500) return "provider is unavailable right now (HTTP " + code + ")";
                return "provider returned HTTP " + code;
            case JUNK: return "provider sent unreadable data";
            default: return "";
        }
    }

    /** One honest plain-words sentence for a dialog or banner; never raw exception text. */
    static String sentence(Throwable t) {
        if (t == null) return "Could not connect. Try again.";
        for (Throwable x = t; x != null; x = x.getCause()) {
            String m = x.getMessage();
            if (m == null) continue;
            for (String s : PASS_THROUGH) if (m.equals(s)) return scrub(m);
        }
        int code = httpStatus(t);
        switch (classify(t)) {
            case STORAGE:
                return "This TV could not store the source. Free space on the TV, then try again.";
            case TIMEOUT:
                return "The server took too long to respond. Try again.";
            case SECURE:
                return "The secure connection to the server failed. Try again.";
            case UNREACHABLE:
                return "The server could not be reached. Try again when the connection is back.";
            case REFUSED:
                return code > 0 ? "The provider refused this account (HTTP " + code + "). Check the login and subscription."
                        : "The provider refused this account. Check the login and subscription.";
            case BUSY:
                return "The provider is busy right now (HTTP " + code + "). Try again in a minute.";
            case HTTP:
                if (code == 404) return "The provider could not find that address (HTTP 404). Check the address.";
                if (code >= 500) return "The provider is unavailable right now (HTTP " + code + "). Try again later.";
                return "The provider returned HTTP " + code + ". Try again.";
            case JUNK:
                return "The provider sent a response Fanous TV could not read.";
            default:
                return "Could not connect. Try again.";
        }
    }

    /** Honest setup error text (R15): storage failures say so; URLs never leak. */
    static String setupError(Throwable t) {
        if (t == null) return "Could not connect. Try again.";
        String msg = t.getMessage() == null ? "" : t.getMessage();
        if (isStorageFailure(t))
            return "This TV could not store the source. Free space on the TV, then try again.";
        if (t instanceof IllegalArgumentException && !msg.trim().isEmpty())
            return scrub(msg);
        return sentence(t);
    }
}
