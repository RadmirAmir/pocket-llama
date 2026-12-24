package dev.pocketllama.photo;

/** Compare like-sized rows within one document, without running any row twice. */
final class OcrBatchPolicy {
    enum Mode { AUTO, SINGLE, BATCH }
    private Mode mode;
    private int singles;
    private long bestSingle = Long.MAX_VALUE;

    OcrBatchPolicy(Mode mode) { this.mode = mode; }

    int choose(int available, int stride) {
        if (mode == Mode.SINGLE) return 1;
        if (mode == Mode.BATCH) return available;
        // Only 320-wide rows can form a group of four within the memory budget.
        return stride == 320 && singles >= 3 && available == 4 ? 4 : 1;
    }

    void record(int count, int stride, long elapsedNanos) {
        if (mode != Mode.AUTO || stride != 320 || elapsedNanos <= 0) return;
        if (count == 1 && singles < 3) {
            // Skip session warmup. A slow, preempted sample should not favor batching.
            if (++singles > 1) bestSingle = Math.min(bestSingle, elapsedNanos);
        } else if (count == 4 && singles == 3) {
            // Keep batching only when it saves at least 5% per line.
            mode = elapsedNanos / 4.0 <= bestSingle * 0.95 ? Mode.BATCH : Mode.SINGLE;
        }
    }

    void unsupported() { mode = Mode.SINGLE; }
}
