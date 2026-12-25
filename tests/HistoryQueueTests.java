package dev.pocketllama;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

public final class HistoryQueueTests {
    private static int checks;

    private static void check(boolean ok) {
        if (!ok) throw new AssertionError("Check " + (checks + 1));
        checks++;
    }

    public static void main(String[] args) throws Exception {
        ArrayDeque<Runnable> todo = new ArrayDeque<>();
        HistoryQueue queue = new HistoryQueue(todo::add);
        List<String> results = new ArrayList<>();
        for (int i = 0; i < 1000; i++) {
            final String value = "write " + i;
            queue.save(() -> results.add(value));
        }
        check(todo.size() == 1);
        queue.read(() -> results.add("read"));
        queue.save(() -> results.add("replaced"));
        todo.remove().run();
        queue.save(() -> results.add("latest"));
        check(todo.size() == 2);
        while (!todo.isEmpty()) todo.remove().run();
        check(results.equals(List.of("write 999", "read", "latest")));
        queue.save(
                () -> {
                    results.add("started");
                    queue.save(() -> results.add("next"));
                });
        while (!todo.isEmpty()) todo.remove().run();
        check(results.subList(3, 5).equals(List.of("started", "next")));

        ExecutorService worker = Executors.newSingleThreadExecutor();
        HistoryQueue live = new HistoryQueue(worker);
        CountDownLatch started = new CountDownLatch(1),
                release = new CountDownLatch(1),
                done = new CountDownLatch(1);
        List<String> writes = new ArrayList<>();
        try {
            live.save(
                    () -> {
                        started.countDown();
                        try {
                            if (release.await(4, TimeUnit.SECONDS)) writes.add("disk");
                        } catch (InterruptedException e) {
                            Thread.currentThread().interrupt();
                        }
                    });
            check(started.await(2, TimeUnit.SECONDS));
            live.save(() -> writes.add("old"));
            live.save(() -> writes.add("new"));
            live.read(() -> writes.add("reopen"));
            live.save(() -> writes.add("later"));
            live.read(done::countDown);
            release.countDown();
            check(done.await(3, TimeUnit.SECONDS));
            check(writes.equals(List.of("disk", "new", "reopen", "later")));
        } finally {
            release.countDown();
            worker.shutdownNow();
        }
        System.out.println("PASS " + checks + " bounded snapshots and ordered reads");
    }
}
