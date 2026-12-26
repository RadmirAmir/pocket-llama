package dev.pocketllama.models;

import dev.pocketllama.core.Digests;
import dev.pocketllama.core.HttpConnections;

import java.io.*;
import java.net.*;
import java.nio.file.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.*;

/** A transfer owns the partial file. Only a verified, usable file can replace a live model. */
public final class VerifiedDownload {
    public interface Progress {
        void update(long done, long total, String stage) throws Exception;
    }

    public interface Check {
        void run() throws Exception;
    }

    public interface Validator {
        void verify(File candidate) throws Exception;
    }

    private static final Pattern CONTENT_RANGE = Pattern.compile("bytes (\\d+)-(\\d+)/(\\d+)");
    static final long RESERVE = 256L * 1024 * 1024;
    private final AtomicBoolean cancelled = new AtomicBoolean();
    private volatile HttpURLConnection connection;

    public void cancel() {
        if (cancelled.compareAndSet(false, true)) HttpConnections.disconnectAsync(connection);
    }

    private void check(Check policy) throws Exception {
        if (cancelled.get() || Thread.currentThread().isInterrupted())
            throw new InterruptedException("Загрузка приостановлена");
        policy.run();
    }

    public File transfer(
            String address,
            long size,
            String sha,
            File part,
            File target,
            Progress progress,
            Check policy)
            throws Exception {
        return transfer(address, size, sha, part, target, progress, policy, file -> {});
    }

    public File transfer(
            String address,
            long size,
            String sha,
            File part,
            File target,
            Progress progress,
            Check policy,
            Validator validator)
            throws Exception {
        if (size < 1
                || !sha.matches("[a-f0-9]{64}")
                || part.getCanonicalFile().equals(target.getCanonicalFile()))
            throw new IOException("Неверные параметры загрузки");
        check(policy);
        mkdir(part.getParentFile());
        mkdir(target.getParentFile());
        if (target.isFile() && target.length() == size && sha256(target, policy).equals(sha)) {
            validator.verify(target);
            check(policy);
            progress.update(size, size, "Готово");
            return target;
        }
        if (part.length() > size && !part.delete())
            throw new IOException("Не удалось сбросить незавершённую загрузку");
        long offset = part.length();
        if (offset < size) {
            if (size - offset > part.getParentFile().getUsableSpace() - RESERVE)
                throw new IOException("Недостаточно места для модели и рабочего запаса");
            receive(address, part, offset, size, policy, progress);
        }
        check(policy);
        progress.update(size, size, "Проверяем файл");
        // Re-read the persisted file, including any prefix from an older process.
        if (part.length() != size || !sha256(part, policy).equals(sha)) {
            part.delete();
            throw new IOException("Контрольная сумма не совпала. Повторите загрузку");
        }
        check(policy);
        validator.verify(part);
        check(policy);
        try {
            Files.move(
                    part.toPath(),
                    target.toPath(),
                    StandardCopyOption.ATOMIC_MOVE,
                    StandardCopyOption.REPLACE_EXISTING);
        } catch (AtomicMoveNotSupportedException e) {
            // Never remove an existing usable model for a non-atomic fallback.
            if (target.exists()) throw e;
            Files.move(part.toPath(), target.toPath());
        }
        progress.update(size, size, "Готово");
        return target;
    }

    private void receive(
            String address, File part, long offset, long size, Check policy, Progress progress)
            throws Exception {
        HttpURLConnection c = open(address, offset, policy);
        try {
            check(policy);
            int code = c.getResponseCode();
            long limit;
            if (code == 206) {
                limit = rangeLimit(c, offset, size);
            } else if (code == 200) {
                // A server is allowed to ignore Range. Validate before truncating the prefix.
                offset = 0;
                limit = size;
                if (c.getContentLengthLong() >= 0 && c.getContentLengthLong() != size)
                    throw new IOException("Размер модели на сервере изменился");
            } else throw new IOException("Загрузка: HTTP " + code + ". Можно продолжить позже");
            String encoding = c.getContentEncoding();
            if (encoding != null && !encoding.equalsIgnoreCase("identity"))
                throw new IOException("Неожиданное кодирование модели");
            check(policy);
            try (InputStream in = c.getInputStream();
                    FileOutputStream out = new FileOutputStream(part, offset > 0)) {
                byte[] buffer = new byte[262144];
                long done = offset, last = 0, nextSpaceCheck = offset;
                try {
                    while (true) {
                        check(policy);
                        int n = in.read(buffer);
                        if (n < 0) break;
                        if (n == 0) continue;
                        check(policy);
                        if (n > limit - done)
                            throw new IOException("Ответ сервера больше ожидаемой модели");
                        // Other downloads and unrelated apps can consume disk after admission.
                        if (done >= nextSpaceCheck) {
                            if (size - done > part.getParentFile().getUsableSpace() - RESERVE)
                                throw new IOException("Недостаточно места для модели и рабочего запаса");
                            nextSpaceCheck = done + 4L * 1024 * 1024;
                        }
                        out.write(buffer, 0, n);
                        done += n;
                        long now = System.nanoTime();
                        if (last == 0 || now - last > 500_000_000L) {
                            progress.update(done, size, "Загружаем");
                            last = now;
                        }
                    }
                } finally {
                    out.getFD().sync();
                }
                if (done != size)
                    throw new EOFException(
                            "Соединение прервалось. Загрузка продолжится с сохранённого места");
            }
        } finally {
            connection = null;
            c.disconnect();
        }
    }

    private static long rangeLimit(HttpURLConnection c, long offset, long size) throws IOException {
        Matcher m = CONTENT_RANGE.matcher(String.valueOf(c.getHeaderField("Content-Range")));
        try {
            if (m.matches()
                    && Long.parseLong(m.group(1)) == offset
                    && Long.parseLong(m.group(3)) == size) {
                long last = Long.parseLong(m.group(2));
                if (last >= offset && last < size) {
                    long length = c.getContentLengthLong();
                    if (length >= 0 && length != last - offset + 1)
                        throw new IOException("Сервер вернул неверную длину диапазона");
                    return last + 1;
                }
            }
        } catch (NumberFormatException invalid) {
            throw new IOException("Сервер вернул неверный диапазон модели", invalid);
        }
        throw new IOException("Сервер вернул неверный диапазон модели");
    }

    private HttpURLConnection open(String address, long offset, Check policy) throws Exception {
        URL url = new URL(address);
        boolean secure = url.getProtocol().equals("https");
        if (!secure && !url.getProtocol().equals("http"))
            throw new IOException("Неизвестный протокол");
        for (int i = 0; i < 8; i++) {
            check(policy);
            boolean https = url.getProtocol().equals("https");
            if ((!https
                            && (secure
                                    || !url.getProtocol().equals("http")
                                    || !"127.0.0.1".equals(url.getHost())))
                    || url.getUserInfo() != null
                    || url.getHost().isEmpty())
                throw new IOException("Небезопасное перенаправление");
            secure |= https;
            HttpURLConnection c = (HttpURLConnection) url.openConnection();
            connection = c;
            boolean keep = false;
            try {
                c.setInstanceFollowRedirects(false);
                c.setUseCaches(false);
                c.setConnectTimeout(20000);
                c.setReadTimeout(30000);
                c.setRequestProperty("Accept-Encoding", "identity");
                c.setRequestProperty("User-Agent", "PocketLlama/Android");
                if (offset > 0) c.setRequestProperty("Range", "bytes=" + offset + "-");
                check(policy);
                int code = c.getResponseCode();
                if (code < 300 || code >= 400) {
                    keep = true;
                    return c;
                }
                String location = c.getHeaderField("Location");
                if (location == null) throw new IOException("Неверный адрес перенаправления");
                url = new URL(url, location);
            } finally {
                if (!keep) {
                    connection = null;
                    c.disconnect();
                }
            }
        }
        throw new IOException("Слишком много перенаправлений");
    }

    public String sha256(File file, Check policy) throws Exception {
        return Digests.file(file, () -> check(policy));
    }

    private static void mkdir(File dir) throws IOException {
        if (!dir.isDirectory() && !dir.mkdirs() && !dir.isDirectory())
            throw new IOException("Не удалось создать папку моделей");
    }
}
