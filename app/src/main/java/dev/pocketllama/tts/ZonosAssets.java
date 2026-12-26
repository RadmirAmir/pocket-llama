package dev.pocketllama.tts;

import android.app.ActivityManager;
import android.content.Context;

import dev.pocketllama.models.BundledAssets;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.util.function.BooleanSupplier;

/** Public assets only. The encoder can be installed and run without loading the synthesizer. */
final class ZonosAssets {
    static final int RATE = ZonosPolicy.RATE;
    static final long RESERVE_MIB = 1450;
    private static final String ROOT = "zonos/";

    private ZonosAssets() {}

    static synchronized boolean recommended(Context context) throws Exception {
        ActivityManager manager = context.getSystemService(ActivityManager.class);
        ActivityManager.MemoryInfo memory = new ActivityManager.MemoryInfo();
        manager.getMemoryInfo(memory);
        if (manager.isLowRamDevice()
                || memory.lowMemory
                || memory.availMem < memory.threshold + RESERVE_MIB * 1024 * 1024) return false;
        if (!new File(context.getApplicationInfo().nativeLibraryDir, "libpocket_zonos.so").isFile())
            return false;
        try {
            File directory = new File(context.getNoBackupFilesDir(), "zonos3-mini");
            // New profiles also need enough room for a later synthesis audition.
            JSONArray files =
                    bundle(context, directory, () -> false).manifest().getJSONArray("files");
            long missing = 0;
            for (int i = 0; i < files.length(); i++) {
                JSONObject entry = files.getJSONObject(i);
                File target = new File(directory, entry.getString("name"));
                missing =
                        Math.addExact(
                                missing,
                                ZonosPolicy.additionalBytes(target, entry.getLong("bytes")));
            }
            return ZonosPolicy.fits(context.getNoBackupFilesDir().getUsableSpace(), missing);
        } catch (FileNotFoundException absent) {
            return false;
        }
    }

    private static BundledAssets bundle(
            Context context, File directory, BooleanSupplier cancelled) {
        return new BundledAssets(
                directory,
                name -> context.getAssets().open(ROOT + name),
                () -> {
                    if (cancelled.getAsBoolean()) throw new InterruptedException();
                },
                ZonosPolicy.DISK_RESERVE,
                "Недостаточно места для модели озвучки");
    }

    static synchronized File prepare(
            Context context,
            boolean encoder,
            BooleanSupplier cancelled,
            BundledAssets.Progress progress)
            throws Exception {
        File directory = new File(context.getNoBackupFilesDir(), "zonos3-mini");
        BundledAssets bundle = bundle(context, directory, cancelled);
        JSONObject spec = bundle.manifest();
        if (spec.getInt("sampleRate") != RATE) throw new IOException();
        JSONArray files = spec.getJSONArray("files");
        int count = 0;
        for (int i = 0; i < files.length(); ++i) {
            JSONObject entry = files.getJSONObject(i);
            if (encoder != "spk-encoder.gguf".equals(entry.getString("name"))) continue;
            bundle.install(entry, BundledAssets.Validation.INSTALL_RECEIPT, progress);
            count++;
        }
        if (count != (encoder ? 1 : 4)) throw new IOException();
        return directory;
    }
}
