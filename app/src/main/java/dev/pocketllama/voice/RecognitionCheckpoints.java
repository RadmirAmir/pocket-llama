package dev.pocketllama.voice;

import android.database.Cursor;

import net.zetetic.database.sqlcipher.SQLiteDatabase;
import net.zetetic.database.sqlcipher.SQLiteStatement;

import java.io.IOException;
import java.util.List;

/** Short SQLCipher transactions. Never hold the writer during inference, audio I/O or a guard. */
public final class RecognitionCheckpoints {
    private static final int BATCH = 64;
    private final VoiceStore store;
    private final String id;

    public RecognitionCheckpoints(VoiceStore store, String id) {
        this.store = store;
        this.id = id;
    }

    public SpeechRegions beginRegions(long samples) {
        store.getWritableDatabase().delete("regions", "mid=?", new String[] {id});
        return new SpeechRegions(samples, this::commitRegions);
    }

    private void commitRegions(int first, List<SpeechRegions.Span> spans) throws IOException {
        SQLiteDatabase db = store.getWritableDatabase();
        db.beginTransaction();
        try (SQLiteStatement insert =
                db.compileStatement("INSERT INTO regions(mid,idx,start,end) VALUES(?,?,?,?)")) {
            insert.bindString(1, id);
            for (SpeechRegions.Span span : spans) {
                insert.bindLong(2, first++);
                insert.bindLong(3, span.start);
                insert.bindLong(4, span.end);
                if (insert.executeInsert() < 0)
                    throw new IOException("Не удалось сохранить области речи");
            }
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
    }

    private Cursor embeddingsAfter(int index) {
        return store.getReadableDatabase()
                .rawQuery(
                        "SELECT idx,vector FROM embeddings WHERE mid=? AND idx>? ORDER BY idx LIMIT"
                            + " "
                                + BATCH,
                        new String[] {id, Integer.toString(index)});
    }

    public int restore(SpeakerClusters clusters, SpeakerDiarization.Guard guard) throws Exception {
        int next = 0;
        while (true) {
            guard.check();
            int start = next;
            try (Cursor c = embeddingsAfter(next - 1)) {
                while (c.moveToNext()) {
                    if (c.getInt(0) != next)
                        throw new IOException(
                                "Нарушена последовательность голосовых фрагментов. Выберите"
                                    + " «Распознать заново».");
                    clusters.add(VoiceStore.vector(c.getBlob(1)));
                    next++;
                }
            }
            if (next - start < BATCH) return next;
        }
    }

    public void assign(SpeakerClusters clusters, SpeakerDiarization.Guard guard) throws Exception {
        int[] ids = new int[BATCH];
        SpeakerClusters.Match[] matches = new SpeakerClusters.Match[BATCH];
        int last = -1;
        while (true) {
            guard.check();
            int count = 0;
            try (Cursor c = embeddingsAfter(last)) {
                while (c.moveToNext()) {
                    ids[count] = c.getInt(0);
                    matches[count] = clusters.match(VoiceStore.vector(c.getBlob(1)));
                    count++;
                }
            }
            if (count == 0) return;
            guard.check();
            commitLabels(ids, matches, count);
            if (count < BATCH) return;
            last = ids[count - 1];
        }
    }

    private void commitLabels(int[] ids, SpeakerClusters.Match[] matches, int count)
            throws IOException {
        SQLiteDatabase db = store.getWritableDatabase();
        db.beginTransaction();
        try (SQLiteStatement update =
                db.compileStatement(
                        "UPDATE embeddings SET speaker=?,score=? WHERE mid=? AND idx=?")) {
            update.bindString(3, id);
            for (int i = 0; i < count; i++) {
                update.bindLong(1, matches[i].speaker);
                update.bindDouble(2, matches[i].similarity);
                update.bindLong(4, ids[i]);
                if (update.executeUpdateDelete() != 1)
                    throw new IOException("Не удалось сохранить голоса");
            }
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
    }
}
