package dev.pocketllama.photo;

import android.content.Context;

import dev.pocketllama.DistributionConfig;
import dev.pocketllama.models.BundledAssets;
import dev.pocketllama.models.VerifiedDownload;

import org.json.JSONObject;

import java.io.EOFException;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.Arrays;

/** Pinned Surya files. The two delivery modes share the same private paths and receipts. */
public final class SuryaAssets {
    public static final String REVISION = "6a3a4c30e5e74446d4f8b6afd05b2f2da970f470";
    public static final String MODEL_SHA =
            "1f18abe17b1ed8b4e47ee9b1ad0e274c93daf5efbb6b29a04ff1712e37051e05";
    private static final String PROJECTOR_SHA =
            "98c0563673b1657ff6d021d1e5f04af06cbf61bb40c63ac613e8bb71b42fb2c0";
    private static final long MODEL_BYTES = 1266400864L, PROJECTOR_BYTES = 204986688L;
    public static final long TOTAL = MODEL_BYTES + PROJECTOR_BYTES;
    private static final long RESERVE = 512L * 1024 * 1024;
    private static final String LOCAL = "Подготавливаем встроенный OCR";
    private static final String REMOTE = "Загружаем Surya OCR 2";
    private final Context context;
    private final VerifiedDownload transfer = new VerifiedDownload();
    private volatile boolean cancelled;

    public interface Progress {
        void update(long bytes, long total, String stage) throws Exception;
    }

    public SuryaAssets(Context context) {
        this.context = context.getApplicationContext();
    }

    public File root() {
        return new File(context.getFilesDir(), "surya-2");
    }

    public File model() {
        return new File(root(), "models/surya-2.gguf");
    }

    public File projector() {
        return new File(root(), "projectors/surya-2-mmproj.gguf");
    }

    public JSONObject status() throws Exception {
        boolean allowed = DistributionConfig.surya(context);
        return new JSONObject()
                .put("available", allowed)
                .put("bundled", allowed && bundled())
                .put(
                        "ready",
                        allowed
                                && verified(model(), MODEL_BYTES, MODEL_SHA)
                                && verified(projector(), PROJECTOR_BYTES, PROJECTOR_SHA))
                .put("bytes", present())
                .put("total", TOTAL)
                .put("revision", REVISION);
    }

    private boolean bundled() {
        try {
            String[] files = context.getAssets().list("surya/bundled");
            return files != null
                    && Arrays.asList(files)
                            .containsAll(Arrays.asList(model().getName(), projector().getName()));
        } catch (IOException missing) {
            return false;
        }
    }

    private long present() {
        return bytes(model(), MODEL_BYTES) + bytes(projector(), PROJECTOR_BYTES);
    }

    private static long bytes(File target, long size) {
        if (target.isFile() && target.length() == size) return size;
        return Math.min(size, new File(target.getPath() + ".part").length());
    }

    private static byte[] receipt(File target, String hash) {
        return (hash + ":" + target.lastModified()).getBytes(StandardCharsets.US_ASCII);
    }

    private static boolean verified(File target, long size, String hash) {
        File stamp = new File(target.getPath() + ".verified");
        if (!target.isFile() || target.length() != size || !stamp.isFile()) return false;
        byte[] expected = receipt(target, hash);
        try {
            return stamp.length() == expected.length
                    && Arrays.equals(expected, Files.readAllBytes(stamp.toPath()));
        } catch (IOException stale) {
            return false;
        }
    }

    public File prepare(Progress progress) throws Exception {
        check();
        if (!DistributionConfig.surya(context))
            throw new IOException("Расширенный OCR недоступен в этой сборке");
        if (!root().isDirectory() && !root().mkdirs() && !root().isDirectory())
            throw new IOException("Нет места для Surya");
        long remaining = TOTAL - present();
        if (remaining > 0 && root().getUsableSpace() < remaining + RESERVE)
            throw new IOException(
                    "Для подготовки Surya нужно ещё "
                            + ((remaining + RESERVE) / 1048576)
                            + " МБ свободного места");
        boolean local = bundled();
        prepare(model(), MODEL_BYTES, MODEL_SHA, 0, local, progress);
        prepare(projector(), PROJECTOR_BYTES, PROJECTOR_SHA, MODEL_BYTES, local, progress);
        check();
        return model();
    }

    public void cancel() {
        cancelled = true;
        transfer.cancel();
    }

    private void check() throws InterruptedException {
        if (cancelled || Thread.currentThread().isInterrupted()) throw new InterruptedException();
    }

    private void prepare(
            File file, long size, String hash, long base, boolean local, Progress progress)
            throws Exception {
        check();
        if (verified(file, size, hash)) return;
        File stamp = new File(file.getPath() + ".verified");
        Files.deleteIfExists(stamp.toPath());
        if (local) {
            progress.update(base, TOTAL, LOCAL);
            BundledAssets assets =
                    new BundledAssets(
                            file.getParentFile(),
                            name -> context.getAssets().open("surya/bundled/" + name),
                            this::check,
                            RESERVE,
                            "Нет места для Surya");
            JSONObject pin =
                    new JSONObject()
                            .put("name", file.getName())
                            .put("bytes", size)
                            .put("sha256", hash);
            assets.install(
                    pin,
                    BundledAssets.Validation.DIGEST,
                    done -> progress.update(base + done, TOTAL, LOCAL));
        } else {
            download(file, size, hash, base, progress);
        }
        check();
        File tmp = new File(stamp.getPath() + ".tmp");
        try {
            try (FileOutputStream out = new FileOutputStream(tmp)) {
                out.write(receipt(file, hash));
                out.getFD().sync();
            }
            check();
            Files.move(
                    tmp.toPath(),
                    stamp.toPath(),
                    StandardCopyOption.ATOMIC_MOVE,
                    StandardCopyOption.REPLACE_EXISTING);
        } finally {
            tmp.delete();
        }
    }

    private void download(File file, long size, String hash, long base, Progress progress)
            throws Exception {
        String url =
                "https://huggingface.co/datalab-to/surya-ocr-2-gguf/resolve/"
                        + REVISION
                        + "/"
                        + file.getName();
        File partial = new File(file.getPath() + ".part");
        for (int attempt = 1; ; attempt++) {
            check();
            try {
                transfer.transfer(
                        url,
                        size,
                        hash,
                        partial,
                        file,
                        (done, total, stage) ->
                                progress.update(
                                        base + done,
                                        TOTAL,
                                        done == total ? "Проверяем контрольную сумму" : REMOTE),
                        this::check);
                return;
            } catch (SocketTimeoutException | SocketException | EOFException lost) {
                check();
                if (attempt >= 4)
                    throw new IOException(
                            "Не удалось загрузить Surya. Повтор продолжит загрузку.", lost);
            }
        }
    }
}
