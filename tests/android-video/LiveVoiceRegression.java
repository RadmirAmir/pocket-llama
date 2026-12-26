package dev.pocketllama.voice;

import android.content.Context;
import android.database.Cursor;

import java.io.IOException;
import java.util.List;

/** Two independent SQLCipher connections model the recorder and its bound speech worker. */
public final class LiveVoiceRegression {
    private static void check(boolean ok) {
        if (!ok) throw new AssertionError("Live recording transaction");
    }

    public static void run(Context context) throws Exception {
        try (VoiceStore recorder = new VoiceStore(context);
                VoiceStore speech = new VoiceStore(context)) {
            List<SpeechRecognizer.Word> words =
                    List.of(
                            new SpeechRecognizer.Word("One", 80, 320),
                            new SpeechRecognizer.Word("Two", 800, 1200));
            List<Integer> ids = List.of(1, 2);
            String failed = recorder.create("Interrupted live stream", true, 0);
            recorder.startJob(failed, "recording");
            recorder.samples(failed, 32000);
            speech.stageLiveWords(failed, 0, words, ids);
            try (Cursor turns = recorder.turns(failed)) {
                check(!turns.moveToFirst());
            }
            recorder.finishRecording(failed, false, "ready");
            check(!recorder.hasParts(failed) && !recorder.transcribed(failed));
            String next = recorder.create("Next stream", true, 0);
            recorder.startJob(next, "recording");
            try {
                speech.stageLiveWords(failed, 2, words, ids);
                throw new AssertionError("Late write accepted");
            } catch (IOException expected) {
            }
            recorder.samples(next, 32000);
            recorder.state(next, "paused", "paused", 0);
            speech.stageLiveWords(next, 0, words, ids);
            recorder.finishRecording(next, true, "ready");
            check(recorder.transcribed(next) && recorder.speakerAt(next, 850) == 2);
            try (Cursor turns = recorder.turns(next)) {
                check(turns.moveToFirst() && turns.getString(4).equals("One"));
                check(turns.moveToNext() && turns.getString(4).equals("Two"));
                check(!turns.moveToNext());
            }
            recorder.prepareRecognition(next, true, 0, null, true, "ru");
            check(
                    SpeakerDiarization.NEMOTRON.equals(
                            recorder.recognitionJob(next).getString("diarization_engine")));
            check(!recorder.transcribed(next));
            recorder.delete(context, next);
            recorder.delete(context, failed);
            String unknown = recorder.create("No confident speaker", true, 0);
            recorder.startJob(unknown, "recording");
            recorder.samples(unknown, 32000);
            speech.stageLiveWords(unknown, 0, words, List.of(0, 0));
            recorder.finishRecording(unknown, true, "ready");
            check(recorder.transcribed(unknown) && recorder.speakerAt(unknown, 850) == 0);
            check(recorder.recognitionJob(unknown).getInt("speakers_done") == 0);
            recorder.prepareRecognition(unknown, true, 0, null, true, "ru");
            check(SpeakerDiarization.NEMOTRON.equals(
                    recorder.recognitionJob(unknown).getString("diarization_engine")));
            recorder.delete(context, unknown);
        }
    }
}
