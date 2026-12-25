package dev.pocketllama.security;

import android.content.Context;
import android.security.keystore.*;

import dev.pocketllama.photo.EncryptedFiles;

import java.io.*;
import java.nio.channels.FileLock;
import java.security.*;
import java.util.Arrays;

import javax.crypto.*;
import javax.crypto.SecretKey;

/** Device-bound encryption shared by data stores; app PIN is a separate UI access control. */
public final class Vault {
    private static final String ALIAS = "pocket.private.photos.v1";
    public static final net.zetetic.database.DatabaseErrorHandler KEEP_DATABASE =
            (db, error) -> {
                throw new IllegalStateException(
                        "База не открыта. Зашифрованные данные сохранены; автоматического удаления"
                            + " нет");
            };

    private Vault() {}

    private static File ensureDirectory(File dir, String reason) {
        if (!dir.isDirectory() && !dir.mkdirs() && !dir.isDirectory())
            throw new IllegalStateException(reason);
        return dir;
    }

    public static File root(Context c) {
        return ensureDirectory(
                new File(c.getNoBackupFilesDir(), "vault-v1"),
                "Не удалось открыть защищённое хранилище");
    }

    // A non-exportable AndroidKeystore handle per process. Never cache a
    // plaintext database password or a per-recording key here.
    private static volatile SecretKey handle;

    public static SecretKey key(Context c) throws Exception {
        SecretKey previous = handle;
        return previous != null ? previous : openKey(c);
    }

    private static synchronized SecretKey openKey(Context c) throws Exception {
        if (handle != null) return handle;
        File root = root(c);
        try (RandomAccessFile f = new RandomAccessFile(new File(root, "key.lock"), "rw");
                FileLock lock = f.getChannel().lock()) {
            KeyStore store = KeyStore.getInstance("AndroidKeyStore");
            store.load(null);
            Key current = store.getKey(ALIAS, null);
            if (current instanceof SecretKey) return handle = (SecretKey) current;
            // Never silently replace a lost key for an existing vault.
            if (current != null
                    || store.containsAlias(ALIAS)
                    || hasSealedFiles(root)
                    || hasEntries(new File(c.getNoBackupFilesDir(), "private-photos-v1")))
                throw new IOException("Ключ Android Keystore недоступен. Данные не удалены");
            KeyGenerator generator =
                    KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
            generator.init(
                    new KeyGenParameterSpec.Builder(
                                    ALIAS,
                                    KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                            .setKeySize(256)
                            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                            .setRandomizedEncryptionRequired(true)
                            .build());
            return handle = generator.generateKey();
        }
    }

    private static boolean hasEntries(File dir) {
        if (!dir.exists()) return false;
        String[] list = dir.list((parent, name) -> !name.endsWith(".lock"));
        return list == null || list.length > 0;
    }

    private static boolean hasSealedFiles(File root) {
        File[] files = root.listFiles();
        if (files == null) return true;
        for (File file : files) {
            if (file.isDirectory()) {
                if (hasEntries(file)) return true;
            } else if (!file.getName().endsWith(".lock")) return true;
        }
        return false;
    }

    public static void write(Context c, String name, byte[] bytes) throws Exception {
        EncryptedFiles.write(new File(root(c), name), key(c), "vault/" + name, bytes);
    }

    public static byte[] read(Context c, String name, int limit) throws Exception {
        return EncryptedFiles.read(new File(root(c), name), key(c), "vault/" + name, limit);
    }

    public static boolean ready(Context c) {
        return new File(root(c), "ready.bin").isFile();
    }

    public static void requireReady(Context c) {
        if (!ready(c))
            throw new IllegalStateException(
                    "Сначала откройте Pocket, задайте код и завершите защиту данных");
    }

    public static File database(Context c) {
        requireReady(c);
        return new File(root(c), "voice.db");
    }

    // All three stores and both migration paths request the password before
    // opening SQLCipher. Load once per process under the password lock, off the
    // launcher path. A failed load must never create a replacement key.
    private static boolean databaseRuntimeLoaded;

    private static void loadDatabaseRuntime() {
        if (databaseRuntimeLoaded) return;
        try {
            net.zetetic.database.Logger.setTarget(new net.zetetic.database.NoopTarget());
            System.loadLibrary("sqlcipher");
            databaseRuntimeLoaded = true;
        } catch (LinkageError failure) {
            throw new IllegalStateException("Не удалось открыть защиту. Данные сохранены.", failure);
        }
    }

    public static synchronized byte[] databasePassword(Context c) {
        loadDatabaseRuntime();
        try {
            File dir = root(c);
            File file = new File(dir, "database-key.bin");
            if (!file.exists()) {
                // Other Android processes may start between the check and the write.
                try (RandomAccessFile f =
                                new RandomAccessFile(new File(dir, "database-key.lock"), "rw");
                        FileLock ignored = f.getChannel().lock()) {
                    if (!file.exists()) createPassword(c, dir);
                }
            }
            return read(c, "database-key.bin", 128);
        } catch (Exception e) {
            throw new IllegalStateException("Не удалось открыть ключ базы. Данные сохранены", e);
        }
    }

    private static void createPassword(Context c, File dir) throws Exception {
        String[] names = dir.list();
        if (names == null) throw new IOException("Ключ существующей базы недоступен");
        for (String name : names) {
            if (name.equals("ready.bin")
                    || name.startsWith("voice.db")
                    || name.startsWith("notes.db")
                    || name.startsWith("knowledge.db"))
                throw new IOException("Ключ существующей базы недоступен");
        }
        byte[] entropy = new byte[32], encoded = new byte[64];
        try {
            new SecureRandom().nextBytes(entropy);
            for (int i = 0; i < entropy.length; i++) {
                encoded[2 * i] = (byte) Character.forDigit((entropy[i] >>> 4) & 15, 16);
                encoded[2 * i + 1] = (byte) Character.forDigit(entropy[i] & 15, 16);
            }
            write(c, "database-key.bin", encoded);
        } finally {
            Arrays.fill(entropy, (byte) 0);
            Arrays.fill(encoded, (byte) 0);
        }
    }

    public static File audio(Context c, String id) {
        if (id == null || !id.matches("[a-f0-9-]{36}"))
            throw new IllegalArgumentException("Некорректная запись");
        File dir = ensureDirectory(new File(root(c), "audio"), "Нет места для аудио");
        return new File(dir, id + ".pka");
    }
}
