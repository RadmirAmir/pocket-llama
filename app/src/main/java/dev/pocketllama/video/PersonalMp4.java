package dev.pocketllama.video;

import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.media.MediaCodec;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.media.MediaMuxer;
import android.net.Uri;
import android.os.Environment;
import android.os.ParcelFileDescriptor;
import android.provider.MediaStore;

import dev.pocketllama.security.Vault;

import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;

import javax.crypto.SecretKey;

/** Explicit export only. The two inputs stay encrypted and the MP4 stays pending until finalized. */
final class PersonalMp4 {
    interface Guard {
        void check() throws Exception;
    }

    private static final String FAILED =
            "Не удалось сохранить MP4. Проверьте свободное место и повторите попытку.";
    private static final String UNSUPPORTED =
            "Для сохранения MP4 нужны полные дорожки H.264 и AAC.";
    private static final int MAX_SAMPLE_BYTES = 16 * 1024 * 1024;

    private PersonalMp4() {}

    static void save(Context context, File encryptedAudio, File encryptedVideo, String jobId, Guard guard)
            throws Exception {
        if (jobId == null || !jobId.matches("[a-zA-Z0-9_-]{1,64}")) throw new IOException(FAILED);
        guard.check();
        ContentResolver resolver = context.getContentResolver();
        Uri pending = null;
        try {
            SecretKey key = Vault.key(context);
            try (EncryptedMediaSource audio = new EncryptedMediaSource(encryptedAudio, key);
                    EncryptedMediaSource video = new EncryptedMediaSource(encryptedVideo, key);
                    Track a = new Track();
                    Track v = new Track()) {
                a.open(audio, MediaFormat.MIMETYPE_AUDIO_AAC);
                v.open(video, MediaFormat.MIMETYPE_VIDEO_AVC);
                check(guard);
                ContentValues values = new ContentValues();
                values.put(MediaStore.MediaColumns.DISPLAY_NAME, "Pocket-" + jobId + ".mp4");
                values.put(MediaStore.MediaColumns.MIME_TYPE, "video/mp4");
                values.put(MediaStore.MediaColumns.RELATIVE_PATH,
                        Environment.DIRECTORY_DOWNLOADS + "/Pocket Llama/");
                values.put(MediaStore.MediaColumns.IS_PENDING, 1);
                pending = resolver.insert(
                        MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), values);
                if (pending == null) throw new IOException(FAILED);
                try (ParcelFileDescriptor descriptor = resolver.openFileDescriptor(pending, "rw")) {
                    if (descriptor == null) throw new IOException(FAILED);
                    mux(descriptor, a, v, guard);
                    descriptor.getFileDescriptor().sync();
                    if (descriptor.getStatSize() == 0) throw new IOException(FAILED);
                }
            }
            check(guard);
            ContentValues ready = new ContentValues();
            ready.put(MediaStore.MediaColumns.IS_PENDING, 0);
            if (resolver.update(pending, ready, null, null) != 1) throw new IOException(FAILED);
            pending = null;
        } catch (Stopped stopped) {
            throw stopped.reason;
        } catch (InvalidTrack invalid) {
            throw invalid;
        } catch (Exception failure) {
            throw new IOException(FAILED, failure);
        } finally {
            if (pending != null) {
                try {
                    resolver.delete(pending, null, null);
                } catch (RuntimeException ignored) {
                    // If the provider is unavailable, the row remains pending and expires automatically.
                }
            }
        }
    }

    private static void mux(ParcelFileDescriptor descriptor, Track audio, Track video, Guard guard)
            throws Exception {
        MediaMuxer muxer = new MediaMuxer(descriptor.getFileDescriptor(),
                MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
        boolean finished = false;
        try {
            if (video.format.containsKey(MediaFormat.KEY_ROTATION))
                muxer.setOrientationHint(video.format.getInteger(MediaFormat.KEY_ROTATION));
            video.output = muxer.addTrack(video.format);
            audio.output = muxer.addTrack(audio.format);
            muxer.start();
            MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
            ByteBuffer buffer = ByteBuffer.allocateDirect(256 * 1024);
            // Shift both streams together for AAC priming. Keep AVC decode order, including B frames.
            long offset = -Math.min(0, Math.min(audio.time(), video.time()));
            while (audio.hasSample || video.hasSample) {
                check(guard);
                Track track = !video.hasSample || audio.hasSample && audio.time() <= video.time()
                        ? audio : video;
                MediaExtractor source = track.extractor;
                long size = source.getSampleSize();
                int flags = source.getSampleFlags();
                if (size <= 0 || size > MAX_SAMPLE_BYTES
                        || (flags & (MediaExtractor.SAMPLE_FLAG_ENCRYPTED
                                | MediaExtractor.SAMPLE_FLAG_PARTIAL_FRAME)) != 0) throw new InvalidTrack();
                if (size > buffer.capacity())
                    buffer = ByteBuffer.allocateDirect(Integer.highestOneBit((int) size - 1) << 1);
                buffer.clear();
                int bytes = source.readSampleData(buffer, 0);
                if (bytes != size) throw new InvalidTrack();
                long time = track.time();
                int codecFlags = (flags & MediaExtractor.SAMPLE_FLAG_SYNC) == 0
                        ? 0 : MediaCodec.BUFFER_FLAG_KEY_FRAME;
                info.set(0, bytes, Math.addExact(time, offset), codecFlags);
                muxer.writeSampleData(track.output, buffer, info);
                track.last = Math.max(track.last, time);
                track.hasSample = source.advance();
            }
            audio.checkEnd();
            video.checkEnd();
            check(guard);
            muxer.stop();
            finished = true;
        } finally {
            try {
                muxer.release();
            } catch (RuntimeException failure) {
                if (finished) throw failure;
            }
        }
    }

    private static final class Track implements AutoCloseable {
        final MediaExtractor extractor = new MediaExtractor();
        MediaFormat format;
        int output;
        boolean hasSample;
        long last = -1;

        void open(EncryptedMediaSource input, String mime) throws IOException {
            extractor.setDataSource(input);
            for (int i = 0; i < extractor.getTrackCount(); i++) {
                MediaFormat candidate = extractor.getTrackFormat(i);
                if (!mime.equals(candidate.getString(MediaFormat.KEY_MIME))) continue;
                extractor.selectTrack(i);
                if (extractor.getSampleTrackIndex() != i) throw new InvalidTrack();
                format = candidate;
                hasSample = true;
                return;
            }
            throw new InvalidTrack();
        }

        long time() {
            return extractor.getSampleTime();
        }

        void checkEnd() throws InvalidTrack {
            // A failed read can look like early EOF. Allow for the last frame and edit-list padding.
            if (format.containsKey(MediaFormat.KEY_DURATION)
                    && format.getLong(MediaFormat.KEY_DURATION) > last + 2_000_000L)
                throw new InvalidTrack();
        }

        @Override public void close() {
            extractor.release();
        }
    }

    private static final class InvalidTrack extends IOException {
        InvalidTrack() { super(UNSUPPORTED); }
    }

    // Keep cancellation, low-space and thermal messages from the caller intact.
    private static final class Stopped extends Exception {
        final Exception reason;
        Stopped(Exception reason) { this.reason = reason; }
    }

    private static void check(Guard guard) throws Stopped {
        try {
            guard.check();
        } catch (Exception stop) {
            throw new Stopped(stop);
        }
    }
}
