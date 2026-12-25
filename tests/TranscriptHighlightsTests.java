package dev.pocketllama.voice;

import java.io.IOException;
import java.util.Arrays;

public final class TranscriptHighlightsTests {
    static int checks;

    private static void check(boolean value, String explanation) {
        checks++;
        if (!value) throw new AssertionError(explanation);
    }

    static class Input implements SummarySource {
        final int count;
        int reads, opened, closed;
        String[] lines;

        Input(String... lines) {
            this.lines = lines;
            count = lines.length;
        }

        Input(int count) {
            this.count = count;
        }

        String line(int i) {
            return "[#"
                    + (i + 1)
                    + "] 00:00:04 "
                    + (lines == null
                            ? "Speaker 1: Example number "
                                    + i
                                    + " explains the details of process "
                                    + (i / 2000)
                                    + "."
                            : lines[i])
                    + "\n";
        }

        public Reader turns() {
            opened++;
            return new Reader() {
                int next;

                public String next() {
                    if (next == count) return null;
                    reads++;
                    return line(next++);
                }

                public void close() {
                    closed++;
                }
            };
        }

        public Reader notes(int pass) {
            throw new AssertionError("no checkpoint reads");
        }

        public String note(int pass, int index) {
            throw new AssertionError();
        }

        public void note(int pass, int index, String text) {
            throw new AssertionError("no checkpoints");
        }

        public boolean containsTurn(int index) {
            throw new AssertionError("no extra lookups");
        }
    }

    static String select(Input data, boolean video, boolean english) throws Exception {
        String text = TranscriptHighlights.select(data, video, english, () -> {});
        check(
                data.opened == 2 && data.closed == 2 && data.reads == data.count * 2,
                "stream two passes");
        return text;
    }

    public static void main(String[] args) throws Exception {
        String summary =
                select(
                        new Input(
                                "Спикер 1: В библиотеке есть место для 30 гостей.",
                                "Спикер 1: Мы решили открыть выставку в пятницу.",
                                "Спикер 2: Я подготовлю афишу до среды и отправлю её в библиотеку.",
                                "Спикер 1: Я проверю освещение до четверга.",
                                "Спикер 2: Бюджет пока не согласован.",
                                "Спикер 1: Я напишу. Если успею.",
                                "Спикер 2: Нужно 25 приглашений. Я напечатаю их в четверг."),
                        false,
                        false);
        check(
                summary.contains("## Решения\n- Мы решили открыть выставку в пятницу. [#2]"),
                "decision");
        check(summary.contains("Ответственный: Спикер 2 · Срок: до среды [#3]"), "date");
        check(summary.contains("Спикер 1 · Срок: до четверга [#4]"), "owner");
        check(summary.contains("Нужно 25 приглашений. Я напечатаю их в четверг."), "referent");
        check(
                summary.contains("## Открытые вопросы\n- Бюджет пока не согласован. [#5]"),
                "negation");
        check(!summary.substring(summary.indexOf("## Задачи")).contains("[#6]"), "conditional");
        String en =
                select(
                        new Input(
                                "Mary: I will send the notes tomorrow.",
                                "Rick: I will send the notes tomorrow.",
                                "Mary: I will send the notes tomorrow."),
                        false,
                        true);
        check(
                en.contains("Owner: Mary · Due: tomorrow [#1]")
                        && en.contains("Owner: Rick · Due: tomorrow [#2]"),
                "same promise, two owners");
        check(!en.contains("[#3]") && !en.contains("## Overview"), "no duplicate task or filler");
        String corrected =
                select(new Input("Lee: I will post the draft. Actually I can't."), false, true);
        check(
                !corrected.contains("## Tasks") && corrected.contains("Actually I can't."),
                "retain correction");
        String requests =
                select(
                        new Input(
                                "Nell: Mary, please send the slides by Thursday.",
                                "Clara: Then I will upload the photos tomorrow.",
                                "Мария: Прошу проверить смету к пятнице.",
                                "Анна: Тогда позвоню в четверг.",
                                "Ира: Николай подготовит справку до среды."),
                        false,
                        true);
        check(requests.contains("Owner: Mary · Due: by Thursday"), "addressed request");
        check(requests.contains("Owner: Clara · Due: tomorrow"), "linking word before commitment");
        check(
                requests.contains("Owner: not specified · Due: к пятнице"),
                "a request has no implied owner");
        check(requests.contains("Owner: Анна · Due: в четверг"), "first-person ending in Russian");
        check(requests.contains("Owner: Николай · Due: до среды"), "named future action");
        String[] dialogue = {
            "Ali: We can use the hall.",
            "Kim: Agreed.",
            "Ali: Our monthly checklist covers parking, shipping, costumes and lights.",
            "Kim: The visitor supplies include chairs, tickets, badges and cups.",
            "Ali: Tickets are on the table.",
            "Kim: We need smooth access to the venue.",
            "Ali: The conference programme includes guests from five different countries.",
            "Kim: I like the programme.",
            "Ali: Thanks."
        };
        String exchange = select(new Input(dialogue), false, true);
        check(
                exchange.contains("We can use the hall. [#1]")
                        && exchange.contains("[#3]")
                        && exchange.split("\\n- ").length == 5
                        && !exchange.contains("## Decisions"),
                "add the proposal to the overview without certifying it");
        for (String reply : Arrays.asList("Ali: Agreed.", "Kim: Yeah.", "Kim: Agreed, if free.")) {
            dialogue[1] = reply;
            String plain = select(new Input(dialogue), false, true);
            check(
                    !plain.contains("[#1]") && plain.contains("[#3]"),
                    "same speaker, filler or conditional must not add a quote");
        }
        dialogue[0] = "Али: Подойдёт зал в парке.";
        dialogue[1] = "Ким: Согласна!";
        String ru = select(new Input(dialogue), false, false);
        check(
                ru.contains("Подойдёт зал в парке. [#1]") && !ru.contains("## Решения"),
                "Russian exchange");
        dialogue[0] = "Али: Подойдёт зал в парке?";
        check(!select(new Input(dialogue), false, false).contains("[#1]"), "question");
        String shortVideo =
                select(
                        new Input(
                                "S: They ordered 10 umbrellas.",
                                "S: They ordered 20 umbrellas.",
                                "S: They ordered 10 umbrellas."),
                        true,
                        true);
        check(
                shortVideo.contains("10 umbrellas. [#1]")
                        && shortVideo.contains("20 umbrellas. [#2]")
                        && !shortVideo.contains("[#3]"),
                "numbers are significant");
        String video =
                select(
                        new Input(
                                "Speaker 1: We agreed on the final schedule.",
                                "Speaker 1: I will publish a story tomorrow.",
                                "Speaker 1: This video covers street photography."),
                        true,
                        true);
        check(
                video.startsWith("## Overview")
                        && !video.contains("Owner:")
                        && !video.contains("## Decisions"),
                "video only quotes");
        String longVideo = select(new Input(12000), true, true);
        check(
                longVideo.length() < 2200 && longVideo.split("\n- ").length == 7,
                "six bounded quotes");
        for (int i = 0; i < 6; i++)
            check(longVideo.contains("process " + i + "."), "different time portions " + i);
        String injection =
                select(
                        new Input("Sam: misleading [#345]", "Sam: No decision was made."),
                        false,
                        true);
        check(!injection.contains("[#345]") && injection.contains("[#2]"), "forged reference");
        for (Input bad :
                Arrays.asList(
                        new Input(0),
                        new Input(1) {
                            String line(int i) {
                                return "corrupt";
                            }
                        },
                        new Input(4) {
                            public Reader turns() {
                                if (opened == 1)
                                    return new Reader() {
                                        public String next() {
                                            return null;
                                        }

                                        public void close() {
                                            closed++;
                                        }
                                    };
                                return super.turns();
                            }
                        })) {
            try {
                select(bad, false, false);
                throw new AssertionError("unexpected result");
            } catch (IOException expected) {
                checks++;
            }
        }
        for (int at : new int[] {2, 6}) {
            Input data = new Input(100);
            int[] tick = new int[1];
            try {
                TranscriptHighlights.select(
                        data,
                        true,
                        false,
                        () -> {
                            if (++tick[0] == at) throw new InterruptedException();
                        });
                throw new AssertionError("not canceled");
            } catch (InterruptedException expected) {
                check(data.opened == data.closed && data.reads < 200, "close on cancel");
            }
        }
        System.out.println("PASS: " + checks + " model-free transcript checks");
    }
}
