package dev.pocketllama.voice;

import java.nio.*;

public class FeatureProbe {
    public static FloatBuffer read(SignalFeatures f, float[] p) {
        return f.input(p);
    }
}
