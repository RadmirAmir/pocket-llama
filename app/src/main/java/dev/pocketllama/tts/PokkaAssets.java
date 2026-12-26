package dev.pocketllama.tts;

import android.content.Context;

import dev.pocketllama.models.BundledAssets;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.IOException;
import java.util.function.BooleanSupplier;

/** Copy only public model assets. There is no text or audio cache. */
final class PokkaAssets {
    private static final String SOURCE = "pokka/";
    private static File ready;
    private static Installed[] installed;

    private static final class Installed {
        final File file;
        final long bytes, modified;

        Installed(File file) {
            this.file = file;
            bytes = file.length();
            modified = file.lastModified();
        }

        boolean current() {
            return file.isFile() && file.length() == bytes && file.lastModified() == modified;
        }
    }

    private static boolean current(File directory) {
        if (!directory.equals(ready) || installed == null) return false;
        for (Installed item : installed) if (!item.current()) return false;
        return true;
    }

    private PokkaAssets() {}

    static Process start(Context context, File bundle, String operation) throws IOException {
        return start(context, bundle, operation, false);
    }

    static Process start(Context context, File bundle, String operation, boolean zonos)
            throws IOException {
        File executable =
                new File(
                        context.getApplicationInfo().nativeLibraryDir,
                        zonos ? "libpocket_zonos.so" : "libpocket_pokka.so");
        ProcessBuilder builder =
                new ProcessBuilder(executable.getAbsolutePath(), bundle.getAbsolutePath());
        if (!operation.isEmpty()) builder.command().add(operation);
        builder.directory(context.getFilesDir());
        if (!zonos)
            builder.environment()
                    .put(
                            "RAYON_NUM_THREADS",
                            Runtime.getRuntime().availableProcessors() >= 6 ? "3" : "2");
        builder.redirectError(new File("/dev/null"));
        return builder.start();
    }

    static synchronized File prepare(Context context, BooleanSupplier cancelled) throws Exception {
        if (cancelled.getAsBoolean()) throw new InterruptedException();
        File dir = new File(context.getNoBackupFilesDir(), "pokka-mini");
        if (current(dir)) return dir;
        BundledAssets bundle =
                new BundledAssets(
                        dir,
                        name ->
                                context.getAssets()
                                        .open(
                                                SOURCE
                                                        + (name.endsWith(".gz")
                                                                ? name + ".pokka"
                                                                : name)),
                        () -> {
                            if (cancelled.getAsBoolean()) throw new InterruptedException();
                        },
                        32L * 1024 * 1024,
                        "Недостаточно места для модели озвучки");
        JSONObject spec = bundle.manifest();
        if (spec.getInt("sampleRate") != 24000) throw new IOException();
        JSONArray files = spec.getJSONArray("files");
        if (files.length() == 0) throw new IOException();
        Installed[] entries = new Installed[files.length()];
        for (int i = 0; i < files.length(); i++) {
            File target = bundle.install(files.getJSONObject(i), BundledAssets.Validation.DIGEST);
            entries[i] = new Installed(target);
        }
        ready = dir;
        installed = entries;
        return dir;
    }
}
