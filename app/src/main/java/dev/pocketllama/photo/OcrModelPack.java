package dev.pocketllama.photo;

import dev.pocketllama.core.Digests;
import dev.pocketllama.models.VerifiedDownload;

import org.json.JSONObject;

import java.io.*;
import java.nio.channels.FileChannel;
import java.nio.channels.OverlappingFileLockException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardOpenOption;

/** Only fixed, public model files may leave the app's offline path. No document data here. */
final class OcrModelPack {
    private static final String OPEN =
            "Yesianrohn/OpenOCRv2-CPU/resolve/36b196a78beb0964a2714b638598170da871249b/";
    private static final String OVIS =
            "mradermacher/OvisOCR3-GGUF/resolve/041e883c46e3fe2bbe0a8d7d9bdc73571f6f769a/";
    private static final String PROMPTS =
            "ATH-MaaS/OvisOCR3/resolve/5836ee09721235682afe7229595b688e7ba750bb/prompts/";
    static final String MODEL = "OvisOCR3.Q4_K_M.gguf";
    static final String PROJECTOR = "OvisOCR3.mmproj-f16.gguf";
    static final String PROMPT = "document_structured.txt";

    private static final class Pin {
        final String url, path, sha;
        final long size;

        Pin(String source, String path, long size, String sha) {
            this.url =
                    "https://huggingface.co/"
                            + source
                            + (source.equals(OVIS) ? new File(path).getName() : path);
            this.path = path;
            this.size = size;
            this.sha = sha;
        }
    }

    private static final Pin[] LIGHT = {
        new Pin(
                OPEN,
                "detector/int8.onnx",
                14981346,
                "b4df85b6cc2c240e87ddb9282d1749c9cd075adc09ce4a6f568f352a19c5f8ef"),
        new Pin(
                OPEN,
                "ctc/int8/recognizer.onnx",
                23719576,
                "8f03809b7a16e3294cb4dc04c04f95d6a5c42f9a66a10497370638d789d1639a"),
        new Pin(
                OPEN,
                "ctc/preprocess.json",
                136978,
                "e4d25e815cd2a608904e688382c55c7ee09f3accca807e3cbe6cbb3292521488"),
        new Pin(
                OPEN,
                "ctc/aux.safetensors",
                1648,
                "a4b2d0753a32a9f876a3facde7c5a9e27bdc5d3be01273478f680723d3777449")
    };
    private static final Pin[] QUALITY = {
        new Pin(
                OVIS,
                "models/" + MODEL,
                529297952,
                "ccc8c8eb20ea2f195679d12a6ff2aaffb3543dde51d529d9ab0c670017233338"),
        new Pin(
                OVIS,
                "projectors/" + PROJECTOR,
                204987136,
                "698d199cf44ff10f99825bbd71ad9715e03a6cf7ad041c8ec1db979bfce905cd"),
        new Pin(
                PROMPTS,
                PROMPT,
                1110,
                "1b6139ec72888e087c8af75f2e2dfb78b425e15ae1c1529940b96137613d1db1")
    };

    private final VerifiedDownload transfer = new VerifiedDownload();
    private final Pin[] files;
    private final File root, receipt;
    final long total;

    static String source(String engine) {
        String revision;
        if (PhotoStore.OPEN.equals(engine)) revision = OPEN;
        else if (PhotoStore.OVIS.equals(engine)) revision = OVIS;
        else throw new IllegalArgumentException("Неизвестный движок");
        return "https://huggingface.co/"
                + revision.substring(0, revision.length() - 1).replace("/resolve/", "/tree/");
    }

    OcrModelPack(File base, String engine) {
        if (PhotoStore.OPEN.equals(engine)) files = LIGHT;
        else if (PhotoStore.OVIS.equals(engine)) files = QUALITY;
        else throw new IllegalArgumentException("Неизвестный движок");
        root = new File(base, engine);
        receipt = new File(root, ".verified");
        long size = 0;
        for (Pin pin : files) size += pin.size;
        total = size;
    }

    // The UI and the :ocr process must agree on ownership from verification until
    // the last model handle closes. Closing the channel releases the OS lock.
    Closeable acquire() throws IOException {
        File marker = new File(root.getParentFile(), "." + root.getName() + ".lock");
        FileChannel channel = FileChannel.open(
                marker.toPath(), StandardOpenOption.CREATE, StandardOpenOption.WRITE);
        try {
            if (channel.tryLock() != null) return channel;
        } catch (OverlappingFileLockException busy) {
            // Another download or scan in this process owns the same pack.
        } catch (IOException | RuntimeException failure) {
            channel.close();
            throw failure;
        }
        channel.close();
        throw new IOException("Сначала завершите загрузку модели");
    }

    long partial() {
        long bytes = 0;
        for (Pin pin : files) {
            File target = new File(root, pin.path);
            File part = new File(target.getPath() + ".part");
            bytes += target.length() == pin.size ? pin.size : Math.min(part.length(), pin.size);
        }
        return bytes;
    }

    private void checkPaths() throws IOException {
        File base = new File(root.getParentFile().getCanonicalFile(), root.getName());
        for (Pin pin : files) {
            File target = new File(base, pin.path);
            if (!target.equals(target.getCanonicalFile())
                    || Files.isSymbolicLink(target.toPath())
                    || Files.isSymbolicLink(new File(target.getPath() + ".part").toPath()))
                throw new IOException("Неизвестный движок");
        }
        if (Files.isSymbolicLink(receipt.toPath())) throw new IOException("Неизвестный движок");
    }

    // Delete only pinned files and their partial copies, never a user-supplied path.
    void remove() throws IOException {
        checkPaths();
        Files.deleteIfExists(receipt.toPath());
        for (Pin pin : files) {
            File target = new File(root, pin.path);
            Files.deleteIfExists(target.toPath());
            Files.deleteIfExists(new File(target.getPath() + ".part").toPath());
        }
    }

    // A small receipt allows cheap polling. Before use the worker also hashes the files.
    private byte[] stamp() {
        StringBuilder state = new StringBuilder();
        for (Pin pin : files) {
            File target = new File(root, pin.path);
            state.append(pin.sha).append(':').append(target.lastModified()).append('\n');
        }
        return state.toString().getBytes(StandardCharsets.US_ASCII);
    }

    boolean ready() {
        if (!receipt.isFile() || receipt.length() > 512) return false;
        for (Pin pin : files) {
            File target = new File(root, pin.path);
            if (!target.isFile() || target.length() != pin.size) return false;
        }
        try {
            return java.util.Arrays.equals(stamp(), Files.readAllBytes(receipt.toPath()));
        } catch (IOException missing) {
            return false;
        }
    }

    JSONObject status() throws Exception {
        return new JSONObject().put("ready", ready()).put("total", total);
    }

    void cancel() {
        transfer.cancel();
    }

    File prepare(boolean consent, VerifiedDownload.Check check, VerifiedDownload.Progress progress)
            throws Exception {
        check.run();
        checkPaths();
        if (!consent) {
            if (!ready()) throw new IOException("Подтвердите загрузку модели OCR");
            for (Pin pin : files) {
                if (!Digests.file(new File(root, pin.path), check::run).equals(pin.sha)) {
                    Files.deleteIfExists(receipt.toPath());
                    throw new IOException("Контрольная сумма не совпала. Повторите загрузку");
                }
            }
            return root;
        }
        long done = 0;
        for (Pin pin : files) {
            check.run();
            File target = new File(root, pin.path);
            long offset = done;
            transfer.transfer(
                    pin.url,
                    pin.size,
                    pin.sha,
                    new File(target.getPath() + ".part"),
                    target,
                    (n, size, stage) -> progress.update(offset + n, total, stage),
                    check);
            done += pin.size;
        }
        check.run();
        Files.write(receipt.toPath(), stamp());
        return root;
    }
}
