package dev.pocketllama.photo;

public final class OcrBatchPolicyTests {
    private static void check(boolean condition) {
        if (!condition) throw new AssertionError("OCR batch selection");
    }
    public static void main(String[] args) {
        for (long time : new long[]{250, 380, 381, 800}) {
            OcrBatchPolicy p = new OcrBatchPolicy(OcrBatchPolicy.Mode.AUTO);
            for (long sample : new long[]{2000, 100, 170}) {
                check(p.choose(4, 320) == 1);
                p.record(1, 640, 1);
                p.record(1, 320, sample);
            }
            check(p.choose(2, 320) == 1);
            check(p.choose(3, 344) == 1);
            check(p.choose(4, 320) == 4);
            p.record(4, 320, time);
            check(p.choose(4, 320) == (time <= 380 ? 4 : 1));
            check(p.choose(1, 320) == 1);
            p.unsupported();
            check(p.choose(4, 320) == 1);
        }
        System.out.println("PASS: OCR per-document calibration, memory limits and single-line fallback");
    }
}
