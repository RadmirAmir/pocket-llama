import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;

import dev.pocketllama.voice.*;

import java.io.IOException;
import java.util.*;
import java.util.concurrent.*;

/** Real SQLCipher on ART: migration, speaker zero, overlap, restart and atomic rollback. */
public final class AndroidDiarizationRegression {
    private static int checks;

    private static void check(boolean value, String label) {
        if (!value) throw new AssertionError(label);
        checks++;
        System.out.println("OK " + label);
    }

    private static void checkJobClaims(Context context, VoiceStore store) throws Exception {
        String removed = store.create("Removed before service startup", false, 0);
        store.delete(context, removed);
        try {
            store.startJob(removed, "recording");
            throw new AssertionError("Claimed a deleted row");
        } catch (IOException expected) {
            check(!store.anyBusy(), "deleted meeting never grants a worker the audio path");
        }

        String active = store.create("Delayed cleanup", false, 0);
        store.startJob(active, "recording");
        store.launchFailed(active, "old launch");
        try {
            store.delete(context, active);
            throw new AssertionError("Removed a claimed row");
        } catch (IOException expected) {
            check(
                    "recording".equals(store.currentState(active)),
                    "late failure and delete respect an active worker");
        }
        store.state(active, "ready", "", 0);
        store.launchFailed(active, "retry");
        check(
                "interrupted".equals(store.currentState(active)),
                "failed unclaimed start remains resumable");
        store.delete(context, active);

        // Independent SQLCipher connections, as used by the UI and speech service.
        ExecutorService threads = Executors.newFixedThreadPool(2);
        try (VoiceStore other = new VoiceStore(context)) {
            other.getWritableDatabase();
            for (int i = 0; i < 6; i++) {
                String id = store.create("Simultaneous start and delete", false, 0);
                CountDownLatch start = new CountDownLatch(1);
                Future<Boolean> worker =
                        threads.submit(
                                () -> {
                                    start.await();
                                    try {
                                        other.startJob(id, "processing");
                                        return true;
                                    } catch (IOException rejected) {
                                        return false;
                                    }
                                });
                Future<Boolean> deletion =
                        threads.submit(
                                () -> {
                                    start.await();
                                    try {
                                        store.delete(context, id);
                                        return true;
                                    } catch (IOException busy) {
                                        return false;
                                    }
                                });
                start.countDown();
                boolean claimed = worker.get(15, TimeUnit.SECONDS);
                boolean deleted = deletion.get(15, TimeUnit.SECONDS);
                if (claimed == deleted || claimed != store.anyBusy())
                    throw new AssertionError("Worker claim and deletion must exclude each other");
                if (claimed) {
                    other.state(id, "ready", "", 0);
                    store.delete(context, id);
                }
            }
            check(
                    !store.anyBusy(),
                    "start and delete mutually exclusive across SQLCipher connections");
        } finally {
            threads.shutdownNow();
        }
    }

    private static void checkSummaryCommit(Context context, VoiceStore store) throws Exception {
        String id = store.create("Synthetic rerun", false, 0);
        ContentValues before = new ContentValues();
        before.put("summary", "Old text [#1]");
        before.put("summary_key", "old");
        before.put("state", "done");
        store.update(id, before);
        store.note(id, 0, 0, "legacy");
        store.startJob(id, "summarizing");
        store.prepareSummary(id, "old", false);
        check("legacy".equals(store.note(id, 0, 0)), "legacy checkpoint retained");
        store.prepareSummary(id, "new", false);
        check(
                store.note(id, 0, 0) == null && store.summaryPending(id),
                "new signature clears only old work");
        store.note(id, 0, 0, "part");
        store.state(id, "interrupted", "cancel", 0);
        VoiceQueries q = new VoiceQueries(store, "test");
        check(
                q.meeting(id, "").getBoolean("summaryPending")
                        && MeetingRows.read(store, id).getString("summary").startsWith("Old")
                        && MeetingRows.read(store, id).getString("summary_key").equals("old"),
                "cancel preserved prior text and signature");
        store.startJob(id, "summarizing");
        store.prepareSummary(id, "new", false);
        check("part".equals(store.note(id, 0, 0)), "new work survives resume");
        try {
            store.publishSummary(id, "old", "stale");
            throw new AssertionError("stale summary accepted");
        } catch (IOException expected) {
        }
        check(
                MeetingRows.read(store, id).getString("summary").startsWith("Old")
                        && store.summaryPending(id),
                "stale publication rolled back");
        store.prepareSummary(id, "new", true);
        check(
                store.note(id, 0, 0) == null
                        && MeetingRows.read(store, id).getString("summary").startsWith("Old"),
                "restart kept accepted summary");
        store.publishSummary(id, "new", "New text [#2]");
        check(
                !store.summaryPending(id)
                        && MeetingRows.read(store, id).getString("summary").equals("New text [#2]")
                        && MeetingRows.read(store, id).getString("summary_key").equals("new")
                        && MeetingRows.read(store, id).getString("state").equals("done"),
                "publish text and key together");
        store.delete(context, id);
    }

    private static void checkLibraryPages(VoiceStore store) throws Exception {
        // Real SQLCipher with the migrated schema, equal timestamps and a partial final page.
        store.getWritableDatabase().beginTransaction();
        try {
            for (int i = 0; i < 207; i++) {
                store.getWritableDatabase()
                        .execSQL(
                                "INSERT INTO meetings(id,title,title_fold,created) VALUES(?,?,?,?)",
                                new Object[] {
                                    "page-" + i, "Library probe " + i, "library probe " + i, i / 3
                                });
            }
            VoiceQueries q = new VoiceQueries(store, "test");
            org.json.JSONObject first = q.library("Library Probe", Integer.MAX_VALUE, -1);
            org.json.JSONObject next = q.library("Library Probe", 100, 200);
            check(
                    first.getInt("offset") == 0
                            && first.getBoolean("more")
                            && first.getJSONArray("items").length() == 200
                            && next.getInt("offset") == 200
                            && !next.getBoolean("more")
                            && next.getJSONArray("items").length() == 7,
                    "bounded first and last recording pages");
            for (int i = 0; i < 207; i++) {
                String id =
                        (i < 200 ? first : next)
                                .getJSONArray("items")
                                .getJSONObject(i % 200)
                                .getString("id");
                int index = 204 - (i / 3) * 3 + i % 3;
                if (!id.equals("page-" + index)) throw new AssertionError("Page tie at " + i);
            }
            check(
                    q.library("Library Probe", 100, 207).getJSONArray("items").length() == 0,
                    "stable order through ties, no duplicate or missing recordings");
        } finally {
            store.getWritableDatabase().endTransaction(); // Roll back only the synthetic rows.
        }
    }

    private static void checkProjections(Context context, VoiceStore store) throws Exception {
        String id = store.create("Резюме моста", true, 0);
        store.getWritableDatabase().beginTransaction();
        try {
            for (int i = 0; i < 103; i++) {
                String text = "Line " + i;
                store.getWritableDatabase()
                        .execSQL(
                                "INSERT INTO turns(mid,idx,start,end,speaker,text,text_fold)"
                                        + " VALUES(?,?,?,?,?,?,?)",
                                new Object[] {
                                    id,
                                    i + 1,
                                    i * 100,
                                    (i + 1) * 100,
                                    1,
                                    text,
                                    text.toLowerCase(Locale.ROOT)
                                });
            }
            store.getWritableDatabase().setTransactionSuccessful();
        } finally {
            store.getWritableDatabase().endTransaction();
        }
        store.name(id, 2, "Рада");
        store.flag(id, "asr_done", true);
        store.editTurn(id, 101, 2, "МИР 10%_!");
        ContentValues values = new ContentValues();
        values.put("source_uri", "content://test/one");
        values.put("summary_key", "internal");
        values.put("summary", "hello");
        store.update(id, values);
        VoiceQueries q = new VoiceQueries(store, "test");
        org.json.JSONObject detail = q.meeting(id, ""),
                snapshot = q.meeting(id, detail.getString("summaryTag"));
        check(
                !snapshot.has("source_uri")
                        && !snapshot.has("summary")
                        && !snapshot.has("names")
                        && detail.has("names")
                        && detail.getString("summary").equals("hello")
                        && !detail.has("summary_key")
                        && detail.getBoolean("imported"),
                "omit private import handles and compact snapshots");
        check(
                snapshot.getString("summaryTag").equals(detail.getString("summaryTag"))
                        && detail.getInt("turnCount") == 103,
                "consistent compact and full projections");
        check(
                !detail.has("title_fold")
                        && !snapshot.has("heartbeat")
                        && !detail.has("source_uri")
                        && !snapshot.getBoolean("video")
                        && !snapshot.getBoolean("hasParts")
                        && MeetingRows.checkProjections(store, id)
                        && "Резюме моста".equals(store.title(id)),
                "bounded detail and worker projections");
        values.clear();
        values.put("video_url", "https://example.org/watch?v=synthetic-private");
        values.put("summary", "world");
        store.update(id, values);
        org.json.JSONObject updated = q.meeting(id, snapshot.getString("summaryTag"));
        check(
                updated.getBoolean("summaryNeedsUpdate")
                        && updated.getBoolean("video")
                        && updated.getString("summary").equals("world")
                        && !updated.has("video_url")
                        && !updated.toString().contains("synthetic-private")
                        && !updated.getString("summaryTag").equals(snapshot.getString("summaryTag"))
                        && MeetingRows.checkProjections(store, id),
                "source URL stays native and a same-length summary replacement invalidates the"
                        + " view");
        store.startJob(id, "summarizing");
        String clips =
                TranscriptHighlights.select(
                        new VoiceSummarySource(store, id), true, false, () -> {});
        check(
                clips.contains("[#") && clips.contains("## Кратко"),
                "two-pass selection on encrypted rows");
        String sig = TranscriptHighlights.signature(true, false);
        store.prepareSummary(id, "old-generation", true);
        store.note(id, 0, 0, "keep on failure");
        try {
            store.publishHighlights(id, sig, "");
            throw new AssertionError("accepted an empty extract");
        } catch (IOException expected) {
            check(
                    store.summaryPending(id)
                            && "keep on failure".equals(store.note(id, 0, 0))
                            && "world".equals(q.meeting(id, "").getString("summary")),
                    "failed extract preserves checkpoints and display");
        }
        store.publishHighlights(id, sig, clips);
        org.json.JSONObject quotes = q.meeting(id, "");
        check(
                quotes.getBoolean("highlights")
                        && !quotes.getBoolean("summaryNeedsUpdate")
                        && !quotes.getBoolean("summaryCheckpoint")
                        && clips.equals(quotes.getString("summary"))
                        && !store.summaryPending(id),
                "extract published without stale video refresh prompt");
        values.clear();
        values.put("summary_key", "");
        values.put("video_url", "");
        values.put("summary", "hello");
        store.update(id, values);
        check(
                q.turns(id, "", 0).getJSONArray("turns").length() == 100
                        && q.turns(id, "", 100).getJSONArray("turns").length() == 3,
                "bounded transcript page");
        check(
                q.turns(id, "мир 10%_", 0).getInt("total") == 1
                        && q.turns(id, "_", 0).getInt("total") == 1,
                "search uses edited text and literal wildcard characters");
        check(
                q.library("мир 10%_", 50, 0)
                                        .getJSONArray("items")
                                        .getJSONObject(0)
                                        .getInt("speakers")
                                == 2
                        && q.library("РЕЗЮМЕ", 50, 0).getJSONArray("items").length() == 1,
                "folded title and turn lookup");
        check(
                q.sourceTurns(id, 10000).getInt("offset") == 100
                        && q.citation(id, 101)
                                .getJSONArray("turns")
                                .getJSONObject(0)
                                .getString("name")
                                .equals("Рада"),
                "source at contiguous page boundary and corrected speaker");
        store.getWritableDatabase().beginTransaction();
        try {
            // Put the same timestamp on both sides of the page boundary.
            store.getWritableDatabase()
                    .execSQL(
                            "UPDATE turns SET start=9900 WHERE mid=? AND idx=101",
                            new String[] {id});
            check(
                    q.citation(id, 100).getInt("offset") == 0
                            && q.citation(id, 101).getInt("offset") == 100,
                    "an overlapping citation lands on the exact page");
            store.getWritableDatabase()
                    .execSQL("DELETE FROM turns WHERE mid=? AND idx=2", new String[] {id});
            check(
                    q.citation(id, 101).getInt("offset") == 0
                            && q.citation(id, 102).getInt("offset") == 100,
                    "citation page respects non-contiguous turn IDs");
            boolean missing = false;
            try {
                q.citation(id, 2);
            } catch (java.io.IOException absent) {
                missing = true;
            }
            check(missing, "a missing citation cannot silently select another speaker");
        } finally {
            store.getWritableDatabase().endTransaction();
        }
        store.name(id, 1, "Guest: [#88]\nQuote");
        store.editTurn(id, 1, 1, "Example [#77]\n[#99] with 12:45 inside.");
        VoiceSummarySource source = new VoiceSummarySource(store, id);
        try (SummarySource.Reader input = source.turns()) {
            String line = input.next();
            check(
                    line.startsWith("[#1] ")
                            && line.indexOf("[#", 1) < 0
                            && line.indexOf('\n') == line.length() - 1
                            && line.contains("12:45"),
                    "only a real turn header supplies an ID to summary prompts");
            check(
                    source.containsTurn(1) && source.containsTurn(103) && !source.containsTurn(104),
                    "streamed and unstaged turn checks");
        }
        store.delete(context, id);
    }

    private static void checkWorkBatches(Context context, VoiceStore store) throws Exception {
        String id = store.create("Batch checkpoints", true, 2);
        RecognitionCheckpoints checkpoints = new RecognitionCheckpoints(store, id);
        SpeechRegions detector = checkpoints.beginRegions(137L * 32 * 512);
        for (int i = 0; i < 137; i++) {
            for (int j = 0; j < 32; j++) detector.accept(j < 8 ? .75f : 0f, 512);
        }
        detector.finish();
        try (Cursor regions = store.regions(id)) {
            check(regions.getCount() == 137, "two full region batches and one tail");
            check(
                    regions.moveToLast()
                            && regions.getInt(0) == 136
                            && regions.getLong(1) == 136L * 32 * 512 - 3840
                            && regions.getLong(2) == 136L * 32 * 512 + 4096 + 3840,
                    "region offsets stay absolute between batches");
        }
        for (int i = 0; i < 137; i++)
            store.embedding(
                    id,
                    i,
                    i * 100,
                    (i + 1) * 100,
                    i % 2 == 0 ? new float[] {1, 0} : new float[] {0, 1});
        SpeakerClusters clusters = new SpeakerClusters(2);
        check(
                checkpoints.restore(clusters, () -> {}) == 137 && clusters.size() == 2,
                "centroids restored with a short last batch");
        int[] calls = {0};
        boolean cancelled = false;
        try {
            checkpoints.assign(
                    clusters,
                    () -> {
                        if (++calls[0] == 3) throw new InterruptedException();
                    });
        } catch (InterruptedException expected) {
            cancelled = true;
        }
        try (Cursor c =
                store.getReadableDatabase()
                        .rawQuery(
                                "SELECT COUNT(*) FROM embeddings WHERE mid=? AND speaker>0",
                                new String[] {id})) {
            check(
                    cancelled && c.moveToFirst() && c.getInt(0) == 64,
                    "cancellation boundary preserves one committed batch");
        }
        checkpoints.assign(clusters, () -> {});
        int matches = 0;
        try (Cursor c =
                store.getReadableDatabase()
                        .rawQuery(
                                "SELECT idx,speaker,score FROM embeddings WHERE mid=? ORDER BY idx",
                                new String[] {id})) {
            while (c.moveToNext()) {
                if (c.getInt(0) == matches
                        && c.getInt(1) == 1 + matches % 2
                        && c.getDouble(2) == 1.0) matches++;
            }
        }
        check(matches == 137, "all labels and scores survive a fresh assignment");
        store.part(
                id,
                0,
                Collections.singletonList(new SpeechRecognizer.Word("first", 0, 100)),
                false,
                0,
                1000);
        store.rebuildTurns(id);
        store.part(
                id,
                1,
                Collections.singletonList(new SpeechRecognizer.Word("second", 3100, 3300)),
                false,
                3000,
                4000);
        store.getWritableDatabase()
                .execSQL(
                        "CREATE TRIGGER qa_interrupt_finish BEFORE UPDATE OF asr_done ON meetings"
                                + " WHEN NEW.asr_done=1 BEGIN SELECT RAISE(ABORT, 'simulated"
                                + " interruption'); END");
        boolean failed = false;
        try {
            store.finishRecognition(id);
        } catch (RuntimeException expected) {
            failed = true;
        } finally {
            store.getWritableDatabase().execSQL("DROP TRIGGER qa_interrupt_finish");
        }
        try (Cursor turns = store.turns(id)) {
            check(
                    failed
                            && turns.getCount() == 1
                            && turns.moveToFirst()
                            && "first".equals(turns.getString(4))
                            && MeetingRows.read(store, id).getInt("asr_done") == 0,
                    "failure after turn rebuild rolls back to earlier checkpoint");
        }
        store.finishRecognition(id);
        try (Cursor turns = store.turns(id)) {
            check(
                    turns.getCount() == 2
                            && MeetingRows.read(store, id).getInt("asr_done") == 1
                            && "done".equals(MeetingRows.read(store, id).getString("state")),
                    "retry commits turns and job state together");
        }
        store.delete(context, id);
    }

    public static void run(Context context) throws Exception {
        try (VoiceStore store = new VoiceStore(context)) {
            checkJobClaims(context, store);
            check(MeetingRows.checkTiny(context, store),
                    "TinyASR language, resume, joined characters and explicit restart");
            checkLibraryPages(store);
            checkProjections(context, store);
            checkSummaryCommit(context, store);
            checkWorkBatches(context, store);
            String id = store.create("Speaker regression", true, 0);
            check(
                    MeetingRows.read(store, id)
                            .getString("diarization_engine")
                            .equals(SpeakerDiarization.NEMOTRON),
                    "new jobs select Nemotron");
            check(store.speakerAt(id, 100) == 0, "uncovered word is unknown");
            store.speakerSegments(
                    id, SpeakerDiarization.segments(new double[] {0, 1, 0, .5, 2, 7}, 32000));
            check(
                    MeetingRows.read(store, id).getInt("speakers_done") == 1,
                    "speaker map and checkpoint committed together");
            check(store.speakerAt(id, 100) == 1, "first native channel becomes speaker one");
            check(
                    store.speakerAt(id, 750) == 8,
                    "overlap uses most recent onset deterministically");
            check(store.speakerAt(id, 2000) == 0, "segment end is exclusive");
            store.part(
                    id,
                    0,
                    Arrays.asList(
                            new SpeechRecognizer.Word("one", 0, 400),
                            new SpeechRecognizer.Word("eight", 1000, 1600)),
                    true,
                    0,
                    2000);
            store.rebuildTurns(id);
            try (Cursor c = store.turns(id)) {
                check(
                        c.moveToFirst() && c.getInt(3) == 1,
                        "first channel survives word and turn persistence");
                check(
                        c.moveToNext() && c.getInt(3) == 8,
                        "eighth channel survives word and turn persistence");
            }
            boolean failed = false;
            try {
                store.speakerSegments(
                        id, Arrays.asList(new SpeakerDiarization.Segment(0, 100, 2), null));
            } catch (NullPointerException expected) {
                failed = true;
            }
            check(
                    failed && store.speakerAt(id, 100) == 1,
                    "failed segment replacement rolls back to complete old map");
            store.name(id, 1, "Один");
            check(
                    store.speakers(id).get(1).equals("Один")
                            && store.speakers(id).json().length() == 13,
                    "single-query speaker name projection");
            store.note(id, 1, 0, "keep");
            failed = false;
            try {
                store.prepareRecognition(id, false, 0, null, false, "en");
            } catch (IOException expected) {
                failed = true;
            }
            check(
                    failed && store.partDone(id, 0) && "keep".equals(store.note(id, 1, 0)),
                    "changing diarization without restart preserves saved words and notes");
            store.prepareRecognition(id, true, 0, null, false, "en");
            check(
                    MeetingRows.read(store, id).getString("asr_language").equals("ru")
                            && store.partDone(id, 0),
                    "resume keeps original job locale");
            store.flag(id, "asr_done", true);
            store.editTurn(id, 1, 2, "Corrected");
            failed = false;
            try {
                store.prepareRecognition(id, true, 0, null, false, "ru");
            } catch (IOException expected) {
                failed = true;
            }
            try (Cursor turns = store.turns(id)) {
                check(
                        failed && turns.moveToFirst() && turns.getString(4).equals("Corrected"),
                        "stale start cannot overwrite finished edits");
            }
            store.prepareRecognition(id, true, 0, null, true, "en");
            check(
                    MeetingRows.read(store, id).getString("asr_language").equals("en")
                            && !store.speakers(id).get(1).equals("Один"),
                    "confirmed restart clears speaker edits and assigns current locale");
            check(
                    !store.partDone(id, 0)
                            && store.speakerAt(id, 100) == 0
                            && MeetingRows.read(store, id).getInt("speakers_done") == 0,
                    "restart clears both word and speaker checkpoints");
            store.prepareRecognition(id, true, 2, SpeakerDiarization.LEGACY, false, "en");
            check(
                    MeetingRows.read(store, id).getString("diarization_engine").equals("cam++"),
                    "explicit CAM++ comparison supported");
            store.embedding(id, 0, 0, 1000, new float[] {1});
            ContentValues v = new ContentValues();
            v.put("speaker", 2);
            v.put("score", 1);
            store.getWritableDatabase().update("embeddings", v, "mid=?", new String[] {id});
            check(store.speakerAt(id, 500) == 2, "CAM++ retains original weighted voting");
            store.part(id, 0, Collections.emptyList(), true, 0, 1000);
            failed = false;
            try {
                store.prepareRecognition(id, true, 3, SpeakerDiarization.LEGACY, false, "en");
            } catch (IOException expected) {
                failed = true;
            }
            check(
                    failed && store.hasParts(id) && store.speakerAt(id, 500) == 2,
                    "silent part protects the saved map");
            store.prepareRecognition(id, true, 0, SpeakerDiarization.NEMOTRON, true, "en");
            check(store.speakerAt(id, 500) == 0, "switching engine clears incompatible embeddings");
            failed = false;
            try {
                store.prepareRecognition(id, true, 2, SpeakerDiarization.NEMOTRON, true, "en");
            } catch (IOException expected) {
                failed = true;
            }
            check(failed, "Nemotron never pretends to enforce a fixed speaker count");
            store.speakerSegments(id, Collections.emptyList());
            check(
                    MeetingRows.read(store, id).getInt("speakers_done") == 1
                            && store.speakerAt(id, 100) == 0,
                    "silence persists as completed empty map");
            store.delete(context, id);
            try (Cursor c =
                    store.getReadableDatabase()
                            .rawQuery(
                                    "SELECT count(*) FROM speaker_segments WHERE mid=?",
                                    new String[] {id})) {
                c.moveToFirst();
                check(c.getInt(0) == 0, "recording deletion cascades speaker map");
            }
        }
        try (LegacyVoiceStore4 legacy = new LegacyVoiceStore4(context)) {
            check(
                    legacy.getWritableDatabase().getVersion() == 4,
                    "accepted 0.13.4 helper reopens candidate database");
            String old = legacy.create("Rollback legacy job", true, 0);
            check(
                    legacy.get(old).getString("diarization_engine").equals("cam++"),
                    "jobs made by old app keep legacy engine on return");
            legacy.delete(context, old);
        }
        System.out.println("PASS: " + checks + " encrypted Android speaker checks");
    }
}
