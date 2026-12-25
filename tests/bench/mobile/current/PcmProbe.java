import dev.pocketllama.voice.PcmFile;

public class PcmProbe {
    public static float[] read(PcmFile f, long p, float[] a) throws Exception {
        if (f.readInto(p, a) != 512) throw new AssertionError();
        return a;
    }
}
