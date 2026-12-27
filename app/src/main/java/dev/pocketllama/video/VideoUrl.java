package dev.pocketllama.video;

import dev.pocketllama.core.PublicHost;

import java.io.IOException;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.URLDecoder;
import java.util.Locale;
import java.util.regex.*;

/** Shared text is data, never command-line options or a shell command. */
public final class VideoUrl {
    private static final Pattern LINK =
            Pattern.compile("https?://[^\\s<>\"\\p{Cntrl}]+", Pattern.CASE_INSENSITIVE);
    private static final Pattern ENCODED = Pattern.compile("%[0-9A-Fa-f]{2}");
    private static final Pattern INDIRECT = Pattern.compile(
            "https?\\s*:|[\\\\\\p{Cntrl}]|(?:^|[^a-z0-9])(?:"
            + "youtu\\.be|youtube(?:-nocookie)?\\.com|googlevideo\\.com|ytimg\\.com"
            + "|youtubei?\\.googleapis\\.com|youtube(?:education|kids)\\.com"
            + "|proxy|yt-?dlp?|youtube-dl|videoplayback)(?:$|[^a-z0-9])"
            + "|[?&](?:url|proxy|youtube_id|youtube_url|ytid)=|[?&]v=[a-z0-9_-]{11}(?:$|[&#])",
            Pattern.CASE_INSENSITIVE);
    static final String PUBLIC_LINK =
            "Нужна публичная ссылка на видеоплатформу без логина в адресе";

    private VideoUrl() {}

    public static String parse(String text) throws IOException {
        if (text == null || text.length() > 12000)
            throw new IOException("Вставьте ссылку на один ролик");
        Matcher match = LINK.matcher(text);
        if (!match.find())
            throw new IOException("Нужна ссылка, начинающаяся с https:// или http://");
        int end = match.end();
        while (end > match.start() && ".,;!)}]".indexOf(text.charAt(end - 1)) >= 0) end--;
        if (end - match.start() > 4096) throw new IOException(PUBLIC_LINK);
        try {
            URI uri = new URI(text.substring(match.start(), end));
            if (!PublicHost.isDomain(uri.getHost())
                    || uri.getRawUserInfo() != null
                    || uri.getRawAuthority().endsWith(":")
                    || uri.getPort() != -1 && uri.getPort() != 80 && uri.getPort() != 443)
                throw new IOException(PUBLIC_LINK);
            String url = uri.toASCIIString();
            if (url.length() > 4096) throw new IOException(PUBLIC_LINK);
            return url;
        } catch (URISyntaxException invalid) {
            throw new IOException(PUBLIC_LINK);
        }
    }

    public static String host(String url) {
        try {
            return new URI(url).getHost().replaceFirst("^www\\.", "");
        } catch (Exception e) {
            return "Видео";
        }
    }

    /**
     * A publisher link must be one independent HTTPS address, never a wrapper around a player
     * link. Only inspect decoded copies, so that the original signed URL stays byte-for-byte intact.
     * The caller must also enforce PlayVideoPolicy and the launcher checks every network hop.
     */
    public static boolean isPublisherMedia(String raw) {
        if (raw == null || raw.length() > 4096) return false;
        try {
            URI uri = new URI(raw);
            if (!"https".equalsIgnoreCase(uri.getScheme())
                    || uri.getPort() != -1 && uri.getPort() != 443
                    || !uri.toASCIIString().equals(parse(raw))) return false;
            String address = raw.substring(raw.indexOf(':') + 1);
            for (int depth = 0; depth <= 3; depth++) {
                if (INDIRECT.matcher(address).find()) return false;
                if (!ENCODED.matcher(address).find()) return true;
                if (depth == 3) return false;
                address = URLDecoder.decode(address, "UTF-8");
            }
        } catch (URISyntaxException | IOException | IllegalArgumentException invalid) {
            return false;
        }
        return false;
    }

    /** A single video only. Never forward playlist, referrer, tracking or timestamp parameters. */
    public static String youtube(String url) {
        if (url == null || url.length() > 4096) return null;
        URI uri;
        try {
            uri = new URI(url);
        } catch (URISyntaxException invalid) {
            return null;
        }
        if (!"https".equalsIgnoreCase(uri.getScheme()) || uri.getHost() == null
                || uri.getRawUserInfo() != null || uri.getRawAuthority().endsWith(":")
                || uri.getPort() != -1 && uri.getPort() != 443) return null;
        String path = uri.getRawPath();
        String id = null;
        switch (uri.getHost().toLowerCase(Locale.ROOT)) {
            case "youtu.be":
                if (!path.startsWith("/")) return null;
                id = path.substring(1);
                break;
            case "youtube.com":
            case "www.youtube.com":
            case "m.youtube.com":
            case "youtube-nocookie.com":
            case "www.youtube-nocookie.com":
                if (path.startsWith("/shorts/") || path.startsWith("/embed/") || path.startsWith("/live/"))
                    id = path.substring(path.indexOf('/', 1) + 1);
                else if (!path.equals("/watch")) return null;
                break;
            default:
                return null;
        }
        String query = uri.getRawQuery();
        if (query != null) {
            for (String field : query.split("&")) {
                if (field.equals("v") || field.equals("%76") || field.startsWith("%76=")) return null;
                if (!field.startsWith("v=")) continue;
                if (id != null) return null;
                id = field.substring(2);
            }
        }
        return id != null && id.matches("[a-zA-Z0-9_-]{11}")
                ? "https://www.youtube.com/watch?v=" + id : null;
    }

    public static String at(String raw, long milliseconds) throws IOException {
        String url = parse(raw);
        URI uri = URI.create(url);
        String host = uri.getHost().toLowerCase(Locale.ROOT);
        // Timestamps are platform-specific. Preserve the original URL for other sites.
        if (!(host.equals("youtu.be")
                || host.equals("youtube.com")
                || host.endsWith(".youtube.com"))) return url;
        String base = url.split("#", 2)[0];
        int split = base.indexOf('?');
        java.util.ArrayList<String> query = new java.util.ArrayList<>();
        if (split >= 0) {
            for (String part : base.substring(split + 1).split("&"))
                if (!part.isEmpty() && !part.matches("^(t|start)=.*")) query.add(part);
            base = base.substring(0, split);
        }
        query.add("t=" + Math.max(0, milliseconds / 1000));
        return base + "?" + String.join("&", query);
    }
}
