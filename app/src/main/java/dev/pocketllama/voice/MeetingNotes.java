package dev.pocketllama.voice;

import dev.pocketllama.voice.MeetingEvidence.Excerpt;
import dev.pocketllama.voice.MeetingEvidence.Section;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.IOException;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Source selection and rendering share the same per-section limits. */
final class MeetingNotes {
    static final Pattern REFERENCE = Pattern.compile("\\[#(\\d{1,9})\\]");
    static final String CONTRACT = "meeting-turns-1";
    private static final String BAD_SOURCE =
            "LLM вернула ссылку на несуществующую в фрагменте реплику";
    private final boolean compact, english, finalPass;
    private final Set<Integer> known;
    private final EnumMap<Section, Set<Integer>> votes = new EnumMap<>(Section.class);

    MeetingNotes(Set<Integer> known, boolean compact, boolean english, boolean finalPass) {
        this.known = known;
        this.compact = compact;
        this.english = english;
        this.finalPass = finalPass;
    }

    private int limit(Section section) {
        if (compact) return 1;
        if (!finalPass) return section == Section.QUESTIONS ? 1 : 2;
        return section == Section.TASKS ? 5 : 3;
    }

    private static String key(Section section) {
        return section.name().toLowerCase(Locale.ROOT);
    }

    JSONObject format() throws Exception {
        JSONArray ids = new JSONArray();
        for (int id : known) ids.put(id);
        JSONObject ref = new JSONObject().put("type", "integer").put("enum", ids);
        JSONObject fields = new JSONObject();
        JSONArray required = new JSONArray();
        for (Section section : Section.values()) {
            fields.put(
                    key(section),
                    new JSONObject()
                            .put("type", "array")
                            .put(
                                    "minItems",
                                    section == Section.BRIEF
                                            ? Math.min(limit(section), known.size())
                                            : 0)
                            .put("maxItems", limit(section))
                            .put("items", ref));
            required.put(key(section));
        }
        JSONObject schema =
                new JSONObject()
                        .put("type", "object")
                        .put("properties", fields)
                        .put("required", required)
                        .put("additionalProperties", false);
        return new JSONObject()
                .put("type", "json_schema")
                .put(
                        "json_schema",
                        new JSONObject()
                                .put("name", "meeting_notes")
                                .put("strict", true)
                                .put("schema", schema));
    }

    private void read(JSONObject result) throws Exception {
        if (result.length() != Section.values().length)
            throw new IOException("Модель нарушила формат заметок");
        for (Section section : Section.values()) {
            JSONArray ids = result.getJSONArray(key(section));
            if (ids.length() > limit(section) || section == Section.BRIEF && ids.length() == 0)
                throw new IOException("Модель нарушила ограничение длины заметок");
            Set<Integer> selected = new LinkedHashSet<>();
            for (int i = 0; i < ids.length(); i++) {
                Object value = ids.get(i);
                if (!(value instanceof Integer || value instanceof Long)
                        || ((Number) value).longValue() != ids.getInt(i)
                        || !known.contains(ids.getInt(i))) throw new IOException(BAD_SOURCE);
                selected.add(ids.getInt(i));
            }
            votes.put(section, selected);
        }
    }

    private List<Excerpt> select(List<Excerpt> all, Section section) {
        // Rank within a role. An explicit promise outranks a possible request, even
        // when the model only mentions the request. A wrong vote cannot change roles.
        Set<Excerpt> selected = new LinkedHashSet<>();
        for (int id : votes.get(section))
            for (Excerpt e : all)
                if (e.id == id && e.section == section && e.explicit) selected.add(e);
        for (Excerpt e : all) if (e.section == section && e.explicit) selected.add(e);
        for (int id : votes.get(section))
            for (Excerpt e : all) if (e.id == id && e.section == section) selected.add(e);
        List<Excerpt> picks = new ArrayList<>();
        for (Excerpt e : selected) if (picks.size() < limit(section)) picks.add(e);
        picks.sort((a, b) -> Integer.compare(a.id, b.id));
        return picks;
    }

    private List<Excerpt> overview(List<Excerpt> all, Set<Excerpt> covered) {
        Set<Excerpt> brief = new LinkedHashSet<>();
        for (int id : votes.get(Section.BRIEF)) {
            for (Excerpt e : all)
                if (e.id == id && !covered.contains(e) && useful(e) && !duplicate(brief, e)) {
                    brief.add(e);
                    break;
                }
        }
        // Smaller models often repeat one number, or put a selected task in
        // the overview. Fill gaps from different parts of the same bounded group.
        int capacity = limit(Section.BRIEF);
        if (all.size() >= 6 && brief.size() < capacity) {
            for (int slot = 0; slot < capacity && brief.size() < capacity; slot++) {
                int from = slot * all.size() / capacity, to = (slot + 1) * all.size() / capacity;
                Excerpt best = null;
                for (int i = from; i < to; i++) {
                    Excerpt candidate = all.get(i);
                    if (brief.contains(candidate)) {
                        best = null;
                        break;
                    }
                    if (covered.contains(candidate)
                            || !useful(candidate)
                            || duplicate(brief, candidate)) continue;
                    if (best == null || score(candidate) > score(best)) best = candidate;
                }
                if (best != null) brief.add(best);
            }
        }
        if (brief.isEmpty()) {
            for (Excerpt e : all)
                if (!covered.contains(e) && useful(e)) {
                    brief.add(e);
                    break;
                }
        }
        if (brief.isEmpty()) {
            for (int id : votes.get(Section.BRIEF))
                for (Excerpt e : all)
                    if (e.id == id) {
                        brief.add(e);
                        break;
                    }
        }
        if (brief.isEmpty() && !all.isEmpty()) brief.add(all.get(0));
        List<Excerpt> chronological = new ArrayList<>(brief);
        chronological.sort((a, b) -> Integer.compare(a.id, b.id));
        return chronological;
    }

    private static boolean duplicate(Set<Excerpt> picks, Excerpt next) {
        for (Excerpt e : picks)
            if (e.id == next.id || e.text.equalsIgnoreCase(next.text)) return true;
        return false;
    }

    private static int score(Excerpt e) {
        int score = Math.min(98, e.text.length());
        if (e.text.endsWith("…")) score /= 2;
        if (e.section != Section.BRIEF) score += 20;
        return score;
    }

    private static boolean useful(Excerpt e) {
        return e.text.length() >= 16 && !e.text.endsWith("?");
    }

    String render(JSONObject result, String source) throws Exception {
        read(result);
        int length = compact ? 96 : finalPass ? 220 : 152;
        List<Excerpt> all = new MeetingEvidence(source, known, length).excerpts;
        if (all.isEmpty()) throw new IOException("Нет текста исходных реплик");
        EnumMap<Section, List<Excerpt>> sections = new EnumMap<>(Section.class);
        Set<Excerpt> covered = new LinkedHashSet<>();
        for (Section section : Section.values())
            if (section != Section.BRIEF) {
                List<Excerpt> chosen = select(all, section);
                sections.put(section, chosen);
                covered.addAll(chosen);
            }
        List<Excerpt> brief = overview(all, covered);
        if (!finalPass) {
            // No Markdown headings, duplicated owner/date fields or empty sections
            // in reduction prompts. Keep source order and the original speaker.
            covered.addAll(brief);
            Set<String> lines = new LinkedHashSet<>();
            for (Excerpt e : all) if (covered.contains(e)) lines.add(e.source());
            return String.join("\n", lines);
        }
        sections.put(Section.BRIEF, brief);
        return renderSections(sections, english);
    }

    static String renderSections(EnumMap<Section, List<Excerpt>> sections, boolean english) {
        StringBuilder out = new StringBuilder();
        for (Section section : Section.values()) {
            if (!sections.containsKey(section)) continue;
            out.append("## ").append(section.title(english)).append('\n');
            if (sections.get(section).isEmpty())
                out.append(english ? "Not recorded.\n" : "Не зафиксировано.\n");
            for (Excerpt e : sections.get(section)) {
                out.append("- ").append(e.text);
                if (section == Section.TASKS)
                    out.append(english ? " · Owner: " : " · Ответственный: ")
                            .append(field(e.owner, english))
                            .append(english ? " · Due: " : " · Срок: ")
                            .append(field(e.due, english));
                out.append(" [#").append(e.id).append("]\n");
            }
            out.append('\n');
        }
        return out.toString().trim();
    }

    private static String field(String value, boolean english) {
        if (value == null || value.length() > 80 || value.contains("[#") || value.contains(" · "))
            return english ? "not specified" : "не указан";
        return value;
    }

    // Pre-selection checkpoints can contain generated prose. Only an identical,
    // reproducible set of quoted facts can cross the upgrade without inference.
    boolean matchesPrevious(String value, String source) throws Exception {
        if (!finalPass) return false;
        JSONObject ids = new JSONObject();
        for (Section section : Section.values()) ids.put(key(section), new JSONArray());
        Section current = null;
        for (String line : value.split("\n")) {
            if (line.startsWith("## ")) {
                current = null;
                for (Section section : Section.values())
                    if (line.substring(3).equals(section.title(english))) current = section;
            }
            if (current == null || !line.startsWith("- ")) continue;
            Matcher refs = REFERENCE.matcher(line);
            if (!refs.find()) return false;
            int id = Integer.parseInt(refs.group(1));
            if (!known.contains(id) || refs.find()) return false;
            JSONArray array = ids.getJSONArray(key(current));
            if (array.length() == limit(current)) return false;
            array.put(id);
        }
        if (ids.getJSONArray(key(Section.BRIEF)).length() == 0) return false;
        return value.equals(render(ids, source));
    }
}
