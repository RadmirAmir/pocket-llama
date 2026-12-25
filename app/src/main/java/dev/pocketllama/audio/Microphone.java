package dev.pocketllama.audio;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.MediaRecorder;

import java.io.IOException;

/** One mono PCM contract for recordings and enrollment. The caller owns the returned recorder. */
public final class Microphone {
    public static final String PERMISSION = "Разрешите доступ к микрофону";

    private Microphone() {}

    public static AudioRecord open(Context context, int... rates) throws IOException {
        // The prompt and the actual open may be separated by a countdown or service startup.
        if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO)
                != PackageManager.PERMISSION_GRANTED) throw new IOException(PERMISSION);
        boolean supported = false;
        for (int rate : rates) {
            int min =
                    AudioRecord.getMinBufferSize(
                            rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
            if (min <= 0) continue;
            supported = true;
            try {
                AudioRecord mic =
                        new AudioRecord.Builder()
                                .setAudioSource(MediaRecorder.AudioSource.VOICE_RECOGNITION)
                                .setAudioFormat(
                                        new AudioFormat.Builder()
                                                .setSampleRate(rate)
                                                .setChannelMask(AudioFormat.CHANNEL_IN_MONO)
                                                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                                                .build())
                                .setBufferSizeInBytes(Math.max(4 * min, 16384))
                                .build();
                if (mic.getState() == AudioRecord.STATE_INITIALIZED && mic.getSampleRate() == rate)
                    return mic;
                mic.release();
            } catch (SecurityException revoked) {
                throw new IOException(PERMISSION, revoked);
            } catch (IllegalArgumentException | UnsupportedOperationException unsupported) {
                // Some microphones advertise 24 kHz but only open at 16 kHz.
            }
        }
        throw new IOException(
                !supported && rates.length == 1 && rates[0] == 16000
                        ? "Микрофон не поддерживает PCM 16 кГц"
                        : "Не удалось открыть микрофон");
    }
}
