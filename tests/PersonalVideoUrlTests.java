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
        System.out.println("PASS: single-video URL normalization and Play separation");
    }
}
