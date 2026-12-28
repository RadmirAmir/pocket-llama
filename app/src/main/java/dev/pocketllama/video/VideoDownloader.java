package dev.pocketllama.video;

import dev.pocketllama.security.ChunkedFile;

import org.json.*;

import java.io.*;
import java.util.*;
import java.util.concurrent.*;

import javax.crypto.SecretKey;

/** stdout is bounded metadata and/or media bytes, stderr stays bounded in RAM. Never combine the streams. */
public final class VideoDownloader {
    public static final long MAX_BYTES = 512L * 1024 * 1024, MAX_SECONDS = 6 * 3600;
    static final String FILE_REQUIRED =
            "Нужна разрешённая прямая ссылка на медиа. Можно выбрать свой файл.";

    public interface Check {
        void check(long bytes, long total) throws Exception;
    }

    // Ask the bundled yt-dlp for the fields we actually consume. Formats, comments,
    // thumbnails and signed media URLs stay out of the metadata pipe.
    static final String METADATA =
            "%(.{_type,playlist_index,playlist_id,playlist_count,title,extractor_key,duration,live_status,is_live,is_upcoming,filesize,filesize_approx})j";
    private static final int MAX_METADATA = 256 * 1024;
    private final VideoRuntime runtime;
    private final boolean videoTrack;
    private volatile Transfer active;
    private volatile boolean cancelled;

    public VideoDownloader(VideoRuntime runtime) {
        this(runtime, false);
    }

    VideoDownloader(VideoRuntime runtime, boolean videoTrack) {
        this.runtime = runtime;
        this.videoTrack = videoTrack;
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
            if (videoTrack) {
                args = new ArrayList<>(args);
                args.add(0, "--pocket-video-track");
            }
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
            return parseInfo(out.toString("UTF-8"));
        }
    }

    private static JSONObject parseInfo(String text) throws Exception {
        try {
            JSONTokener json = new JSONTokener(text);
            JSONObject info = new JSONObject(json);
            if (json.nextClean() != 0) throw new IOException("Добавьте ссылку на один ролик");
            validateInfo(info);
            return info;
        } catch (JSONException invalid) {
            throw new IOException("Не удалось прочитать метаданные ролика");
        }
    }

    public interface Metadata {
        void accept(JSONObject info) throws Exception;
    }

    private JSONObject readInfo(Transfer transfer, InputStream in) throws Exception {
        ScheduledFuture<?> deadline =
                transfer.timer.schedule(() -> terminate(transfer.process), 150, TimeUnit.SECONDS);
        try {
            DataInputStream frame = new DataInputStream(in);
            int length = frame.readInt();
            if (length <= 0 || length > MAX_METADATA)
                throw new IOException("Некорректный размер метаданных ролика");
            byte[] bytes = new byte[length];
            frame.readFully(bytes);
            checkCancelled();
            return parseInfo(new String(bytes, java.nio.charset.StandardCharsets.UTF_8));
        } catch (EOFException truncated) {
            transfer.verifyExit("VIDEO_METADATA");
            throw new IOException("Не удалось прочитать метаданные ролика");
        } finally {
            deadline.cancel(false);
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
        download(url, target, key, total, null, check);
    }

    /** For the canonical single-recording adapter only. Resolve once and stream on the same pipe. */
    public synchronized JSONObject downloadWithMetadata(
            String url, File target, SecretKey key, Metadata metadata, Check check) throws Exception {
        if (url == null || !url.equals(VideoUrl.youtube(url)) || metadata == null)
            throw new IOException(FILE_REQUIRED);
        return download(url, target, key, 0, metadata, check);
    }

    private JSONObject download(
            String url, File target, SecretKey key, long total, Metadata metadata, Check check)
            throws Exception {
        JSONObject info = null;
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
        if (metadata != null) {
            args = new ArrayList<>(args);
            args.add(0, "--pocket-metadata");
        }
        try {
            try (Transfer transfer = new Transfer(args, TimeUnit.HOURS.toSeconds(2));
                    PushbackInputStream in =
                            new PushbackInputStream(transfer.process.getInputStream(), 512);
                    ChunkedFile encrypted = new ChunkedFile(partial, true, key)) {
                if (metadata != null) {
                    info = readInfo(transfer, in);
                    if (!"Youtube".equals(info.optString("extractor_key"))
                            || !url.equals("https://www.youtube.com/watch?v=" + info.optString("id"))
                            || !(info.optDouble("duration", 0) > 0))
                        throw new IOException(FILE_REQUIRED);
                    total = info.optLong("filesize", info.optLong("filesize_approx", 0));
                    metadata.accept(info);
                    checkCancelled();
                }
                rejectHtml(in);
                long bytes = stream(in, encrypted, total, check);
                transfer.verifyExit("VIDEO_AUDIO");
                if (info != null && info.optLong("filesize", 0) > 0 && bytes != total)
                    throw new IOException("Аудиодорожка загружена не полностью");
                if (bytes < 1024)
                    throw new IOException("Платформа не отдала аудиодорожку [VIDEO_AUDIO_EMPTY]");
                check.check(bytes, total);
                checkCancelled();
            }
            checkCancelled();
            if (!partial.renameTo(target))
                throw new IOException("Не удалось сохранить зашифрованное аудио");
            committed = true;
            return info;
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
            if (value.contains("pocket_youtube_unavailable"))
                return new IOException("Сайт требует вход или ограничивает загрузку. Привяжите файл, который вам разрешено использовать.");
            if (value.contains("pocket_video_network"))
                return new IOException("Не удалось загрузить аудио. Проверьте подключение к интернету и повторите попытку.");
            if (value.contains("pocket_video_file_required")) return new IOException(FILE_REQUIRED);
            if (value.contains("pocket_video_limit"))
                return new IOException("Импорт ограничен шестью часами и 512 МБ");
            if (value.contains("pocket_nonpublic_destination"))
                return new IOException(VideoUrl.PUBLIC_LINK);
            String message = reason(value);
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

        private static String reason(String value) {
            if (containsAny(
                    value,
                    "no such option",
                    "modulenotfounderror",
                    "importerror",
                    "fatal python error"))
                return "Не удалось запустить встроенный загрузчик. Обновите Pocket";
            if (value.contains("drm")) return "Ролик защищён DRM и недоступен для импорта";
            if (containsAny(value, "sign in", "login", "private video", "cookies"))
                return "Платформа требует вход или ограничила доступ. Попробуйте другой публичный"
                           + " ролик";
            if (value.contains("unsupported url")) return "Эта ссылка пока не поддерживается";
            if (containsAny(value, "403", "429", "bot"))
                return "Платформа ограничила загрузку. Повторите позже или попробуйте другую сеть";
            if (containsAny(value, "not available", "unavailable", "404"))
                return "Ролик недоступен или удалён";
            if (containsAny(value, "timed out", "network", "resolve"))
                return "Не удалось связаться с платформой. Проверьте сеть и повторите";
            if (containsAny(value, "js runtime", "challenge"))
                return "Не удалось разобрать защиту платформы. Может потребоваться обновление"
                           + " Pocket";
            return "Не удалось получить аудио. Проверьте ссылку или обновите Pocket";
        }

        private static boolean containsAny(String text, String... terms) {
            for (String term : terms) if (text.contains(term)) return true;
            return false;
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
