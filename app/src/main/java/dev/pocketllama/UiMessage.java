package dev.pocketllama;

import org.json.JSONException;
import org.json.JSONObject;

/** Local WebView protocol. Only known receiver names can become executable script. */
public final class UiMessage {
    private UiMessage() {}

    public enum Receiver {
        STUDIO("StudioEvents"),
        PHOTOS("PhotoEvents"),
        NOTES("NoteEvents"),
        CHAT("PocketEvents");
        private final String name;

        Receiver(String name) {
            this.name = "window." + name;
        }

        /** Contains no private data. Let the document release pending callbacks immediately. */
        public String lock() {
            return script("lock", new JSONObject());
        }

        public String script(String type, JSONObject data) {
            String payload =
                    object("type", type, "data", data)
                            .toString()
                            .replace("\u2028", "\\u2028")
                            .replace("\u2029", "\\u2029");
            return name + "&&" + name + "(" + payload + ")";
        }
    }

    public static JSONObject object(Object... pairs) {
        if ((pairs.length & 1) != 0) throw new IllegalArgumentException("Key/value pairs required");
        JSONObject result = new JSONObject();
        try {
            for (int i = 0; i < pairs.length; i += 2) result.put((String) pairs[i], pairs[i + 1]);
        } catch (JSONException e) {
            throw new IllegalArgumentException(e);
        }
        return result;
    }
}
