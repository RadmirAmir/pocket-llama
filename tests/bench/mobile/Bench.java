import org.json.JSONObject;

import java.lang.management.ManagementFactory;
import java.util.*;

public final class Bench {
    static volatile long check;

    interface Run {
        long execute() throws Exception;
    }

    static void measure(String name, int warmup, int repeats, int batch, Run task)
            throws Exception {
        com.sun.management.ThreadMXBean allocation =
                (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();
        if (!allocation.isThreadAllocatedMemorySupported()
                || !allocation.isThreadAllocatedMemoryEnabled())
            throw new IllegalStateException("Enable Java thread allocation counters");
        long id = Thread.currentThread().getId();
        long[] elapsed = new long[repeats], sizes = new long[repeats];
        long sum = 0;
        for (int r = -warmup; r < repeats; r++) {
            long bytes = allocation.getThreadAllocatedBytes(id), start = System.nanoTime();
            long token = 0;
            for (int i = 0; i < batch; i++) token = token * 31 + task.execute();
            long stop = System.nanoTime(), end = allocation.getThreadAllocatedBytes(id);
            check = token;
            if (r >= 0) {
                if (bytes < 0 || end < bytes)
                    throw new IllegalStateException("Unavailable allocation counter");
                elapsed[r] = (stop - start) / batch;
                sizes[r] = (end - bytes) / batch;
                sum += token;
            }
        }
        Arrays.sort(elapsed);
        Arrays.sort(sizes);
        System.out.println(
                new JSONObject()
                        .put("name", name)
                        .put("repeats", repeats)
                        .put("batch", batch)
                        .put("warmup", warmup)
                        .put("sum", Long.toHexString(sum))
                        .put("ns", elapsed[repeats / 2])
                        .put("p90ns", elapsed[repeats * 9 / 10])
                        .put("minNs", elapsed[0])
                        .put("bytes", sizes[repeats / 2]));
    }
}
