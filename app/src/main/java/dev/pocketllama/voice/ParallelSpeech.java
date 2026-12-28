package dev.pocketllama.voice;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.BooleanSupplier;

/**
 * Only the speaker model runs on the second thread. VAD, ASR, progress and all database writes
 * stay on the caller. A part cannot become durable until the full speaker map is durable. This
 * preserves the serial pipeline's recovery order, including a crash halfway through a flush.
 */
public final class ParallelSpeech implements Transcription.Checkpoints {
    private static final int MAX_WORDS = 16384, MAX_PARTS = 2048;

    public interface SegmentSink {
        void save(List<SpeakerDiarization.Segment> segments) throws Exception;
    }

    public interface Recognition {
        void run(ParallelSpeech delayed) throws Exception;
    }

    private final FutureTask<List<SpeakerDiarization.Segment>> speakers;
    private final SegmentSink sink;
    private final Transcription.Checkpoints store;
    private final SpeakerDiarization.Guard guard;
    private final BooleanSupplier constrained;
    private final ArrayDeque<Part> pending = new ArrayDeque<>();
    private int queuedWords;
    private boolean saved;

    private ParallelSpeech(
            Callable<List<SpeakerDiarization.Segment>> diarizer,
            SegmentSink sink,
            Transcription.Checkpoints store,
            SpeakerDiarization.Guard guard,
            BooleanSupplier constrained) {
        speakers = new FutureTask<>(diarizer);
        this.sink = sink;
        this.store = store;
        this.guard = guard;
        this.constrained = constrained;
    }

    public static void run(
            Callable<List<SpeakerDiarization.Segment>> diarizer,
            SegmentSink sink,
            Recognition recognition,
            Transcription.Checkpoints store,
            SpeakerDiarization.Guard guard)
            throws Exception {
        run(diarizer, sink, recognition, store, guard, () -> false);
    }

    static void run(
            Callable<List<SpeakerDiarization.Segment>> diarizer,
            SegmentSink sink,
            Recognition recognition,
            Transcription.Checkpoints store,
            SpeakerDiarization.Guard guard,
            BooleanSupplier constrained)
            throws Exception {
        guard.check();
        ParallelSpeech job = new ParallelSpeech(diarizer, sink, store, guard, constrained);
        Thread worker = new Thread(job.speakers, "speech-speakers");
        worker.start();
        try {
            recognition.run(job);
            job.flush();
        } finally {
            // A cancelled Future may report completion before a native push has returned.
            // Do not release the model lease or close audio until its owner has really exited.
            job.speakers.cancel(true);
            boolean interrupted = false;
            while (worker.isAlive()) {
                try {
                    worker.join();
                } catch (InterruptedException e) {
                    interrupted = true;
                }
            }
            if (interrupted) Thread.currentThread().interrupt();
        }
    }

    /** Called before loading ASR as well as between its parts. */
    void yieldIfNeeded() throws Exception {
        if (!saved && (speakers.isDone() || constrained.getAsBoolean())) flush();
    }

    @Override
    public boolean contains(int part) throws Exception {
        yieldIfNeeded();
        return store.contains(part);
    }

    @Override
    public void commit(int part, List<SpeechRecognizer.Word> words, long start, long end)
            throws Exception {
        if (!saved
                && (speakers.isDone()
                        || constrained.getAsBoolean()
                        || words.size() > MAX_WORDS - queuedWords
                        || pending.size() >= MAX_PARTS)) flush();
        if (saved) {
            guard.check();
            store.commit(part, words, start, end);
        } else {
            pending.addLast(new Part(part, words, start, end));
            queuedWords += words.size();
        }
    }

    private void flush() throws Exception {
        if (saved) return;
        List<SpeakerDiarization.Segment> segments;
        while (true) {
            guard.check();
            try {
                segments = speakers.get(250, TimeUnit.MILLISECONDS);
                break;
            } catch (TimeoutException waiting) {
                // ASR finished first. Keep checking cancellation and reporting speaker progress.
            } catch (ExecutionException failure) {
                Throwable cause = failure.getCause();
                if (cause instanceof Exception) throw (Exception) cause;
                if (cause instanceof Error) throw (Error) cause;
                throw failure;
            }
        }
        guard.check();
        sink.save(segments);
        saved = true;
        while (!pending.isEmpty()) {
            guard.check();
            Part p = pending.removeFirst();
            store.commit(p.index, p.words, p.start, p.end);
        }
    }

    private static final class Part {
        final int index;
        final List<SpeechRecognizer.Word> words;
        final long start, end;

        Part(int index, List<SpeechRecognizer.Word> words, long start, long end) {
            this.index = index;
            // Word is immutable, but the caller may reuse the list after commit returns.
            this.words = new ArrayList<>(words);
            this.start = start;
            this.end = end;
        }
    }
}
