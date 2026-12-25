package dev.pocketllama.video;

import dev.pocketllama.security.ChunkedFile;

import org.json.*;

import java.io.*;
import java.util.*;
import java.util.concurrent.*;

import javax.crypto.SecretKey;

/** stdout is media bytes, stderr stays bounded in RAM. Never combine the streams. */
public final class VideoDownloader {
    public static final long MAX_BYTES = 512L * 1024 * 1024, MAX_SECONDS = 6 * 3600;

    public interface Check {
        void check(long bytes, long total) throws Exception;
    }

    // Ask the bundled yt-dlp for the fields we actually consume. Formats, comments,
    // thumbnails and signed media URLs stay out of the metadata pipe.
    static final String METADATA =
            "%(.{_type,playlist_index,playlist_id,playlist_count,title,extractor_key,duration,live_status,is_live,is_upcoming,filesize,filesize_approx})j";
    private static final int MAX_METADATA = 256 * 1024;
    private final VideoRuntime runtime;
    private volatile Transfer active;
    private volatile boolean cancelled;

    public VideoDownloader(VideoRuntime runtime) {
        this.runtime = runtime;
    }

    /** Safe to call from the service's main thread, including during process creation. */
    public void cancel() {
        cancelled = true;
        Transfer transfer = active;
        if (transfer != null) transfer.stopAsync();
    }

    private static void terminate(Process p) {
        if (!p.isAlive()) return;
        p.destroy();
        try {
            if (!p.waitFor(750, TimeUnit.MILLISECONDS)) p.destroyForcibly();
        } catch (InterruptedException e) {
            p.destroyForcibly();
            Thread.currentThread().interrupt();
        }
    }

    private void checkCancelled() throws InterruptedException {
        if (cancelled || Thread.currentThread().isInterrupted()) throw new InterruptedException();
    }

    private final class Transfer implements AutoCloseable {
        final Process process;
        private final Errors errors;
        private final ScheduledExecutorService timer = Executors.newSingleThreadScheduledExecutor();
        private final ScheduledFuture<?> timeout;

        Transfer(List<String> args, long seconds) throws Exception {
            checkCancelled();
            process = runtime.start(args);
            try {
                errors = new Errors(process.getErrorStream());
                errors.start();
                timeout = timer.schedule(() -> terminate(process), seconds, TimeUnit.SECONDS);
                active = this;
                checkCancelled();
            } catch (Throwable failure) {
                active = null;
                timer.shutdownNow();
                terminate(process);
                throw failure;
            }
        }

        void stopAsync() {
            try {
                timer.execute(() -> terminate(process));
            } catch (RejectedExecutionException ignored) {
                // The worker is already closing the same child.
            }
        }

        void verifyExit(String stage) throws Exception {
            checkCancelled();
            int exit = process.waitFor();
            checkCancelled();
            if (exit != 0) throw errors.failure(stage, exit);
        }

        @Override
        public void close() {
            active = null;
            timeout.cancel(false);
            timer.shutdownNow();
            terminate(process);
            try {
                errors.join(1000);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            }
        }
    }

    public synchronized JSONObject inspect(String url, Check check) throws Exception {
        List<String> args =
                Arrays.asList("--skip-download", "--print", METADATA, "--", VideoUrl.parse(url));
        try (Transfer transfer = new Transfer(args, 150);
                InputStream in = transfer.process.getInputStream();
                ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] bytes = new byte[8192];
            int n;
            while ((n = in.read(bytes)) != -1) {
                checkCancelled();
                check.check(0, 0);
                if (out.size() + n > MAX_METADATA)
                    throw new IOException("Метаданные ролика слишком большие");
                out.write(bytes, 0, n);
            }
            transfer.verifyExit("VIDEO_METADATA");
            check.check(0, 0);
            checkCancelled();
            JSONObject info;
            try {
                JSONTokener json = new JSONTokener(out.toString("UTF-8"));
                info = new JSONObject(json);
                if (json.nextClean() != 0) throw new IOException("Добавьте ссылку на один ролик");
            } catch (JSONException invalid) {
                throw new IOException("Не удалось прочитать метаданные ролика");
            }
            validateInfo(info);
            return info;
        }
    }

    public static void validateInfo(JSONObject info) throws Exception {
        String type = info.optString("_type", "video"), live = info.optString("live_status");
        if (!type.equals("video")
                || !info.isNull("playlist_index")
                || info.optInt("playlist_count", 0) > 1)
            throw new IOException("Добавляйте ссылку на один ролик, а не на канал или плейлист");
        if (info.optBoolean("is_live")
                || live.equals("is_live")
                || live.equals("is_upcoming")
                || info.optBoolean("is_upcoming"))
            throw new IOException("Дождитесь завершения прямой трансляции");
        double seconds = info.optDouble("duration", 0);
        if (seconds > MAX_SECONDS) throw new IOException("Ролик длиннее шести часов");
        if (info.optLong("filesize", 0) > MAX_BYTES)
            throw new IOException("Аудиодорожка больше 512 МБ");
    }

    public synchronized void download(
            String url, File target, SecretKey key, long total, Check check) throws Exception {
        File partial = new File(target.getParentFile(), target.getName() + ".part");
        boolean committed = false;
        List<String> args =
                Arrays.asList(
                        "--no-progress",
                        "--no-part",
                        "--max-filesize",
                        String.valueOf(MAX_BYTES),
                        "--match-filter",
                        "!is_live & !is_upcoming & duration <=? " + MAX_SECONDS,
                        "--output",
                        "-",
                        "--",
                        VideoUrl.parse(url));
        try {
            try (Transfer transfer = new Transfer(args, TimeUnit.HOURS.toSeconds(2));
                    PushbackInputStream in =
                            new PushbackInputStream(transfer.process.getInputStream(), 512);
                    ChunkedFile encrypted = new ChunkedFile(partial, true, key)) {
                rejectHtml(in);
                long bytes = stream(in, encrypted, total, check);
                transfer.verifyExit("VIDEO_AUDIO");
                if (bytes < 1024)
                    throw new IOException("Платформа не отдала аудиодорожку [VIDEO_AUDIO_EMPTY]");
                check.check(bytes, total);
                checkCancelled();
            }
            checkCancelled();
            if (!partial.renameTo(target))
                throw new IOException("Не удалось сохранить зашифрованное аудио");
            committed = true;
        } finally {
            if (!committed) partial.delete();
        }
    }

    private long stream(InputStream in, ChunkedFile encrypted, long total, Check check)
            throws Exception {
        byte[] buffer = new byte[65536];
        long bytes = 0, checkpoint = 0;
        int n;
        try {
            while ((n = in.read(buffer)) != -1) {
                bytes += n;
                if (bytes > MAX_BYTES)
                    throw new IOException("Достигнут предел аудиодорожки: 512 МБ");
                checkCancelled();
                check.check(bytes, total);
                encrypted.append(buffer, 0, n);
                if (bytes - checkpoint >= 2 * 1024 * 1024) {
                    encrypted.checkpoint();
                    checkpoint = bytes;
                }
            }
            return bytes;
        } finally {
            Arrays.fill(buffer, (byte) 0);
        }
    }

    private static void rejectHtml(PushbackInputStream in) throws IOException {
        byte[] preview = new byte[512];
        int count = 0;
        try {
            while (count < preview.length) {
                int n = in.read(preview, count, preview.length - count);
                if (n < 0) break;
                count += n;
            }
            in.unread(preview, 0, count);
            String start =
                    new String(preview, 0, count, java.nio.charset.StandardCharsets.UTF_8)
                            .replace("\uFEFF", "")
                            .trim()
                            .toLowerCase(Locale.ROOT);
            if (start.startsWith("<!doctype html") || start.startsWith("<html"))
                throw new IOException(
                        "Платформа или сеть вернула веб-страницу вместо аудио. Проверьте"
                            + " доступность видео и соединение [VIDEO_AUDIO_HTTP]");
        } finally {
            Arrays.fill(preview, (byte) 0);
        }
    }

    private static final class Errors extends Thread {
        private final InputStream in;
        private final StringBuilder text = new StringBuilder();

        Errors(InputStream in) {
            super("video-errors");
            this.in = in;
            setDaemon(true);
        }

        @Override
        public void run() {
            try (Reader reader =
                    new InputStreamReader(in, java.nio.charset.StandardCharsets.UTF_8)) {
                char[] chars = new char[2048];
                int n;
                while ((n = reader.read(chars)) != -1) {
                    synchronized (text) {
                        text.append(chars, 0, n);
                        if (text.length() > 16384) text.delete(0, text.length() - 16384);
                    }
                }
            } catch (IOException ignored) {
            }
        }

        IOException failure(String stage, int exit) throws InterruptedException {
            // waitFor() can beat the stderr reader; collect its final error first.
            join(1000);
            String raw;
            synchronized (text) {
                raw = text.toString();
            }
            String value = raw.toLowerCase(Locale.ROOT);
            String message =
                    value.contains("no such option")
                                    || value.contains("modulenotfounderror")
                                    || value.contains("importerror")
                                    || value.contains("fatal python error")
                            ? "Не удалось запустить встроенный загрузчик. Обновите Pocket"
                            : value.contains("drm")
                                    ? "Ролик защищён DRM и недоступен для импорта"
                                    : value.contains("sign in")
                                                    || value.contains("login")
                                                    || value.contains("private video")
                                                    || value.contains("cookies")
                                            ? "Платформа требует вход или ограничила доступ."
                                                  + " Попробуйте другой публичный ролик"
                                            : value.contains("unsupported url")
                                                    ? "Эту ссылку yt-dlp пока не поддерживает"
                                                    : value.contains("403")
                                                                    || value.contains("429")
                                                                    || value.contains("bot")
                                                            ? "Платформа ограничила загрузку."
                                                                  + " Повторите позже или"
                                                                  + " попробуйте другую сеть"
                                                            : value.contains("not available")
                                                                            || value.contains(
                                                                                    "unavailable")
                                                                            || value.contains("404")
                                                                    ? "Ролик недоступен или удалён"
                                                                    : value.contains("timed out")
                                                                                    || value
                                                                                            .contains(
                                                                                                    "network")
                                                                                    || value
                                                                                            .contains(
                                                                                                    "resolve")
                                                                            ? "Не удалось связаться"
                                                                                  + " с платформой."
                                                                                  + " Проверьте"
                                                                                  + " сеть и"
                                                                                  + " повторите"
                                                                            : value.contains(
                                                                                                    "js runtime")
                                                                                            || value
                                                                                                    .contains(
                                                                                                            "challenge")
                                                                                    ? "Не удалось"
                                                                                          + " разобрать"
                                                                                          + " защиту"
                                                                                          + " платформы."
                                                                                          + " Может"
                                                                                          + " потребоваться"
                                                                                          + " обновление"
                                                                                          + " Pocket"
                                                                                    : "Не удалось"
                                                                                          + " получить"
                                                                                          + " аудио."
                                                                                          + " Проверьте"
                                                                                          + " доступность"
                                                                                          + " ссылки;"
                                                                                          + " загрузчик"
                                                                                          + " может"
                                                                                          + " требовать"
                                                                                          + " обновления";
            String detail = safeDetail(raw);
            return new IOException(
                    message
                            + " ["
                            + stage
                            + ", yt-dlp "
                            + exit
                            + "]"
                            + (detail.isEmpty() ? "" : " · " + detail));
        }

        private static String safeDetail(String raw) {
            String detail = "";
            for (String line : raw.split("\\r?\\n"))
                if (!line.trim().isEmpty()) detail = line.trim();
            detail =
                    detail.replaceAll("\\x1B\\[[0-?]*[ -/]*[@-~]", "")
                            .replaceAll("[\\p{Cntrl}]", " ");
            int error = detail.lastIndexOf("ERROR");
            if (error >= 0) detail = detail.substring(error);
            detail =
                    detail.replaceAll("(?i)https?://\\S+", "[ссылка]")
                            .replaceAll(
                                    "(?i)(authorization|cookie|set-cookie)\\s*:.*", "$1: [скрыто]")
                            .replaceAll(
                                    "(?i)((?:token|signature|sig|key|auth|password|secret)\\s*[:=]\\s*)[^\\s&]+",
                                    "$1[скрыто]")
                            .replaceAll("(?<![\\p{L}\\p{N}])/(?:[^\\s\"'<>])+", "[файл]");
            return detail.length() > 240 ? detail.substring(0, 240) + "…" : detail;
        }
    }
}
