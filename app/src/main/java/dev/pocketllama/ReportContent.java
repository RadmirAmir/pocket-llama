package dev.pocketllama;

import org.json.JSONArray;
import org.json.JSONObject;

import java.net.URI;
import java.net.URL;
import java.nio.charset.StandardCharsets;

/** Explicit wire format for a user-initiated report. No files or history handles. */
enum ReportContent {
    CHAT("chat"),
    SUMMARY("summary"),
    SPEECH("speech");
    static final int EXCERPT_LIMIT = 12000, COMMENT_LIMIT = 2000, BYTE_LIMIT = 64000;
    final String surface;

    ReportContent(String surface) {
        this.surface = surface;
    }

    static ReportContent studio(String surface) {
        if ("summary".equals(surface)) return SUMMARY;
        if ("speech".equals(surface)) return SPEECH;
        throw new IllegalArgumentException("Unknown Studio report");
    }

    static URL endpoint(String config) throws Exception {
        if (config.isEmpty()) return null;
        URI uri = new URI(config);
        if (!"https".equalsIgnoreCase(uri.getScheme())
                || uri.getHost() == null
                || uri.getUserInfo() != null
                || uri.getFragment() != null
                || uri.getQuery() != null
                || uri.getPort() == 0
                || uri.getPort() > 65535)
            throw new IllegalArgumentException("Invalid reporting URL");
        return uri.toURL();
    }

    static String excerpt(JSONObject history, String messageId) throws Exception {
        if (messageId == null || messageId.isEmpty()) return "";
        JSONArray messages = history.getJSONArray("messages");
        for (int i = 0; i < messages.length(); i++) {
            JSONObject m = messages.getJSONObject(i);
            if (!messageId.equals(m.optString("id")) || !"assistant".equals(m.optString("role")))
                continue;
            if (!(m.opt("content") instanceof String)) return "";
            String value = m.getString("content");
            int end = Math.min(value.length(), EXCERPT_LIMIT);
            if (end > 0 && Character.isHighSurrogate(value.charAt(end - 1))) end--;
            return value.substring(0, end);
        }
        return "";
    }

    byte[] encode(int category, String answer, String comment, String version) throws Exception {
        if (category < 0
                || category > 2
                || comment.length() > COMMENT_LIMIT
                || answer.length() > EXCERPT_LIMIT
                || (this == CHAT ? answer.trim().isEmpty() : !answer.isEmpty()))
            throw new IllegalArgumentException("Invalid report");
        JSONObject body =
                new JSONObject()
                        .put("category", category)
                        .put("comment", comment)
                        .put("appVersion", version);
        // Preserve the existing chat API. A Studio report cannot attach generated output.
        if (this == CHAT) body.put("answer", answer);
        else body.put("surface", surface);
        return body.toString().getBytes(StandardCharsets.UTF_8);
    }
}
