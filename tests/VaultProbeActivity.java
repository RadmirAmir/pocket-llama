package dev.pocketllama.security;

import android.app.Activity;
import android.database.Cursor;
import android.os.Bundle;
import android.util.Log;

import dev.pocketllama.I18n;

import net.zetetic.database.sqlcipher.SQLiteDatabase;

import org.json.JSONObject;

import java.io.*;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;

import javax.crypto.SecretKey;

// No production UI is linked. Only GateSession needs the two screen types.
abstract class SecureActivity extends Activity {
    abstract void hideForLock();
}

class LockActivity extends Activity {}

/** Standalone emulator-only application. Every file belongs to the probe UID. */
public final class VaultProbeActivity extends Activity {
    private static final String TAG = "PocketVaultTest";
    private static final String ID = "64646464-1234-4321-8765-111111111111";
    private static final String TEXT = "Тест · example № 17";
    private static final byte[] CHAT =
            "{\"messages\":[{\"role\":\"assistant\",\"id\":\"abc\",\"content\":\"demo\"}]}"
                    .getBytes(StandardCharsets.UTF_8);
    private static final int SAMPLES = 70_001;

    private static void check(boolean condition, String label) {
        if (!condition) throw new AssertionError(label);
    }

    @Override
    public void onCreate(Bundle state) {
        super.onCreate(state);
        new Thread(
                        () -> {
                            try {
                                boolean restart = Vault.ready(this);
                                check(!loadedCipher(), "SQLCipher before vault access");
                                if (!restart) migrate();
                                else check(!GateSession.isOpen(), "new process must require PIN");
                                verify();
                                check(loadedCipher(), "SQLCipher on first database access");
                                Log.i(TAG, "PASS lazy SQLCipher load on worker");
                                verifyLanguage(restart);
                                dev.pocketllama.ChatProbe.checkAll(this, CHAT);
                                if (!restart)
                                    dev.pocketllama.AndroidGgufProbe.run(
                                            this, dev.pocketllama.GgufTestOptions.COMPARE);
                                Log.i(
                                        TAG,
                                        restart
                                                ? "PASS cold vault reopen"
                                                : "PASS interrupted vault migration");
                            } catch (Throwable e) {
                                // No PIN, database content, keys or error messages in CI.
                                for (Throwable cause = e; cause != null; cause = cause.getCause()) {
                                    Log.e(TAG, cause.getClass().getName());
                                    for (StackTraceElement frame : cause.getStackTrace())
                                        if (frame.getClassName().startsWith("dev.pocketllama."))
                                            Log.e(TAG, "at " + frame);
                                }
                                Log.e(TAG, "FAIL vault check");
                            }
                        },
                        "vault-check")
                .start();
    }

    private static boolean loadedCipher() throws IOException {
        try (BufferedReader maps = new BufferedReader(new FileReader("/proc/self/maps"))) {
            String line;
            while ((line = maps.readLine()) != null)
                if (line.endsWith("/libsqlcipher.so")) return true;
            return false;
        }
    }

    private void verifyLanguage(boolean restart) throws Exception {
        I18n.initialize(this);
        check(I18n.language().equals(restart ? "en" : "ru"), "locale survives restart");
        if (!restart) {
            check(I18n.t("Готово").equals("Готово"), "Russian default");
            I18n.setLanguage("en");
        }
        check(I18n.t("Готово").equals("Done"), "English label");
        check(
                I18n.t("Источник: ").equals("Source: ")
                        && I18n.t("Конспект составлен по аудиодорожке.").contains("audio track")
                        && I18n.t("Расшифровка").equals("Transcript"),
                "localized Markdown headings");
        check(I18n.status("Готово · 3").equals("Done · 3"), "translated status");
        check(I18n.status("CPU · 4").equals("CPU · 4"), "Latin text unchanged");
        check(
                I18n.status("Загрузка аудио · 22.2 МБ из 88.1 МБ")
                        .equals("Audio download · 22.2 MB of 88.1 MB"),
                "localized progress preserves values and codes");
        check(
                I18n.status("Конспект · проход 2, часть 3 · пишем заметки, 400 знаков")
                        .equals("Summary · pass 2, part 3 · writing notes, 400 characters"),
                "localized progress preserves values and codes");
        check(
                I18n.status(
                                "Локальная LLM не отвечает после обрыва. Завершённые части"
                                    + " сохранены; можно продолжить [SUMMARY_SERVER_LOST/502]")
                        .equals(
                                "The local model did not respond after a disconnect. Completed"
                                    + " parts are saved. Resume when ready"
                                    + " [SUMMARY_SERVER_LOST/502]"),
                "localized progress preserves values and codes");
        check(
                new JSONObject(I18n.dictionary()).getString("Заметки").equals("Notes"),
                "WebView dictionary");
        Log.i(TAG, "PASS native language, status and local dictionary");
    }

    private void migrate() throws Exception {
        File root = Vault.root(this);
        File marker = new File(root, "voice.db-wal");
        check(marker.createNewFile(), "synthetic WAL");
        try {
            Vault.databasePassword(this);
            throw new AssertionError("must not recreate key for a WAL");
        } catch (IllegalStateException expected) {
            check(!new File(root, "database-key.bin").exists(), "missing password remains missing");
        }
        check(marker.delete(), "remove test marker");

        PinStore pins = new PinStore(this);
        char[] first = {'3', '5', '4', '8', '1', '7'};
        char[] next = {'2', '8', '7', '6', '5', '4'};
        try {
            pins.set(first, GateSession.epoch(), false);
            check(!pins.verify(next) && pins.verify(first), "PIN verify");
            GateSession.unlock();
            long stale = GateSession.epoch();
            GateSession.lock();
            GateSession.unlock();
            try {
                pins.set(next, stale, true);
                throw new AssertionError("stale replacement accepted");
            } catch (SecurityException expected) {
            }
            check(pins.verify(first), "old PIN still valid");
            pins.set(next, GateSession.epoch(), true);
            check(!pins.verify(first) && pins.verify(next), "PIN update");
        } finally {
            Arrays.fill(first, '\0');
            Arrays.fill(next, '\0');
        }
        Log.i(TAG, "PASS stale change rejected and explicit PIN change accepted");

        File old = getDatabasePath("voice.db");
        try (android.database.sqlite.SQLiteDatabase db =
                openOrCreateDatabase("voice.db", MODE_PRIVATE, null)) {
            db.enableWriteAheadLogging();
            db.execSQL(
                    "CREATE TABLE records(id INTEGER PRIMARY KEY,n TEXT,f REAL,extra BLOB,other"
                            + " TEXT)");
            db.execSQL(
                    "INSERT INTO records VALUES(1,?,1.25,?,NULL)",
                    new Object[] {TEXT, new byte[] {17, 0, 99}});
            db.setVersion(9);
        }
        File dir = new File(getFilesDir(), "recordings");
        check(dir.mkdir(), "create legacy recordings");
        File legacy = new File(dir, ID + ".wav");
        Files.write(legacy.toPath(), wave());
        File chat = new File(getFilesDir(), "chat.json");
        Files.write(chat.toPath(), CHAT);
        check(
                getSharedPreferences("server", MODE_PRIVATE)
                        .edit()
                        .putInt("threads", 3)
                        .putString("prompt", TEXT)
                        .commit(),
                "legacy preferences");

        try {
            VaultMigration.run(
                    this,
                    progress -> {
                        if (!legacy.exists() && chat.exists()) throw new InterruptedIOException();
                    });
            throw new AssertionError("missing interruption");
        } catch (InterruptedIOException expected) {
        }
        check(
                !Vault.ready(this) && chat.exists() && !old.exists() && !legacy.exists(),
                "partial transfer");
        check(
                Vault.audio(this, ID).isFile() && new File(root, "voice.db").isFile(),
                "durable encrypted media");
        Log.i(TAG, "PASS migrated legacy database and WAV, then stopped before history");
        VaultMigration.run(this, progress -> {});
        check(Vault.ready(this) && !chat.exists(), "ready only after verified history");
        check(
                getSharedPreferences("server", MODE_PRIVATE).getAll().isEmpty(),
                "old preferences cleared");
    }

    private static byte[] wave() {
        int n = SAMPLES * 2;
        ByteBuffer b = ByteBuffer.allocate(44 + n).order(ByteOrder.LITTLE_ENDIAN);
        b.put("RIFF".getBytes(StandardCharsets.US_ASCII)).putInt(36 + n);
        b.put("WAVEfmt ".getBytes(StandardCharsets.US_ASCII)).putInt(16);
        b.putShort((short) 1).putShort((short) 1).putInt(16000).putInt(32000);
        b.putShort((short) 2)
                .putShort((short) 16)
                .put("data".getBytes(StandardCharsets.US_ASCII))
                .putInt(n);
        return b.array();
    }

    private void verify() throws Exception {
        VaultMigration.run(
                this,
                progress -> {
                    throw new AssertionError("unexpected new migration");
                });
        check(Arrays.equals(CHAT, Vault.read(this, "chat.bin", 1024)), "history");
        JSONObject server =
                new JSONObject(
                        new String(Vault.read(this, "server.bin", 65536), StandardCharsets.UTF_8));
        check(
                server.getInt("threads") == 3
                        && server.getString("prompt").equals(TEXT)
                        && server.getString("apiKey").length() > 20,
                "preferences");
        SecretKey key = Vault.key(this);
        check(key == Vault.key(this) && key.getEncoded() == null, "non-exportable Keystore handle");
        try (ChunkedFile content = new ChunkedFile(Vault.audio(this, ID), false, key)) {
            check(content.length() == 2L * SAMPLES, "audio length");
            byte[] data = new byte[13111];
            long pos = 0;
            int count;
            while ((count = content.read(pos, data, 0, data.length)) > 0) {
                for (int i = 0; i < count; i++) check(data[i] == 0, "test silence");
                pos += count;
            }
            check(pos == 2L * SAMPLES, "all audio verified");
        }
        byte[] password = Vault.databasePassword(this);
        try (SQLiteDatabase db =
                        SQLiteDatabase.openDatabase(
                                Vault.database(this).getAbsolutePath(),
                                password,
                                null,
                                SQLiteDatabase.OPEN_READONLY,
                                Vault.KEEP_DATABASE,
                                null);
                Cursor c = db.rawQuery("SELECT * FROM records", new String[0])) {
            check(
                    db.getVersion() == 9
                            && c.moveToFirst()
                            && c.getInt(0) == 1
                            && TEXT.equals(c.getString(1))
                            && c.getDouble(2) == 1.25
                            && Arrays.equals(c.getBlob(3), new byte[] {17, 0, 99})
                            && c.isNull(4)
                            && !c.moveToNext(),
                    "encrypted schema and content");
        } finally {
            Arrays.fill(password, (byte) 0);
        }
        Log.i(
                TAG,
                "PASS authenticated media, chat, preferences, Keystore and SQLCipher version and"
                        + " rows");
    }
}
