package dev.pocketllama.security;

import android.content.*;
import android.database.Cursor;

import dev.pocketllama.core.Digests;

import net.zetetic.database.sqlcipher.SQLiteDatabase;

import org.json.*;

import java.io.*;
import java.nio.channels.FileLock;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.*;
import java.util.*;

import javax.crypto.SecretKey;

/** Resumable migration: verify a committed encrypted copy before deleting each legacy source. */
public final class VaultMigration {
    public interface Progress {
        void update(String text) throws Exception;
    }

    private VaultMigration() {}

    public static synchronized void run(Context c, Progress p) throws Exception {
        if (Vault.ready(c)) {
            Vault.read(c, "ready.bin", 4096);
            byte[] password = Vault.databasePassword(c);
            try {
                File existing = new File(Vault.root(c), "voice.db");
                if (existing.exists())
                    try (SQLiteDatabase db =
                            SQLiteDatabase.openDatabase(
                                    existing.getAbsolutePath(),
                                    password,
                                    null,
                                    SQLiteDatabase.OPEN_READONLY,
                                    Vault.KEEP_DATABASE,
                                    null)) {
                        db.getVersion();
                    }
            } finally {
                Arrays.fill(password, (byte) 0);
            }
            return;
        }
        try (RandomAccessFile lockFile =
                        new RandomAccessFile(new File(Vault.root(c), "migration.lock"), "rw");
                FileLock lock = lockFile.getChannel().lock()) {
            if (Vault.ready(c)) return;
            p.update("Защищаем расшифровки и конспекты…");
            byte[] databaseKey = Vault.databasePassword(c);
            Arrays.fill(databaseKey, (byte) 0);
            database(c);
            File oldDir = new File(c.getFilesDir(), "recordings");
            File[] audio = oldDir.listFiles(File::isFile);
            if (audio != null) {
                Arrays.sort(audio, Comparator.comparing(File::getName));
                int done = 0;
                for (File source : audio) {
                    p.update("Защищаем аудио · " + (++done) + " / " + audio.length);
                    boolean wav = source.getName().matches("[a-f0-9-]{36}\\.wav");
                    File target =
                            wav
                                    ? Vault.audio(c, source.getName().substring(0, 36))
                                    : orphan(c, source.getName());
                    migrateStream(source, target, Vault.key(c), wav);
                    delete(source);
                }
            }
            p.update("Защищаем историю чата и настройки…");
            chat(c);
            preferences(c);
            for (String name : new String[] {"chat.json.part", "server.key"}) {
                File f = new File(c.getFilesDir(), name);
                if (f.exists()) {
                    if (name.endsWith(".part"))
                        migrateStream(f, orphan(c, name), Vault.key(c), false);
                    delete(f);
                }
            }
            // All referenced user content is now encrypted. The existing photo vault already uses
            // this Keystore alias.
            Vault.write(
                    c,
                    "ready.bin",
                    "Pocket vault v1; migration verified".getBytes(StandardCharsets.UTF_8));
        }
    }

    private static File orphan(Context c, String name) throws Exception {
        File dir = new File(Vault.root(c), "recovered");
        if (!dir.isDirectory() && !dir.mkdirs()) throw new IOException("Нет места для переноса");
        return new File(dir, Digests.text(name) + ".pkb");
    }

    private static void delete(File f) throws IOException {
        if (f.exists() && !f.delete())
            throw new IOException(
                    "Защищённая копия проверена, но старый файл пока не удалён. Повторите перенос");
    }

    public static void migrateStream(File source, File target, SecretKey key, boolean wav)
            throws Exception {
        if (!target.isFile()) {
            File part = new File(target.getParentFile(), target.getName() + ".pending");
            // A killed migration may already own disk space in the staging file.
            if (target.getParentFile().getUsableSpace()
                    < source.length() - part.length() + 32 * 1024 * 1024L)
                throw new IOException(
                        "Для безопасного переноса нужно свободное место размером с одну запись и"
                                + " запас 32 МБ");
            Content copied;
            try (ChunkedFile encrypted = new ChunkedFile(part, true, key)) {
                copied = original(source, wav, encrypted);
                encrypted.checkpoint();
            }
            compare(copied, part, key);
            Files.move(part.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE);
        }
        // Always re-read both files before the caller can remove any original.
        // This also covers a restart after rename and a later change to a source.
        compare(original(source, wav, null), target, key);
    }

    private static final class Content {
        final MessageDigest hash = Digests.sha256();
        long bytes;

        void add(byte[] block, int n) {
            hash.update(block, 0, n);
            bytes += n;
        }
    }

    private static Content original(File source, boolean wav, ChunkedFile copy) throws Exception {
        byte[] b = new byte[ChunkedFile.BLOCK];
        Content result = new Content();
        try (InputStream input = wav ? new LegacyWav(source) : new FileInputStream(source)) {
            int n;
            while ((n = input.read(b)) != -1) {
                result.add(b, n);
                if (copy != null) copy.append(b, 0, n);
            }
            return result;
        } finally {
            Arrays.fill(b, (byte) 0);
        }
    }

    private static void compare(Content plain, File target, SecretKey key) throws Exception {
        byte[] b = new byte[ChunkedFile.BLOCK];
        Content actual = new Content();
        try (ChunkedFile encrypted = new ChunkedFile(target, false, key)) {
            if (encrypted.length() != plain.bytes)
                throw new IOException("Длина перенесённой записи отличается. Оригинал сохранён");
            int n;
            while ((n = encrypted.read(actual.bytes, b, 0, b.length)) > 0) actual.add(b, n);
        } finally {
            Arrays.fill(b, (byte) 0);
        }
        if (actual.bytes != plain.bytes
                || !MessageDigest.isEqual(plain.hash.digest(), actual.hash.digest()))
            throw new IOException("Проверка переноса не прошла. Оригинал сохранён");
    }

    private static void database(Context c) throws Exception {
        File old = c.getDatabasePath("voice.db"), target = new File(Vault.root(c), "voice.db");
        if (!old.isFile()) return;
        byte[] password = Vault.databasePassword(c);
        try (SQLiteDatabase source =
                SQLiteDatabase.openDatabase(
                        old.getAbsolutePath(),
                        new byte[0],
                        null,
                        SQLiteDatabase.OPEN_READWRITE,
                        Vault.KEEP_DATABASE,
                        null)) {
            try (Cursor checkpoint =
                    source.rawQuery("PRAGMA wal_checkpoint(TRUNCATE)", new String[0])) {
                while (checkpoint.moveToNext())
                    if (checkpoint.getInt(0) != 0)
                        throw new IOException("Старая база ещё занята. Перезапустите Pocket");
            }
            if (!target.exists()) {
                File part = new File(Vault.root(c), "voice.db.pending");
                // ATTACH inherits OPEN_READWRITE from the legacy connection. It
                // cannot create a missing database. Create only the staging file,
                // never a missing legacy source. Do not replay stale staging WAL.
                for (String suffix : new String[] {"-wal", "-shm", "-journal", ""}) {
                    delete(new File(part.getPath() + suffix));
                }
                Files.createFile(part.toPath());
                source.execSQL("PRAGMA temp_store=MEMORY");
                source.execSQL(
                        "ATTACH DATABASE ? AS protected KEY ?",
                        new Object[] {
                            part.getAbsolutePath(), new String(password, StandardCharsets.US_ASCII)
                        });
                try {
                    source.rawExecSQL("SELECT sqlcipher_export('protected')");
                    source.execSQL("PRAGMA protected.user_version=" + source.getVersion());
                } finally {
                    source.execSQL("DETACH DATABASE protected");
                }
                try (SQLiteDatabase encrypted =
                        SQLiteDatabase.openDatabase(
                                part.getAbsolutePath(),
                                password,
                                null,
                                SQLiteDatabase.OPEN_READWRITE,
                                Vault.KEEP_DATABASE,
                                null)) {
                    verifyDatabase(source, encrypted);
                }
                Files.move(
                        part.toPath(),
                        target.toPath(),
                        StandardCopyOption.ATOMIC_MOVE,
                        StandardCopyOption.REPLACE_EXISTING);
            }
            try (SQLiteDatabase encrypted =
                    SQLiteDatabase.openDatabase(
                            target.getAbsolutePath(),
                            password,
                            null,
                            SQLiteDatabase.OPEN_READWRITE,
                            Vault.KEEP_DATABASE,
                            null)) {
                verifyDatabase(source, encrypted);
            }
        } finally {
            Arrays.fill(password, (byte) 0);
        }
        for (String suffix : new String[] {"-wal", "-shm", "-journal", ""})
            delete(new File(old.getAbsolutePath() + suffix));
    }

    private static void verifyDatabase(SQLiteDatabase a, SQLiteDatabase b) throws Exception {
        try (Cursor cursor = b.rawQuery("PRAGMA cipher_integrity_check", new String[0])) {
            while (cursor.moveToNext())
                if (!cursor.getString(0).equalsIgnoreCase("ok"))
                    throw new IOException("Проверка шифрования базы не прошла");
        }
        try (Cursor cursor = b.rawQuery("PRAGMA integrity_check", new String[0])) {
            if (!cursor.moveToFirst() || !cursor.getString(0).equals("ok"))
                throw new IOException("Проверка базы не прошла");
        }
        if (a.getVersion() != b.getVersion() || !MessageDigest.isEqual(digestDb(a), digestDb(b)))
            throw new IOException("Содержимое перенесённой базы отличается. Оригинал сохранён");
    }

    private static byte[] digestDb(SQLiteDatabase db) throws Exception {
        MessageDigest digest = Digests.sha256();
        java.nio.ByteBuffer length = java.nio.ByteBuffer.allocate(4);
        try (Cursor tables =
                db.rawQuery(
                        "SELECT name FROM sqlite_master WHERE type='table' AND name NOT LIKE"
                                + " 'sqlite_%' ORDER BY name",
                        new String[0])) {
            while (tables.moveToNext()) {
                String name = tables.getString(0);
                digest.update(name.getBytes(StandardCharsets.UTF_8));
                String escaped = name.replace("\"", "\"\"");
                try (Cursor rows =
                        db.rawQuery(
                                "SELECT * FROM \"" + escaped + "\" ORDER BY rowid",
                                new String[0])) {
                    int columns = rows.getColumnCount();
                    while (rows.moveToNext()) {
                        digest.update((byte) 127);
                        for (int i = 0; i < columns; i++) {
                            int type = rows.getType(i);
                            digest.update((byte) type);
                            if (type == Cursor.FIELD_TYPE_NULL) {
                                digest.update(length.putInt(0, 0).array());
                                continue;
                            }
                            byte[] data =
                                    type == Cursor.FIELD_TYPE_BLOB
                                            ? rows.getBlob(i)
                                            : rows.getString(i).getBytes(StandardCharsets.UTF_8);
                            digest.update(length.putInt(0, data.length).array());
                            digest.update(data);
                            Arrays.fill(data, (byte) 0);
                        }
                    }
                }
            }
        }
        return digest.digest();
    }

    private static void chat(Context c) throws Exception {
        File source = new File(c.getFilesDir(), "chat.json");
        if (!source.exists()) return;
        if (source.length() > 12 * 1024 * 1024)
            throw new IOException("Старая история чата слишком велика. Оригинал сохранён");
        byte[] raw = Files.readAllBytes(source.toPath());
        byte[] check = null;
        try {
            new JSONObject(new String(raw, StandardCharsets.UTF_8));
            if (!new File(Vault.root(c), "chat.bin").exists()) Vault.write(c, "chat.bin", raw);
            check = Vault.read(c, "chat.bin", 12 * 1024 * 1024);
            if (!MessageDigest.isEqual(raw, check))
                throw new IOException("Проверка истории чата не прошла");
        } finally {
            Arrays.fill(raw, (byte) 0);
            if (check != null) Arrays.fill(check, (byte) 0);
        }
        delete(source);
    }

    private static void preferences(Context c) throws Exception {
        SharedPreferences prefs = c.getSharedPreferences("server", Context.MODE_PRIVATE);
        if (!new File(Vault.root(c), "server.bin").exists()) {
            JSONObject j = new JSONObject(prefs.getAll());
            if (!j.has("apiKey")) {
                byte[] random = new byte[32];
                try {
                    new SecureRandom().nextBytes(random);
                    j.put(
                            "apiKey",
                            android.util.Base64.encodeToString(
                                    random,
                                    android.util.Base64.URL_SAFE
                                            | android.util.Base64.NO_WRAP
                                            | android.util.Base64.NO_PADDING));
                } finally {
                    Arrays.fill(random, (byte) 0);
                }
            }
            byte[] bytes = j.toString().getBytes(StandardCharsets.UTF_8);
            try {
                if (bytes.length > 65536) throw new IOException("Слишком большой файл");
                Vault.write(c, "server.bin", bytes);
            } finally {
                Arrays.fill(bytes, (byte) 0);
            }
        }
        byte[] bytes = Vault.read(c, "server.bin", 65536);
        try {
            JSONObject sealed = new JSONObject(new String(bytes, StandardCharsets.UTF_8));
            for (Map.Entry<String, ?> entry : prefs.getAll().entrySet()) {
                if (!String.valueOf(entry.getValue())
                        .equals(String.valueOf(sealed.get(entry.getKey()))))
                    throw new IOException("Проверка настроек не прошла");
            }
        } finally {
            Arrays.fill(bytes, (byte) 0);
        }
        if (!prefs.edit().clear().commit())
            throw new IOException("Не удалось очистить прежние настройки");
        File dir = new File(c.getDataDir(), "shared_prefs");
        delete(new File(dir, "server.xml"));
        delete(new File(dir, "server.xml.bak"));
    }
}
