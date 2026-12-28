package dev.pocketllama.models;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.IOException;
import java.util.Map;

/** User-installed speech data only. Executable code is delivered in the signed application. */
public final class TinyAsrModels {
    private TinyAsrModels() {}

    static File root(Context context) {
        File dir = new File(context.getNoBackupFilesDir(), "tinyasr");
        dir.mkdirs();
        return dir;
    }

    public static boolean available(Context c) {
        return new File(c.getApplicationInfo().nativeLibraryDir, "libtinyasr_cli.so").canExecute();
    }

    public static boolean supported(String language) {
        return TinyAsrPack.forLanguage(language) != null;
    }

    public static String nativeLanguage(String language) {
        if (!supported(language)) throw new IllegalArgumentException("Выберите язык TinyASR");
        return "zh".equals(language) ? "zh-Hans" : language;
    }

    public static boolean installed(Context c, String language) {
        TinyAsrPack pack = TinyAsrPack.forLanguage(language);
        return pack != null && available(c) && pack.installed(root(c));
    }

    public static File prepare(Context c, String language, BundledAssets.Check check) throws Exception {
        TinyAsrPack pack = TinyAsrPack.forLanguage(language);
        if (pack == null || !available(c) || !pack.installed(root(c)))
            throw new IOException("Загрузите языковой пакет TinyASR в настройках");
        return pack.checked(root(c), check);
    }

    public static File vad(Context c) throws Exception {
        BundledAssets files = new BundledAssets(root(c), name -> c.getAssets().open("tinyasr/" + name),
                () -> { if (Thread.currentThread().isInterrupted()) throw new InterruptedException(); },
                0, "Недостаточно места для установки TinyASR");
        return files.install(new JSONObject().put("name", "silero.onnx")
                        .put("bytes", 2204103)
                        .put("sha256", "f6f4407b41e05e277e7f5cfd9b9ae957b1dfe763c6076a934734c0b448e09b31"),
                BundledAssets.Validation.DIGEST);
    }

    public static String source(String id) {
        TinyAsrPack p = TinyAsrPack.byId(id);
        return p == null ? null : p.source;
    }

    private static SharedPreferences preferences(Context c) {
        return c.getSharedPreferences("speech-mode", Context.MODE_PRIVATE);
    }

    public static JSONObject savePreference(Context c, JSONObject args) throws Exception {
        String engine = args.getString("asr_engine");
        String code = args.optString("asr_language");
        if ("gigaam-v4-ctc".equals(engine)) code = "";
        else if (!"tinyasr".equals(engine) || !available(c) || !supported(code))
            throw new IOException("Выберите язык TinyASR");
        preferences(c).edit().putString("fastLanguage", code).apply();
        return preference(c);
    }

    static JSONObject preference(Context c) throws Exception {
        String code = preferences(c).getString("fastLanguage", "");
        if (!supported(code) || !available(c)) code = "";
        return new JSONObject().put("asr_engine", code.isEmpty() ? "gigaam-v4-ctc" : "tinyasr")
                .put("asr_language", code);
    }

    public static void remove(Context c, String id) throws Exception {
        TinyAsrPack pack = TinyAsrPack.byId(id);
        if (pack == null || !available(c)) throw new IOException("Модель недоступна");
        ModelDownloadService.removeSpeech(c, pack);
        if (pack.languages.contains(preferences(c).getString("fastLanguage", "")))
            preferences(c).edit().remove("fastLanguage").apply();
    }

    static JSONArray snapshot(Context c, Map<String, JSONObject> jobs, long available) throws Exception {
        JSONArray result = new JSONArray();
        if (!available(c)) return result;
        File dir = root(c);
        for (TinyAsrPack p : TinyAsrPack.ALL) {
            JSONObject job = jobs.get(p.id);
            boolean active = job != null && job.optBoolean("active");
            boolean installed = p.installed(dir);
            long partial = installed ? 0 : p.offset(dir);
            if (job != null && !active && !installed)
                job.put("done", partial).put("total", p.bytes);
            result.put(new JSONObject().put("id", p.id)
                    .put("title", "TinyASR · " + String.join(" / ", p.languages).toUpperCase(java.util.Locale.ROOT))
                    .put("languages", new JSONArray(p.languages)).put("installed", installed)
                    .put("bytes", p.bytes).put("diskBytes", p.plainBytes)
                    .put("partial", partial).put("compatible", true)
                    .put("hasSpace", active || installed || available >= p.bytes - partial + p.plainBytes)
                    .put("license", "GPL-3.0-or-later").put("source", p.source));
        }
        return result;
    }
}
