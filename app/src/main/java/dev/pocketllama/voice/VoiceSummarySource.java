package dev.pocketllama.voice;

import android.database.Cursor;

import java.util.BitSet;

/** SQLite adapter keeps transcript and intermediate notes out of the Java heap. */
public final class VoiceSummarySource implements SummarySource {
    private final VoiceStore store;
    private final String id;
    // The store blocks edits and deletions for the duration of a job. Remember IDs
    // already yielded by its cursor rather than issuing one existence query per line.
    private static final int TRACKED_TURNS = 1 << 17;
    private final BitSet seen = new BitSet();

    public VoiceSummarySource(VoiceStore store, String id) {
        this.store = store;
        this.id = id;
    }

    private static String field(String value) {
        // User edits must not create a second header or forge a citation.
        return value.replace("[#", "［#")
                .replace('\r', ' ')
                .replace('\n', ' ')
                .replace('\u2028', ' ')
                .replace('\u2029', ' ')
                .replace('\u0085', ' ');
    }

    public Reader turns() {
        VoiceStore.Speakers names = store.speakers(id);
        Cursor c = store.turns(id);
        return new Reader() {
            public String next() {
                if (!c.moveToNext()) return null;
                int index = c.getInt(0);
                if (index >= 0 && index < TRACKED_TURNS) seen.set(index);
                return "[#"
                        + index
                        + "] "
                        + VoiceStore.time(c.getLong(1))
                        + " "
                        + field(names.get(c.getInt(3))).replace(':', '：')
                        + ": "
                        + field(c.getString(4))
                        + "\n";
            }

            public void close() {
                c.close();
            }
        };
    }

    public Reader notes(int pass) {
        Cursor c = store.notes(id, pass);
        return new Reader() {
            public String next() {
                return c.moveToNext() ? c.getString(1) : null;
            }

            public void close() {
                c.close();
            }
        };
    }

    public String note(int pass, int index) {
        return store.note(id, pass, index);
    }

    public void note(int pass, int index, String text) {
        store.note(id, pass, index, text);
    }

    public boolean containsTurn(int index) {
        if (index >= 0 && index < TRACKED_TURNS && seen.get(index)) return true;
        try (Cursor c =
                store.getReadableDatabase()
                        .rawQuery(
                                "SELECT 1 FROM turns WHERE mid=? AND idx=?",
                                new String[] {id, "" + index})) {
            return c.moveToFirst();
        }
    }
}
