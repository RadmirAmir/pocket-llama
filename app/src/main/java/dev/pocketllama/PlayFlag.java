package dev.pocketllama;

import org.json.JSONObject;

import java.io.IOException;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.UUID;

/** A fresh random receipt per dialog. No message, chat key, prompt, files or device identifiers. */
final class PlayFlag {
    private static final String[] CATEGORIES = {
        "harm", "sexual", "hate", "deception", "privacy", "other"
    };

    private final String id = UUID.randomUUID().toString();

    String receipt() {
        return id;
    }

    byte[] encode(ReportContent source, int category, String version) throws Exception {
        if (category < 0 || category >= CATEGORIES.length
                || !version.matches("[0-9]{1,4}([.][0-9]{1,4}){2}"))
            throw new IllegalArgumentException("Invalid flag");
        return new JSONObject()
                .put("surface", source.surface)
                .put("category", CATEGORIES[category])
                .put("appVersion", version)
                .put("receipt", id)
                .toString()
                .getBytes(StandardCharsets.UTF_8);
    }

    void send(URL url, byte[] data) throws Exception {
        if (!"https".equals(url.getProtocol()) || data.length > 512)
            throw new IOException("Invalid flag destination or payload");
        HttpURLConnection connection = (HttpURLConnection) url.openConnection();
        try {
            connection.setInstanceFollowRedirects(false);
            connection.setUseCaches(false);
            connection.setConnectTimeout(10000);
            connection.setReadTimeout(15000);
            connection.setRequestMethod("POST");
            connection.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            connection.setRequestProperty("User-Agent", "PocketLlama/Feedback");
            connection.setDoOutput(true);
            connection.setFixedLengthStreamingMode(data.length);
            try (OutputStream stream = connection.getOutputStream()) {
                stream.write(data);
            }
            // A login page, redirect, captive portal or arbitrary 200 must never look like success.
            int status = connection.getResponseCode();
            if ((status != 201 && status != 200)
                    || !id.equals(connection.getHeaderField("X-Pocket-Receipt")))
                throw new IOException("Missing report receipt");
        } finally {
            connection.disconnect();
        }
    }
}
