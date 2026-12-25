package dev.pocketllama.voice;

import dev.pocketllama.voice.MeetingEvidence.Section;
import dev.pocketllama.voice.MeetingEvidence.Turn;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.IOException;
import java.util.Collections;
import java.util.EnumMap;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** The same limits apply to the schema sent to llama.cpp and to the reply. */
final class MeetingNotes {
    static final Pattern REFERENCE = Pattern.compile("\\[#(\\d{1,9})\\]");

    static final class Invalid extends IOException {
        Invalid() {
            super(
                    "Модель вернула названия фрагментов вместо содержательных итогов. Создайте"
                        + " конспект заново [SUMMARY_CONTENT]");
        }
    }

    private static final String BAD_SOURCE =
            "LLM вернула ссылку на несуществующую в фрагменте реплику";
    private final boolean compact, english;
    private final int itemLimit, textLimit, fieldLimit;
    private final Set<Integer> known;
    private final EnumMap<Section, Set<String>> sections = new EnumMap<>(Section.class);

    MeetingNotes(Set<Integer> known, boolean compact, boolean english) {
        this.known = known;
        this.compact = compact;
        this.english = english;
        itemLimit = compact ? 1 : 2;
        textLimit = compact ? 80 : 160;
        fieldLimit = compact ? 40 : 64;
    }

    JSONObject format() throws Exception {
        JSONArray ids = new JSONArray();
        for (int id : known) ids.put(id);
        JSONObject refs =
                new JSONObject()
                        .put("type", "array")
                        .put("minItems", 1)
                        .put("maxItems", compact ? 2 : 3)
                        .put("items", new JSONObject().put("type", "integer").put("enum", ids));
        JSONObject fields =
                new JSONObject()
                        .put(
                                "text",
                                new JSONObject()
                                        .put("type", "string")
                                        .put("minLength", 1)
                                        .put("maxLength", textLimit))
                        .put("sources", refs);
        JSONObject fact =
                new JSONObject()
                        .put("type", "object")
                        .put("properties", fields)
                        .put("required", new JSONArray().put("text").put("sources"))
                        .put("additionalProperties", false);
        JSONObject person =
                new JSONObject()
                        .put("type", "string")
                        .put("minLength", 1)
                        .put("maxLength", fieldLimit);
        JSONObject taskFields =
                new JSONObject(fields.toString()).put("owner", person).put("deadline", person);
        JSONObject task =
                new JSONObject()
                        .put("type", "object")
                        .put("properties", taskFields)
                        .put(
                                "required",
                                new JSONArray()
                                        .put("text")
                                        .put("owner")
                                        .put("deadline")
                                        .put("sources"))
                        .put("additionalProperties", false);
        JSONObject properties = new JSONObject();
        for (String section : new String[] {"brief", "decisions", "tasks", "questions"})
            properties.put(
                    section,
                    new JSONObject()
                            .put("type", "array")
                            .put("minItems", section.equals("brief") ? 1 : 0)
                            .put("maxItems", itemLimit)
                            .put("items", section.equals("tasks") ? task : fact));
        return new JSONObject()
                .put("type", "json_schema")
                .put(
                        "json_schema",
                        new JSONObject()
                                .put("name", "meeting_notes")
                                .put("strict", true)
                                .put(
                                        "schema",
                                        new JSONObject()
                                                .put("type", "object")
                                                .put("properties", properties)
                                                .put(
                                                        "required",
                                                        new JSONArray()
                                                                .put("brief")
                                                                .put("decisions")
                                                                .put("tasks")
                                                                .put("questions"))
                                                .put("additionalProperties", false)));
    }

    private static String bounded(JSONObject item, String field, int max) throws Exception {
        Object value = item.get(field);
        if (!(value instanceof String)) throw new IOException("Некорректный формат заметок");
        String text = ((String) value).replaceAll("[\\p{Cntrl}\\s]+", " ").trim();
        if (text.isEmpty() || text.codePointCount(0, text.length()) > max)
            throw new IOException("Модель нарушила ограничение длины заметок");
        return text;
    }

    private Set<Integer> references(JSONArray refs) throws Exception {
        if (refs.length() < 1 || refs.length() > (compact ? 2 : 3))
            throw new IOException("Модель потеряла ссылки на реплики");
        Set<Integer> unique = new LinkedHashSet<>();
        for (int i = 0; i < refs.length(); i++) {
            Object ref = refs.get(i);
            if (!(ref instanceof Number)
                    || ((Number) ref).doubleValue() != refs.getInt(i)
                    || !known.contains(refs.getInt(i))) throw new IOException(BAD_SOURCE);
            unique.add(refs.getInt(i));
        }
        return unique;
    }

    private void append(Section section, Set<Integer> ids, String text, String owner, String due) {
        Set<String> lines = sections.get(section);
        if (lines.size() >= itemLimit) return;
        StringBuilder item = new StringBuilder("- ").append(text);
        if (section == Section.TASKS)
            item.append(english ? " · Owner: " : " · Ответственный: ")
                    .append(owner)
                    .append(english ? " · Due: " : " · Срок: ")
                    .append(due);
        for (int id : ids) item.append(" [#").append(id).append(']');
        lines.add(item.toString());
    }

    private void quote(
            MeetingEvidence evidence, Turn turn, Section section, String owner, String due) {
        Set<Integer> ids = Collections.singleton(turn.id);
        append(
                section,
                ids,
                turn.text,
                evidence.owner(turn, ids, owner),
                evidence.due(turn, ids, due));
    }

    private void read(MeetingEvidence evidence, Section section, JSONObject item) throws Exception {
        boolean task = section == Section.TASKS;
        if (item.length() != (task ? 4 : 2))
            throw new IOException("Модель нарушила формат заметок");
        Set<Integer> ids = references(item.getJSONArray("sources"));
        String text = bounded(item, "text", textLimit);
        Matcher inline = REFERENCE.matcher(text);
        while (inline.find())
            if (!ids.contains(Integer.parseInt(inline.group(1)))) throw new IOException(BAD_SOURCE);
        text = inline.replaceAll("").trim();
        if (text.isEmpty()) throw new Invalid();
        String owner = task ? bounded(item, "owner", fieldLimit) : null;
        String due = task ? bounded(item, "deadline", fieldLimit) : null;
        boolean certain = true;
        for (int id : ids) if (evidence.explicit(id, textLimit) == null) certain = false;
        if (certain) {
            for (int id : ids) {
                Turn turn = evidence.explicit(id, textLimit);
                quote(
                        evidence,
                        turn,
                        section == Section.BRIEF ? section : turn.section,
                        owner,
                        due);
            }
        } else if (task)
            append(
                    section,
                    ids,
                    text,
                    evidence.owner(null, ids, owner),
                    evidence.due(null, ids, due));
        else append(section, ids, text, null, null);
    }

    String render(JSONObject object, String source) throws Exception {
        if (object.length() != Section.values().length)
            throw new IOException("Модель нарушила формат заметок");
        MeetingEvidence evidence = new MeetingEvidence(source, known, english, fieldLimit);
        for (Section section : Section.values()) sections.put(section, new LinkedHashSet<>());
        for (Section section : Section.values()) {
            JSONArray items = object.getJSONArray(section.name().toLowerCase(Locale.ROOT));
            if (items.length() > itemLimit || section == Section.BRIEF && items.length() == 0)
                throw new IOException("Модель нарушила формат заметок");
            for (int j = 0; j < items.length(); j++)
                read(evidence, section, items.getJSONObject(j));
        }
        // A tiny exchange may fit in one reply even when the model missed a commitment.
        // Never override the model's ranking for longer transcripts or reduction passes.
        if (known.size() <= 4)
            for (Turn turn : evidence.turns()) {
                if (evidence.explicit(turn.id, textLimit) != null
                        && sections.get(turn.section).isEmpty())
                    quote(evidence, turn, turn.section, null, null);
            }
        String[] titles =
                english
                        ? new String[] {"Overview", "Decisions", "Tasks", "Open questions"}
                        : new String[] {"Кратко", "Решения", "Задачи", "Открытые вопросы"};
        StringBuilder out = new StringBuilder();
        for (Section section : Section.values()) {
            Set<String> lines = sections.get(section);
            out.append("## ").append(titles[section.ordinal()]).append('\n');
            if (lines.isEmpty()) out.append(english ? "Not recorded.\n" : "Не зафиксировано.\n");
            for (String line : lines) out.append(line).append('\n');
            out.append('\n');
        }
        return out.toString().trim();
    }
}
