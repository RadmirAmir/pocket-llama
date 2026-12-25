package dev.pocketllama;

import java.util.concurrent.Executor;

/**
 * A FIFO worker for one encrypted conversation. Adjacent full snapshots supersede one another until
 * a write starts. Reads, including reports and screen reopens, are ordered barriers. No caller
 * holds the queue lock during file I/O.
 */
final class HistoryQueue {
    private final Executor serial;
    private Write queued;

    HistoryQueue(Executor serial) {
        this.serial = serial;
    }

    synchronized void save(Runnable task) {
        if (queued != null) {
            queued.snapshot = task;
            return;
        }
        queued = new Write(task);
        serial.execute(queued);
    }

    synchronized void read(Runnable task) {
        queued = null;
        serial.execute(task);
    }

    private final class Write implements Runnable {
        Runnable snapshot;

        Write(Runnable snapshot) {
            this.snapshot = snapshot;
        }

        @Override
        public void run() {
            Runnable work;
            synchronized (HistoryQueue.this) {
                if (queued == this) queued = null;
                work = snapshot;
                snapshot = null;
            }
            work.run();
        }
    }
}
