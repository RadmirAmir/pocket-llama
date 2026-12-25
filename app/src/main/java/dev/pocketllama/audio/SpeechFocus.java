package dev.pocketllama.audio;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;

/**
 * Main-thread ownership of one private playback request. Lost focus never starts playback again.
 */
public final class SpeechFocus implements AutoCloseable {
    public static final AudioAttributes ATTRIBUTES =
            new AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .setAllowedCapturePolicy(AudioAttributes.ALLOW_CAPTURE_BY_NONE)
                    .build();

    private final Context context;
    private final AudioManager manager;
    private final Runnable pause, stop;
    private final Handler main = new Handler(Looper.getMainLooper());
    private Request current;

    public SpeechFocus(Context context, Runnable pause, Runnable stop) {
        this.context = context.getApplicationContext();
        manager = this.context.getSystemService(AudioManager.class);
        this.pause = pause;
        this.stop = stop;
    }

    private final class Request extends BroadcastReceiver
            implements AudioManager.OnAudioFocusChangeListener {
        final AudioFocusRequest focus =
                new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                        .setAudioAttributes(ATTRIBUTES)
                        .setWillPauseWhenDucked(true)
                        .setOnAudioFocusChangeListener(this, main)
                        .build();

        @Override
        public void onAudioFocusChange(int change) {
            if (current != this || change >= 0) return;
            if (change == AudioManager.AUDIOFOCUS_LOSS) stop.run();
            else pause.run();
        }

        @Override
        public void onReceive(Context context, Intent intent) {
            if (current == this
                    && AudioManager.ACTION_AUDIO_BECOMING_NOISY.equals(intent.getAction()))
                stop.run();
        }
    }

    public boolean acquire() {
        if (current != null) return true;
        Request request = new Request();
        IntentFilter filter = new IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY);
        if (Build.VERSION.SDK_INT >= 33)
            context.registerReceiver(request, filter, Context.RECEIVER_NOT_EXPORTED);
        else context.registerReceiver(request, filter);
        try {
            if (manager.requestAudioFocus(request.focus) != AudioManager.AUDIOFOCUS_REQUEST_GRANTED)
                return false;
            current = request;
            return true;
        } finally {
            if (current != request) context.unregisterReceiver(request);
        }
    }

    @Override
    public void close() {
        Request request = current;
        current = null;
        if (request == null) return;
        try {
            context.unregisterReceiver(request);
        } finally {
            manager.abandonAudioFocusRequest(request.focus);
        }
    }
}
