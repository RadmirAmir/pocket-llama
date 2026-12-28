package dev.pocketllama.voice;

import java.io.IOException;
import java.util.*;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/** Deterministic ordering and recovery tests for the same coordinator used by SpeechService. */
public final class ParallelSpeechTests {
    private static final List<SpeakerDiarization.Segment> MAP = List.of(
            new SpeakerDiarization.Segment(0, 12030, 1),
            new SpeakerDiarization.Segment(12000, 24000, 2));
    private static final List<SpeechRecognizer.Word> WORDS = List.of(
            new SpeechRecognizer.Word("первый", 11800, 12000),
            new SpeechRecognizer.Word("второй", 11980, 12020));
    private static int checks;

    private static void check(boolean value, String message) {
        if (!value) throw new AssertionError(message);
        checks++;
    }

    private static void await(CountDownLatch latch) throws InterruptedException {
        if (!latch.await(5, TimeUnit.SECONDS)) throw new AssertionError("worker stalled");
    }

    private static final class Store implements Transcription.Checkpoints {
        final Thread owner = Thread.currentThread();
        final List<String> events = new ArrayList<>();
        final Set<Integer> done = new HashSet<>();
        boolean saved;

        void save(List<SpeakerDiarization.Segment> map) {
            check(Thread.currentThread() == owner, "only owner saves speaker map");
            check(!saved && map.equals(MAP), "exact speaker map, once");
            saved = true;
        }

        @Override
        public boolean contains(int part) {
            return done.contains(part);
        }

        @Override
        public void commit(int part, List<SpeechRecognizer.Word> words, long start, long end) {
            if (!saved || Thread.currentThread() != owner || !done.add(part))
                throw new AssertionError("unsafe part commit");
            for (SpeechRecognizer.Word w : words) {
                long mid = (w.startMs + w.endMs) / 2;
                if (mid < start || mid >= end) continue;
                WordSpeakers labels = new WordSpeakers(new long[] {mid}, true);
                for (SpeakerDiarization.Segment s : MAP) labels.add(s.startMs, s.endMs, s.speaker, 1);
                events.add(part + "/" + labels.at(0) + "/" + w.text + "/" + w.startMs + "/" + w.endMs);
            }
        }
    }

    private static void asrFirst() throws Exception {
        Store db = new Store();
        CountDownLatch decoding = new CountDownLatch(1), release = new CountDownLatch(1);
        ParallelSpeech.run(
                () -> {
                    decoding.countDown();
                    await(release);
                    return MAP;
                },
                db::save,
                parts -> {
                    await(decoding);
                    List<SpeechRecognizer.Word> borrowed = new ArrayList<>(WORDS);
                    parts.commit(0, borrowed, 0, 12000);
                    parts.commit(1, borrowed, 12000, 24000);
                    borrowed.clear();
                    check(db.done.isEmpty(), "no unlabelled parts before speaker map");
                    release.countDown();
                },
                db,
                () -> {});
        check(db.events.equals(List.of("0/1/первый/11800/12000", "1/2/второй/11980/12020")),
                "overlapping speakers, original timestamps and half-open checkpoint boundaries");
    }

    private static void speakersFirst() throws Exception {
        Store db = new Store();
        db.done.add(0);
        ParallelSpeech.run(
                () -> MAP,
                db::save,
                parts -> {
                    parts.yieldIfNeeded();
                    check(db.saved && parts.contains(0), "resume existing checkpoint");
                    parts.commit(1, WORDS, 12000, 24000);
                    check(db.contains(1), "later commits are immediate");
                },
                db,
                () -> {},
                () -> true);
        check(db.events.equals(List.of("1/2/второй/11980/12020")), "no duplicate after resume");
    }

    private static void bounded(boolean empty) throws Exception {
        Store db = new Store();
        CountDownLatch release = new CountDownLatch(1);
        AtomicBoolean full = new AtomicBoolean();
        ParallelSpeech.run(
                () -> {
                    await(release);
                    return MAP;
                },
                db::save,
                parts -> {
                    int count = empty ? 2048 : 1;
                    List<SpeechRecognizer.Word> batch = empty
                            ? List.of() : Collections.nCopies(16384, WORDS.get(0));
                    for (int i = 0; i < count; i++) parts.commit(i, batch, 0, 10);
                    check(db.done.isEmpty(), "under budget, ASR advances independently");
                    full.set(true);
                    parts.commit(count, WORDS, 0, 12000);
                    check(db.done.size() == count + 1, "full queue waits and flushes in order");
                },
                db,
                () -> {
                    if (full.get()) release.countDown();
                });
    }

    private static void failureBeforeMap() throws Exception {
        Store db = new Store();
        CountDownLatch ready = new CountDownLatch(1);
        IOException failure = new IOException("speaker failure");
        try {
            ParallelSpeech.run(
                    () -> {
                        await(ready);
                        throw failure;
                    },
                    db::save,
                    parts -> {
                        parts.commit(0, WORDS, 0, 12000);
                        ready.countDown();
                    },
                    db,
                    () -> {});
            throw new AssertionError("lost worker error");
        } catch (IOException e) {
            check(e == failure && !db.saved && db.done.isEmpty(), "no durable provisional words");
        }
    }

    private static void cancellation(boolean duringWait) throws Exception {
        Store db = new Store();
        CountDownLatch entered = new CountDownLatch(1);
        AtomicBoolean closed = new AtomicBoolean(), waiting = new AtomicBoolean();
        try {
            ParallelSpeech.run(
                    () -> {
                        entered.countDown();
                        try {
                            await(new CountDownLatch(1));
                            return MAP;
                        } finally {
                            closed.set(true);
                        }
                    },
                    db::save,
                    parts -> {
                        await(entered);
                        if (!duringWait) throw new InterruptedException("ASR stopped");
                        parts.commit(0, WORDS, 0, 12000);
                        waiting.set(true);
                    },
                    db,
                    () -> {
                        if (waiting.get()) throw new InterruptedException("cancelled");
                    });
            throw new AssertionError("lost cancellation");
        } catch (InterruptedException e) {
            check(closed.get() && !db.saved && db.done.isEmpty(), "worker closed before return");
        }
    }

    private static void cancelDuringFlush() throws Exception {
        Store db = new Store();
        CountDownLatch release = new CountDownLatch(1);
        try {
            ParallelSpeech.run(
                    () -> {
                        await(release);
                        return MAP;
                    },
                    db::save,
                    parts -> {
                        parts.commit(0, WORDS, 0, 12000);
                        parts.commit(1, WORDS, 12000, 24000);
                        release.countDown();
                    },
                    db,
                    () -> {
                        if (db.contains(0)) throw new InterruptedException("cancelled");
                    });
            throw new AssertionError("flush ignored cancellation");
        } catch (InterruptedException e) {
            check(db.saved && db.done.equals(Set.of(0)), "only completed parts remain durable");
        }
        // On resume SpeechService bypasses diarization once speakers_done is durable.
        if (!db.contains(1)) db.commit(1, WORDS, 12000, 24000);
        check(db.events.size() == 2 && db.events.get(1).startsWith("1/2/"), "resume after flush");
    }

    private static void interruptWhileWaiting() throws Exception {
        Store db = new Store();
        CountDownLatch waiting = new CountDownLatch(1);
        AtomicBoolean closed = new AtomicBoolean();
        try {
            ParallelSpeech.run(
                    () -> {
                        try {
                            await(waiting);
                            db.owner.interrupt();
                            await(new CountDownLatch(1));
                            return MAP;
                        } finally {
                            closed.set(true);
                        }
                    },
                    db::save,
                    parts -> {
                        parts.commit(0, WORDS, 0, 12000);
                        waiting.countDown();
                    },
                    db,
                    () -> {});
            throw new AssertionError("lost service thread interrupt");
        } catch (InterruptedException e) {
            check(closed.get() && !db.saved && db.done.isEmpty(), "interrupt joins worker");
        }
    }

    private static void pressureDuringAsr() throws Exception {
        Store db = new Store();
        CountDownLatch release = new CountDownLatch(1);
        AtomicBoolean limited = new AtomicBoolean();
        ParallelSpeech.run(
                () -> {
                    await(release);
                    return MAP;
                },
                db::save,
                parts -> {
                    parts.commit(0, WORDS, 0, 12000);
                    check(!db.saved, "overlap started");
                    limited.set(true);
                    check(!parts.contains(1) && db.contains(0), "yield before next model call");
                    parts.commit(1, WORDS, 12000, 24000);
                    check(db.contains(1), "continue serially after pressure");
                },
                db,
                () -> {
                    if (limited.get()) release.countDown();
                },
                limited::get);
    }

    public static void main(String[] args) throws Exception {
        asrFirst();
        speakersFirst();
        bounded(false);
        bounded(true);
        failureBeforeMap();
        cancellation(false);
        cancellation(true);
        cancelDuringFlush();
        pressureDuringAsr();
        for (int i = 0; i < 32; i++) interruptWhileWaiting();
        System.out.println("Parallel speech checks: " + checks);
    }
}
