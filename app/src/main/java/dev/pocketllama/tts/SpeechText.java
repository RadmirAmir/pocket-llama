package dev.pocketllama.tts;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/** Plain text for narration. The saved Markdown and its source links stay untouched. */
public final class SpeechText {
    public static final int TEXT_LIMIT = 12000;
    public static final int SUMMARY_LIMIT = 65536;
    private static final int PART_LIMIT = 250;
    // LocalSummary emits these placeholders for sections with no source items.
    private static final Pattern EMPTY_SECTION = Pattern.compile(
            "(?m)^## (?:Решения|Задачи|Открытые вопросы|Decisions|Tasks|Open questions)\\n" +
            "(?:Не зафиксировано|Not recorded)\\.\\h*$");
    private static final Pattern REFERENCES = Pattern.compile("\\h?\\[#\\d+\\]");
    private static final Pattern PREFIX = Pattern.compile("(?m)^\\h*(?:#{1,6}|[-*+•>]|\\d{1,3}[.)])\\h+");
    private static final Pattern LINK = Pattern.compile("\\[([^\\]\\r\\n]{1,1024})\\]\\(https?://[^)\\s]+\\)");
    private static final Pattern SEPARATOR = Pattern.compile("(?<=[.!?…])\\s+|\\n+");
    private static final Pattern WORD = Pattern.compile("[\\p{L}\\p{N}]");
    private SpeechText() {}

    public static List<String> prepare(String source, boolean summary) {
        if (source == null || source.length() > (summary ? SUMMARY_LIMIT : TEXT_LIMIT))
            throw new IllegalArgumentException("length");
        String text = source.replace("\r\n", "\n").replace('\r','\n');
        if (summary) {
            text = EMPTY_SECTION.matcher(text).replaceAll("");
            text = REFERENCES.matcher(text).replaceAll("");
            text = PREFIX.matcher(text).replaceAll("");
            text = LINK.matcher(text).replaceAll("$1");
            text = text.replace("**","").replace("__","").replace("\u0060","");
            text = text.replaceAll("(?i)https?://\\S+","").replace(" · ", ". ");
        }
        ArrayList<String> parts = new ArrayList<>();
        for (String phrase : SEPARATOR.split(text)) {
            String rest = phrase.replaceAll("[\\p{Zs}\\t]+"," ").trim();
            while (!rest.isEmpty()) {
                int at = Math.min(PART_LIMIT, rest.length());
                if (at < rest.length()) {
                    int space = rest.lastIndexOf(' ', at);
                    if (space >= PART_LIMIT/2) at = space;
                    if (Character.isHighSurrogate(rest.charAt(at-1))) at--;
                }
                String chunk = rest.substring(0,at).trim();
                rest = rest.substring(at).trim();
                if (!WORD.matcher(chunk).find()) continue;
                if (summary && rest.isEmpty() && !chunk.matches(".*[.!?…:;]$")) chunk += ".";
                parts.add(chunk);
                if (parts.size() > 4096) throw new IllegalArgumentException("length");
            }
        }
        if (parts.isEmpty()) throw new IllegalArgumentException("empty");
        return parts;
    }
}
