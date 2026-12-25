package dev.pocketllama.voice;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.IOException;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.Set;

public final class MeetingEvidenceTests {
    private static int checks;

    private static void check(boolean success, String name) {
        if (!success) throw new AssertionError(name);
        checks++;
    }

    private static JSONObject fact(int id, String text) throws Exception {
        return new JSONObject().put("text", text).put("sources", new JSONArray().put(id));
    }

    private static JSONObject task(int id, String owner, String deadline) throws Exception {
        return fact(id, "Review").put("owner", owner).put("deadline", deadline);
    }

    private static JSONObject empty() throws Exception {
        return new JSONObject()
                .put("brief", new JSONArray().put(fact(1, "Notes")))
                .put("decisions", new JSONArray())
                .put("tasks", new JSONArray())
                .put("questions", new JSONArray());
    }

    private static String fields(String source, String name, String due) throws Exception {
        JSONObject reply = empty();
        reply.getJSONArray("tasks").put(task(1, name, due));
        return new MeetingNotes(ids(1), false, true)
                .render(reply, source)
                .split("## Tasks\n")[1]
                .split("## Open")[0];
    }

    private static Set<Integer> ids(Integer... list) {
        return new LinkedHashSet<>(Arrays.asList(list));
    }

    private static void rejected(JSONObject fact) throws Exception {
        JSONObject request = empty().put("brief", new JSONArray().put(fact));
        try {
            new MeetingNotes(ids(1), false, false).render(request, "[#1] текст\n");
            throw new AssertionError("accepted unsafe fact");
        } catch (IOException expected) {
            checks++;
        }
    }

    public static void main(String[] args) throws Exception {
        String input =
                "[#1] 01:00:00 Родион: Мы решили отложить звонок до 16:30.\n"
                        + "[#2] 01:00:21 Дарья: Я пришлю приглашение к пятнице.\n"
                        + "[#3] 01:00:29 Анна: Расписание пока не утверждено.\n";
        String prompt = MeetingEvidence.prompt(input);
        check(
                !prompt.contains("01:00:")
                        && prompt.contains("16:30")
                        && prompt.contains("[#2] Дарья"),
                "strip metadata, retain spoken time");
        JSONObject swapped = empty();
        swapped.getJSONArray("tasks").put(task(1, "Родион", "01:00:00"));
        swapped.getJSONArray("decisions").put(fact(3, "Расписание утверждено"));
        swapped.getJSONArray("questions").put(fact(2, "Вопрос: кто отправит?"));
        for (boolean compact : new boolean[] {true, false}) {
            String[] text =
                    new MeetingNotes(ids(1, 2, 3), compact, false)
                            .render(swapped, input)
                            .split("(?m)^## ");
            check(
                    text[2].contains("отложить звонок до 16:30. [#1]") && !text[2].contains("[#3]"),
                    "decision");
            check(
                    text[3].contains("Ответственный: Дарья · Срок: к пятнице [#2]")
                            && !text[3].contains("Родион"),
                    "speaker commitment");
            check(text[4].contains("Расписание пока не утверждено. [#3]"), "qualification");
            check(text.length == 5, "sections");
        }
        String ordinary = "[#1] 00:05:44 Eli: Please ask Amelia to review the draft at 11:00.\n";
        String fields = fields(ordinary, "Eli", "00:05:44");
        check(
                fields.contains("Owner: not specified · Due: not specified"),
                "neither speaker metadata nor timestamp is evidence");
        check(
                fields(ordinary, "Amelia", "11:00").contains("Owner: Amelia · Due: 11:00"),
                "grounded details preserved");
        check(!fields(ordinary, "MEL", "77").contains("MEL"), "whole words");
        check(
                !fields(ordinary, "Amelia [#2]", "[#2]").contains("[#2]"),
                "task fields cannot inject citations");
        check(
                fields(
                                "[#1] 00:00:10 Boris: I'll send the draft by Monday morning.\n",
                                "Tom",
                                "Monday")
                        .contains("Owner: Boris · Due: by Monday morning"),
                "complete spoken deadline");
        check(
                fields("[#1] Eve: I will send the draft by email.\n", "Maria", "tomorrow")
                        .contains("Owner: Eve · Due: not specified"),
                "medium is not a deadline");
        check(
                fields("[#1] Ben: I will review if they send a draft.\n", "Ben", "noon")
                        .contains("Owner: not specified"),
                "conditional is not a commitment");
        check(
                fields("[#1] Ben: I will not prepare the draft.\n", "Ben", "noon")
                        .contains("Owner: not specified"),
                "negative is not a commitment");
        check(
                fields("[#1] Ben: I will check the designs?\n", "Ben", "noon")
                        .contains("Owner: not specified"),
                "question is not a commitment");
        check(
                fields("[#1] Никита: Я отправлю, если успею.\n", "Никита", "сегодня")
                        .contains("Owner: not specified"),
                "conditional Russian");
        check(
                fields(
                                "## Tasks\n- Review · Owner: Pat · Due: by Thursday [#1]\n",
                                "Pat",
                                "by Thursday")
                        .contains("Owner: Pat · Due: by Thursday"),
                "reduction retains fields from validated note");
        check(
                !fields("[#1] Tim: Please check.\n[#2] Tim: Ask Lin by Monday.\n", "Lin", "Monday")
                        .contains("Lin"),
                "not from another turn");
        String restored =
                new MeetingNotes(ids(1, 2), false, true)
                        .render(
                                empty(),
                                "[#1] Jo: We agreed to reschedule.\n"
                                    + "[#2] Jae: The venue was not approved.\n");
        check(restored.contains("## Decisions\n- We agreed to reschedule. [#1]"), "agreed action");
        check(
                restored.contains("## Open questions\n- The venue was not approved. [#2]"),
                "unresolved");
        rejected(fact(1, "bad [#7]"));
        rejected(fact(9, "bad"));
        rejected(fact(1, "[#1]"));
        rejected(fact(1, "x".repeat(161)));
        rejected(fact(1, "bad").put("sources", new JSONArray().put(1.5)));
        System.out.println("PASS: " + checks + " RU/EN meeting evidence checks");
    }
}
