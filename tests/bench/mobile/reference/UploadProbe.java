package dev.pocketllama;

import org.json.*;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.zip.*;

/** Reference body construction, excluding network I/O and request control fields. */
public final class UploadProbe {
    public static long send(byte[] jpeg) throws Exception {
        JSONObject request =
                new JSONObject()
                        .put("model", "surya-test")
                        .put("stream", true)
                        .put("max_tokens", 8192);
        String prompt = "OCR this image to HTML.";
        CRC32 crc = new CRC32();
        OutputStream sink = new CheckedOutputStream(OutputStream.nullOutputStream(), crc);

        String data = "data:image/jpeg;base64," + Base64.getEncoder().encodeToString(jpeg);
        JSONArray content =
                new JSONArray()
                        .put(
                                new JSONObject()
                                        .put("type", "image_url")
                                        .put("image_url", new JSONObject().put("url", data)))
                        .put(new JSONObject().put("type", "text").put("text", prompt));
        request.put(
                "messages",
                new JSONArray().put(new JSONObject().put("role", "user").put("content", content)));
        sink.write(request.toString().getBytes(StandardCharsets.UTF_8));

        return crc.getValue();
    }
}
