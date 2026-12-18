package com.nareshjagriya.tvtown;

import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

/** Account-bound Xtream requests. URLs with account information stay inside the client. */
final class XtreamWire {
    final String server, user;
    private final String password;

    /** The saved password, for the edit form's blank-keeps-the-stored-one path only (.30, #59). */
    String password() { return password; }

    XtreamWire(String server, String user, String password) {
        // #129: a missing field reads as the form's own "enter" sentence, never a crash.
        if (server == null) throw new IllegalArgumentException("Enter a valid server address.");
        if (user == null || password == null) throw new IllegalArgumentException("Enter your username and password.");
        URI u;
        try {
            u = URI.create(server.trim());
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("Enter a valid server address.");
        }
        if (u.getHost() == null || u.getUserInfo() != null || u.getQuery() != null || u.getFragment() != null
                || !("https".equals(u.getScheme()) || "http".equals(u.getScheme())))
            throw new IllegalArgumentException("Enter an HTTP or HTTPS server address.");
        this.server = u.toASCIIString().replaceAll("/+$", "");
        this.user = user.trim();
        this.password = password;
        if (this.user.isEmpty() || password.isEmpty()) throw new IllegalArgumentException("Enter your username and password.");
    }

    private static String encode(String s) {
        try {
            return URLEncoder.encode(s, "UTF-8").replace("+", "%20");
        } catch (java.io.UnsupportedEncodingException impossible) {
            throw new AssertionError(impossible);
        }
    }

    String api(String action, String... params) {
        StringBuilder url = new StringBuilder(server).append("/player_api.php?username=").append(encode(user))
                .append("&password=").append(encode(password));
        if (!action.isEmpty()) url.append("&action=").append(encode(action));
        if (params.length % 2 != 0) throw new IllegalArgumentException("Invalid request.");
        for (int i = 0; i < params.length; i += 2) url.append('&').append(encode(params[i])).append('=').append(encode(params[i + 1]));
        return url.toString();
    }

    String stream(String kind, int id, String extension) {
        if (kind == null || !(kind.equals("movie") || kind.equals("series") || kind.equals("live")) || id <= 0)
            throw new IllegalArgumentException("Invalid stream.");
        String ext = extension == null ? "" : extension.toLowerCase(Locale.ROOT);
        if (!ext.matches("[a-z0-9]{1,8}")) ext = kind.equals("live") ? "ts" : "mp4";
        return server + "/" + kind + "/" + encode(user) + "/" + encode(password) + "/" + id + "." + ext;
    }

    String xmltv() {
        return server + "/xmltv.php?username=" + encode(user) + "&password=" + encode(password) + "&prev_days=2&next_days=2";
    }

    String archive(int id,long start,long end,java.time.ZoneId zone) {
        if (id<=0 || start<=0 || end<=start || zone==null) throw new IllegalArgumentException("Invalid programme");
        String stamp=java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd:HH-mm",Locale.ROOT)
                .withZone(zone).format(java.time.Instant.ofEpochMilli(start));
        long minutes=(end-start+59999)/60000;
        return server+"/timeshift/"+encode(user)+"/"+encode(password)+"/"+minutes+"/"+stamp+"/"+id+".ts";
    }

    interface Read<T> { T read(InputStream input) throws Exception; }

    // #121: one bounded attempt per request (the manual Refresh is the retry),
    // with a whole-body deadline so a trickling panel cannot hold a refresh open.
    static final int CONNECT_MS = 12_000;
    static final int READ_MS = 30_000;
    static final long TOTAL_MS = 180_000L;

    <T> T request(String action, Read<T> read, String... params) throws IOException {
        HttpURLConnection c = null;
        try {
            c = (HttpURLConnection) URI.create(api(action, params)).toURL().openConnection();
            c.setInstanceFollowRedirects(false);
            c.setUseCaches(false);
            c.setConnectTimeout(CONNECT_MS);
            c.setReadTimeout(READ_MS);
            c.setRequestProperty("Accept", "application/json");
            c.setRequestProperty("User-Agent", "Fanous TV");
            int status = c.getResponseCode();
            if (status == 401 || status == 403) throw new IOException("Check your Xtream account.");
            if (status != 200) throw new IOException("IPTV server returned HTTP " + status + ".");
            try (InputStream in = Net.deadlineStream(c.getInputStream(), TOTAL_MS)) {
                return read.read(in);
            }
        } catch (Exception e) {
            String msg = e.getMessage();
            if (e instanceof IOException && ("Check your Xtream account.".equals(msg)
                    || (msg != null && msg.matches("IPTV server returned HTTP [0-9]{3}\\."))))
                throw (IOException) e;
            // #121: a connection that never arrived is not unreadable data — name it.
            if (Net.chainHas(e, java.net.SocketTimeoutException.class))
                throw new IOException("The server took too long to respond.", e);
            if (Net.chainHas(e, javax.net.ssl.SSLException.class))
                throw new IOException("The secure connection to the IPTV server failed.", e);
            if (Net.chainHas(e, java.net.UnknownHostException.class)
                    || Net.chainHas(e, java.net.ConnectException.class)
                    || Net.chainHas(e, java.net.NoRouteToHostException.class))
                throw new IOException("The IPTV server could not be reached.", e);
            throw new IOException("Could not read this IPTV server response.", e);
        } finally {
            if (c != null) c.disconnect();
        }
    }

    static String guideText(String raw) {
        try {
            if (raw.length() % 4 != 0) return raw;
            byte[] b = java.util.Base64.getDecoder().decode(raw);
            String s = StandardCharsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(b)).toString();
            if (s.trim().isEmpty()) return raw;
            // #153: plain one-word titles in the Base64 alphabet ("Kids", "City",
            // "Will"...) also decode cleanly to garbage. Accept the decode only
            // with encoded evidence: a padding/digit/alphabet-mark char in the
            // raw text, a space in the decoded text, or a decoded text written
            // wholly outside ASCII (a foreign-script title; one stray high
            // char amid ASCII punctuation — "Idea" -> "!ך" — is garbage).
            boolean evidenced = false;
            for (char ch : raw.toCharArray()) if (ch == '=' || ch == '+' || ch == '/' || (ch >= '0' && ch <= '9')) evidenced = true;
            boolean allHigh = !s.isEmpty();
            for (char ch : s.toCharArray()) {
                if (Character.isISOControl(ch) && !Character.isWhitespace(ch)) return raw;
                if (ch == ' ') evidenced = true;
                if (ch <= 127) allHigh = false;
            }
            return evidenced || allHigh ? s : raw;
        } catch (Exception ignored) {
            return raw;
        }
    }
}
