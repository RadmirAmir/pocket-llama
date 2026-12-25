package dev.pocketllama.voice;

import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.util.Arrays;
import java.util.Random;

/** Slow, direct DFT oracle for both mel frontends. No butterfly or support tables in common. */
public final class SignalFeatureTests {
    private static double mel(double hz) {
        return 1127 * Math.log1p(hz / 700);
    }

    private static double hz(double mel) {
        return 700 * Math.expm1(mel / 1127);
    }

    private static float[] reference(float[] signal, boolean kaldi) {
        int window = kaldi ? 400 : 320;
        int fft = kaldi ? 512 : 320;
        int bands = kaldi ? 80 : 64;
        int frames = 1 + Math.max(0, signal.length - window) / 160;
        float[] result = new float[frames * bands];
        for (int t = 0; t < frames; t++) {
            double[] frame = new double[window];
            double sum = 0;
            for (int j = 0; j < window; j++) {
                int i = t * 160 + j;
                frame[j] = i < signal.length ? signal[i] : 0;
                sum += frame[j];
            }
            if (kaldi) {
                for (int j = 0; j < window; j++) frame[j] -= sum / window;
                for (int j = window - 1; j > 0; j--) frame[j] -= .97 * frame[j - 1];
                frame[0] *= .03;
            }
            for (int j = 0; j < window; j++) {
                double hann = .5 - .5 * Math.cos(2 * Math.PI * j / (kaldi ? window - 1 : window));
                frame[j] *= kaldi ? Math.pow(hann, .85) : hann;
            }
            double[] power = new double[fft / 2 + 1];
            for (int k = 0; k < power.length; k++) {
                double re = 0, im = 0;
                for (int j = 0; j < window; j++) {
                    double phase = 2 * Math.PI * j * k / fft;
                    re += frame[j] * Math.cos(phase);
                    im -= frame[j] * Math.sin(phase);
                }
                power[k] = re * re + im * im;
            }
            double low = kaldi ? mel(20) : 0, step = (mel(8000) - low) / (bands + 1);
            for (int b = 0; b < bands; b++) {
                double l = low + step * b, m = l + step, r = m + step;
                if (!kaldi) {
                    l = hz(l);
                    m = hz(m);
                    r = hz(r);
                }
                double energy = 0;
                for (int k = 0; k < power.length; k++) {
                    double f = k * 16000.0 / fft;
                    if (kaldi) f = mel(f);
                    if (f > l && f < r)
                        energy += power[k] * (f <= m ? (f - l) / (m - l) : (r - f) / (r - m));
                }
                double bounded =
                        kaldi
                                ? Math.max(energy, Math.ulp(1f))
                                : Math.min(1e9, Math.max(1e-9, energy));
                result[kaldi ? t * bands + b : b * frames + t] = (float) Math.log(bounded);
            }
        }
        if (kaldi)
            for (int b = 0; b < bands; b++) {
                double sum = 0;
                for (int t = 0; t < frames; t++) sum += result[t * bands + b];
                for (int t = 0; t < frames; t++) result[t * bands + b] -= (float) (sum / frames);
            }
        return result;
    }

    public static void main(String[] args) {
        int checked = 0;
        Random random = new Random(28403);
        for (boolean speaker : new boolean[] {false, true}) {
            SignalFeatures reused = new SignalFeatures(speaker);
            for (int size :
                    new int[] {
                        805, 319, 320, 400, 480, 799, 1600, 0, 1, 321, 798, 560, 479, 1024
                    }) {
                float[] audio = new float[size];
                for (int s = 0; s < size; s++) audio[s] = random.nextFloat() - .5f;
                float[] original = audio.clone();
                float[] expected = reference(audio, speaker);
                float[] actual = reused.extract(audio);
                FloatBuffer input = reused.input(audio);
                if (!input.isDirect()
                        || input.order() != ByteOrder.nativeOrder()
                        || input.position() != 0
                        || input.remaining() != actual.length)
                    throw new AssertionError("Unexpected direct tensor input");
                float[] copy = new float[input.remaining()];
                input.get(copy);
                if (!Arrays.equals(actual, copy))
                    throw new AssertionError("Different tensor values");
                float[] shared = Arrays.copyOf(audio, size + 480);
                Arrays.fill(shared, size, shared.length, Float.NaN);
                FloatBuffer window = reused.input(shared, size);
                if (window.remaining() != copy.length)
                    throw new AssertionError("PCM prefix length");
                window.get(copy);
                if (!Arrays.equals(actual, copy)) throw new AssertionError("PCM tail leaked");
                if (!Arrays.equals(audio, original) || actual.length != expected.length)
                    throw new AssertionError("Input or shape changed");
                for (int i = 0; i < actual.length; i++) {
                    if (!Float.isFinite(actual[i]) || Math.abs(actual[i] - expected[i]) > 2e-5f)
                        throw new AssertionError(
                                "DFT mismatch " + speaker + " / " + size + " / " + i);
                    checked++;
                }
            }
            FloatBuffer last = reused.input(new float[] {1, 0, 1});
            reused.release();
            last.clear();
            while (last.hasRemaining())
                if (last.get() != 0) throw new AssertionError("Old features after release");
        }
        System.out.println(
                "PASS "
                        + checked
                        + " log-mel values vs direct DFT on reused GigaAM and CAM++ frontends");
    }
}
