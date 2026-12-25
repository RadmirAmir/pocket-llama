package dev.pocketllama.notes;

/** Coalesces typing without letting an older save acknowledge newer text. */
public final class NoteDraft {
    public static final class Snapshot {
        public final long sequence;
        public final String title, body;

        private Snapshot(long sequence, String title, String body) {
            this.sequence = sequence;
            this.title = title;
            this.body = body;
        }
    }

    private String title;
    private CharSequence body;
    private long sequence, saved;
    private Snapshot frozen;

    public NoteDraft(String title, String body) {
        this.title = title;
        this.body = body;
    }

    public synchronized void stage(long next, String title, String body) {
        if (next <= sequence) return;
        NoteText.validate(title, body);
        this.title = title;
        this.body = body;
        sequence = next;
        frozen = null;
    }

    /**
     * Offsets use UTF-16 like textarea.selectionEnd. A missed call, IME edit or split code point
     * asks the WebView to resend the complete draft.
     */
    public synchronized boolean patch(long next, int start, int end, String replacement) {
        if (next != sequence + 1
                || start < 0
                || start > end
                || end > body.length()
                || replacement == null
                || replacement.length() > NoteText.BODY_LIMIT - (body.length() - (end - start))
                || split(start)
                || split(end)) return false;
        if (!(body instanceof StringBuilder)) body = new StringBuilder(body);
        ((StringBuilder) body).replace(start, end, replacement);
        sequence = next;
        frozen = null;
        return true;
    }

    private boolean split(int offset) {
        return offset > 0
                && offset < body.length()
                && Character.isHighSurrogate(body.charAt(offset - 1))
                && Character.isLowSurrogate(body.charAt(offset));
    }

    public synchronized Snapshot pending() {
        if (sequence <= saved) return null;
        if (frozen == null) frozen = new Snapshot(sequence, title, body.toString());
        return frozen;
    }

    public synchronized void acknowledge(long committed) {
        if (committed <= sequence) saved = Math.max(saved, committed);
        if (sequence == saved) frozen = null;
    }

    public synchronized long savedSequence() {
        return saved;
    }
}
