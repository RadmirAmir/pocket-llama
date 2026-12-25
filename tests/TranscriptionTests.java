import dev.pocketllama.voice.SpeechRecognizer;
import dev.pocketllama.voice.Transcription;

import java.io.IOException;
import java.util.*;

/** Real orchestration with fake I/O: no Android, ONNX, JNI or model download. */
public final class TranscriptionTests {
    private static int checks;

    private static void check(boolean value, String message) {
        if (!value) throw new AssertionError(message);
        checks++;
    }

    private static final class Fixture implements SpeechRecognizer, Transcription.Checkpoints {
        final Set<Integer> done = new HashSet<>();
        final List<String> reads = new ArrayList<>(), commits = new ArrayList<>();
        final List<Long> offsets = new ArrayList<>(), progress = new ArrayList<>();
        final List<Word> words = Collections.singletonList(new Word("речь", 17, 99));
        boolean stopped, stopInModel, failRead, failCommit, empty;
        int failCall = -1, calls, closes, failPart = -1;
        boolean truncated;
        float[] window;
        final Set<float[]> buffers = new HashSet<>();

        Transcription session() {
            return session(416000);
        }

        Transcription session(long length) {
            return new Transcription(
                    length,
                    (start, buffer, count) -> {
                        window = buffer;
                        buffers.add(window);
                        check(count <= 255360 && count > 0, "bounded decode");
                        check(window[0] == 0 && window[window.length - 1] == 0, "fresh input");
                        Arrays.fill(window, 0, count, .5f);
                        if (failRead) throw new IOException("read failed");
                        reads.add(start + ":" + count);
                        return truncated ? count - 1 : count;
                    },
                    this,
                    this,
                    () -> {
                        if (stopped) throw new InterruptedException("stopped");
                    },
                    (end, total) -> {
                        check(total == length, "progress uses recording length");
                        progress.add(end);
                    });
        }

        @Override
        public List<Word> recognize(float[] pcm, long offset) throws IOException {
            offsets.add(offset);
            if (++calls == failCall) throw new IOException("model failed");
            if (stopInModel) stopped = true;
            return empty ? Collections.emptyList() : words;
        }

        @Override
        public boolean contains(int part) {
            return done.contains(part);
        }

        @Override
        public void commit(int part, List<Word> result, long start, long end) throws IOException {
            if (failCommit || part == failPart) throw new IOException("disk full");
            check(
                    empty ? result.isEmpty() : result == words,
                    "word contents/times pass unchanged to store");
            check(done.add(part), "completed part cannot be committed twice");
            commits.add(part + ":" + start + ":" + end);
        }

        @Override
        public void cancel() {
            stopped = true;
        }

        @Override
        public void close() {
            closes++;
        }
    }

    private interface Operation {
        void run() throws Exception;
    }

    private static void fails(Class<? extends Exception> expected, Operation operation)
            throws Exception {
        try {
            operation.run();
            throw new AssertionError("Expected " + expected.getSimpleName());
        } catch (Exception error) {
            check(expected.isInstance(error), "original failure propagates: " + error);
        }
    }

    private static void regions(Transcription session) throws Exception {
        session.accept(0, 400000);
        session.accept(410000, 416000);
        session.finish();
    }

    private static void wiped(Fixture example) {
        for (float[] buffer : example.buffers)
            for (float value : buffer)
                if (value != 0) throw new AssertionError("decrypted PCM retained");
        check(!example.buffers.isEmpty(), "wiped a real input buffer");
    }

    private static void testThresholds() throws Exception {
        for (int samples :
                new int[] {
                    191999, 192000, 192001, 239999, 240000, 240001, 383999, 384000, 384001
                }) {
            Fixture f = new Fixture();
            Transcription t = f.session();
            t.accept(8000, 8000 + samples);
            t.finish();
            int parts = (samples + 191999) / 192000;
            int tail = samples % 192000;
            boolean shared = parts > 1 && tail > 0 && tail <= 48000;
            check(f.calls == parts - (shared ? 1 : 0), "tail threshold");
            check(
                    f.done.size() == parts && f.progress.get(parts - 1) == 8000 + samples,
                    "unchanged part count and final progress");
            wiped(f);
        }
    }

    private static void testLongestWindow() throws Exception {
        Fixture example = new Fixture();
        Transcription session = example.session(960000);
        // A 39 s region starts 1 s into a 60 s recording. The last decode
        // owns a 12 s core and 3 s tail with both kinds of context available.
        session.accept(16000, 640000);
        session.finish();
        check(
                example.reads.equals(
                        Arrays.asList("10880:207360", "197760:212480", "389760:255360")),
                "the longest shared window fits the one allocated buffer");
        check(
                example.commits.equals(
                        Arrays.asList(
                                "0:680:13000", "1:13000:25000", "2:25000:37000", "3:37000:40320")),
                "internal context belongs only to its core and outer edges include 320 ms");
        check(
                example.calls == 3 && example.buffers.size() == 1,
                "no second read for the tail of a long region");
        wiped(example);
    }

    public static void main(String[] args) throws Exception {
        Fixture normal = new Fixture();
        regions(normal.session());
        check(
                normal.reads.equals(Arrays.asList("0:202240", "181760:223360", "404880:11120")),
                "12 s cores, a shared one-second tail and bounded context at EOF");
        check(
                normal.offsets.equals(Arrays.asList(0L, 11360L, 25305L)),
                "absolute PCM offsets in milliseconds");
        check(
                normal.commits.equals(
                        Arrays.asList(
                                "0:0:12000", "1:12000:24000", "2:24000:25312", "3:25312:26000")),
                "stable core IDs and non-overlapping ownership at the midpoint of a short pause");
        check(
                normal.progress.equals(Arrays.asList(192000L, 384000L, 400000L, 416000L)),
                "progress follows committed cores");
        check(normal.closes == 0, "caller retains recognizer ownership");
        check(
                normal.buffers.size() == 1 && normal.calls == 3,
                "one PCM allocation and no tiny tail inference");
        wiped(normal);

        Fixture resumed = new Fixture();
        resumed.done.addAll(Arrays.asList(0, 2));
        regions(resumed.session());
        check(
                resumed.reads.equals(Arrays.asList("181760:223360", "404880:11120")),
                "completed groups read no PCM and run no inference");
        check(
                resumed.commits.equals(Arrays.asList("1:12000:24000", "3:25312:26000")),
                "skipping checkpoints does not renumber later parts");
        check(
                resumed.progress.equals(normal.progress),
                "resumed progress includes completed parts");

        Fixture joined = new Fixture();
        joined.failPart = 2;
        fails(IOException.class, () -> regions(joined.session()));
        check(joined.done.equals(Set.of(0, 1)), "partial shared-window commit is durable");
        joined.failPart = -1;
        regions(joined.session());
        check(
                joined.reads.equals(
                        Arrays.asList(
                                "0:202240", "181760:223360", "181760:223360", "404880:11120")),
                "tail retry decodes the original shared window without duplicating the earlier"
                        + " commit");
        check(joined.commits.equals(normal.commits), "checkpoint and progress boundaries on retry");
        Fixture complete = new Fixture();
        complete.done.addAll(normal.done);
        regions(complete.session());
        check(
                complete.window == null
                        && complete.calls == 0
                        && complete.progress.equals(normal.progress),
                "no window allocation or model runs for completed checkpoints");
        Fixture failed = new Fixture();
        failed.failCall = 2;
        fails(IOException.class, () -> regions(failed.session()));
        check(
                failed.done.equals(Collections.singleton(0)),
                "model failure leaves only previous committed checkpoint");
        check(
                failed.progress.equals(Collections.singletonList(192000L)),
                "failed inference cannot advance progress");
        wiped(failed);
        failed.failCall = -1;
        regions(failed.session());
        check(
                failed.commits.equals(normal.commits),
                "new attempt resumes after native failure without duplicating words");

        Fixture cancelled = new Fixture();
        cancelled.stopped = true;
        cancelled.done.add(0);
        fails(InterruptedException.class, () -> regions(cancelled.session()));
        check(
                cancelled.reads.isEmpty() && cancelled.progress.isEmpty(),
                "cancellation also stops checkpoint-only work");

        Fixture inFlight = new Fixture();
        inFlight.stopInModel = true;
        fails(InterruptedException.class, () -> regions(inFlight.session()));
        check(
                inFlight.calls == 1 && inFlight.done.isEmpty() && inFlight.progress.isEmpty(),
                "late native result after cancellation is never committed");
        wiped(inFlight);
        inFlight.stopInModel = false;
        inFlight.stopped = false;
        regions(inFlight.session());
        check(inFlight.commits.equals(normal.commits), "cancelled core is retried on resume");

        Fixture disk = new Fixture();
        disk.failCommit = true;
        fails(IOException.class, () -> regions(disk.session()));
        check(
                disk.done.isEmpty() && disk.progress.isEmpty(),
                "failed storage does not complete or report a core");
        disk.failCommit = false;
        regions(disk.session());
        check(
                disk.commits.equals(normal.commits),
                "failed commit can be retried with unchanged checkpoint IDs");

        Fixture read = new Fixture();
        read.failRead = true;
        fails(IOException.class, () -> regions(read.session()));
        check(
                read.calls == 0 && read.done.isEmpty(),
                "unreadable encrypted PCM never reaches model or checkpoint");

        wiped(read);
        Fixture missing = new Fixture();
        missing.truncated = true;
        fails(java.io.EOFException.class, () -> regions(missing.session()));
        check(missing.calls == 0 && missing.done.isEmpty(), "no commit for a truncated read");
        wiped(missing);

        Fixture empty = new Fixture();
        empty.empty = true;
        regions(empty.session());
        regions(empty.session());
        check(
                empty.calls == 3 && empty.done.size() == 4,
                "valid empty transcript is checkpointed, not repeatedly recognized");

        Fixture invalid = new Fixture();
        Transcription session = invalid.session();
        session.accept(0, 0);
        session.accept(416000, 416000);
        check(invalid.calls == 0 && invalid.progress.isEmpty(), "empty regions do no work");
        fails(IllegalArgumentException.class, () -> session.accept(-1, 5));
        fails(IllegalArgumentException.class, () -> session.accept(5, 4));
        fails(IllegalArgumentException.class, () -> session.accept(0, 416001));
        session.accept(0, 17);
        session.accept(17, 33);
        fails(IllegalArgumentException.class, () -> session.accept(32, 65));
        session.accept(33, 80);
        session.finish();
        check(
                invalid.commits.get(1).equals("1:1:2"),
                "sample-to-ms truncation and checkpoint index remain compatible");
        fails(IllegalStateException.class, session::finish);
        fails(IllegalStateException.class, () -> session.accept(90, 222));
        testThresholds();
        testLongestWindow();
        System.out.println(
                "PASS: " + checks + " transcription boundary, resume and failure checks");
    }
}
