package dev.pocketllama;

import android.app.Application;
import android.content.Context;
import android.content.res.AssetManager;
import android.content.res.Configuration;
import android.util.AtomicFile;

import org.json.JSONObject;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

/** Local UI language only. Never translate documents, transcripts or user messages. */
public final class I18n {
    private static volatile File preference;
    private static AssetManager assets;
    private static volatile boolean writer;
    private static volatile String language = "ru";
    private static volatile Dictionary translations;
    private static long modified = -1;

    private I18n() {}

    public static synchronized void initialize(Context c) {
        if (preference != null) return;
        assets = c.getAssets();
        writer = c.getPackageName().equals(Application.getProcessName());
        File file = new File(c.getNoBackupFilesDir(), "interface-language");
        refresh(file);
        preference = file;
    }

    public static String language() {
        File file = preference;
        // Only the main process writes the preference. OCR, speech and
        // video workers still observe changes from other processes.
        return file == null || writer ? language : refresh(file);
    }

    private static synchronized String refresh(File file) {
        long stamp = file.lastModified();
        if (stamp != modified) {
            try (InputStream input = new AtomicFile(file).openRead()) {
                String value = new String(read(input, 16), StandardCharsets.US_ASCII).trim();
                language = value.equals("en") ? "en" : "ru";
            } catch (IOException e) {
                language = "ru";
            }
            modified = stamp;
        }
        return language;
    }

    public static synchronized void setLanguage(String value) throws IOException {
        if (!"en".equals(value) && !"ru".equals(value))
            throw new IllegalArgumentException("Unsupported interface language");
        if (preference == null) throw new IOException("Interface preferences are unavailable");
        if ("en".equals(value)) english();
        AtomicFile file = new AtomicFile(preference);
        FileOutputStream out = null;
        try {
            out = file.startWrite();
            out.write(value.getBytes(StandardCharsets.US_ASCII));
            file.finishWrite(out);
        } catch (IOException e) {
            if (out != null) file.failWrite(out);
            throw e;
        }
        modified = preference.lastModified();
        language = value;
    }

    static final class Dictionary {
        final String json;
        final Map<String, String> values;
        final List<String> phrases;

        Dictionary(String source) throws Exception {
            json = source;
            JSONObject object = new JSONObject(source);
            Map<String, String> map = new LinkedHashMap<>();
            for (Iterator<String> it = object.keys(); it.hasNext(); ) {
                String key = it.next();
                map.put(key, object.getString(key));
            }
            values = Collections.unmodifiableMap(map);
            ArrayList<String> ordered = new ArrayList<>(map.keySet());
            // Short labels can be parts of words. Keep just the space-prefixed download unit.
            ordered.removeIf(k -> (k.length() < 5 && !k.equals(" МБ")) || k.equals(map.get(k)));
            ordered.sort((a, b) -> Integer.compare(b.length(), a.length()));
            phrases = Collections.unmodifiableList(ordered);
        }

        String status(String source) {
            String exact = values.get(source);
            if (exact != null) return exact;
            if (!containsCyrillic(source)) return source;
            for (String phrase : phrases) {
                if (source.indexOf(phrase) < 0) continue;
                source = source.replace(phrase, values.get(phrase));
                if (!containsCyrillic(source)) break;
            }
            return source;
        }

        private static boolean containsCyrillic(String value) {
            for (int i = 0; i < value.length(); i++) {
                char c = value.charAt(i);
                if (c >= 0x400 && c <= 0x4ff) return true;
            }
            return false;
        }
    }

    private static Dictionary english() {
        Dictionary result = translations;
        if (result != null) return result;
        synchronized (I18n.class) {
            if (translations != null) return translations;
            try (InputStream in = assets.open("i18n-en.json")) {
                return translations =
                        new Dictionary(new String(read(in, 1024 * 1024), StandardCharsets.UTF_8));
            } catch (Exception e) {
                throw new IllegalStateException("Cannot load local interface translations", e);
            }
        }
    }

    public static String dictionary() {
        return preference == null ? "{}" : english().json;
    }

    private static byte[] read(InputStream input, int limit) throws IOException {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        byte[] buffer = new byte[Math.min(limit, 8192)];
        int n;
        while ((n = input.read(buffer)) != -1) {
            if (output.size() + n > limit) throw new IOException("Interface asset is too large");
            output.write(buffer, 0, n);
        }
        return output.toByteArray();
    }

    public static String t(String source) {
        return source != null && language().equals("en")
                ? english().values.getOrDefault(source, source)
                : source;
    }

    /** Only for application status/error text. */
    public static String status(String source) {
        return source == null || !language().equals("en") ? source : english().status(source);
    }

    public static Context wrap(Context base) {
        Configuration config = new Configuration(base.getResources().getConfiguration());
        config.setLocale(Locale.forLanguageTag(language()));
        return base.createConfigurationContext(config);
    }
}
