package dev.pocketllama.voice;

import android.content.Context;

import dev.pocketllama.models.BundledAssets;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.IOException;

/** Public model weights are bundled. Private recordings stay in PcmFile. */
public final class DiarizationAssets {
    private DiarizationAssets() {}

    public static File prepare(Context context) throws Exception {
        return prepare(context, () -> {});
    }

    static File prepare(Context context, BundledAssets.Check check) throws Exception {
        File dir = new File(context.getFilesDir(), "diarization-models-v1");
        BundledAssets bundle =
                new BundledAssets(
                        dir,
                        name -> context.getAssets().open("diarization/" + name),
                        check,
                        64L * 1024 * 1024,
                        "Недостаточно места для Nemotron (нужно около 170 МБ)");
        JSONObject manifest = bundle.manifest();
        if (!SpeakerDiarization.NEMOTRON.equals(manifest.getString("engine")))
            throw new IOException("Invalid Nemotron model package");
        JSONArray entries = manifest.getJSONArray("files");
        if (entries.length() != 1) throw new IOException("Invalid Nemotron model inventory");
        JSONObject item = entries.getJSONObject(0);
        if (!item.getString("name").matches("[A-Za-z0-9._-]+\\.gguf"))
            throw new IOException("Invalid Nemotron model metadata");
        return bundle.install(item, BundledAssets.Validation.INSTALL_RECEIPT);
    }
}
