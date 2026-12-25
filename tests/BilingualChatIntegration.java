import dev.pocketllama.ChatApi;
import dev.pocketllama.core.GenerationProfile;
import dev.pocketllama.core.GgufReader;
import dev.pocketllama.core.ModelFingerprint;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.util.Locale;

/** Exercise the production request builder and stream decoder with public synthetic facts. */
public final class BilingualChatIntegration implements ChatApi.Listener {
    private final ChatApi api;
    private final boolean cancel;
    private final StringBuilder answer = new StringBuilder();
    private int thinking, chunks;
    private String finish = "";
    private JSONObject usage;

    private BilingualChatIntegration(int port, boolean cancel) {
        api = new ChatApi(port, "test-chat");
        this.cancel = cancel;
    }

    @Override
    public void chunk(String content, String reason) {
        thinking += reason.length();
        answer.append(content);
        if (!content.isEmpty() && ++chunks == 1 && cancel) api.cancel();
    }

    @Override
    public void complete(String reason, JSONObject counts) {
        finish = reason;
        usage = counts;
    }

    void run(
            GenerationProfile profile,
            String name,
            String system,
            String prompt,
            String expected,
            Character.UnicodeScript script)
            throws Exception {
        JSONArray messages =
                new JSONArray()
                        .put(new JSONObject().put("role", "system").put("content", system))
                        .put(new JSONObject().put("role", "user").put("content", prompt));
        JSONObject body = ChatApi.request(messages, false, 128, false, profile);
        body.put("seed", 42);
        api.stream(body, this);
        if (cancel) {
            if (!finish.equals("cancelled") || chunks != 1)
                throw new AssertionError("Cancellation " + finish + " " + chunks);
        } else {
            String value = answer.toString().toLowerCase(Locale.ROOT);
            long letters =
                    value.codePoints().filter(c -> Character.UnicodeScript.of(c) == script).count();
            if (finish.isEmpty()
                    || finish.equals("cancelled")
                    || thinking != 0
                    || chunks == 0
                    || letters < 4
                    || !value.contains(expected)
                    || value.contains("<think>")
                    || usage.optInt("completion_tokens") < 1)
                throw new AssertionError("Unexpected " + name + " synthetic response: " + answer);
        }
        System.out.println(
                "PASS "
                        + name
                        + " finish="
                        + finish
                        + " chunks="
                        + chunks
                        + " usage="
                        + usage
                        + " metrics="
                        + api.statistics());
    }

    public static void main(String[] args) throws Exception {
        int port = Integer.parseInt(args[0]);
        File file = new File(args[1]);
        if (!ModelFingerprint.sha256(file, () -> false).equals(args[2]))
            throw new AssertionError("Fixture checksum mismatch");
        GenerationProfile profile = GenerationProfile.from(GgufReader.read(file));
        BilingualChatIntegration ru = new BilingualChatIntegration(port, false);
        JSONObject caps = ru.api.capabilities();
        if (caps.optInt("context") < 1024 || !caps.optBoolean("ready"))
            throw new AssertionError("Missing server capabilities");
        ru.run(
                profile,
                "ru",
                "Отвечай кратко по-русски.",
                "Встреча перенесена из Казани в Самару. В каком городе будет встреча? Ответь одним"
                    + " полным предложением.",
                "самар",
                Character.UnicodeScript.CYRILLIC);
        new BilingualChatIntegration(port, true)
                .run(
                        profile,
                        "cancel",
                        "Answer in English.",
                        "Write ten short sentences about an evening walk in a forest.",
                        "",
                        Character.UnicodeScript.LATIN);
        new BilingualChatIntegration(port, false)
                .run(
                        profile,
                        "en-after-cancel",
                        "Reply briefly in English.",
                        "The shipment was moved from Leeds to Bristol. Give its new city in one"
                            + " sentence.",
                        "bristol",
                        Character.UnicodeScript.LATIN);
    }
}
