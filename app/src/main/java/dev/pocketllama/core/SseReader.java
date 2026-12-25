package dev.pocketllama.core;

import java.io.EOFException;
import java.io.IOException;
import java.io.Reader;

/** Frame the local server's UTF-8 events without buffering arbitrary-length lines. */
public final class SseReader {
    private static final int MAX_EVENT_CHARS = 128 * 1024;
    private static final int MAX_LINE_CHARS = MAX_EVENT_CHARS + "data: ".length();
    private final Reader reader;
    private final boolean strict;
    private final char[] block = new char[4096];
    private final StringBuilder line = new StringBuilder(192);
    private final StringBuilder data = new StringBuilder(192);
    private int offset, limit;
    private boolean skipLf;

    public SseReader(Reader reader) {
        this(reader, false);
    }

    public SseReader(Reader reader, boolean strict) {
        this.reader = reader;
        this.strict = strict;
    }

    public String next() throws IOException {
        data.setLength(0);
        while (readLine()) {
            int begin = line.length() > 0 && line.charAt(0) == '\uFEFF' ? 1 : 0;
            if (begin == line.length()) {
                if (data.length() > 0) return data.toString();
                continue;
            }
            if (line.length() - begin < 5
                    || line.charAt(begin) != 'd'
                    || line.charAt(begin + 1) != 'a'
                    || line.charAt(begin + 2) != 't'
                    || line.charAt(begin + 3) != 'a'
                    || line.charAt(begin + 4) != ':') continue;
            int start = begin + 5;
            if (start < line.length() && line.charAt(start) == ' ') start++;
            int added = line.length() - start + (data.length() == 0 ? 0 : 1);
            if (data.length() + added > MAX_EVENT_CHARS) throw tooLarge();
            if (data.length() > 0) data.append('\n');
            data.append(line, start, line.length());
        }
        if (data.length() == 0) return null;
        String event = data.toString();
        // A truncated JSON event must trigger the summary transport retry. A
        // completed terminal sentinel at EOF is safe for the pinned local server.
        if (strict && !event.equals("[DONE]"))
            throw new EOFException("Поток завершился внутри SSE-события");
        return event;
    }

    private boolean readLine() throws IOException {
        line.setLength(0);
        while (limit >= 0) {
            if (offset == limit) {
                limit = reader.read(block, 0, block.length);
                offset = 0;
                if (limit <= 0) continue;
            }
            // Do not block for the next byte after a CR-only event separator.
            if (skipLf) {
                skipLf = false;
                if (block[offset] == '\n') {
                    offset++;
                    continue;
                }
            }
            int start = offset;
            while (offset < limit && block[offset] != '\r' && block[offset] != '\n') offset++;
            int count = offset - start;
            if (line.length() + count > MAX_LINE_CHARS) throw tooLarge();
            line.append(block, start, count);
            if (offset < limit) {
                skipLf = block[offset++] == '\r';
                return true;
            }
        }
        return line.length() != 0;
    }

    private static IOException tooLarge() {
        return new IOException("Слишком большой фрагмент ответа");
    }
}
