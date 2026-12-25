package dev.pocketllama;

import org.json.*;

import java.io.*;
import java.util.zip.*;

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
        ChatApi.Body.image(request, prompt, jpeg).write(sink);
        return crc.getValue();
    }
}
