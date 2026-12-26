package dev.pocketllama;

import android.content.Context;
import android.util.Base64;

import dev.pocketllama.core.ServerConfig;

import java.io.File;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;

public final class ConfigStore {
    private final Context context;
    private final dev.pocketllama.security.EncryptedPreferences prefs;

    public ConfigStore(Context context) {
        this.context = context.getApplicationContext();
        prefs = new dev.pocketllama.security.EncryptedPreferences(this.context);
    }

    public ServerConfig load() {
        dev.pocketllama.security.EncryptedPreferences.Snapshot current = prefs.reload();
        ServerConfig c = new ServerConfig();
        c.modelName = current.getString("model", "");
        c.projectorName = current.getString("projector", "");
        c.backend = current.getString("backend", "cpu");
        c.contextPerSlot = current.getInt("context", 2048);
        c.slots = current.getInt("slots", 1);
        c.threads = current.getInt("threads", 4);
        c.gpuLayers = current.getInt("gpuLayers", 99);
        c.budgetMiB = current.getInt("budget", 0);
        c.systemReserveMiB = current.getInt("reserve", 1536);
        c.unknownKvMiB = current.getInt("unknownKv", 1024);
        c.port = current.getInt("port", 8080);
        c.cacheK = current.getString("cacheK", "f16");
        c.cacheV = current.getString("cacheV", "f16");
        c.mmap = current.getBoolean("mmap", true);
        c.lan = !DistributionConfig.isPlay(context) && current.getBoolean("lan", false);
        c.stayAwake = current.getBoolean("awake", true);
        c.strictMemory = current.getBoolean("strictMemory", false);
        c.vulkanCompatibility = current.getBoolean("vulkanCompatibility", true);
        c.cpuAcceleration = current.getBoolean("cpuAcceleration", true);
        return c;
    }

    public void save(ServerConfig c) {
        prefs.edit()
                .putString("model", c.modelName)
                .putString("projector", c.projectorName)
                .putString("backend", c.backend)
                .putInt("context", c.contextPerSlot)
                .putInt("slots", c.slots)
                .putInt("threads", c.threads)
                .putInt("gpuLayers", c.gpuLayers)
                .putInt("budget", c.budgetMiB)
                .putInt("reserve", c.systemReserveMiB)
                .putInt("unknownKv", c.unknownKvMiB)
                .putInt("port", c.port)
                .putString("cacheK", c.cacheK)
                .putString("cacheV", c.cacheV)
                .putBoolean("mmap", c.mmap)
                .putBoolean("lan", !DistributionConfig.isPlay(context) && c.lan)
                .putBoolean("awake", c.stayAwake)
                .putBoolean("strictMemory", c.strictMemory)
                .putBoolean("vulkanCompatibility", c.vulkanCompatibility)
                .putBoolean("cpuAcceleration", c.cpuAcceleration)
                .apply();
    }

    // Merge just the selection and its diagnostic fingerprint into the latest
    // encrypted settings revision. Other options may change during a long copy.
    void selectImported(File file, String digest) {
        String name = file.getName();
        if (digest == null) {
            if (!projectorsDir().equals(file.getParentFile())) throw new IllegalArgumentException();
            prefs.edit().putString("projector", name).apply();
            return;
        }
        if (!modelsDir().equals(file.getParentFile()) || !digest.matches("[a-f0-9]{64}"))
            throw new IllegalArgumentException();
        prefs.edit()
                .putString("model", name)
                .putString("projector", "")
                .putString(
                        "modelHash:" + name,
                        file.length() + ":" + file.lastModified() + ":" + digest)
                .apply();
    }

    public File modelsDir() {
        File dir = new File(context.getFilesDir(), "models");
        if (!dir.isDirectory() && !dir.mkdirs())
            throw new IllegalStateException("Нельзя создать папку моделей");
        return dir;
    }

    public String apiKey() {
        return prefs.getOrCreate(
                "apiKey",
                () -> {
                    byte[] bytes = new byte[32];
                    try {
                        new SecureRandom().nextBytes(bytes);
                        return Base64.encodeToString(
                                bytes, Base64.URL_SAFE | Base64.NO_WRAP | Base64.NO_PADDING);
                    } finally {
                        java.util.Arrays.fill(bytes, (byte) 0);
                    }
                });
    }

    public File projectorsDir() {
        File dir = new File(context.getFilesDir(), "projectors");
        if (!dir.isDirectory() && !dir.mkdirs())
            throw new IllegalStateException("Нельзя создать папку mmproj");
        return dir;
    }

    public String modelFingerprint(File file, java.util.function.BooleanSupplier cancelled)
            throws IOException {
        String key = "modelHash:" + file.getName(),
                stamp = file.length() + ":" + file.lastModified() + ":";
        // A download or an import can commit this receipt through another store.
        String cached = prefs.reload().getString(key, "");
        if (cached.startsWith(stamp) && cached.substring(stamp.length()).matches("[a-f0-9]{64}"))
            return cached.substring(stamp.length());
        String hash = dev.pocketllama.core.ModelFingerprint.sha256(file, cancelled);
        prefs.edit().putString(key, stamp + hash).apply();
        return hash;
    }

    /**
     * Reuse the digest of a completed catalog verification or a completed import. This caches
     * diagnostic identity only. It cannot grant a catalog installation receipt.
     */
    public void rememberModelFingerprint(File model, String digest) {
        if (!model.isFile()
                || !model.getParentFile().equals(modelsDir())
                || !digest.matches("[a-f0-9]{64}")) throw new IllegalArgumentException();
        String stamp = model.length() + ":" + model.lastModified() + ":";
        try {
            prefs.edit().putString("modelHash:" + model.getName(), stamp + digest).apply();
        } catch (IllegalStateException unavailable) {
            // Optional cache. The server can always compute it on the next start.
        }
    }

    /** Native server reads its API credential from stdin once; no plaintext key file or argv. */
    public File keyFile() {
        return new File("/proc/self/fd/0");
    }

    public void writeKeyTo(Process process) throws IOException {
        byte[] bytes = (apiKey() + "\n").getBytes(StandardCharsets.UTF_8);
        try (OutputStream output = process.getOutputStream()) {
            output.write(bytes);
            output.flush();
        } finally {
            java.util.Arrays.fill(bytes, (byte) 0);
        }
    }
}
