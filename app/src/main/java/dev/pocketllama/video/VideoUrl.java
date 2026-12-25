package dev.pocketllama.video;

import dev.pocketllama.core.PublicHost;

import java.io.IOException;
import java.net.URI;
import java.net.URISyntaxException;
import java.util.Locale;
import java.util.regex.*;

/** Shared text is data, never command-line options or a shell command. */
public final class VideoUrl {
    private static final Pattern LINK =
            Pattern.compile("https?://[^\\s<>\"\\p{Cntrl}]+", Pattern.CASE_INSENSITIVE);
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
