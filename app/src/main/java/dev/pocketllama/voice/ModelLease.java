package dev.pocketllama.voice;

import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.channels.FileLock;
import java.nio.channels.OverlappingFileLockException;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.TimeUnit;

/** Cross-process exclusion for ASR, OCR, video, embeddings and llama.cpp. */
public final class ModelLease implements AutoCloseable {
    // FileLock's contract allows closing a second channel to release the JVM's other
    // locks on that file. Reject contenders *before* opening their descriptor.
    private static final Set<File> HELD = new HashSet<>();
    private final File path;
    private final RandomAccessFile file;
    private final FileLock lock;
    private boolean closed;

    @FunctionalInterface
    public interface Check {
        void run() throws Exception;
    }

    private static final class Busy extends IOException {
        Busy() {
            super("Речевой процесс или LLM уже работает");
        }
    }

    public ModelLease(File directory) throws IOException {
        path = new File(directory, "heavy-model.lock").getCanonicalFile();
        synchronized (HELD) {
            if (HELD.contains(path)) throw new Busy();
            file = new RandomAccessFile(path, "rw");
            try {
                FileLock acquired = file.getChannel().tryLock();
                if (acquired == null) throw new Busy();
                lock = acquired;
                HELD.add(path);
            } catch (IOException | RuntimeException failure) {
                try {
                    file.close();
                } catch (IOException cleanup) {
                    failure.addSuppressed(cleanup);
                }
                if (failure instanceof OverlappingFileLockException) throw new Busy();
                throw failure;
            }
        }
    }

    public static ModelLease await(File directory, Check check) throws Exception {
        long start = System.nanoTime();
        while (true) {
            check.run();
            try {
                return new ModelLease(directory);
            } catch (Busy contender) {
                if (System.nanoTime() - start >= TimeUnit.SECONDS.toNanos(30)) throw contender;
                Thread.sleep(100);
            }
        }
    }

    @Override
    public void close() throws IOException {
        synchronized (HELD) {
            if (closed) return;
            closed = true;
            try {
                try {
                    lock.release();
                } finally {
                    file.close();
                }
            } finally {
                HELD.remove(path);
            }
        }
    }
}
