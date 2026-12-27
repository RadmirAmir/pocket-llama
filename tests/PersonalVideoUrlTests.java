import dev.pocketllama.video.PlayVideoPolicy;
import dev.pocketllama.video.VideoUrl;

/** No Android classes, network traffic or real video necessary. */
public final class PersonalVideoUrlTests {
    private static final String ID = "aBc-3_dE456";
    private static final String CANONICAL = "https://www.youtube.com/watch?v=" + ID;

    public static void main(String[] args) throws Exception {
        for (String link : new String[] {
            CANONICAL,
            "https://youtu.be/" + ID + "?si=test&t=3#start",
            "HTTPS://M.YOUTUBE.COM:443/watch?list=one&v=" + ID + "&index=3",
            "https://youtube.com/shorts/" + ID,
            "https://www.youtube.com/live/" + ID + "?si=abc",
            "https://youtube-nocookie.com/embed/" + ID,
            "https://www.youtube-nocookie.com/embed/" + ID + "?rel=0",
            VideoUrl.parse("Title https://youtu.be/" + ID + " shared text")
        }) {
            if (!CANONICAL.equals(VideoUrl.youtube(link))) throw new AssertionError(link);
            if (PlayVideoPolicy.canDownload(link)) throw new AssertionError("Play allowed " + link);
        }
        for (String link : new String[] {
            null, "", "file:///video", "http://youtu.be/" + ID, "https://localhost/" + ID,
            "https://user@youtu.be/" + ID, "https://youtu.be:80/" + ID,
            "https://youtu.be:/" + ID, "https://youtu.be:8080/" + ID,
            "https://youtu.be.example.com/" + ID, "https://sub.youtu.be/" + ID,
            "https://music.youtube.com/watch?v=" + ID, "https://youtube.com./watch?v=" + ID,
            "https://youtube.com/playlist?list=" + ID, "https://youtube.com/watch?list=" + ID,
            "https://youtube.com/channel/" + ID, "https://youtube.com/" + ID,
            "https://youtu.be/shorts/" + ID, "https://youtu.be/" + ID + "/extra",
            "https://youtu.be/" + ID + "?v=" + ID, "https://youtube.com/embed/" + ID + "?v=x",
            "https://youtube.com/shorts/" + ID + "/more", "https://youtu.be/aBc%2D3_dE456",
            "https://youtu.be/short", "https://youtu.be/" + ID + "x", "https://youtu.be/ABC1234*456",
            CANONICAL + "&v=" + ID, CANONICAL + "&v", CANONICAL + "&%76=" + ID,
            "https://www.youtube.com/watch?v=&v=" + ID, CANONICAL + "%26v=x",
            "https://www.youtube.com/watch#v=" + ID, "https://media.example.com/video.mp4"
        }) {
            if (VideoUrl.youtube(link) != null) throw new AssertionError("Accepted " + link);
        }
        for (String link : new String[] {
            "https://media.example.org/author/lesson.mp4",
            "HTTPS://media.example.org:443/a/b?X-Signature=a%2Fb%3D&Expires=123&v=2",
            "https://school.example.org/course.m3u8",
            "https://commons.wikimedia.org/wiki/File:Давление.webm",
            "https://peertube.example.org/w/AAAAdskjo898AJDASD33bba"
        }) {
            if (!VideoUrl.isPublisherMedia(link) || !PlayVideoPolicy.canDownload(VideoUrl.parse(link)))
                throw new AssertionError("Rejected independent media " + link);
            if (!VideoUrl.isPublisherMedia(VideoUrl.parse(link)))
                throw new AssertionError("Rejected after restart " + link);
        }
        for (String link : new String[] {
            null, "", CANONICAL, "https://youtu.be/" + ID, "https://m.youtube.com/shorts/" + ID,
            "https://rr1.googlevideo.com/videoplayback", "https://youtube-nocookie.com/embed/" + ID,
            "http://media.example.org/lecture.mp4", "https://media.example.org:80/lecture.mp4",
            "https://user@media.example.org/lecture.mp4", "https://localhost/file",
            "Title https://media.example.org/lesson.mp4", "https://media.example.org/a " + CANONICAL,
            "https://media.example.org/?src=" + CANONICAL,
            "https://media.example.org/https%3A%2F%2Fyoutu.be%2F" + ID,
            "https://media.example.org/file#youtu.be/" + ID,
            "https://media.example.org/file?src=www%252EYouTube%252Ecom%252Fwatch",
            "https://media.example.org/file?src=%2579outu%252Ebe%252F" + ID,
            "https://media.example.org/?src=rr1%2Egooglevideo%2Ecom%2Fxxx",
            "https://media.example.org/watch?v=" + ID, "https://media.example.org/proxy/" + ID,
            "https://proxy.example.org/media/" + ID, "https://media.example.org/yt-dlp/" + ID,
            "https://media.example.org/file?url=opaque", "https://media.example.org/video%0D%0A"
        }) {
            if (VideoUrl.isPublisherMedia(link)) throw new AssertionError("Accepted indirect media " + link);
        }
        for (String blocked : new String[] {"https://vimeo.com/a", "https://vk.com/b"}) {
            if (VideoUrl.isPublisherMedia(blocked) && PlayVideoPolicy.canDownload(blocked))
                throw new AssertionError("Bypassed Play media policy " + blocked);
        }
        String watch = VideoUrl.youtube(VideoUrl.parse("Link https://youtu.be/" + ID + "?si=private&t=22"));
        if (!(CANONICAL + "&t=3").equals(VideoUrl.at(watch, 3142)))
            throw new AssertionError("Unclean timestamp reference");
        System.out.println("PASS: single-video URL normalization, independent publisher media and Play separation");
    }
}
