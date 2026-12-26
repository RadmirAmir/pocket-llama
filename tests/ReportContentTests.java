package dev.pocketllama;

import org.json.JSONArray;
import org.json.JSONObject;

import java.nio.charset.StandardCharsets;

/** No network. Cover the exact wire body, private defaults and configured destination. */
public final class ReportContentTests {
    private static int checks;

    private static void check(boolean ok) {
        checks++;
        if (!ok) throw new AssertionError(checks);
    }

    interface Operation {
        void run() throws Exception;
    }

    private static void reject(Operation run) throws Exception {
        try {
            run.run();
            throw new AssertionError("should have rejected input");
        } catch (IllegalArgumentException | java.net.URISyntaxException expected) {
            checks++;
        }
    }

    private static JSONObject decoded(byte[] data) throws Exception {
        return new JSONObject(new String(data, StandardCharsets.UTF_8));
    }

    public static void main(String[] args) throws Exception {
        check(ReportContent.endpoint("") == null);
        check(
                ReportContent.endpoint("https://reports.example.org/issues")
                        .getHost()
                        .equals("reports.example.org"));
        for (String invalid :
                new String[] {
                    "http://reports.example.org",
                    "ftp://reports.example.org",
                    "https:reports.example.org",
                    "https://u:p@reports.example.org/",
                    "https://reports.example.org#part",
                    "https://reports.example.org:0",
                    "https://reports.example.org:65536",
                    "https://reports.example.org/\n"
                }) reject(() -> ReportContent.endpoint(invalid));

        JSONObject history =
                new JSONObject()
                        .put(
                                "messages",
                                new JSONArray()
                                        .put(
                                                new JSONObject()
                                                        .put("role", "user")
                                                        .put("id", "p")
                                                        .put("content", "private user document"))
                                        .put(
                                                new JSONObject()
                                                        .put("role", "assistant")
                                                        .put("id", "a")
                                                        .put("content", "Excerpt"))
                                        .put(
                                                new JSONObject()
                                                        .put("role", "assistant")
                                                        .put("id", "long")
                                                        .put(
                                                                "content",
                                                                "a".repeat(11999)
                                                                        + "🦙"
                                                                        + "b".repeat(24)))
                                        .put(
                                                new JSONObject()
                                                        .put("role", "assistant")
                                                        .put("id", "invalid")
                                                        .put("content", JSONObject.NULL)));
        check("Excerpt".equals(ReportContent.excerpt(history, "a")));
        check(ReportContent.excerpt(history, "long").length() == 11999);
        for (String id : new String[] {"", "p", "missing", "invalid", null})
            check(ReportContent.excerpt(history, id).isEmpty());
        JSONObject chat = decoded(ReportContent.CHAT.encode(1, "Reviewed text", "Note", "17"));
        check(chat.length() == 4 && chat.getString("answer").equals("Reviewed text"));
        check(!chat.toString().contains("Excerpt") && !chat.has("surface"));
        reject(() -> ReportContent.CHAT.encode(0, "  ", "Comment", "17"));
        reject(() -> ReportContent.CHAT.encode(0, "a".repeat(12001), "", "17"));
        reject(() -> ReportContent.studio("chat"));
        reject(() -> ReportContent.studio("https://example.org"));
        for (String surface : new String[] {"summary", "speech"}) {
            ReportContent type = ReportContent.studio(surface);
            JSONObject empty = decoded(type.encode(0, "", "", "17"));
            check(empty.length() == 4 && empty.getString("surface").equals(surface));
            check(!empty.has("answer") && empty.getString("comment").isEmpty());
            JSONObject custom = decoded(type.encode(2, "", "Комментарий", "17"));
            check(
                    custom.getInt("category") == 2
                            && custom.getString("comment").equals("Комментарий"));
            check(custom.getString("appVersion").equals("17") && !custom.has("id"));
            reject(() -> type.encode(1, "must not send this", "", "17"));
            reject(() -> type.encode(-1, "", "", "17"));
            reject(() -> type.encode(3, "", "", "17"));
            reject(() -> type.encode(0, "", "c".repeat(2001), "17"));
        }
        PlayFlag report = new PlayFlag();
        for (ReportContent surface : ReportContent.values()) {
            for (int index = 0; index < 6; index++) {
                JSONObject flag = decoded(report.encode(surface, index, "4.1.1"));
                check(flag.length() == 4 && flag.getString("surface").equals(surface.surface));
                check(flag.getString("receipt").equals(report.receipt()));
                check(flag.getString("appVersion").equals("4.1.1") && flag.has("category"));
            }
        }
        check(!new PlayFlag().receipt().equals(report.receipt()));
        reject(() -> report.encode(ReportContent.CHAT, 6, "4.1.1"));
        reject(() -> report.encode(ReportContent.CHAT, 0, "private text"));
        reject(() -> ReportContent.endpoint("https://reports.example.org/?query"));
        System.out.println("PASS " + checks + " reviewed reports, no automatic Studio content");
    }
}
