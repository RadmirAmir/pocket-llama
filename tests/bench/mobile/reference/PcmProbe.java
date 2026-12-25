import dev.pocketllama.voice.PcmFile;

public class PcmProbe {
    public static float[] read(PcmFile f, long p, float[] a) throws Exception {
        return f.read(p, 512);
    }
}
