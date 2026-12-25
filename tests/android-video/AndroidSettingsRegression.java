import android.content.Context;

import dev.pocketllama.ConfigStore;
import dev.pocketllama.core.ServerConfig;
import dev.pocketllama.security.EncryptedPreferences;
import dev.pocketllama.security.Vault;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.concurrent.*;

/** Synthetic, isolated app directory and key. Never log a credential. */
public final class AndroidSettingsRegression {
    private static void check(boolean value, String message) {
        if (!value) throw new AssertionError(message);
    }

    public static void run(Context context) throws Exception {
        EncryptedPreferences p = new EncryptedPreferences(context);
        ConfigStore left = new ConfigStore(context), right = new ConfigStore(context);
        ServerConfig config = left.load();
        config.modelName = "probe.gguf";
        config.threads = 3;
        left.save(config);
        EncryptedPreferences.Snapshot prior = p.reload();
        config.threads = 2;
        left.save(config);
        check(
                prior.getInt("threads", 0) == 3 && right.load().threads == 2,
                "settings read has a stable revision");
        ExecutorService pool = Executors.newFixedThreadPool(2);
        String first;
        try {
            CountDownLatch start = new CountDownLatch(1);
            Future<String> a =
                    pool.submit(
                            () -> {
                                start.await();
                                return left.apiKey();
                            });
            Future<String> b =
                    pool.submit(
                            () -> {
                                start.await();
                                return right.apiKey();
                            });
            start.countDown();
            first = a.get(10, TimeUnit.SECONDS);
            check(
                    !first.isEmpty() && first.equals(b.get(10, TimeUnit.SECONDS)),
                    "concurrent first credential must agree");
        } finally {
            pool.shutdownNow();
        }
        File probe = new File(left.modelsDir(), "synthetic.gguf");
        Files.write(probe.toPath(), new byte[] {97, 98, 99});
        String verified = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad";
        left.rememberModelFingerprint(probe, verified);
        check(
                right.modelFingerprint(
                                probe,
                                () -> {
                                    throw new AssertionError("rehashing verified model");
                                })
                        .equals(verified),
                "reuse verified bytes across settings instances");
        long changed = probe.lastModified() + 10000;
        Files.write(probe.toPath(), new byte[] {1, 2, 3});
        check(probe.setLastModified(changed), "advance model timestamp");
        String replaced = right.modelFingerprint(probe, () -> false);
        check(!verified.equals(replaced), "same-size replacement invalidates fingerprint");
        Files.write(probe.toPath(), new byte[] {1, 2, 3, 4});
        check(
                probe.setLastModified(changed)
                        && !replaced.equals(left.modelFingerprint(probe, () -> false)),
                "size invalidation");
        Files.delete(probe.toPath());
        System.out.println(
                "PASS: verified model hash reuse and recheck after timestamp or length change");
        EncryptedPreferences.Editor items = p.edit();
        String stamp = new String(new char[120]).replace('\0', 'x');
        for (int i = 0; i < 650; i++) items.putString("modelHash:" + i, stamp);
        items.apply();
        ConfigStore reopened = new ConfigStore(context);
        check(
                reopened.apiKey().equals(first) && reopened.load().modelName.equals("probe.gguf"),
                "fingerprint cache cannot corrupt server settings");
        byte[] file = Files.readAllBytes(new File(Vault.root(context), "server.bin").toPath());
        check(
                !new String(file, StandardCharsets.ISO_8859_1).contains(first),
                "credential stays encrypted");
        boolean oversized = false;
        try {
            p.edit().putString("extra", new String(new char[65537]).replace('\0', 'z')).apply();
        } catch (IllegalStateException expected) {
            oversized = true;
        }
        check(
                oversized && new ConfigStore(context).apiKey().equals(first),
                "oversize saves leave prior state intact");
        System.out.println(
                "PASS: encrypted settings, concurrent creation, coherent reads, bounded cache and"
                        + " persistence");
    }
}
