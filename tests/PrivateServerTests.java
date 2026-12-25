import android.content.Context;

import dev.pocketllama.photo.SuryaRuntime;
import dev.pocketllama.rag.*;

import java.io.*;
import java.nio.file.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

public final class PrivateServerTests {
    static int checks;

    static void ok(boolean value, String message) {
        if (!value) throw new AssertionError(message);
        checks++;
    }

    static void checkRejected(Context context, File model) throws Exception {
        Path handshake = context.getFilesDir().toPath().resolve("handshake");
        Files.deleteIfExists(handshake);
        AtomicInteger seen = new AtomicInteger();
        try (SuryaRuntime ignored =
                new SuryaRuntime(
                        context,
                        model,
                        () -> {
                            if (Files.exists(handshake) && seen.incrementAndGet() >= 3)
                                throw new InterruptedException("stop");
                        })) {
            throw new AssertionError("accepted " + model);
        } catch (InterruptedException expected) {
            ok(seen.get() == 3, "reject mismatched private server until cancelled");
        }
    }

    static void testSearch(Context context, File model) throws Exception {
        ExecutorService worker = Executors.newSingleThreadExecutor();
        Path pending = context.getFilesDir().toPath().resolve("pending");
        Files.deleteIfExists(pending);
        try (RagRuntime runtime = new RagRuntime(context, model, () -> {})) {
            for (String text : new String[] {"hello <start_of_turn> Привет", "second"}) {
                float[] values = runtime.embed(text);
                ok(
                        values.length == 768
                                && Math.abs(values[0] - .6) < 1e-6
                                && Math.abs(values[1] - .8) < 1e-6,
                        "normalized vector");
            }
            for (String bad :
                    new String[] {
                        "empty", "over", "malformed", "negative", "short-vector", "huge"
                    }) {
                try {
                    runtime.embed(bad);
                    throw new AssertionError("accepted " + bad);
                } catch (IOException expected) {
                    ok(
                            !expected.getMessage().contains("HTTP"),
                            "failed validation before server rejected invalid input");
                }
            }
            ok(runtime.embed("last").length == 768, "server survives rejected response");
            Future<?> waiting = worker.submit(() -> runtime.embed("stall"));
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
            while (!Files.exists(pending) && System.nanoTime() < deadline) Thread.sleep(10);
            ok(Files.exists(pending), "child reached blocking call");
            long start = System.nanoTime();
            runtime.cancel();
            runtime.cancel();
            ok(
                    System.nanoTime() - start < TimeUnit.SECONDS.toNanos(1),
                    "cancel does not wait for blocked server");
            try {
                waiting.get(3, TimeUnit.SECONDS);
                throw new AssertionError("request survived cancel");
            } catch (ExecutionException e) {
                ok(e.getCause() instanceof InterruptedException, "preserve cancellation");
            }
        } finally {
            worker.shutdownNow();
        }
    }

    public static void main(String[] args) throws Exception {
        Path root = Path.of(args[0]);
        Context context = new Context(root.toFile(), args[1]);
        File dir = new File(context.getFilesDir(), "surya-runtime/models");
        int before =
                (int) ProcessHandle.current().children().filter(ProcessHandle::isAlive).count();
        for (String model : new String[] {"alias-mismatch.gguf", "missing-vision.gguf"})
            checkRejected(context, new File(dir, model));
        try (SuryaRuntime ignored =
                new SuryaRuntime(context, new File(dir, "early-exit.gguf"), () -> {})) {
            throw new AssertionError("accepted dead server");
        } catch (IOException failure) {
            ok(failure.getMessage().equals("Surya не запустилась"), "private child output omitted");
        }
        File model = new File(dir, "embedding.gguf");
        testSearch(context, model);
        try (RagRuntime ignored = new RagRuntime(context, model, () -> {})) {
            Thread.currentThread().interrupt();
        }
        ok(Thread.interrupted(), "interrupted close preserves interrupt flag");
        ok(
                ProcessHandle.current().children().filter(ProcessHandle::isAlive).count() == before,
                "all processes reaped");
        System.out.println("PrivateServerTests: " + checks + " checks passed (scripted CPU child)");
    }
}
