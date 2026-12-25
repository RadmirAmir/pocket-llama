package dev.pocketllama.photo;

import java.nio.FloatBuffer;
import java.util.Arrays;
import java.util.BitSet;

/** Four-connected detector regions. A single scratch area is reused for all regions on one page. */
final class OcrComponents {
    private final int width, height;
    private final BitSet pending;
    private final int[] first, last;
    private int[] queue = new int[256];
    private int head, tail, seed, regions;
    // Coordinates for the most recently returned monotone-chain hull.
    final int[] x, y;
    int size, left, top, right, bottom;

    OcrComponents(FloatBuffer map, int width, int height) throws InterruptedException {
        this.width = width;
        this.height = height;
        int n = width * height;
        pending = new BitSet(n);
        for (int i = 0; i < n; i++) {
            if ((i & 16383) == 0) check();
            // PP-OCRv6 tiny DB threshold from det.yml.
            if (map.get(i) >= .2f) pending.set(i);
        }
        first = new int[width];
        last = new int[width];
        Arrays.fill(last, -1);
        // Both chains need at most two extrema per x plus the closing vertex.
        x = new int[2 * width + 2];
        y = new int[x.length];
    }

    private static void check() throws InterruptedException {
        if (Thread.currentThread().isInterrupted()) throw new InterruptedException();
    }

    boolean next() throws InterruptedException {
        while ((seed = pending.nextSetBit(seed)) >= 0) {
            check();
            if (++regions > 6000)
                throw new IllegalArgumentException(
                        "Слишком сложное фото. Приблизьте нужный участок");
            if (collect() >= 5) {
                hull();
                if (size >= 3) return true;
            }
        }
        return false;
    }

    private int collect() throws InterruptedException {
        if (regions > 1) Arrays.fill(last, left, right + 1, -1);
        head = tail = 0;
        left = width;
        right = 0;
        top = height;
        bottom = 0;
        int count = 0, runs = 0;
        visit(seed, seed + 1);
        while (head < tail) {
            if ((++runs & 255) == 0) check();
            int from = queue[head++], end = queue[head++];
            int row = from / width, offset = row * width;
            count += end - from;
            left = Math.min(left, from - offset);
            right = Math.max(right, end - offset - 1);
            top = Math.min(top, row);
            bottom = Math.max(bottom, row);
            for (int col = from - offset; col < end - offset; col++) {
                if (last[col] < 0) first[col] = last[col] = row;
                else {
                    first[col] = Math.min(first[col], row);
                    last[col] = Math.max(last[col], row);
                }
            }
            if (row > 0) visit(from - width, end - width);
            if (row + 1 < height) visit(from + width, end + width);
        }
        return count;
    }

    // Only overlapping spans of two adjacent rows are four-connected.
    // Expand to the full horizontal run and mark it before visiting its neighbours.
    private void visit(int from, int end) {
        for (int i = from; i < end; i++) {
            if (!pending.get(i)) continue;
            int rowStart = i / width * width;
            int start = i;
            while (start > rowStart && pending.get(start - 1)) start--;
            while (i + 1 < rowStart + width && pending.get(i + 1)) i++;
            pending.clear(start, i + 1);
            offer(start, i + 1);
        }
    }

    private void offer(int start, int end) {
        if (tail == queue.length) {
            if (head >= tail / 2) {
                System.arraycopy(queue, head, queue, 0, tail - head);
                tail -= head;
                head = 0;
            } else queue = Arrays.copyOf(queue, queue.length * 2);
        }
        queue[tail++] = start;
        queue[tail++] = end;
    }

    private void hull() {
        // A point strictly between the two column extrema cannot be a convex hull
        // vertex. Traversing columns supplies the same (x,y) order as sorting all
        // boundary pixels, including the tie order for equal-area rectangles.
        size = 0;
        for (int i = left; i <= right; i++) {
            add(i, first[i], 1);
            if (last[i] != first[i]) add(i, last[i], 1);
        }
        int lower = size;
        for (int i = right; i >= left; i--) {
            if (i < right) add(i, last[i], lower);
            if (last[i] != first[i]) add(i, first[i], lower);
        }
        if (size > 1) size--;
    }

    private void add(int u, int v, int floor) {
        while (size > floor) {
            int a = size - 2, b = size - 1;
            // The cross product is bounded by twice the detector map's area.
            if ((x[b] - x[a]) * (v - y[a]) - (y[b] - y[a]) * (u - x[a]) > 0) break;
            size--;
        }
        x[size] = u;
        y[size++] = v;
    }
}
