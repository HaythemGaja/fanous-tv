package com.nareshjagriya.tvtown;

import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.time.format.ResolverStyle;
import java.util.*;
import java.util.regex.*;
import java.util.zip.GZIPInputStream;
import javax.xml.parsers.SAXParserFactory;
import org.xml.sax.*;
import org.xml.sax.helpers.DefaultHandler;

/** Extended M3U and XMLTV are read sequentially so a large guide fits on a TV. */
final class PlaylistFeed {
    private static final Pattern ATTR = Pattern.compile("([A-Za-z0-9_-]+)\\s*=\\s*(?:\"([^\"]*)\"|'([^']*)'|([^\\s,]+))");
    private static final Pattern EPISODE = Pattern.compile("(?i)^(.*?)\\s*[-.:| ]*S(\\d{1,3})[ ._-]*E(\\d{1,4})\\b.*");
    private static final Pattern NUMBERED = Pattern.compile("(?i)^(.*?)\\s*[-.:| ]*(\\d{1,2})x(\\d{1,4})\\b.*");
    private static final Pattern MOVIE = Pattern.compile("(?i).*(?:/movie/.*|\\.(?:mp4|mkv|avi|mov|m4v|webm))$");
    static final class Entry {
        String name, group, logo, channel, url, kind, show;
        int season, episode;
    }
    interface Sink { void add(Entry entry) throws IOException; }
    interface Reader<T> { T read(InputStream in, URI base) throws Exception; }

    static URI address(String input) {
        if (input == null) throw new IllegalArgumentException("Enter an HTTP or HTTPS address.");   // #129
        try {
            URI uri = URI.create(input.trim());
            if (uri.getHost() != null && ("https".equalsIgnoreCase(uri.getScheme()) || "http".equalsIgnoreCase(uri.getScheme()))) return uri;
        } catch (IllegalArgumentException ignored) { }
        throw new IllegalArgumentException("Enter an HTTP or HTTPS address.");
    }
    // #121: one bounded attempt (redirects capped at 6 below), whole-body deadline.
    static final int CONNECT_MS = 12_000;
    static final int READ_MS = 30_000;
    static final long TOTAL_MS = 300_000L;

    static <T> T fetch(String url, Reader<T> reader) throws IOException {
        URI target;
        try { target = address(url); }
        catch (IllegalArgumentException bad) { throw new IOException(bad.getMessage(), bad); }   // #129: callers expect IOException
        for (int redirects = 0; redirects < 6; redirects++) {
            HttpURLConnection connection = (HttpURLConnection) target.toURL().openConnection();
            try {
                connection.setConnectTimeout(CONNECT_MS);
                connection.setReadTimeout(READ_MS);
                connection.setInstanceFollowRedirects(false);
                connection.setRequestProperty("Accept-Encoding","gzip");
                int status = connection.getResponseCode();
                if (status >= 300 && status <= 399 && connection.getHeaderField("Location") != null) {
                    URI next = address(target.resolve(connection.getHeaderField("Location")).toString());
                    if ("https".equalsIgnoreCase(target.getScheme()) && "http".equalsIgnoreCase(next.getScheme()))
                        throw new IOException("The IPTV feed redirected from HTTPS to HTTP, which Fanous TV does not follow.");
                    target = next;
                    continue;
                }
                if (status != 200) throw new IOException("The IPTV feed returned HTTP " + status + ".");
                try (InputStream raw=connection.getInputStream(); InputStream body=unpack(Net.deadlineStream(raw, TOTAL_MS))) {
                    return reader.read(body,target);
                }
            } catch (Exception e) {
                // #121: say which failure this was; the parser's own plain-word
                // errors (not an M3U, no streams, …) pass through untouched.
                if (Net.chainHas(e, java.net.SocketTimeoutException.class))
                    throw new IOException("The server took too long to respond.", e);
                if (Net.chainHas(e, javax.net.ssl.SSLException.class))
                    throw new IOException("The secure connection to the IPTV feed failed.", e);
                if (Net.chainHas(e, java.net.UnknownHostException.class)
                        || Net.chainHas(e, java.net.ConnectException.class)
                        || Net.chainHas(e, java.net.NoRouteToHostException.class))
                    throw new IOException("The IPTV feed could not be reached.", e);
                if (e instanceof IOException) throw (IOException) e;
                if (e instanceof IllegalArgumentException)
                    throw new IOException("The IPTV feed redirected to an address Fanous TV could not use.", e);
                throw new IOException("Could not read the IPTV feed. The provider sent unreadable data.", e);
            }
            finally { connection.disconnect(); }
        }
        throw new IOException("Too many feed redirects.");
    }
    static InputStream unpack(InputStream raw) throws IOException {
        BufferedInputStream in=new BufferedInputStream(raw);
        in.mark(2);
        boolean gzip=in.read()==31 && in.read()==139;
        in.reset();
        return gzip ? new GZIPInputStream(in) : in;
    }
    private static Map<String,String> attrs(String line) {
        Map<String,String> map = new HashMap<>();
        Matcher m = ATTR.matcher(line);
        while (m.find()) map.put(m.group(1).toLowerCase(Locale.ROOT),m.group(2)!=null?m.group(2):m.group(3)!=null?m.group(3):m.group(4));
        return map;
    }
    private static String resolve(URI base, String path) {
        if (path == null || path.trim().isEmpty()) return "";
        try { return address(base.resolve(path.trim().replace(" ","%20")).toString()).toASCIIString(); }
        catch (IllegalArgumentException e) { return ""; }
    }
    /** Longest playlist line read whole (#129): real lines are a few hundred chars. */
    static final int MAX_LINE_CHARS = 1_000_000;
    /** Most stream entries one playlist may carry into the catalog (#129). */
    static final int MAX_ENTRIES = 1_000_000;

    /**
     * Line reader with a hard length ceiling (#129): {@code readLine()} grows
     * without bound on a newline-free hostile body and OOMs a 32-bit TV before
     * the whole-body deadline can trip. Same terminators as {@code readLine()}
     * ({@code \n}, {@code \r}, {@code \r\n}); null only at clean end of input.
     */
    private static final class LineReader {
        private final BufferedReader in;
        private final char[] buf = new char[8192];
        private int pos, len;
        private boolean skipLf;
        LineReader(BufferedReader in) { this.in = in; }
        String nextLine() throws IOException {
            StringBuilder sb = null;
            for (;;) {
                if (pos >= len) {
                    len = in.read(buf);
                    pos = 0;
                    if (len < 0) return sb == null ? null : sb.toString();
                }
                while (pos < len) {
                    char c = buf[pos++];
                    if (skipLf) { skipLf = false; if (c == '\n') continue; }
                    if (c == '\r') { skipLf = true; return sb == null ? "" : sb.toString(); }
                    if (c == '\n') return sb == null ? "" : sb.toString();
                    if (sb == null) sb = new StringBuilder();
                    sb.append(c);
                    if (sb.length() > MAX_LINE_CHARS) throw new IOException("Playlist line too long.");
                }
            }
        }
    }

    static String parse(InputStream input, URI base, Sink sink) throws IOException {
        LineReader lines = new LineReader(new BufferedReader(new InputStreamReader(input,StandardCharsets.UTF_8)));
        String guide = "", line, name = "", group = "";
        Map<String,String> meta = Collections.emptyMap();
        boolean header = false;
        int count = 0;
        while ((line = lines.nextLine()) != null) {
            line = line.trim();
            if (!header) {
                if (line.startsWith("\ufeff")) line = line.substring(1).trim();
                if (line.isEmpty()) continue;
                if (!line.startsWith("#EXTM3U")) throw new IOException("Expected an extended M3U playlist.");
                header = true;
                Map<String,String> options = attrs(line);
                guide = resolve(base, options.getOrDefault("url-tvg",options.getOrDefault("x-tvg-url","")).split(",",-1)[0]);
            } else if (line.startsWith("#EXT-X-")) {
                throw new IOException("Enter the channel playlist, rather than an individual HLS stream.");
            } else if (line.startsWith("#EXTINF:")) {
                int comma = -1;
                char quote = 0;
                for (int i = 8; i < line.length(); i++) {
                    char ch = line.charAt(i);
                    if (quote != 0 && ch == quote) quote = 0;
                    else if (quote == 0 && (ch == '"' || ch == '\'')) quote = ch;
                    else if (quote == 0 && ch == ',') { comma = i; break; }
                }
                meta = attrs(comma < 0 ? line : line.substring(0,comma));
                name = comma < 0 ? "" : line.substring(comma+1).trim();
                group = meta.getOrDefault("group-title","");
            } else if (line.startsWith("#EXTGRP:")) group = line.substring(8).trim();
            else if (!line.isEmpty() && !line.startsWith("#")) {
                String url = resolve(base,line);
                if (!url.isEmpty()) {
                    Entry e = new Entry();
                    e.url=url;
                    e.name=name.isEmpty()?meta.getOrDefault("tvg-name","Channel "+(count+1)):name;
                    e.group=group; e.channel=meta.getOrDefault("tvg-id",""); e.logo=resolve(base,meta.get("tvg-logo"));
                    String path = URI.create(url).getPath();
                    String type = meta.getOrDefault("tvg-type",meta.getOrDefault("type","")).toLowerCase(Locale.ROOT);
                    // #153: the three space-eating quantifiers in these patterns partition
                    // a long space run cubically on a failing match (a 2,000-space name
                    // took seconds; longer, a hung refresh holding the catalog lock).
                    // Real episode names are short: over-long names skip the regex and
                    // fall through to the type/path series detection below.
                    Matcher episode=null;
                    boolean numbered=false;
                    boolean tagged=false;   // #183: a tag with no series prefix before it ("S02E03 - Arrival") still numbers the episode; only the show name needs the prefix (or the meta fallback below)
                    if (e.name.length()<=512) {
                        episode=EPISODE.matcher(e.name);
                        if (!episode.matches()) episode=NUMBERED.matcher(e.name);
                        tagged=episode.matches();
                        numbered=tagged && !episode.group(1).trim().isEmpty();
                    }
                    boolean series="series".equals(type) || "tvshow".equals(type) || path.startsWith("/series/");
                    if (!"live".equals(type) && (numbered || series)) {
                        e.kind="tv";
                        String prefix=numbered ? episode.group(1).trim() : "";
                        e.show=!prefix.isEmpty() ? prefix : meta.getOrDefault("series-title",e.name);
                        e.season=tagged ? Integer.parseInt(episode.group(2)) : 1;
                        e.episode=tagged ? Integer.parseInt(episode.group(3)) : 1;
                    } else if ("movie".equals(type)||"vod".equals(type)||(!"live".equals(type)&&MOVIE.matcher(path).matches())) e.kind="movie";
                    else e.kind="live";
                    if (count >= MAX_ENTRIES) throw new IOException("Playlist is too large.");   // #129
                    sink.add(e);
                    count++;
                }
                meta=Collections.emptyMap(); name=""; group="";
            }
        }
        if (count == 0) throw new IOException("Playlist contains no supported streams.");
        return guide;
    }

    static long time(String value) {
        if (value == null) return 0;
        try {
            // The first two whitespace tokens, read in place (#155): the guide
            // document is byte-unbounded, so splitting the attribute whole built
            // a piece per token of however long a crafted attribute ran.
            int n=value.length(), i=0;
            while (i<n && value.charAt(i)<=' ') i++;   // trim's left edge; tokens split on \s below
            int dateStart=i;
            while (i<n && !isSpace(value.charAt(i))) i++;
            String date=value.substring(dateStart,i);
            String zone=null;
            while (i<n && isSpace(value.charAt(i))) i++;
            if (i<n) {
                int zoneStart=i;
                while (i<n && !isSpace(value.charAt(i))) i++;
                zone=value.substring(zoneStart,i);
            }
            if (date.length()==12) date+="00";
            ZoneOffset offset=zone!=null?ZoneOffset.of(zone):ZoneOffset.UTC;
            // #169: STRICT, as every twin date reader refuses (#166-#168) — the default SMART resolver clipped a day past the month's end (Feb 30, Nov 31) to the month's last day, landing the programme on an invented day instead of reading unknown (0)
            return LocalDateTime.parse(date,DateTimeFormatter.ofPattern("uuuuMMddHHmmss",Locale.ROOT).withResolverStyle(ResolverStyle.STRICT)).toInstant(offset).toEpochMilli();
        } catch (RuntimeException e) { return 0; }
    }
    private static boolean isSpace(char c) { return c==' '||c=='\t'||c=='\n'||c=='\u000B'||c=='\f'||c=='\r'; }
    static SortedMap<Long,String> guide(InputStream in,String channel,long now) throws Exception {
        TreeMap<Long,String> list=new TreeMap<>();
        SAXParserFactory f=SAXParserFactory.newInstance();
        f.setNamespaceAware(true);
        XMLReader xml=f.newSAXParser().getXMLReader();
        xml.setFeature("http://xml.org/sax/features/external-general-entities",false);
        xml.setFeature("http://xml.org/sax/features/external-parameter-entities",false);
        xml.setEntityResolver((publicId,systemId)->new InputSource(new StringReader("")));
        xml.setContentHandler(new DefaultHandler() {
            long start;
            boolean match, title;
            final StringBuilder text=new StringBuilder();
            @Override public void startElement(String uri,String local,String q,Attributes a) {
                if ("programme".equals(local)) {
                    start=time(a.getValue("start")); long stop=time(a.getValue("stop"));
                    match=channel.equals(a.getValue("channel")) && start>0 && (stop>0?stop>now:start>=now);
                } else if (match && "title".equals(local)) {title=true; text.setLength(0);}
            }
            @Override public void characters(char[] ch,int i,int n) {
                if (title && text.length()<1024) text.append(ch,i,Math.min(n,1024-text.length()));
            }
            @Override public void endElement(String uri,String local,String q) {
                if ("title".equals(local) && title) {
                    String name=text.toString().trim();
                    if (!name.isEmpty()) list.putIfAbsent(start,name);
                    if (list.size()>12) list.pollLastEntry();
                    title=false;
                } else if ("programme".equals(local)) {match=false;title=false;}
            }
        });
        xml.parse(new InputSource(in));
        return list;
    }
}
