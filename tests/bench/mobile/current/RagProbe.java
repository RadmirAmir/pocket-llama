package dev.pocketllama.rag;

import java.nio.*;
import java.util.*;

public final class RagProbe {

    public static long rank(float[] queryVector, byte[][] raw, String[] source) {
        RagRanker ranker = new RagRanker(queryVector);
        for (int i = 0; i < raw.length; i++) ranker.semantic(i, source[i], raw[i]);
        ranker.finishSemantic();
        for (int i = 0; i < 40; i++) ranker.keyword(i, source[i], raw[i], i - 40.0);
        long token = 0;
        for (int n = 0; n < 8; n++) {
            RagRanker.Hit best = ranker.next();
            if (best == null) break;
            token = token * 31 + best.id;
            if (n < 7) ranker.accept(best);
        }
        return token;
    }
}
