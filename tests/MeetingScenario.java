package dev.pocketllama;

import dev.pocketllama.voice.*;

import java.util.*;

/**
 * Exercises the exact Android summarizer against a real pinned llama-server. Storage is in-memory
 * here; SQLite durability is owned by VoiceStore on Android.
 */
public final class MeetingScenario {
    private static final class Source implements SummarySource {
        final List<String> turns = new ArrayList<>();
        final TreeMap<Integer, TreeMap<Integer, String>> saved = new TreeMap<>();

        Reader reader(List<String> lines) {
            Iterator<String> it = lines.iterator();
            return new Reader() {
                public String next() {
                    return it.hasNext() ? it.next() : null;
                }

                public void close() {}
            };
        }

        public Reader turns() {
            return reader(turns);
        }

        public Reader notes(int pass) {
            return reader(new ArrayList<>(saved.getOrDefault(pass, new TreeMap<>()).values()));
        }

        public String note(int pass, int index) {
            return saved.getOrDefault(pass, new TreeMap<>()).get(index);
        }

        public void note(int pass, int index, String value) {
            saved.computeIfAbsent(pass, p -> new TreeMap<>()).put(index, value);
        }

        public boolean containsTurn(int index) {
            return index >= 1 && index <= turns.size();
        }
    }

    private static void check(boolean passed, String message) {
        if (!passed) throw new AssertionError(message);
    }

    public static String verify(
            int port, String apiKey, int context, boolean english, LocalSummary.Progress progress)
            throws Exception {
        Source source = new Source();
        String decision =
                english
                        ? "We decided to launch the recorder pilot on Friday."
                        : "Решили запустить пилот диктофона в пятницу.";
        String task =
                english
                        ? "I will prepare a test recording by Wednesday."
                        : "Я подготовлю тестовую запись до среды.";
        String question =
                english
                        ? "The budget has not been approved, no decision was made about purchasing."
                        : "Бюджет пока не согласован, решение о закупке не принято.";
        source.turns.add("[#1] 00:00:00 " + (english ? "Ivan" : "Иван") + ": " + decision + "\n");
        source.turns.add("[#2] 00:00:08 " + (english ? "Maria" : "Мария") + ": " + task + "\n");
        source.turns.add(
                "[#3] 00:00:16 " + (english ? "Sergey" : "Сергей") + ": " + question + "\n");
        LocalSummary engine = new LocalSummary(source, port, apiKey, context, false, english);
        String result = engine.summarize(progress);
        check(!source.saved.isEmpty(), "No checkpoint was saved");
        String[] sections = result.split("(?m)^## ");
        check(sections.length == 5, "Missing meeting sections");
        check(
                sections[2].contains(decision + " [#1]") && !sections[2].contains("[#3]"),
                "Decision or polarity changed");
        check(
                sections[3].contains(task)
                        && sections[3].contains(
                                english
                                        ? "Owner: Maria · Due: by Wednesday [#2]"
                                        : "Ответственный: Мария · Срок: до среды [#2]"),
                "Owner or deadline lost");
        check(sections[4].contains(question + " [#3]"), "Unapproved budget was lost");
        check(
                !result.contains("00:00:") && !sections[3].contains("[#1]"),
                "Metadata turned into a task");
        return result;
    }
}
