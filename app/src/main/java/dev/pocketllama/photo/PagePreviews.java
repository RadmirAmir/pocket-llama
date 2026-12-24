package dev.pocketllama.photo;

import android.graphics.Bitmap;
import android.webkit.WebResourceResponse;

import dev.pocketllama.UiHost;
import dev.pocketllama.security.GateSession;

import org.json.JSONObject;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Private image origin. No file paths, data URLs or JavaScript image payloads. */
final class PagePreviews {
    private static final Pattern REQUEST =
            Pattern.compile("([a-f0-9-]{36})/(thumb|photo|original)\\.jpg(?:\\?.*)?");
    private static final Map<String, String> HEADERS;

    static {
        Map<String, String> headers = new HashMap<>();
        headers.put("Cache-Control", "no-store, max-age=0");
        headers.put("Pragma", "no-cache");
        headers.put("X-Content-Type-Options", "nosniff");
        HEADERS = Collections.unmodifiableMap(headers);
    }

    final String token = UUID.randomUUID().toString();
    private final String prefix = UiHost.ORIGIN + "private/" + token + "/";
    private final Object fullPage = new Object();

    WebResourceResponse serve(String url, PhotoStore store) {
        try {
            long epoch = GateSession.epoch();
            GateSession.requireOpen(epoch);
            if (store == null || !url.startsWith(prefix)) throw new IOException();
            Matcher match = REQUEST.matcher(url.substring(prefix.length()));
            if (!match.matches()) throw new IOException();
            String id = match.group(1), kind = match.group(2);
            byte[] jpeg;
            if ("thumb".equals(kind)) jpeg = render(store, id, kind);
            else
                synchronized (fullPage) {
                    // WebView can ask for several full-resolution images concurrently when pages
                    // change.
                    GateSession.requireOpen(epoch);
                    jpeg = render(store, id, kind);
                }
            if (!GateSession.accepts(epoch)) {
                Arrays.fill(jpeg, (byte) 0);
                throw new IOException();
            }
            return new WebResourceResponse(
                    "image/jpeg",
                    null,
                    200,
                    "OK",
                    HEADERS,
                    new ByteArrayInputStream(jpeg) {
                        @Override
                        public void close() {
                            Arrays.fill(jpeg, (byte) 0);
                        }
                    });
        } catch (Exception | OutOfMemoryError | LinkageError e) {
            return new WebResourceResponse(
                    "text/plain",
                    "UTF-8",
                    404,
                    "Not Found",
                    HEADERS,
                    new ByteArrayInputStream(new byte[0]));
        }
    }

    private static byte[] render(PhotoStore store, String id, String kind) throws Exception {
        boolean thumb = "thumb".equals(kind);
        PhotoStore.Image source = store.readImage(id, thumb);
        JSONObject page = source.metadata;
        // These JPEG thumbnails were already normalized, downscaled and stripped of EXIF at import.
        if (thumb && page.optJSONObject("scan") == null && page.optInt("rotation") == 0)
            return source.bytes;
        try {
            if ("original".equals(kind)) return PhotoImages.preview(source.bytes, 0, 1800);
            Bitmap bitmap = ScanImages.render(source.bytes, page, thumb ? 480 : 1800);
            try {
                return ScanImages.jpeg(bitmap, 88);
            } finally {
                bitmap.recycle();
            }
        } finally {
            Arrays.fill(source.bytes, (byte) 0);
        }
    }
}
