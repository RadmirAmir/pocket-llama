import dev.pocketllama.UploadProbe;

import java.util.Random;

public final class UploadBench {
    public static void main(String[] args) throws Exception {
        for (int mib : new int[] {1, 6}) {
            byte[] jpeg = new byte[mib * 1024 * 1024 - 2];
            new Random(43).nextBytes(jpeg);
            Bench.measure("ocr-upload-" + mib + "MiB", 3, 9, 1, () -> UploadProbe.send(jpeg));
        }
    }
}
