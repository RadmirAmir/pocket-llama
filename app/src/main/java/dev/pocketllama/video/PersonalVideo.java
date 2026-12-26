package dev.pocketllama.video;

import android.content.Context;
import dev.pocketllama.DistributionConfig;
import java.io.InputStream;

/** Optional sideload-only adapter. Trust only this installation's packaged assets. */
public final class PersonalVideo {
    private PersonalVideo() {}

    public static boolean available(Context context) {
        try {
            if (!"play".equals(DistributionConfig.get(context).optString("channel"))) return false;
            try (InputStream input = context.getAssets().open(VideoRuntime.PERSONAL_ASSET)) {
                return input.read() != -1;
            }
        } catch (Exception unavailable) {
            return false;
        }
    }

    /** Return the exact network destination, or null when the user must choose a file. */
    public static String downloadUrl(Context context, String parsed) {
        if (PlayVideoPolicy.canDownload(parsed)) return parsed;
        String youtube = VideoUrl.youtube(parsed);
        return youtube != null && available(context) ? youtube : null;
    }
}
