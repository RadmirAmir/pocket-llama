package dev.pocketllama.photo;

import java.io.IOException;
import java.util.Locale;

/** Conservative streaming guard. Markup and repeated table cells are not prose loops. */
public final class SuryaOutputGuard {
    public static final class Repetition extends IOException {
        Repetition() {
            super("Surya повторяет один фрагмент. Готовые области сохранены");
        }
    }

    private final boolean page;
    private final StringBuilder plain = new StringBuilder(), tag = new StringBuilder();
    private boolean inTag;
    private char quote;
    private int unchecked;

    public SuryaOutputGuard(boolean page) {
        this.page = page;
    }

    public void append(String chunk) throws Repetition {
        for (int i = 0; i < chunk.length(); i++) {
            char c = chunk.charAt(i);
            if (inTag) {
                if (tag.length() < 2048) tag.append(c);
                if (quote != 0) {
                    if (c == quote) quote = 0;
                } else if (c == '\'' || c == '"') quote = c;
                else if (c == '>') {
                    inspect();
                    String name = tagName();
                    if (name.equals("table")
                            || name.equals("tr")
                            || name.equals("td")
                            || name.equals("th")
                            || page
                                    && name.equals("div")
                                    && tag.toString()
                                            .toLowerCase(Locale.ROOT)
                                            .contains("data-bbox")) {
                        plain.setLength(0);
                        unchecked = 0;
                        trailingSpace = 0;
                    }
                    tag.setLength(0);
                    inTag = false;
                }
            } else if (c == '<') {
                inTag = true;
                tag.append(c);
            } else {
                plain.append(c);
                trailingSpace = Character.isWhitespace(c) ? Math.min(512, trailingSpace + 1) : 0;
                // At most 512*6 characters are inspected. Trim in batches so long
                // blocks do not shift the whole tail for each generated character.
                if (plain.length() >= 6144) plain.delete(0, 3072);
                if (++unchecked >= 32) inspect();
            }
        }
        inspect();
    }

    private int trailingSpace;

    private String tagName() {
        int i = 1;
        while (i < tag.length() && Character.isWhitespace(tag.charAt(i))) i++;
        if (i < tag.length() && tag.charAt(i) == '/') i++;
        while (i < tag.length() && Character.isWhitespace(tag.charAt(i))) i++;
        int end = i;
        while (end < tag.length()) {
            char c = tag.charAt(end);
            if (c == '/' || c == '>' || Character.isWhitespace(c)) break;
            end++;
        }
        return tag.substring(i, end).toLowerCase(Locale.ROOT);
    }

    private void inspect() throws Repetition {
        unchecked = 0;
        if (repeated(plain)) throw new Repetition();
    }

    private boolean repeated(CharSequence text) {
        int n = text.length();
        if (n < 1024) return false;
        // Six exact copies occupying at least 1024 characters. Compare only a bounded tail.
        // An all-whitespace suffix is never a meaningful cycle.
        for (int period = trailingSpace + 1; period <= Math.min(512, n / 6); period++) {
            int needed = Math.max(1024, period * 6);
            if (needed > n || text.charAt(n - 1) != text.charAt(n - 1 - period)) continue;

            int i = n - 1;
            while (i >= n - needed + period && text.charAt(i) == text.charAt(i - period)) i--;
            if (i < n - needed + period) return true;
        }
        return false;
    }
}
