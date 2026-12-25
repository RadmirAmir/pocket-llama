package dev.pocketllama;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;
import android.util.Log;

import dev.pocketllama.core.ModelFingerprint;
import dev.pocketllama.core.ServerConfig;

import java.io.*;
import java.util.Arrays;

/** Non-exported document fixture. The user-facing APK never contains this provider. */
public final class AndroidModelProvider extends ContentProvider {
    private static final String AUTHORITY = "dev.pocketllama.test.llm.files";

    private static File fixture(Context c) {
        return new File(c.getFilesDir(), "fixture.gguf");
    }

    private static Uri uri(String path) {
        return Uri.parse("content://" + AUTHORITY + "/" + path);
    }

    @Override
    public boolean onCreate() {
        return true;
    }

    @Override
    public String getType(Uri uri) {
        return "application/octet-stream";
    }

    @Override
    public Cursor query(Uri uri, String[] columns, String selection, String[] args, String order) {
        if (!Arrays.equals(
                columns, new String[] {OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE}))
            throw new AssertionError("Only query the two required columns");
        MatrixCursor result =
                new MatrixCursor(new String[] {OpenableColumns.SIZE, OpenableColumns.DISPLAY_NAME});
        Long length =
                "wrong".equals(uri.getLastPathSegment())
                        ? fixture(getContext()).length() + 1
                        : null;
        result.addRow(new Object[] {length, "../../model name.GGUF"});
        return result;
    }

    @Override
    public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        if (!"r".equals(mode)) throw new FileNotFoundException();
        return ParcelFileDescriptor.open(
                fixture(getContext()), ParcelFileDescriptor.MODE_READ_ONLY);
    }

    @Override
    public int delete(Uri uri, String where, String[] args) {
        throw new UnsupportedOperationException();
    }

    @Override
    public int update(Uri uri, ContentValues v, String where, String[] args) {
        throw new UnsupportedOperationException();
    }

    @Override
    public Uri insert(Uri uri, ContentValues v) {
        throw new UnsupportedOperationException();
    }

    private static void check(boolean ok) {
        if (!ok) throw new AssertionError("Model import invariant");
    }

    public static void verify(Context context, ConfigStore store, String tag) throws Exception {
        File source = fixture(context);
        File dir = store.modelsDir();
        long length = source.length();
        check(length > 0 && dir.list().length == 0);
        try (ModelImporter job = ModelImporter.begin()) {
            try {
                job.copyAndSelect(context, Uri.fromFile(source), false, p -> {});
                throw new AssertionError("file instead of content URI");
            } catch (IOException expected) {
            }
        }
        try (ModelImporter job = ModelImporter.begin()) {
            try {
                job.copyAndSelect(
                        context,
                        uri("wrong"),
                        false,
                        p -> {
                            throw new AssertionError();
                        });
                throw new AssertionError("size mismatch");
            } catch (IOException expected) {
            }
        }
        String stale;
        try (ModelImporter job = ModelImporter.begin()) {
            stale = ModelImporter.current().id;
            try (ModelImporter other = ModelImporter.begin()) {
                throw new AssertionError("duplicate import");
            } catch (IOException expected) {
            }
            try {
                job.copyAndSelect(
                        context,
                        uri("cancel"),
                        false,
                        p -> {
                            check(p.total == length && p.done <= length);
                            if (p.done > 0) check(ModelImporter.cancel(p.id));
                        });
                throw new AssertionError("cancelled import published");
            } catch (InterruptedIOException expected) {
                check(ModelImporter.current().stopping && ModelImporter.current().done > 0);
            }
        }
        check(
                ModelImporter.current() == null
                        && dir.list().length == 0
                        && source.length() == length);
        check(store.load().modelName.isEmpty());
        Log.i(tag, "PASS model URI, size, single import, cancellation and cleanup");

        File model;
        long start = android.os.SystemClock.elapsedRealtime();
        try (ModelImporter job = ModelImporter.begin()) {
            check(!ModelImporter.cancel(stale));
            model =
                    job.copyAndSelect(
                            context,
                            uri("model"),
                            false,
                            p -> {
                                if (p.done == 0) {
                                    ServerConfig other = store.load();
                                    other.threads = 2;
                                    store.save(other);
                                }
                            });
            check(!ModelImporter.cancel(ModelImporter.current().id));
        }
        long millis = android.os.SystemClock.elapsedRealtime() - start;
        ServerConfig selected = store.load();
        check(model.getParentFile().equals(dir) && selected.modelName.equals(model.getName()));
        check(!model.isHidden() && !model.getName().contains(".."));
        check(selected.threads == 2 && selected.projectorName.isEmpty());
        check(dir.list().length == 1 && model.length() == length && source.length() == length);
        check(store.modelFingerprint(model, () -> true).equals(LlmFixture.SHA256));
        check(ModelFingerprint.sha256(model, () -> false).equals(LlmFixture.SHA256));
        Log.i(
                tag,
                "PASS user model copy, hash, selection and preserved settings bytes="
                        + length
                        + " elapsed_ms="
                        + millis);
    }
}
