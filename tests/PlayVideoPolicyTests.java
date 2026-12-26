import dev.pocketllama.video.PlayVideoPolicy;

public final class PlayVideoPolicyTests {
    private static void expect(String url, boolean allowed) {
        if (PlayVideoPolicy.canDownload(url) != allowed) throw new AssertionError(url);
    }

    public static void main(String[] args) {
        for (String link : new String[] {
            null, "file:///test", "http://example.org/test.mp4", "https://127.0.0.1/",
            "https://example.org:80/test", "https://example.org@private.example/test",
            "https://m.YouTube.com./shorts/test", "HTTPS://youtu.be/abc",
            "https://www.youtube-nocookie.com/embed/test", "https://rr1.googlevideo.com/video",
            "https://tiktok.com/test", "https://player.vimeo.com/video/123",
            "https://vkvideo.ru/video1", "https://example.local/test"
        }) expect(link, false);
        for (String link : new String[] {
            "https://media.example.org/lecture.mp4", "https://cdn.example.org/lecture?x=1",
            "https://example.org:443/audio/123", "HTTPS://school.example.org/class.m3u8",
            "https://peertube.example.org/w/abcd", "https://commons.wikimedia.org/wiki/File:Test.webm",
            "https://notyoutube.com/test.mp4"
        }) expect(link, true);
        System.out.println("PASS: Play video URL routing");
    }
}
