package dev.pocketllama;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;
import android.util.Base64;
import android.util.Log;

import dev.pocketllama.security.Vault;

import org.json.JSONObject;

import java.io.File;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

/** Synthetic content provider and history checks in the disposable vault test APK. */
public final class ChatProbe extends ContentProvider {
    private static final String AUTHORITY = "dev.pocketllama.test.vault.fixture";

    private static File fixture(Context c) {
        return new File(c.getCacheDir(), "synthetic.png");
    }

    private static void check(boolean ok, String label) {
        if (!ok) throw new AssertionError(label);
    }

    @Override
    public boolean onCreate() {
        return true;
    }

    @Override
    public String getType(Uri uri) {
        return "image/png";
    }

    @Override
    public Cursor query(Uri uri, String[] columns, String where, String[] args, String order) {
        MatrixCursor result =
                new MatrixCursor(new String[] {OpenableColumns.SIZE, OpenableColumns.DISPLAY_NAME});
        result.addRow(new Object[] {5L, "sample\nimage.png"});
        return result;
    }

    @Override
    public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        return ParcelFileDescriptor.open(
                fixture(getContext()), ParcelFileDescriptor.MODE_READ_ONLY);
    }

    @Override
    public int delete(Uri uri, String where, String[] args) {
        throw new UnsupportedOperationException();
    }

    @Override
    public int update(Uri uri, ContentValues values, String where, String[] args) {
        throw new UnsupportedOperationException();
    }

    @Override
    public Uri insert(Uri uri, ContentValues values) {
        throw new UnsupportedOperationException();
    }

    private static void image(Context c, boolean transparent) throws Exception {
        File file = fixture(c);
        Bitmap source = Bitmap.createBitmap(1600, 800, Bitmap.Config.ARGB_8888);
        source.eraseColor(transparent ? Color.TRANSPARENT : Color.BLUE);
        source.setHasAlpha(transparent);
        try (FileOutputStream out = new FileOutputStream(file)) {
            check(source.compress(Bitmap.CompressFormat.PNG, 100, out), "fixture");
        } finally {
            source.recycle();
        }
        Uri uri = Uri.parse("content://" + AUTHORITY + "/fixture");
        try {
            try {
                ChatAttachment.read(c.getContentResolver(), Uri.fromFile(file), true);
                throw new AssertionError("file URI");
            } catch (IOException expected) {
            }
            try {
                ChatAttachment.read(c.getContentResolver(), uri, false);
                throw new AssertionError("vision off");
            } catch (IOException expected) {
            }
            JSONObject result = ChatAttachment.read(c.getContentResolver(), uri, true);
            check(result.getString("kind").equals("image"), "type");
            check(result.getString("name").equals("sample image.png"), "filename");
            check(result.getLong("bytes") == file.length(), "ignore length hint");
            check(result.getInt("width") == 1024 && result.getInt("height") == 512, "scale");
            String url = result.getString("data_url");
            String prefix = "data:image/jpeg;base64,";
            check(url.startsWith(prefix) && !url.contains("\n"), "JPEG base64");
            byte[] data = Base64.decode(url.substring(prefix.length()), Base64.NO_WRAP);
            Bitmap decoded = BitmapFactory.decodeByteArray(data, 0, data.length);
            check(
                    decoded != null && decoded.getWidth() == 1024 && decoded.getHeight() == 512,
                    "output");
            int color = decoded.getPixel(512, 256);
            decoded.recycle();
            check(Color.blue(color) > 245, "blue");
            check(transparent ? Color.red(color) > 245 : Color.red(color) < 10, "flatten");
        } finally {
            file.delete();
        }
    }

    private static JSONObject barrier(Context context) throws Exception {
        CompletableFuture<JSONObject> result = new CompletableFuture<>();
        ChatStore.read(
                () -> {
                    try {
                        result.complete(ChatStore.history(context));
                    } catch (Throwable t) {
                        result.completeExceptionally(t);
                    }
                });
        return result.get(20, TimeUnit.SECONDS);
    }

    public static void checkAll(Context c, byte[] migrated) throws Exception {
        check(
                barrier(c)
                        .getJSONArray("messages")
                        .getJSONObject(0)
                        .getString("content")
                        .equals("demo"),
                "migrated history");
        AtomicReference<Exception> failure = new AtomicReference<>();
        for (int i = 0; i < 50; i++) {
            String value =
                    new JSONObject()
                            .put("messages", new org.json.JSONArray())
                            .put("draft", "Тест " + i)
                            .toString();
            ChatStore.save(c, value, failure::set);
        }
        check(
                barrier(c).getString("draft").equals("Тест 49") && failure.get() == null,
                "last snapshot");
        ChatStore.save(c, "{\"messages\":[null]}", failure::set);
        check(
                barrier(c).getString("draft").equals("Тест 49") && failure.get() != null,
                "reject invalid write");
        failure.set(null);
        ChatStore.save(c, new String(migrated, StandardCharsets.UTF_8), failure::set);
        barrier(c);
        check(
                failure.get() == null && Arrays.equals(migrated, Vault.read(c, "chat.bin", 1024)),
                "restore fixture");
        image(c, true);
        image(c, false);
        Log.i(
                "PocketVaultTest",
                "PASS ordered encrypted chat, invalid snapshot and opaque/transparent vision"
                    + " inputs");
    }
}
