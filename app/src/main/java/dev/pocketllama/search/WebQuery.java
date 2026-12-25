package dev.pocketllama.search;

import dev.pocketllama.core.PublicHost;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.net.URI;

/** Deliberately accepts only the current question, never conversation context. */
public final class WebQuery {
    private WebQuery() {}

    public static String validate(String text) {
        if (text == null || text.trim().isEmpty() || text.length() > 1000)
            throw new IllegalArgumentException("Для поиска нужен вопрос длиной до 1000 символов");
        return text.trim();
    }

    // Keep syntactic checks in sync with search/server.py. This does no DNS
    // lookups. Only the user's explicit action opens a URL in another app.
    public static boolean publicUrl(String value) {
        if (value == null || value.length() > 2048) return false;
        try {
            URI uri = new URI(value);
            String scheme = uri.getScheme();
            String host = uri.getHost();
            if (!("https".equals(scheme) || "http".equals(scheme))
                    || host == null
                    || uri.getRawUserInfo() != null
                    || uri.getPort() == 0
                    || uri.getPort() > 65535
                    || uri.getRawAuthority().endsWith(":")) return false;

            return PublicHost.isDomainOrPublicIpv4(host);
        } catch (java.net.URISyntaxException | NumberFormatException malformed) {
            return false;
        }
    }

    /** Reject just the malformed source. Renumber surviving citations in provider order. */
    public static JSONArray sources(JSONArray raw) throws IOException, JSONException {
        if (raw.length() > 6) throw new IOException("Invalid SearXNG result");
        JSONArray accepted = new JSONArray();
        for (int i = 0; i < raw.length(); i++) {
            JSONObject hit = raw.optJSONObject(i);
            if (hit == null
                    || !publicUrl(hit.optString("url"))
                    || hit.optString("text").length() > 1200
                    || hit.optString("title").length() > 240
                    || hit.optString("published").length() > 80
                    || hit.optString("publisher").length() > 120) continue;
            accepted.put(hit.put("citation", "W" + (accepted.length() + 1)));
        }
        return accepted;
    }
}
