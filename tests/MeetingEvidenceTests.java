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

    private static Set<Integer> ids(Integer... list) {
        return new LinkedHashSet<>(Arrays.asList(list));
    }

    private static JSONObject selection(int brief, int decision, int task, int question)
            throws Exception {
        JSONObject result = new JSONObject();
        int[] picks = {brief, decision, task, question};
        int index = 0;
        for (String key : new String[] {"brief", "decisions", "tasks", "questions"}) {
            int id = picks[index++];
            result.put(key, id == 0 ? new JSONArray() : new JSONArray().put(id));
        }
        return result;
    }

    private static String part(String rendered, int index) {
        return rendered.split("(?m)^## ")[index];
    }

    private static String tasks(String sentence) throws Exception {
        String summary =
                new MeetingNotes(ids(1), false, true, true)
                        .render(selection(1, 1, 1, 1), "[#1] 00:05:44 " + sentence + "\n");
        check(!summary.contains("00:05:44"), "no timecode metadata in a quote");
        return part(summary, 3);
    }

    private static void rejected(Object id) throws Exception {
        JSONObject request = selection(1, 0, 0, 0);
        request.put("tasks", new JSONArray().put(id));
        try {
            new MeetingNotes(ids(1), false, false, true).render(request, "[#1] текст\n");
            throw new AssertionError("accepted invalid source: " + id);
        } catch (IOException expected) {
            checks++;
        }
    }

    private static void extendedMeeting(boolean english) throws Exception {
        String[] turns =
                english
                        ? new String[] {
                            "We will discuss the schedule.",
                            "The community hall has space for 30 guests.",
                            "We decided to meet on Friday at 6. Admission will be free.",
                            "I will prepare the poster by Wednesday and send it to the library.",
                            "Great, I will check the lighting by Thursday.",
                            "The budget has not been approved. No decision was made about buying"
                                    + " new frames.",
                            "How many invitations do we need?",
                            "We need 25 invitations. I will print them on Thursday.",
                            "Thanks."
                        }
                        : new String[] {
                            "Обсудим расписание.",
                            "В зале достаточно места для 30 гостей.",
                            "Решили встретиться в пятницу в шесть. Вход будет свободным.",
                            "Я подготовлю афишу до среды и отправлю её в библиотеку.",
                            "Хорошо. Я проверю освещение до четверга.",
                            "Бюджет пока не согласован. Решение о покупке новых рамок не принято.",
                            "Сколько нужно приглашений?",
                            "Нужно 25 приглашений. Я напечатаю их в четверг.",
                            "Спасибо."
                        };
        StringBuilder input = new StringBuilder();
        for (int i = 0; i < turns.length; i++)
            input.append("[#")
                    .append(i + 1)
                    .append("] 00:00:0")
                    .append(i)
                    .append(i % 2 == 0 ? " Sam: " : " Maria: ")
                    .append(turns[i])
                    .append('\n');
        Set<Integer> known = ids(1, 2, 3, 4, 5, 6, 7, 8, 9);
        // No vote for the third promise. Other votes misclassify a rejected
        // purchase as an agreement and a greeting as a task.
        JSONObject wrong = selection(2, 6, 9, 7);
        wrong.getJSONArray("brief").put(5).put(6);
        wrong.getJSONArray("tasks").put(4).put(5);
        String result =
                new MeetingNotes(known, false, english, true).render(wrong, input.toString());
        check(
                part(result, 1).contains(turns[1]) && !part(result, 1).contains("[#6]"),
                "no duplicate roles in overview");
        check(
                part(result, 2).contains(turns[2]) && !part(result, 2).contains("[#6]"),
                "multi-sentence decision");
        String duties = part(result, 3);
        check(
                duties.contains(turns[3])
                        && duties.contains(
                                english
                                        ? "Maria · Due: by Wednesday [#4]"
                                        : "Maria · Срок: до среды [#4]"),
                "deadline before coordination");
        check(
                duties.contains(
                        english ? "Sam · Due: by Thursday [#5]" : "Sam · Срок: до четверга [#5]"),
                "promise after an acknowledgment");
        check(
                duties.contains(turns[7])
                        && duties.contains(
                                english
                                        ? "Maria · Due: on Thursday [#8]"
                                        : "Maria · Срок: в четверг [#8]"),
                "third task includes referent and date");
        check(
                !duties.contains("[#9]") && !duties.contains("[#6]"),
                "no greeting or rejections as tasks");
        check(
                part(result, 4).contains(turns[5] + " [#6]") && !part(result, 4).contains("[#7]"),
                "preserve non-approval; an answered question is not a new open issue");
        String mapped =
                new MeetingNotes(known, false, english, false)
                        .render(selection(2, 3, 5, 6), input.toString());
        check(
                !mapped.contains("## ")
                        && !mapped.contains("00:00")
                        && mapped.contains("- [#5] Sam: "),
                "compact intermediate records");
        String reduced =
                new MeetingNotes(known, false, english, true).render(selection(2, 6, 3, 5), mapped);
        check(
                part(reduced, 2).contains(turns[2])
                        && part(reduced, 3).contains("Sam ·")
                        && part(reduced, 4).contains(turns[5]),
                "roles and metadata survive reduction");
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
        for (boolean compact : new boolean[] {true, false}) {
            MeetingNotes notes = new MeetingNotes(ids(1, 2, 3), compact, false, true);
            String summary = notes.render(selection(1, 3, 1, 2), input);
            check(
                    part(summary, 2).contains("отложить звонок до 16:30. [#1]")
                            && !part(summary, 2).contains("[#3]"),
                    "decision");
            check(
                    part(summary, 3).contains("Ответственный: Дарья · Срок: к пятнице [#2]")
                            && !part(summary, 3).contains("Родион"),
                    "speaker commitment");
            check(
                    part(summary, 4).contains("Расписание пока не утверждено. [#3]"),
                    "qualification");
            check(notes.matchesPrevious(summary, input), "exact old note reusable");
            check(
                    !notes.matchesPrevious(summary.replace("не утверждено", "утверждено"), input),
                    "a valid link cannot authenticate a fabricated conclusion");
            check(!notes.format().toString().contains("\"text\""), "schema accepts no model prose");
        }
        check(
                tasks("Eli: Please ask Amelia to review the draft at 11:00.")
                        .contains("Owner: Amelia · Due: 11:00"),
                "named request, no substring owner or speaker metadata");
        check(
                tasks("Eli: Please review the draft.")
                        .contains("Owner: not specified · Due: not specified"),
                "no inference from the speaker of a request");
        check(
                tasks("Boris: I'll send the draft by Monday morning.")
                        .contains("Owner: Boris · Due: by Monday morning"),
                "complete spoken deadline");
        check(
                tasks("Eve: I will send the draft by email.")
                        .contains("Owner: Eve · Due: not specified"),
                "medium is not a deadline");
        check(
                tasks("Speaker unknown: I will send the draft.").contains("Owner: not specified"),
                "unknown is not a name");
        check(
                tasks("Ben: I will write by Monday and send it by Friday.")
                        .contains("Due: not specified"),
                "conflicting times not flattened");
        check(
                tasks("Ben: I will check the totals by Monday next week.")
                        .contains("Due: not specified"),
                "no partial deadline");
        for (String uncertain :
                new String[] {
                    "I will review if they send a draft.",
                    "Please do not send the draft.",
                    "Mary, please don't send anything.",
                    "I will check. No, I can't.",
                    "Илья, пожалуйста, не отправляй письмо.",
                    "Я проверю. Нет, не успею.",
                    "Я подготовлю. Отмена.",
                    "Я постараюсь подготовить отчёт.",
                    "I will not prepare the draft.",
                    "I will check the designs?",
                    "I will check. Unless it is cancelled.",
                    "I will check. Actually I can't.",
                    "Я пришлю отчёт. Хотя пока не уверен.",
                    "Я пришлю отчёт. Только при наличии времени.",
                    "Я отправлю, если успею.",
                    "Я не подготовлю отчёт.",
                    "Он сказал: «Я подготовлю отчёт».",
                    "Я напишу. Если получится."
                }) check(!tasks("Ben: " + uncertain).contains("[#1]"), "no task for " + uncertain);
        check(
                tasks("June: I will send the notes by Monday at 10:15.")
                        .contains("Due: by Monday at 10:15"),
                "day and clock are one field");
        check(
                tasks("Ольга: Я подготовлю отчёт в пятницу в 11:00.")
                        .contains("Due: в пятницу в 11:00"),
                "Russian day and clock");
        check(
                tasks("Ольга: Илья, подготовь отчёт к следующей пятнице.")
                        .contains("Owner: Илья · Due: к следующей пятнице"),
                "direct named request");
        check(
                tasks("Ben: Sam, please call the office tomorrow.")
                        .contains("Owner: Sam · Due: tomorrow"),
                "assigned task");
        check(
                tasks("Ben: I will make nothing.").contains("Not recorded."),
                "no affirmative task for an empty commitment");
        String joined =
                "[#1] 01:00:00 Olivia: I will review the report. Unless "
                        + "conditions change ".repeat(15)
                        + ".\n";
        String firstPass =
                new MeetingNotes(ids(1), false, true, false).render(selection(1, 1, 1, 1), joined);
        String secondPass =
                new MeetingNotes(ids(1), false, true, true)
                        .render(selection(1, 1, 1, 1), firstPass);
        check(
                !part(secondPass, 3).contains("Owner:") && part(secondPass, 1).contains("Unless"),
                "no loss of a qualification through compression");
        String anonymous =
                new MeetingNotes(ids(1), false, true, false)
                        .render(
                                selection(1, 0, 1, 0),
                                "[#1] Speaker unknown: I will send the file tomorrow.\n");
        check(
                part(
                                new MeetingNotes(ids(1), false, true, true)
                                        .render(selection(1, 0, 1, 0), anonymous),
                                3)
                        .contains("Owner: not specified"),
                "unknown speaker stays unknown on reduction");
        rejected(9);
        rejected(1.5);
        rejected("1");
        rejected(true);
        rejected(4294967297L);
        rejected(new JSONObject().put("text", "bad [#7]").put("sources", new JSONArray().put(1)));
        for (boolean english : new boolean[] {false, true}) extendedMeeting(english);
        System.out.println("PASS: " + checks + " RU/EN meeting evidence checks");
    }
}
