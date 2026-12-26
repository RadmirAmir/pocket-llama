package dev.pocketllama.voice;

import java.io.File;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.ShortBuffer;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.StringJoiner;

/** Sample the Android speaker lookup even where the recognizer emits no words. */
public final class LiveSpeakerFrames {
    public static void main(String[] args) throws Exception {
        ShortBuffer pcm =
                ByteBuffer.wrap(Files.readAllBytes(new File(args[2]).toPath()))
                        .order(ByteOrder.LITTLE_ENDIAN)
                        .asShortBuffer();
        int samples = pcm.remaining();
        StringJoiner labels = new StringJoiner(" ");
        try (FastDiarStream stream = new FastDiarStream(new File(args[0]), new File(args[1]))) {
            float[] packet = new float[LiveTranscript.PACKET];
            long ms = 0;
            while (pcm.hasRemaining()) {
                int count = Math.min(pcm.remaining(), packet.length);
                for (int i = 0; i < count; i++) packet[i] = pcm.get() / 32768f;
                Arrays.fill(packet, count, packet.length, 0);
                stream.push(packet, count);
                if (!pcm.hasRemaining()) stream.finish();
                // Read as soon as labels are decided, before the bounded history wraps.
                while (ms < stream.decidedMs()) {
                    long center = Math.min(ms + 40, (samples - 1) / 16);
                    labels.add(center + ":" + stream.at(center));
                    ms += 80;
                }
            }
            if (ms / 80 != (samples + 1279) / 1280) throw new AssertionError("Missing frames");
        }
        System.out.println(labels);
    }
}
