package dev.pocketllama.photo;

import android.content.Context;

import org.json.JSONObject;

import java.io.Closeable;
import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLConnection;
import java.net.URLStreamHandler;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.Comparator;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/** Host-only test with a fake HTTPS connection and optional local copies of both packs. */
public final class OcrModelManagementTests {
    private static final String LIGHT = PhotoStore.OPEN, QUALITY = PhotoStore.OVIS;
    private static final String[] LIGHT_FILES = {
        "detector/int8.onnx", "ctc/int8/recognizer.onnx", "ctc/preprocess.json", "ctc/aux.safetensors"
    };
    private static final String[] QUALITY_FILES = {
        "models/" + OcrModelPack.MODEL, "projectors/" + OcrModelPack.PROJECTOR, OcrModelPack.PROMPT
    };
    private static final CountDownLatch started = new CountDownLatch(2);
    private static final AtomicInteger connections = new AtomicInteger();
    private static int checks;

    private static void require(boolean condition) {
        if (!condition) throw new AssertionError("OCR management check " + checks);
        checks++;
    }

    @FunctionalInterface
    private interface Action {
        void run() throws Exception;
    }

    private static void reject(Action action) throws Exception {
        try {
            action.run();
            throw new AssertionError("Unexpected success " + checks);
        } catch (IOException | IllegalArgumentException expected) {
            checks++;
        }
    }

    private static JSONObject state(Context c, String id) throws Exception {
        return OcrModels.status(c).getJSONObject(id);
    }

    private static void waitForIdle(Context c, String id) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(90);
        while (state(c, id).getBoolean("active")) {
            if (System.nanoTime() > deadline) throw new AssertionError("Install stuck " + id);
            Thread.sleep(20);
        }
    }

    private static final class Connection extends HttpURLConnection {
        private final CountDownLatch stop = new CountDownLatch(1);

        Connection(URL source) {
            super(source);
            if (!"huggingface.co".equals(source.getHost())) throw new AssertionError(source);
            connections.incrementAndGet();
        }

        public void connect() {}

        public boolean usingProxy() { return false; }

        public void disconnect() { stop.countDown(); }

        public int getResponseCode() throws IOException {
            started.countDown();
            try {
                stop.await(10, TimeUnit.SECONDS);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            }
            throw new IOException("https://example.invalid/private-redirect");
        }
    }

    private static void basics(Context c, Path base) throws Exception {
        require(OcrModels.status(c).getString("selected").equals(PhotoStore.BILINGUAL));
        require(state(c, LIGHT).getLong("total") == 38839548);
        require(state(c, QUALITY).getLong("total") == 734286198);
        require(OcrModels.source(LIGHT).startsWith("https://huggingface.co/Yesianrohn/OpenOCRv2-CPU/tree/"));
        require(OcrModels.source(QUALITY).startsWith("https://huggingface.co/mradermacher/OvisOCR3-GGUF/tree/"));
        reject(() -> OcrModels.install(c, "../ovisocr3"));
        reject(() -> OcrModels.install(c, "surya"));
        reject(() -> OcrModels.remove(c, PhotoStore.BILINGUAL));
        reject(() -> OcrModels.remove(c, "../private-documents-v1"));
        reject(() -> OcrModels.select(c, LIGHT));
        reject(() -> OcrModels.select(c, QUALITY));
        OcrModels.select(c, PhotoStore.ENGLISH);
        require(OcrModels.selected(new Context(base.toFile())).equals(PhotoStore.ENGLISH));
        String existing = new DocumentStore(c, OcrModels.selected(c)).create();
        OcrModels.select(c, PhotoStore.BILINGUAL);
        require(new DocumentStore(c).get(existing).getString("engine").equals(PhotoStore.ENGLISH));
        c.manager.alive = true;
        require(OcrModels.status(c).getBoolean("busy"));
        reject(() -> OcrModels.remove(c, LIGHT));
        reject(() -> OcrModels.install(c, QUALITY));
        c.manager.alive = false;
        try (Closeable scan = new OcrModelPack(c.getFilesDir(), LIGHT).acquire()) {
            reject(() -> OcrModels.remove(c, LIGHT));
        }
        Path keep = base.resolve(LIGHT).resolve("unrelated.txt");
        Files.createDirectories(keep.getParent());
        Files.writeString(keep, "keep");
        Path part = base.resolve(LIGHT).resolve(LIGHT_FILES[0] + ".part");
        Files.createDirectories(part.getParent());
        Files.write(part, new byte[1234]);
        require(state(c, LIGHT).getLong("partial") == 1234);
        require(connections.get() == 0);
        OcrModels.install(c, LIGHT);
        OcrModels.install(c, QUALITY);
        require(started.await(5, TimeUnit.SECONDS));
        require(state(c, QUALITY).getBoolean("active") && state(c, LIGHT).getBoolean("active"));
        reject(() -> OcrModels.install(c, LIGHT));
        reject(() -> OcrModels.remove(c, QUALITY));
        OcrModels.cancel(LIGHT);
        waitForIdle(c, LIGHT);
        require(state(c, LIGHT).getString("error").isEmpty());
        require(state(c, QUALITY).getBoolean("active"));
        OcrModels.cancel(QUALITY);
        waitForIdle(c, QUALITY);
        require(Files.size(part) == 1234);
        OcrModels.remove(c, LIGHT);
        require(Files.notExists(part) && Files.readString(keep).equals("keep"));
        require(connections.get() == 2);
    }

    private static void localPack(Context c, Path base, Path inputs, String id, String[] paths)
            throws Exception {
        Path root = base.resolve(id);
        for (String file : paths) {
            Path target = root.resolve(file);
            Files.createDirectories(target.getParent());
            Files.copy(inputs.resolve(id.equals(LIGHT) ? Path.of(file) : target.getFileName()), target);
        }
        // A complete partial file after process death must be hashed before publication.
        Path last = root.resolve(paths[paths.length - 1]);
        Path part = Path.of(last + ".part");
        Files.move(last, part);
        require(!state(c, id).getBoolean("ready"));
        OcrModels.install(c, id);
        waitForIdle(c, id);
        require(state(c, id).getBoolean("ready") && Files.notExists(part));
        require(!OcrModels.selected(c).equals(id));
        OcrModels.select(c, id);
        Context reopened = new Context(base.toFile());
        require(OcrModels.selected(reopened).equals(id));
        DocumentStore docs = new DocumentStore(reopened, OcrModels.selected(reopened));
        String document = docs.create();
        require(docs.get(document).getString("engine").equals(id));
        if (id.equals(LIGHT)) {
            FileTime mtime = Files.getLastModifiedTime(last);
            Files.write(last, new byte[(int) Files.size(last)]);
            Files.setLastModifiedTime(last, mtime);
            reject(() -> OcrModels.select(c, id));
            require(!state(c, id).getBoolean("ready"));
        }
        OcrModels.remove(c, id);
        require(OcrModels.selected(c).equals(PhotoStore.BILINGUAL));
        require(state(c, id).getLong("partial") == 0 && !state(c, id).getBoolean("ready"));
        require(docs.get(document).getString("engine").equals(id));
        for (String path : paths) require(Files.notExists(root.resolve(path)));
        require(connections.get() == 2);
    }

    public static void main(String[] args) throws Exception {
        URL.setURLStreamHandlerFactory(protocol -> "https".equals(protocol) ? new URLStreamHandler() {
            protected URLConnection openConnection(URL url) { return new Connection(url); }
        } : null);
        Path base = Files.createTempDirectory("pocket-ocr-management-");
        try {
            Context context = new Context(base.toFile());
            basics(context, base);
            if (args.length == 1) {
                Path inputs = Path.of(args[0]);
                localPack(context, base, inputs, LIGHT, LIGHT_FILES);
                localPack(context, base, inputs, QUALITY, QUALITY_FILES);
            }
            System.out.println("OCR model management checks passed: " + checks);
        } finally {
            try (java.util.stream.Stream<Path> paths = Files.walk(base)) {
                for (Path path : paths.sorted(Comparator.reverseOrder()).toArray(Path[]::new))
                    Files.deleteIfExists(path);
            }
        }
    }
}
