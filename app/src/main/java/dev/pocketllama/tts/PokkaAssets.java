package dev.pocketllama.tts;

import android.content.Context;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.util.function.BooleanSupplier;

/** Copy only public model assets. There is no text or audio cache. */
final class PokkaAssets {
    private static final String SOURCE = "pokka/";
    private static File ready;
    private PokkaAssets() {}

    static Process start(Context context, File bundle, String operation) throws IOException {
        File executable = new File(context.getApplicationInfo().nativeLibraryDir, "libpocket_pokka.so");
        ProcessBuilder builder = new ProcessBuilder(executable.getAbsolutePath(), bundle.getAbsolutePath());
        if (!operation.isEmpty()) builder.command().add(operation);
        builder.directory(context.getFilesDir());
        builder.environment().put("RAYON_NUM_THREADS", Runtime.getRuntime().availableProcessors() >= 6 ? "3" : "2");
        builder.redirectError(new File("/dev/null"));
        return builder.start();
    }

    static synchronized File prepare(Context context, BooleanSupplier cancelled) throws Exception {
        if (ready != null && ready.isDirectory()) return ready;
        StringBuilder manifest = new StringBuilder();
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(
                context.getAssets().open(SOURCE + "manifest.json"), StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) manifest.append(line);
        }
        JSONObject spec = new JSONObject(manifest.toString());
        if (spec.getInt("sampleRate") != 24000) throw new IOException();
        JSONArray files = spec.getJSONArray("files");
        File dir = new File(context.getNoBackupFilesDir(), "pokka-mini");
        String prefix = dir.getCanonicalPath() + File.separator;
        byte[] buffer = new byte[128 * 1024];
        for (int i = 0; i < files.length(); i++) {
            if (cancelled.getAsBoolean()) throw new InterruptedException();
            JSONObject item = files.getJSONObject(i);
            String name = item.getString("name");
            File out = new File(dir, name);
            if (!out.getCanonicalPath().startsWith(prefix)) throw new IOException();
            long bytes = item.getLong("bytes");
            String expected = item.getString("sha256");
            if (out.isFile() && out.length() == bytes) {
                try (InputStream cached = new FileInputStream(out)) {
                    if (transfer(cached, null, cancelled, buffer).equals(expected)) continue;
                }
            }
            File parent = out.getParentFile();
            if (!parent.mkdirs() && !parent.isDirectory()) throw new IOException();
            File tmp = new File(parent, out.getName() + ".part");
            try {
                String asset = name.endsWith(".gz") ? name + ".pokka" : name;
                try (InputStream in = context.getAssets().open(SOURCE + asset);
                     OutputStream sink = new FileOutputStream(tmp)) {
                    if (!transfer(in, sink, cancelled, buffer).equals(expected)) throw new IOException();
                }
                if (tmp.length() != bytes) throw new IOException();
                Files.move(tmp.toPath(), out.toPath(), StandardCopyOption.ATOMIC_MOVE,
                        StandardCopyOption.REPLACE_EXISTING);
            } finally {
                tmp.delete();
            }
        }
        ready = dir;
        return dir;
    }

    private static String transfer(InputStream in, OutputStream out, BooleanSupplier cancelled,
                                   byte[] buffer) throws Exception {
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        int size;
        while ((size = in.read(buffer)) != -1) {
            if (cancelled.getAsBoolean()) throw new InterruptedException();
            digest.update(buffer, 0, size);
            if (out != null) out.write(buffer, 0, size);
        }
        StringBuilder hex = new StringBuilder(64);
        for (byte b : digest.digest()) {
            hex.append(Character.forDigit((b & 255) >>> 4, 16));
            hex.append(Character.forDigit(b & 15, 16));
        }
        return hex.toString();
    }
}
