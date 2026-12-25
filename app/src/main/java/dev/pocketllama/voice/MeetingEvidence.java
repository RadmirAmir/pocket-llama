package dev.pocketllama.voice;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Evidence for one token-bounded prompt. Timecodes and speaker labels are metadata. Only a direct
 * first-person commitment lets us infer an owner from a speaker label. Ambiguous sentences remain
 * with the model. A short unambiguous statement can be quoted as-is without letting the model
 * change its polarity or invent a date.
 */
final class MeetingEvidence {
    enum Section {
        BRIEF,
        DECISIONS,
        TASKS,
        QUESTIONS
    }

    private static final Pattern TIMECODE =
            Pattern.compile("(?m)^(\\[#\\d{1,9}]) +\\d{2,}:\\d\\d:\\d\\d +");
    private static final Pattern TURN =
            Pattern.compile("^\\[#(\\d{1,9})] +(?:([^:\\n]{1,80}): +)?(.+)$");
    private static final Pattern DECISION =
            Pattern.compile(
                    "^(?:(?:(?:мы|все) )?(?:решили|договорились|утвердили|согласовали)|принято"
                        + " решение|we (?:have )?(?:decided|agreed|approved))(?![\\p{L}\\p{N}])");
    private static final Pattern UNRESOLVED =
            Pattern.compile(
                    "(?<![\\p{L}\\p{N}])(?:не"
                        + " (?:согласован[оаы]?|принят[оаы]?|утвержд[её]н[оаы]?|реш[её]н[оаы]?|согласовали|утвердили|приняли)|not"
                        + " (?:yet )?(?:approved|agreed|decided|resolved|adopted)|no decision"
                        + " (?:was|has been) (?:made|taken)|still undecided)(?![\\p{L}\\p{N}])");
    private static final Pattern COMMITMENT =
            Pattern.compile(
                    "^(?:я"
                        + " (?:подготовлю|напишу|сделаю|проверю|соберу|пришлю|отправлю|вышлю|позвоню|обновлю|уточню|возьму"
                        + " на себя|займусь|сдам|назначу|организую|передам)|i(?: will|['’]ll)"
                        + " (?:prepare|write|do|check|collect|send|call|update|verify|take care"
                        + " of|submit|schedule|organize|deliver|review))(?![\\p{L}\\p{N}])");
    private static final Pattern UNCERTAIN =
            Pattern.compile(
                    "[?;]|[.!]\\s|(?<![\\p{L}\\p{N}])(?:если|может|возможно|наверное|отменили|но|или|кроме|при"
                        + " условии|if|unless|might|maybe|but|or|except|provided|pending)(?![\\p{L}\\p{N}])");
    // Match a whole phrase. Never shorten "by Wednesday morning" to a different deadline.
    private static final Pattern DUE =
            Pattern.compile(
                    "(?:^| )((?:до|к)"
                        + " (?:завтра|утра|вечера|полудня|понедельник[ау]|вторник[ау]|сред[ые]|четверг[ау]|пятниц[ые]|суббот[ые]|воскресень[яю]|[0-9]{1,2}:[0-9]{2}|[0-9]{1,2}"
                        + " (?:января|февраля|марта|апреля|мая|июня|июля|августа|сентября|октября|ноября|декабря))|by"
                        + " (?:(?:monday|tuesday|wednesday|thursday|friday|saturday|sunday|tomorrow)(?:"
                        + " morning| evening|"
                        + " afternoon)?|noon|midnight|tonight|[0-9]{1,2}(?::[0-9]{2})?"
                        + " [ap]m|[0-9]{1,2}:[0-9]{2}|(?:january|february|march|april|may|june|july|august|september|october|november|december)"
                        + " [0-9]{1,2}))\\s*[.!]?$",
                    Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    static String prompt(String text) {
        return TIMECODE.matcher(text).replaceAll("$1 ");
    }

    static final class Turn {
        final int id;
        final String speaker, text;
        final Section section;

        Turn(int id, String speaker, String text) {
            this.id = id;
            this.speaker = speaker;
            this.text = text;
            section = explicit(text);
        }

        private static Section explicit(String text) {
            String lower = text.toLowerCase(Locale.ROOT);
            if (UNCERTAIN.matcher(lower).find()) return null;
            boolean decision = DECISION.matcher(lower).find();
            boolean commitment = COMMITMENT.matcher(lower).find();
            if (UNRESOLVED.matcher(lower).find())
                return decision || commitment ? null : Section.QUESTIONS;
            if (decision) return Section.DECISIONS;
            if (commitment) return Section.TASKS;
            return null;
        }
    }

    private final Map<Integer, Turn> raw = new LinkedHashMap<>();
    private final Map<Integer, List<String>> evidence = new LinkedHashMap<>();
    private final String unknown;
    private final int fieldLimit;

    MeetingEvidence(String source, Set<Integer> known, boolean english, int fieldLimit) {
        this.fieldLimit = fieldLimit;
        unknown = english ? "not specified" : "не указан";
        for (String line : prompt(source).split("\n")) {
            Matcher turn = TURN.matcher(line);
            if (turn.matches()) {
                int id = Integer.parseInt(turn.group(1));
                if (!known.contains(id)) continue;
                String speech = turn.group(3).trim();
                if (!evidence.containsKey(id)) raw.put(id, new Turn(id, turn.group(2), speech));
                else raw.remove(id); // two pieces of a split turn
                add(id, speech);
            } else if (line.startsWith("- ")) {
                // Reduction passes read the checked notes from the prior pass.
                Matcher refs = MeetingNotes.REFERENCE.matcher(line);
                String note = refs.replaceAll("").trim();
                refs.reset();
                while (refs.find()) {
                    int id = Integer.parseInt(refs.group(1));
                    if (known.contains(id)) add(id, note);
                }
            }
        }
    }

    private void add(int id, String text) {
        evidence.computeIfAbsent(id, k -> new ArrayList<>()).add(text);
    }

    Iterable<Turn> turns() {
        return raw.values();
    }

    Turn explicit(int id, int limit) {
        Turn turn = raw.get(id);
        return turn != null
                        && turn.section != null
                        && length(turn.text) <= limit
                        && !MeetingNotes.REFERENCE.matcher(turn.text).find()
                ? turn
                : null;
    }

    private static int length(String s) {
        return s.codePointCount(0, s.length());
    }

    String owner(Turn turn, Set<Integer> refs, String candidate) {
        if (turn != null
                && turn.section == Section.TASKS
                && turn.speaker != null
                && length(turn.speaker) <= fieldLimit
                && !MeetingNotes.REFERENCE.matcher(turn.speaker).find()) return turn.speaker.trim();
        return supported(refs, candidate);
    }

    String due(Turn turn, Set<Integer> refs, String candidate) {
        if (turn != null) {
            Matcher date = DUE.matcher(turn.text);
            if (date.find() && length(date.group(1)) <= fieldLimit) return date.group(1);
        }
        return supported(refs, candidate);
    }

    // Whole words only. Names cannot be extracted from the middle of another name.
    private String supported(Set<Integer> refs, String candidate) {
        if (candidate == null || candidate.isEmpty() || candidate.contains("[#")) return unknown;
        Pattern exact =
                Pattern.compile(
                        "(?<![\\p{L}\\p{N}])" + Pattern.quote(candidate) + "(?![\\p{L}\\p{N}])",
                        Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
        for (int id : refs) {
            List<String> lines = evidence.get(id);
            if (lines == null) continue;
            for (String line : lines) {
                Matcher hit = exact.matcher(line);
                if (hit.find()) return hit.group();
            }
        }
        return unknown;
    }
}
