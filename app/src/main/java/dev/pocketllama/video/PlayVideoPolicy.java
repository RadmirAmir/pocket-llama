package dev.pocketllama.video;

import java.io.IOException;
import java.net.URI;
import java.util.Locale;

/** Offline routing only. The Play launcher checks the response and every subsequent destination. */
public final class PlayVideoPolicy {
    private PlayVideoPolicy() {}

    // Keep in sync with distribution/play/video/launcher.py (covered by test_play_video.py).
    private static final String[] FILE_ONLY = {
        "youtube.com", "youtu.be", "youtube-nocookie.com", "googlevideo.com", "ytimg.com",
        "youtube.googleapis.com", "youtubeeducation.com", "youtubekids.com", "youtubei.googleapis.com",
        "vimeo.com", "vimeocdn.com", "dailymotion.com", "dai.ly", "dmcdn.net",
        "tiktok.com", "tiktokcdn.com", "tiktokv.com", "instagram.com", "cdninstagram.com",
        "facebook.com", "fb.watch", "fbcdn.net", "twitter.com", "x.com", "twimg.com",
        "twitch.tv", "ttvnw.net", "rutube.ru", "vkvideo.ru", "vk.com", "vk.ru", "ok.ru",
        "netflix.com", "nflxvideo.net", "disneyplus.com", "primevideo.com", "spotify.com",
        "soundcloud.com", "sndcdn.com"
    };

    public static boolean canDownload(String raw) {
        try {
            URI uri = URI.create(VideoUrl.parse(raw));
            if (!"https".equalsIgnoreCase(uri.getScheme())
                    || uri.getPort() != -1 && uri.getPort() != 443) return false;
            String host = uri.getHost().toLowerCase(Locale.ROOT).replaceFirst("\\.$", "");
            for (String domain : FILE_ONLY)
                if (host.equals(domain) || host.endsWith("." + domain)) return false;
            return true;
        } catch (IOException | IllegalArgumentException invalid) {
            return false;
        }
    }
}
