import com.sun.net.httpserver.HttpServer;

import dev.pocketllama.models.VerifiedDownload;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.file.*;
import java.util.concurrent.*;

/** Unblock the UI even if the platform holds its stream lock for a stalled network read. */
public final class DownloadCancel {
    public static void main(String[] args) throws Exception {
        boolean measure = args.length == 1 && "--measure".equals(args[0]);
        Path directory = Files.createTempDirectory("model-pause");
        Path partial = directory.resolve("model.part"), installed = directory.resolve("model.gguf");
        CountDownLatch read = new CountDownLatch(1), unblock = new CountDownLatch(1);
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext(
                "/stall",
                e -> {
                    try {
                        e.sendResponseHeaders(200, 1024 * 1024);
                        e.getResponseBody().write(new byte[128 * 1024]);
                        e.getResponseBody().flush();
                        unblock.await(3, TimeUnit.SECONDS);
                    } catch (InterruptedException x) {
                        Thread.currentThread().interrupt();
                    } finally {
                        e.close();
                    }
                });
        ExecutorService executor = Executors.newSingleThreadExecutor();
        try {
            server.start();
            VerifiedDownload target = new VerifiedDownload();
            Future<?> result =
                    executor.submit(
                            () -> {
                                try {
                                    target.transfer(
                                            "http://127.0.0.1:"
                                                    + server.getAddress().getPort()
                                                    + "/stall",
                                            1024 * 1024,
                                            "0".repeat(64),
                                            partial.toFile(),
                                            installed.toFile(),
                                            (a, b, c) -> read.countDown(),
                                            () -> {});
                                    throw new AssertionError("published after pause");
                                } catch (InterruptedException | IOException expected) {
                                }
                                return null;
                            });
            if (!read.await(4, TimeUnit.SECONDS)) throw new AssertionError("missing progress");
            Thread.sleep(150); // let the worker block on the next read
            long start = System.nanoTime();
            target.cancel();
            double time = (System.nanoTime() - start) / 1e6;
            unblock.countDown();
            target.cancel();
            result.get(5, TimeUnit.SECONDS);
            if (Files.exists(installed) || Files.size(partial) == 0)
                throw new AssertionError("lost resume");
            System.out.println(
                    "PAUSE callback_ms=" + time + " partial_bytes=" + Files.size(partial));
            if (!measure && time > 1000) throw new AssertionError("cancellation blocked caller");
        } finally {
            unblock.countDown();
            server.stop(0);
            executor.shutdownNow();
            Files.deleteIfExists(partial);
            Files.deleteIfExists(installed);
            Files.deleteIfExists(directory);
        }
    }
}
