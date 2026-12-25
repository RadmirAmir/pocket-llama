package dev.pocketllama.tts;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Plain text for narration. The saved Markdown and its source links stay untouched. */
public final class SpeechText {
    public static final int TEXT_LIMIT = 12000;
    public static final int SUMMARY_LIMIT = 65536;
    private static final int PART_LIMIT = 250;
    // LocalSummary emits these placeholders for sections with no source items.
    private static final Pattern EMPTY_SECTION =
            Pattern.compile(
                    "(?m)^## (?:Решения|Задачи|Открытые вопросы|Decisions|Tasks|Open questions)\\n"
                            + "(?:Не зафиксировано|Not recorded)\\.\\h*$");
    private static final Pattern REFERENCES = Pattern.compile("\\h?\\[#\\d+\\]");
    private static final Pattern PREFIX =
            Pattern.compile("(?m)^\\h*(?:#{1,6}|[-*+•>]|\\d{1,3}[.)])\\h+");
    private static final Pattern LINK =
            Pattern.compile("\\[([^\\]\\r\\n]{1,1024})\\]\\(https?://[^)\\s]+\\)");
    private static final Pattern SEPARATOR = Pattern.compile("(?<=[.!?…])\\s+|\\n+");
    private static final Pattern WORD = Pattern.compile("[\\p{L}\\p{N}]");
    private static final Pattern URL = Pattern.compile("(?i)https?://\\S+");
    private static final Pattern SPACE = Pattern.compile("[\\p{Zs}\\t]+");
    private static final String TERMINATORS = ".!?…:;";

    private SpeechText() {}

    public static List<String> prepare(String source, boolean summary) {
        if (source == null || source.length() > (summary ? SUMMARY_LIMIT : TEXT_LIMIT))
            throw new IllegalArgumentException("length");
        String text = source.replace("\r\n", "\n").replace('\r', '\n');
        if (summary) {
            text = EMPTY_SECTION.matcher(text).replaceAll("");
            text = REFERENCES.matcher(text).replaceAll("");
            text = PREFIX.matcher(text).replaceAll("");
            text = LINK.matcher(text).replaceAll("$1");
            text = text.replace("**", "").replace("__", "").replace("\u0060", "");
            text = URL.matcher(text).replaceAll("").replace(" · ", ". ");
        }
        ArrayList<String> parts = new ArrayList<>();
        Matcher separator = SEPARATOR.matcher(text);
        Matcher word = WORD.matcher("");
        int start = 0;
        while (separator.find()) {
            if (continuesAbbreviation(text, separator.start(), separator.end())) continue;
            append(parts, text.substring(start, separator.start()), summary, word);
            start = separator.end();
        }
        append(parts, text.substring(start), summary, word);
        if (parts.isEmpty()) throw new IllegalArgumentException("empty");
        return parts;
    }

    // Keep titles, year suffixes and prices together until the selected voice
    // can read them. A hard line break is always a new item in a summary.
    private static boolean continuesAbbreviation(String text, int stop, int next) {
        if (stop < 2 || next >= text.length() || text.charAt(stop - 1) != '.') return false;
        for (int i = stop; i < next; i++) if (text.charAt(i) == '\n') return false;
        int begin = stop - 1;
        while (begin > 0 && Character.isLetter(text.charAt(begin - 1))) {
            if (stop - begin > 4) return false;
            begin--;
        }
        if (begin == stop - 1) return false;
        String word = text.substring(begin, stop - 1).toLowerCase(java.util.Locale.ROOT);
        int after = text.codePointAt(next);
        switch (word) {
            case "тыс":
            case "млн":
            case "млрд":
                return "₽$€".indexOf(after) >= 0 || Character.isLowerCase(after);
            case "д":
            case "кв":
                return Character.isDigit(after);
            case "руб":
            case "коп":
            case "мин":
            case "сек":
            case "ч":
                return Character.isDigit(after) || Character.isLowerCase(after);
            case "г":
                if (begin > 1 && Character.isDigit(text.charAt(begin - 2)))
                    return Character.isLowerCase(after);
                return Character.isUpperCase(after) || Character.isLowerCase(after);
            case "ул":
            case "им":
            case "dr":
            case "ms":
            case "mrs":
            case "mr":
            case "prof":
                return Character.isUpperCase(after);
            case "jan":
            case "feb":
            case "mar":
            case "apr":
            case "jun":
            case "jul":
            case "aug":
            case "sep":
            case "sept":
            case "oct":
            case "nov":
            case "dec":
                return Character.isDigit(after);
            default:
                return false;
        }
    }

    // Avoid regex replacement for ordinary text that already uses single spaces.
    private static String spaces(String text) {
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == ' ') {
                if (i == 0 || text.charAt(i - 1) != ' ') continue;
            } else if (c != '\t'
                    && (c < 0xA0 || Character.getType(c) != Character.SPACE_SEPARATOR)) {
                continue;
            }
            return SPACE.matcher(text).replaceAll(" ").trim();
        }
        return text.trim();
    }

    private static void append(List<String> parts, String raw, boolean summary, Matcher word) {
        String phrase = spaces(raw);
        word.reset(phrase);
        // Walk the original phrase once. Both looking for a word boundary and
        // allocating a substring must be bounded even without a single space.
        int start = 0;
        while (start < phrase.length()) {
            int end = Math.min(start + PART_LIMIT, phrase.length());
            if (end < phrase.length()) {
                for (int i = end; i >= start + PART_LIMIT / 2; i--) {
                    if (phrase.charAt(i) == ' ') {
                        end = i;
                        break;
                    }
                }
                if (Character.isHighSurrogate(phrase.charAt(end - 1))) end--;
            }
            int from = start;
            start = end;
            while (start < phrase.length() && phrase.charAt(start) <= ' ') start++;
            while (end > from && phrase.charAt(end - 1) <= ' ') end--;
            if (!word.region(from, end).find()) continue;
            String chunk = phrase.substring(from, end);
            if (summary
                    && start == phrase.length()
                    && TERMINATORS.indexOf(chunk.charAt(chunk.length() - 1)) < 0) chunk += ".";
            parts.add(chunk);
            if (parts.size() > 4096) throw new IllegalArgumentException("length");
        }
    }
}
