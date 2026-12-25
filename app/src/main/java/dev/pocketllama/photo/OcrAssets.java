package dev.pocketllama.photo;

import android.content.Context;

import dev.pocketllama.models.BundledAssets;

import org.json.JSONArray;

import java.io.File;

public final class OcrAssets {
    private OcrAssets() {}

    public static File prepare(Context c) throws Exception {
        return prepare(c, () -> {});
    }

    static File prepare(Context c, BundledAssets.Check check) throws Exception {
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
            bundle.install(files.getJSONObject(i), BundledAssets.Validation.DIGEST);
        }
        return dir;
    }
}
