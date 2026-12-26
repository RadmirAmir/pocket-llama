package dev.pocketllama;

import android.content.ContentResolver;
import android.content.Context;
import android.content.res.AssetFileDescriptor;
import android.database.Cursor;
import android.net.Uri;
import android.os.CancellationSignal;
import android.os.StatFs;
import android.os.SystemClock;
import android.provider.OpenableColumns;

import dev.pocketllama.core.Digests;
import dev.pocketllama.core.GgufMetadata;
import dev.pocketllama.core.GgufReader;

import java.io.*;
import java.security.MessageDigest;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.regex.Pattern;

/** One local import per UI process, independent of the current Studio window. */
public final class ModelImporter implements AutoCloseable {
    private static final long MIB = 1024L * 1024;
    private static final AtomicReference<ModelImporter> active = new AtomicReference<>();
    private final CancellationSignal signal = new CancellationSignal();
    private final String id = UUID.randomUUID().toString();
    private volatile Progress progress = new Progress(id, 0, -1, false);
    private volatile InputStream input;
    private volatile boolean cancelled;
    private boolean publishing;
    private static final Pattern TEMPORARY = Pattern.compile("[A-Za-z0-9._-]*-[a-f0-9]{8}\\.part");
    private static boolean cleaned;

    private ModelImporter() {}

    public static final class Progress {
        public final String id;
        public final long done, total;
        public final boolean stopping;

        private Progress(String id, long done, long total, boolean stopping) {
            this.id = id;
            this.done = done;
            this.total = total;
            this.stopping = stopping;
        }
    }

    public static ModelImporter begin() throws IOException {
        ModelImporter job = new ModelImporter();
        if (!active.compareAndSet(null, job)) throw new IOException("Дождитесь завершения импорта");
        return job;
    }

    public static Progress current() {
        ModelImporter job = active.get();
        return job == null ? null : job.progress;
    }

    public static boolean cancel(String expectedId) {
        ModelImporter job = active.get();
        return job != null && job.id.equals(expectedId) && job.requestStop();
    }

    private synchronized boolean requestStop() {
        if (publishing || active.get() != this) return false;
        if (cancelled) return true;
        cancelled = true;
        progress = new Progress(id, progress.done, progress.total, true);
        // A provider may still be opening a remote document or waiting in a read.
        // Neither binder calls nor stream close belong on the UI thread.
        new Thread(
                        () -> {
                            try {
                                signal.cancel();
                            } catch (RuntimeException ignored) {
                                // The provider may have died. Still try to close our descriptor.
                            } finally {
                                InputStream stream = input;
                                if (stream != null)
                                    try {
                                        stream.close();
                                    } catch (IOException | RuntimeException ignored) {
                                        /* The copying worker also closes it. */
                                    }
                            }
                        },
                        "model-import-stop")
                .start();
        return true;
    }

    private void check() throws InterruptedIOException {
        if (cancelled || active.get() != this || Thread.currentThread().isInterrupted())
            throw new InterruptedIOException("Импорт отменён");
    }

    private synchronized Progress update(long copied, long expected) throws IOException {
        check();
        return progress = new Progress(id, copied, expected, false);
    }

    // Cancellation competes with this single transition. A late stop must not
    // report success once the file is about to become the selected model.
    private synchronized void commit() throws IOException {
        check();
        if (publishing) throw new IllegalStateException();
        publishing = true;
    }

    @Override
    public void close() {
        active.compareAndSet(this, null);
    }

    /**
     * Only the importing UI process owns these temporary copies. Download checkpoints live
     * elsewhere.
     */
    public static synchronized void cleanInterruptedImports(Context context) {
        if (cleaned) return;
        for (String folder : new String[] {"models", "projectors"}) {
            File[] interrupted =
                    new File(context.getFilesDir(), folder)
                            .listFiles((dir, name) -> TEMPORARY.matcher(name).matches());
            if (interrupted != null) for (File file : interrupted) file.delete();
        }
        cleaned = true;
    }

    private static final class Source {
        final String name;
        final long expected;

        Source(String name, long expected) throws IOException {
            if (name == null
                    || name.length() < 5
                    || !name.regionMatches(true, name.length() - 5, ".gguf", 0, 5))
                throw new IOException("Выберите файл .gguf");
            this.name =
                    name.substring(0, Math.min(name.length() - 5, 80))
                            .replaceAll("[^A-Za-z0-9._-]", "_")
                            .replaceAll("\\.{2,}|^\\.", "_");
            this.expected = expected;
        }
    }

    private Source describe(ContentResolver resolver, Uri uri) throws IOException {
        if (!ContentResolver.SCHEME_CONTENT.equals(uri.getScheme()))
            throw new IOException("Не удалось открыть GGUF");
        String name = "model.gguf";
        long expected = -1;
        String[] fields = {OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE};
        try (Cursor cursor = resolver.query(uri, fields, null, null, null, signal)) {
            if (cursor != null && cursor.moveToFirst()) {
                int n = cursor.getColumnIndex(fields[0]), s = cursor.getColumnIndex(fields[1]);
                if (n >= 0 && !cursor.isNull(n)) name = cursor.getString(n);
                if (s >= 0 && !cursor.isNull(s)) expected = cursor.getLong(s);
            }
        }
        return new Source(name, expected);
    }

    public File copyAndSelect(
            Context context, Uri uri, boolean projector, Consumer<Progress> report)
            throws IOException {
        check();
        cleanInterruptedImports(context);
        ConfigStore store = new ConfigStore(context);
        File dir = projector ? store.projectorsDir() : store.modelsDir();
        ContentResolver resolver = context.getContentResolver();
        File pending = null;
        try {
            Source source = describe(resolver, uri);
            check();
            String unique = source.name + "-" + id.substring(0, 8);
            File dest = new File(dir, unique + ".gguf");
            File temp = new File(dir, unique + ".part");
            if (dest.exists() || !temp.createNewFile())
                throw new IOException("Нельзя завершить импорт");
            pending = temp;
            MessageDigest digest = projector ? null : Digests.sha256();
            copy(resolver, uri, pending, source.expected, digest, report);
            check();
            verifyKind(GgufReader.read(pending), projector);
            commit();
            if (dest.exists() || !pending.renameTo(dest))
                throw new IOException("Нельзя завершить импорт");
            pending = null;
            store.selectImported(dest, digest == null ? null : Digests.hex(digest.digest()));
            return dest;
        } catch (IOException | RuntimeException error) {
            if (cancelled) throw new InterruptedIOException("Импорт отменён");
            throw error;
        } finally {
            input = null;
            if (pending != null) pending.delete();
        }
    }

    private void copy(
            ContentResolver resolver,
            Uri uri,
            File pending,
            long expected,
            MessageDigest digest,
            Consumer<Progress> report)
            throws IOException {
        StatFs disk = new StatFs(pending.getParent());
        try (AssetFileDescriptor asset = resolver.openAssetFileDescriptor(uri, "r", signal)) {
            if (asset == null) throw new IOException("Не удалось открыть GGUF");
            long length = asset.getLength();
            if (length > 0 && expected > 0 && length != expected) throw sizeError();
            if (expected <= 0) expected = length;
            if (expected > 0 && expected > disk.getAvailableBytes() - 256 * MIB)
                throw new IOException("Недостаточно места для копии GGUF");
            try (InputStream in = asset.createInputStream();
                    FileOutputStream out = new FileOutputStream(pending)) {
                input = in;
                report.accept(update(0, expected));
                transfer(in, out, pending.getParent(), disk, expected, digest, report);
                check();
                out.getFD().sync();
            } finally {
                input = null;
            }
        }
    }

    private void transfer(
            InputStream in,
            OutputStream out,
            String path,
            StatFs disk,
            long expected,
            MessageDigest digest,
            Consumer<Progress> report)
            throws IOException {
        long copied = 0, lastUpdate = SystemClock.elapsedRealtime(), remaining = 0;
        byte[] buf = new byte[(int) MIB];
        while (true) {
            check();
            int n = in.read(buf);
            check();
            if (n == -1) break;
            if (n == 0) throw new IOException("Не удалось открыть GGUF");
            if (expected > 0 && n > expected - copied) throw sizeError();
            if (remaining < n) {
                disk.restat(path);
                remaining = Math.min(64 * MIB, disk.getAvailableBytes() - 128 * MIB);
                if (n > remaining) throw new IOException("Недостаточно места");
            }
            out.write(buf, 0, n);
            if (digest != null) digest.update(buf, 0, n);
            copied += n;
            remaining -= n;
            long now = SystemClock.elapsedRealtime();
            if (now - lastUpdate >= 500) {
                report.accept(update(copied, expected));
                lastUpdate = now;
            }
        }
        if (expected > 0 && copied != expected) throw sizeError();
        report.accept(update(copied, expected));
    }

    private static IOException sizeError() {
        return new IOException("Размер GGUF не совпадает. Выберите исходный файл ещё раз.");
    }

    private static void verifyKind(GgufMetadata meta, boolean projector) throws IOException {
        boolean isProjector =
                meta.architecture().equals("clip")
                        || Boolean.TRUE.equals(meta.values.get("clip.has_vision_encoder"))
                        || "projector".equals(meta.values.get("general.type"))
                        || "mmproj".equals(meta.values.get("general.type"));
        if (!projector && (meta.architecture().equals("gemma-embedding")
                || meta.architecture().equals("bert") || meta.architecture().equals("nomic-bert")))
            throw new IOException(I18n.t("Это модель для поиска. Откройте раздел «Эмбеддинги»."));
        if (projector && !isProjector)
            throw new IOException(
                    "Это не mmproj. Выберите совместимый GGUF для обработки изображений.");
        if (!projector && isProjector)
            throw new IOException(
                    "Это mmproj. Импортируйте его кнопкой mmproj, а основную модель —"
                            + " отдельно.");
    }
}
