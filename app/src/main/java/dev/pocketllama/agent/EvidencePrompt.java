package dev.pocketllama.agent;

import org.json.*;

import java.util.Iterator;

/** Copy just the two messages receiving evidence. History and attachments are read-only. */
public final class EvidencePrompt {
    private EvidencePrompt() {}

    public static JSONObject attach(JSONObject original, String rules, String data)
            throws JSONException {
        JSONObject result = copy(original);
        JSONArray source = original.getJSONArray("messages"), messages = new JSONArray();
        int last = source.length() - 1;
        while (last >= 0 && !"user".equals(source.getJSONObject(last).optString("role"))) last--;
        if (last < 0) throw new JSONException("Нет вопроса для поиска");
        boolean hasSystem = "system".equals(source.getJSONObject(0).optString("role"));
        if (!hasSystem)
            messages.put(new JSONObject().put("role", "system").put("content", rules.trim()));
        for (int i = 0; i < source.length(); i++) {
            JSONObject message = source.getJSONObject(i);
            if (i == 0 && hasSystem)
                message = copy(message).put("content", message.getString("content") + rules);
            if (i == last) {
                message = copy(message);
                Object content = message.get("content");
                if (content instanceof String) message.put("content", content + data);
                else {
                    JSONArray parts = message.getJSONArray("content"), extended = new JSONArray();
                    for (int p = 0; p < parts.length(); p++) extended.put(parts.get(p));
                    extended.put(new JSONObject().put("type", "text").put("text", data));
                    message.put("content", extended);
                }
            }
            messages.put(message);
        }
        return result.put("messages", messages);
    }

    static JSONObject copy(JSONObject source) throws JSONException {
        JSONObject result = new JSONObject();
        Iterator<String> names = source.keys();
        while (names.hasNext()) {
            String key = names.next();
            result.put(key, source.get(key));
        }
        return result;
    }

    static String bounded(String text, int limit) {
        if (text.length() <= limit) return text;
        int end = limit;
        if (end > 0 && Character.isLowSurrogate(text.charAt(end))) end--;
        return text.substring(0, end);
    }

    static String quoted(Object value) {
        return value.toString().replace("<", "\\u003c").replace(">", "\\u003e");
    }
}
