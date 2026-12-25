import dev.pocketllama.rag.*;

import java.nio.*;
import java.util.*;

public final class RagBench {
    public static void main(String[] args) throws Exception {
        int size = 4096;
        Random random = new Random(55);
        byte[][] raw = new byte[size][];
        float[] v = new float[768];
        v[0] = 1;
        String[] source = new String[size];
        for (int i = 0; i < size; i++) {
            source[i] = "doc" + (i % 61);
            ByteBuffer b = ByteBuffer.allocate(3072).order(ByteOrder.LITTLE_ENDIAN);
            // Only a latency control. Both rankers should return the same eight IDs
            // when the first eight hits lead on BOTH signals. Disagreements are
            // scored separately against labeled RU/EN data in retrieval.py.
            float first = i < 8 ? .99f - .004f * i : random.nextFloat() * .78f;
            b.putFloat(first);
            b.putFloat(
                    (i < 8 ? 1 + i : 1 + random.nextInt(767)) * 4,
                    (float) Math.sqrt(1 - first * first));
            raw[i] = b.array();
        }
        Bench.measure("rag.rank4096", 6, 15, 1, () -> RagProbe.rank(v, raw, source));
        String value = "A note о проекте ".repeat(75);
        Bench.measure("rag.hash", 4, 11, 100, () -> RagText.hash(value).hashCode());
    }
}
