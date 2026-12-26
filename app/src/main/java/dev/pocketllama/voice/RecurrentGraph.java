package dev.pocketllama.voice;

import ai.onnxruntime.*;

import java.io.File;
import java.io.IOException;
import java.nio.*;
import java.util.*;

/**
 * Single-owner streaming graph. The first inputs/outputs carry the packet, the remainder are the
 * matched state pairs of a pinned export. Keep the preceding ORT result alive until the next call
 * returns. In particular, never copy the 54 Zapformer caches to Java.
 */
final class RecurrentGraph implements AutoCloseable {
    private static final OrtEnvironment ENV = OrtEnvironment.getEnvironment();
    private final OrtSession session;
    private final String[] inputNames;
    private final int dataInputs, dataOutputs;
    private final List<OnnxTensor> zeros = new ArrayList<>();
    private OrtSession.Result state;

    RecurrentGraph(File file, int threads, int dataInputs, int dataOutputs) throws Exception {
        session = SpeechModels.open(file, threads);
        this.dataInputs = dataInputs;
        this.dataOutputs = dataOutputs;
        try {
            inputNames = session.getInputNames().toArray(new String[0]);
            if (inputNames.length - dataInputs != session.getNumOutputs() - dataOutputs)
                throw new IOException("Inconsistent streaming model state");
            Map<String, NodeInfo> info = session.getInputInfo();
            for (int i = dataInputs; i < inputNames.length; i++) {
                TensorInfo tensor = (TensorInfo) info.get(inputNames[i]).getInfo();
                long[] shape = tensor.getShape();
                int n = 1;
                for (int j = 0; j < shape.length; j++) {
                    if (shape[j] == -1) shape[j] = 1; // batch of one
                    n = Math.multiplyExact(n, Math.toIntExact(shape[j]));
                }
                if (tensor.type == OnnxJavaType.INT64) zeros.add(integer(0, shape));
                else if (tensor.type == OnnxJavaType.FLOAT)
                    zeros.add(floats(FloatBuffer.allocate(n), shape));
                else throw new IOException("Unsupported streaming model state");
            }
        } catch (Exception | Error e) {
            close();
            throw e;
        }
    }

    static OnnxTensor floats(FloatBuffer buffer, long... shape) throws OrtException {
        return OnnxTensor.createTensor(ENV, buffer, shape);
    }

    static OnnxTensor integer(long value, long... shape) throws OrtException {
        return OnnxTensor.createTensor(ENV, LongBuffer.wrap(new long[] {value}), shape);
    }

    void step(OnnxTensor... packet) throws OrtException {
        if (packet.length != dataInputs) throw new IllegalArgumentException("Packet shape");
        Map<String, OnnxTensor> inputs = new LinkedHashMap<>();
        for (int i = 0; i < dataInputs; i++) inputs.put(inputNames[i], packet[i]);
        for (int i = dataInputs; i < inputNames.length; i++) {
            int j = i - dataInputs;
            inputs.put(inputNames[i], state == null ? zeros.get(j) : output(dataOutputs + j));
        }
        OrtSession.Result next = session.run(inputs);
        release();
        state = next;
    }

    OnnxTensor output(int i) {
        return (OnnxTensor) state.get(i);
    }

    private void release() {
        if (state != null) state.close();
        for (OnnxTensor tensor : zeros) tensor.close();
        zeros.clear();
    }

    @Override
    public void close() throws OrtException {
        release();
        session.close();
    }
}
