package dev.pocketllama.photo;

import android.content.Context;

import dev.pocketllama.models.BundledAssets;

import org.json.JSONArray;

import java.io.File;

public final class OcrAssets {
    private OcrAssets() {}

    public static File prepare(Context c) throws Exception {
        return prepare(c, false, () -> {});
    }

    static File prepare(Context c, boolean english, BundledAssets.Check check) throws Exception {
        File dir = new File(c.getNoBackupFilesDir(), "ocr-models-v1");
        BundledAssets bundle =
                new BundledAssets(
                        dir,
                        name -> c.getAssets().open("ocr/" + name),
                        check,
                        32L * 1024 * 1024,
                        "Недостаточно места для OCR");
        JSONArray files = bundle.manifest().getJSONArray("files");
        for (int i = 0; i < files.length(); i++) {
            String name = files.getJSONObject(i).getString("name");
            // Only the detector is shared. Skip the unused recognizer group on disk too.
            if ("det.onnx".equals(name) || name.startsWith("english") == english)
                bundle.install(files.getJSONObject(i), BundledAssets.Validation.DIGEST);
        }
        return dir;
    }
}
