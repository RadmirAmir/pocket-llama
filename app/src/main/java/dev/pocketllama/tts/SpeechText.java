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
            append(parts, text.substring(start, separator.start()), summary, word);
            start = separator.end();
        }
        append(parts, text.substring(start), summary, word);
        if (parts.isEmpty()) throw new IllegalArgumentException("empty");
        return parts;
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
