package dev.pocketllama.voice;

/** A fresh streaming cursor for each pass. Storage is stable for the duration of a summary job. */
public interface SummarySource {
    interface Reader extends java.io.Closeable {
        String next() throws Exception;
    }

    Reader turns() throws Exception;

    Reader notes(int pass) throws Exception;

    String note(int pass, int index) throws Exception;

    void note(int pass, int index, String text) throws Exception;

    boolean containsTurn(int index) throws Exception;
}
