package dev.pocketllama.voice;

import android.content.Context;

import dev.pocketllama.models.BundledAssets;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;

/** GigaAM and Silero are bundled. Extract CAM++ only when the recording uses that engine. */
public final class SpeechAssets {
    private SpeechAssets() {}

    public static File prepare(Context c) throws Exception {
        return prepare(c, true, () -> {});
    }

    public static File prepare(Context c, boolean includeCam) throws Exception {
        return prepare(c, includeCam, () -> {});
    }

    static File prepare(Context c, boolean includeCam, BundledAssets.Check check) throws Exception {
        return prepare(c, includeCam, true, check);
    }

    static File prepare(Context c, boolean includeCam, boolean includeGigaAm,
            BundledAssets.Check check) throws Exception {
        File dir = new File(c.getFilesDir(), "speech-models-v1");
        BundledAssets bundle =
                new BundledAssets(
                        dir,
                        name -> c.getAssets().open("speech/" + name),
                        check,
                        64L * 1024 * 1024,
                        "Недостаточно места для речевых моделей (нужно около 310 МБ)");
        JSONArray files = bundle.manifest().getJSONArray("files");
        boolean asr = false, tokens = false, vad = false, cam = false;
        for (int i = 0; i < files.length(); i++) {
            JSONObject entry = files.getJSONObject(i);
            String name = entry.getString("name");
            if (!includeCam && name.equals("campplus.onnx")) continue;
            if (!includeGigaAm && (name.equals("gigaam-v4.int8.onnx") || name.equals("tokens.txt")))
                continue;
            bundle.install(entry, BundledAssets.Validation.INSTALL_RECEIPT);
            asr |= name.equals("gigaam-v4.int8.onnx");
            tokens |= name.equals("tokens.txt");
            vad |= name.equals("silero.onnx");
            cam |= name.equals("campplus.onnx");
        }
        if (includeGigaAm && (!asr || !tokens) || !vad || includeCam && !cam)
            throw new java.io.IOException("Некорректный пакет моделей");
        if (!includeGigaAm) return dir;
        // Only remove obsolete, app-extracted model files after a verified v4 install.
        // The encrypted database, audio and completed transcriptions live elsewhere.
        discardCachedModel(dir, "gigaam.int8.onnx");
        discardCachedModel(dir, "tokens.tsv");
        File oldEnglish = new File(c.getFilesDir(), "moonshine-medium-en-v1");
        if (oldEnglish.isDirectory()) {
            for (String name :
                    new String[] {
                        "adapter.ort",
                        "cross_kv.ort",
                        "decoder_kv.ort",
                        "decoder_kv_with_attention.ort",
                        "encoder.ort",
                        "frontend.model.ort",
                        "frontend.weights.ort",
                        "streaming_config.json",
                        "tokenizer.bin"
                    }) {
                discardCachedModel(oldEnglish, name);
            }
        }
        return dir;
    }

    private static void discardCachedModel(File dir, String name) {
        for (String suffix : new String[] {"", ".ok", ".part"})
            new File(dir, name + suffix).delete();
    }
}
