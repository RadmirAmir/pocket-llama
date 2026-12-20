package dev.pocketllama.voice;

import ai.onnxruntime.*;
import java.io.*;
import java.nio.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

/** All ONNX sessions live in :speech, never in the recording/UI process. CPU INT8,
 * sequential execution, no spinning, no persistent large allocation arena. */
public final class SpeechModels {
    private SpeechModels(){}
    private static final OrtEnvironment ENV=OrtEnvironment.getEnvironment();
    public static OrtSession open(File file,int threads)throws OrtException {
        try(OrtSession.SessionOptions options=new OrtSession.SessionOptions()) {
            options.setIntraOpNumThreads(Math.max(1,Math.min(4,threads))); options.setInterOpNumThreads(1);
            options.setExecutionMode(OrtSession.SessionOptions.ExecutionMode.SEQUENTIAL);
            options.setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT);
            options.setCPUArenaAllocator(false);options.setMemoryPatternOptimization(false);
            options.addConfigEntry("session.intra_op.allow_spinning","0");
            options.addConfigEntry("session.inter_op.allow_spinning","0");
            return ENV.createSession(file.getAbsolutePath(),options);
        }
    }
    public static final class Asr implements SpeechRecognizer {
        private final OrtSession session;
        private final SignalFeatures frontend = new SignalFeatures(false);
        private final GigaAmCtc decoder;
        private final OrtSession.RunOptions run;

        public Asr(File dir, int threads) throws Exception {
            try (BufferedReader reader = java.nio.file.Files.newBufferedReader(
                    new File(dir, "tokens.txt").toPath(), StandardCharsets.UTF_8)) {
                decoder = new GigaAmCtc(reader);
            }
            session = open(new File(dir, "gigaam-v4.int8.onnx"), threads);
            try {
                run = new OrtSession.RunOptions();
            } catch (Exception failure) {
                session.close();
                throw failure;
            }
        }

        @Override public void cancel() {
            try { run.setTerminate(true); } catch (Exception ignored) {}
        }

        @Override public List<Word> recognize(float[] pcm, long offsetMs) throws Exception {
            if (pcm.length > 16000 * 30) throw new IOException("ASR окно превышает 30 секунд");
            if (pcm.length < 320) return Collections.emptyList();
            int first = 0;
            while (first < pcm.length && pcm[first] == 0f) first++;
            if (first == pcm.length) return Collections.emptyList();
            int frames = frontend.frames(pcm.length);
            try (OnnxTensor features = OnnxTensor.createTensor(ENV, FloatBuffer.wrap(frontend.extract(pcm)),
                         new long[]{1, 64, frames});
                 OnnxTensor length = OnnxTensor.createTensor(ENV, LongBuffer.wrap(new long[]{frames}),
                         new long[]{1})) {
                Map<String, OnnxTensor> inputs = new HashMap<>();
                inputs.put("features", features);
                inputs.put("feature_lengths", length);
                try (OrtSession.Result result = session.run(inputs, run)) {
                    OnnxTensor probs = (OnnxTensor) result.get("log_probs").orElseThrow(
                            () -> new IOException("GigaAM v4: missing log_probs"));
                    long[] shape = probs.getInfo().getShape();
                    if (shape.length != 3 || shape[0] != 1 || shape[2] != GigaAmCtc.CLASSES)
                        throw new IOException("Expected GigaAM v4 E2E CTC (146 classes)");
                    long[] valid = (long[]) result.get("encoded_lengths").orElseThrow(
                            () -> new IOException("GigaAM v4: missing encoded_lengths")).getValue();
                    if (valid.length != 1) throw new IOException("GigaAM v4: invalid batch");
                    return decoder.decode(probs.getFloatBuffer(), Math.toIntExact(shape[1]),
                            Math.toIntExact(valid[0]), pcm.length, offsetMs);
                }
            }
        }

        @Override public void close() throws Exception {
            try { session.close(); } finally { run.close(); }
        }
    }
    public static final class Speaker implements AutoCloseable {
        private final OrtSession session;private final SignalFeatures frontend=new SignalFeatures(true);
        public Speaker(File dir,int threads)throws Exception{session=open(new File(dir,"campplus.onnx"),threads);}
        public float[] embed(float[] pcm)throws Exception {
            float[] features=frontend.extract(pcm);
            try(OnnxTensor f=OnnxTensor.createTensor(ENV,FloatBuffer.wrap(features),new long[]{1,frontend.frames(pcm.length),80});OrtSession.Result result=session.run(Collections.singletonMap("x",f))){
                FloatBuffer b=((OnnxTensor)result.get(0)).getFloatBuffer();float[] v=new float[b.remaining()];b.get(v);return SpeakerClusters.normalize(v);
            }
        }
        @Override public void close()throws Exception{session.close();}
    }
    public static final class Vad implements AutoCloseable {
        private final OrtSession session;private float[] state=new float[256],context=new float[64];
        public Vad(File dir)throws Exception{session=open(new File(dir,"silero.onnx"),1);}
        /** Silero v5 16k: 512 samples plus a 64-sample left context; state reset per recording. */
        public float probability(float[] pcm,int count)throws Exception {
            float[] input=new float[576];System.arraycopy(context,0,input,0,64);System.arraycopy(pcm,0,input,64,Math.min(count,512));
            try(OnnxTensor x=OnnxTensor.createTensor(ENV,FloatBuffer.wrap(input),new long[]{1,576});OnnxTensor s=OnnxTensor.createTensor(ENV,FloatBuffer.wrap(state),new long[]{2,1,128});OnnxTensor sr=OnnxTensor.createTensor(ENV,LongBuffer.wrap(new long[]{16000}),new long[]{});
                OrtSession.Result r=session.run(new HashMap<String,OnnxTensor>(){{put("input",x);put("state",s);put("sr",sr);}})){
                ((OnnxTensor)r.get("stateN").get()).getFloatBuffer().get(state);System.arraycopy(input,512,context,0,64);return ((OnnxTensor)r.get("output").get()).getFloatBuffer().get();
            }
        }
        @Override public void close()throws Exception{session.close();}
    }
}
