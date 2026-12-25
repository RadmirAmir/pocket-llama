package dev.pocketllama.voice;

/** Streaming mono resampler. 32-tap anti-alias filter and a bounded 128-sample history. */
public final class SincResampler {
    public interface Sink {
        void sample(float x) throws Exception;
    }

    private static final int OUTPUT_RATE = 16000;
    private static final int PHASES = 256;
    private static final int RING_SIZE = 128;
    private final Sink sink;
    private final double step;
    private final double[][] kernel;
    private final float[] ring;
    private long input;
    private double position;
    private boolean done;

    public SincResampler(int rate, Sink sink) {
        if (rate < 8000 || rate > 192000)
            throw new IllegalArgumentException("Неподдерживаемая частота аудио");
        this.sink = sink;
        step = rate / (double) OUTPUT_RATE;
        if (rate == OUTPUT_RATE) {
            // The identity path never touches a filter or the history buffer.
            kernel = null;
            ring = null;
            return;
        }
        ring = new float[RING_SIZE];
        // For whole-number steps (e.g. 48 kHz) position has no fractional part.
        int phases = rate % OUTPUT_RATE == 0 ? 1 : PHASES;
        kernel = new double[phases][32];
        double cutoff = 0.47 * Math.min(1, OUTPUT_RATE / (double) rate);
        for (int p = 0; p < phases; p++) {
            double sum = 0;
            for (int k = 0; k < 32; k++) {
                double x = k - 15 - p / (double) PHASES;
                double sinc =
                        Math.abs(x) < 1e-10
                                ? 2 * cutoff
                                : Math.sin(2 * Math.PI * cutoff * x) / (Math.PI * x);
                double v = sinc * (0.5 + 0.5 * Math.cos(Math.PI * x / 16));
                kernel[p][k] = v;
                sum += v;
            }
            for (int k = 0; k < 32; k++) kernel[p][k] /= sum;
        }
    }

    public void accept(float x) throws Exception {
        if (done) throw new IllegalStateException();
        if (kernel == null) {
            sink.sample(x);
            return;
        }
        ring[(int) input++ & (RING_SIZE - 1)] = x;
        emit(false);
    }

    private void emit(boolean finish) throws Exception {
        while (finish ? position < input : (long) position + 16 < input) {
            long center = (long) position;
            double[] coefficients = kernel[(int) ((position - center) * PHASES)];
            long first = center - 15;
            int start = (int) Math.max(0, -first);
            int end = (int) Math.min(32, input - first);
            double sum = 0;
            for (int k = start; k < end; k++) {
                int at = (int) (first + k) & (RING_SIZE - 1);
                sum += ring[at] * coefficients[k];
            }
            sink.sample((float) sum);
            position += step;
        }
    }

    public void finish() throws Exception {
        if (done) return;
        done = true;
        if (kernel != null) {
            try {
                emit(true);
            } finally {
                java.util.Arrays.fill(ring, 0);
            }
        }
    }
}
