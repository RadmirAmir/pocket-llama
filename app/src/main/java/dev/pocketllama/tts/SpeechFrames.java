package dev.pocketllama.tts;

import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;

/** A bounded packet reader. EOF without the completion frame is a synthesis failure. */
final class SpeechFrames {
    interface Output {
        void write(int part, byte[] pcm, int bytes) throws Exception;
    }

    private SpeechFrames() {}

    static void read(InputStream stream, int parts, Output target) throws Exception {
        DataInputStream in = new DataInputStream(stream);
        byte[] buffer = new byte[16384];
        int previous = -1;
        try {
            while (true) {
                int part = in.readInt();
                int size = in.readInt();
                if (part == -1 && size == 0 && previous >= 0) return;
                if (part < 0
                        || part < previous
                        || part >= parts
                        || size <= 0
                        || size > buffer.length
                        || size % 2 != 0) throw new IOException();
                in.readFully(buffer, 0, size);
                target.write(part, buffer, size);
                previous = part;
            }
        } finally {
            java.util.Arrays.fill(buffer, (byte) 0);
        }
    }
}
