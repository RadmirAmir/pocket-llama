package dev.pocketllama.video;

import android.content.Context;

import dev.pocketllama.core.RuntimeFiles;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.zip.*;

/** Bundled CPython/QuickJS. No runtime code downloads, pip, shell, or external app. */
public final class VideoRuntime {
    static final String PERSONAL_ASSET = "video/personal.py";
    private final File python, script, home, temporary, quickjs, launcher;
    private final String personalUrl;

    private VideoRuntime(Context c, File base, String personalUrl) {
        File libs = new File(c.getApplicationInfo().nativeLibraryDir);
        python = new File(libs, "libpython.so");
        quickjs = new File(libs, "libqjs.so");
        script = new File(base, "yt-dlp");
        this.personalUrl = personalUrl;
        launcher = new File(base, personalUrl == null ? "launcher.py" : "personal.py");
        home = new File(base, "python/usr");
        temporary = new File(base, "tmp");
    }

    private static final String REQUIRED = "usr/lib/python3.12/encodings/__init__.py";

    public static VideoRuntime prepare(Context context) throws Exception {
        return prepare(context, () -> {});
    }

    public static VideoRuntime prepare(Context context, RuntimeFiles.Check check)
            throws Exception {
        return prepare(context, check, null);
    }

    static synchronized VideoRuntime prepare(Context context, RuntimeFiles.Check check, String personalUrl)
            throws Exception {
        if (personalUrl != null && !personalUrl.matches("https://www[.]youtube[.]com/watch[?]v=[a-zA-Z0-9_-]{11}"))
            throw new IOException("Invalid video URL");
        check.run();
        File base = new File(context.getNoBackupFilesDir(), "video-runtime-v1");
        VideoRuntime runtime = new VideoRuntime(context, base, personalUrl);
        RuntimeFiles.directory(base);
        try (RandomAccessFile file = new RandomAccessFile(new File(base, "runtime.lock"), "rw");
                java.nio.channels.FileLock held = file.getChannel().lock()) {
            check.run();
            String stamp;
            try (InputStream in = asset(context, "video/runtime-id.txt")) {
                stamp = RuntimeFiles.stamp(in);
            }
            File marker = new File(base, "ready.txt"),
                    unpacked = new File(base, "python"),
                    tool = new File(base, "yt-dlp");
            if (!RuntimeFiles.ready(marker, stamp)
                    || !tool.isFile()
                    || !new File(unpacked, REQUIRED).isFile()) {
                java.nio.file.Files.deleteIfExists(marker.toPath());
                try (InputStream in = asset(context, "video/python.zip")) {
                    RuntimeFiles.unpack(in, unpacked, REQUIRED, 256L * 1024 * 1024, null, check);
                }
                try (InputStream in = asset(context, "video/yt-dlp")) {
                    RuntimeFiles.install(in, tool, check);
                }
                RuntimeFiles.refresh(marker, stamp.getBytes(StandardCharsets.US_ASCII));
            }
            try (InputStream in = asset(context, "video/launcher.py")) {
                RuntimeFiles.refresh(
                        new File(base, "launcher.py"), RuntimeFiles.read(in, 128 * 1024));
            }
            // Never select a stale adapter left by another APK. Recheck the signed asset on every job.
            if (personalUrl != null) {
                try (InputStream in = asset(context, PERSONAL_ASSET)) {
                    RuntimeFiles.refresh(runtime.launcher, RuntimeFiles.read(in, 128 * 1024));
                }
            }
        }
        check.run();
        RuntimeFiles.directory(runtime.temporary);
        return runtime;
    }

    public Process start(List<String> options) throws IOException {
        int count = options.size();
        if (personalUrl != null && (count < 2 || !"--".equals(options.get(count - 2))
                || !personalUrl.equals(options.get(count - 1)))) throw new IOException("Invalid video URL");
        ArrayList<String> args =
                new ArrayList<>(
                        Arrays.asList(
                                python.getAbsolutePath(),
                                "-B",
                                launcher.getAbsolutePath(),
                                script.getAbsolutePath(),
                                "--ignore-config",
                                "--no-plugin-dirs",
                                "--no-cache-dir",
                                "--no-update",
                                "--no-playlist",
                                "--playlist-items",
                                "1",
                                "--no-warnings",
                                "--no-colors",
                                "--socket-timeout",
                                "20",
                                "--retries",
                                "2",
                                "--fragment-retries",
                                "2",
                                "--format",
                                "bestaudio[ext=m4a]/bestaudio[ext=webm]/bestaudio/best"));
        if (personalUrl == null && quickjs.isFile()) {
            args.add("--js-runtimes");
            args.add("quickjs:" + quickjs.getAbsolutePath());
        } else {
            args.add("--no-js-runtimes");
        }
        args.addAll(options);
        return configure(new ProcessBuilder(args)).start();
    }

    /** Shared bundled interpreter; separate child processes keep tools isolated. */
    public ProcessBuilder pythonProcess(File entrypoint, List<String> options) {
        ArrayList<String> args =
                new ArrayList<>(
                        Arrays.asList(
                                python.getAbsolutePath(),
                                "-B",
                                "-s",
                                entrypoint.getAbsolutePath()));
        args.addAll(options);
        return configure(new ProcessBuilder(args));
    }

    private ProcessBuilder configure(ProcessBuilder builder) {
        builder.directory(temporary);
        Map<String, String> env = builder.environment();
        env.put("PYTHONHOME", home.getAbsolutePath());
        env.put("PYTHONPATH", "");
        env.put("PYTHONNOUSERSITE", "1");
        env.put("PYTHONDONTWRITEBYTECODE", "1");
        env.put("LD_LIBRARY_PATH", new File(home, "lib").getAbsolutePath());
        env.put("SSL_CERT_FILE", new File(home, "etc/tls/cert.pem").getAbsolutePath());
        env.put("TMPDIR", temporary.getAbsolutePath());
        return builder;
    }

    private static InputStream asset(Context c, String name) throws IOException {
        try {
            return c.getAssets().open(name);
        } catch (FileNotFoundException e) {
            throw new IOException(
                    "Не удалось подготовить загрузчик видео. Установите обновление Pocket.", e);
        }
    }
}
