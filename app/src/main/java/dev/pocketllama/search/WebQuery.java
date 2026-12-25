package dev.pocketllama.search;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.net.URI;
import java.util.regex.Pattern;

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
    private static final Pattern LABEL = Pattern.compile("[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?");
    private static final Pattern NUMBER = Pattern.compile("(?:[0-9]+|0x[0-9a-f]*)");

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

            host = host.toLowerCase(java.util.Locale.ROOT);
            if (host.endsWith(".")) host = host.substring(0, host.length() - 1);
            if (host.length() > 253
                    || host.endsWith(".localhost")
                    || host.endsWith(".local")
                    || host.endsWith(".internal")) return false;
            String[] labels = host.split("\\.", -1);
            if (labels.length < 2) return false;
            for (String label : labels) if (!LABEL.matcher(label).matches()) return false;
            // Browsers can interpret short, octal and hexadecimal hosts as IPv4.
            return !NUMBER.matcher(labels[labels.length - 1]).matches() || publicIpv4(labels);
        } catch (java.net.URISyntaxException | NumberFormatException malformed) {
            return false;
        }
    }

    private static boolean publicIpv4(String[] labels) {
        if (labels.length != 4) return false;
        int[] bytes = new int[4];
        for (int i = 0; i < 4; i++) {
            if (labels[i].length() > 3 || (labels[i].length() > 1 && labels[i].charAt(0) == '0'))
                return false;
            bytes[i] = Integer.parseInt(labels[i]);
            if (bytes[i] > 255) return false;
        }
        int a = bytes[0], b = bytes[1], c = bytes[2];
        if (a == 0 || a == 10 || a == 127 || a >= 224) return false;
        if (a == 100 && b >= 64 && b <= 127) return false;
        if (a == 169 && b == 254 || a == 172 && b >= 16 && b <= 31) return false;
        if (a == 192 && (b == 168 || b == 0 && (c == 0 || c == 2) || b == 88 && c == 99))
            return false;
        if (a == 198 && (b == 18 || b == 19 || b == 51 && c == 100)) return false;
        return !(a == 203 && b == 0 && c == 113);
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
