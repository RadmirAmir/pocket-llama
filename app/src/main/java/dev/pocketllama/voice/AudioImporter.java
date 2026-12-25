package dev.pocketllama.voice;

import android.content.Context;
import android.media.AudioFormat;
import android.media.MediaCodec;
import android.media.MediaDataSource;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.net.Uri;
import android.os.SystemClock;

import dev.pocketllama.security.Vault;

import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.Arrays;

/**
 * Decode into a private temporary file. Only a complete, closed PCM file can replace the target.
 */
public final class AudioImporter {
    private static final long MAX_SAMPLES = PcmFile.RATE * 6L * 3600;
    private static final int TIMEOUT_US = 10000;

    public interface Check {
        void check(long samples) throws Exception;
    }

    private AudioImporter() {}

    public static long decode(Context context, Uri uri, File output, Check check) throws Exception {
        return decode(context, uri, null, output, check);
    }

    public static long decode(Context context, MediaDataSource source, File output, Check check)
            throws Exception {
        return decode(context, null, source, output, check);
    }

    private static long decode(
            Context context, Uri uri, MediaDataSource source, File output, Check check)
            throws Exception {
        File directory = output.getParentFile();
        File temp = new File(directory, output.getName() + ".part");
        MediaExtractor extractor = new MediaExtractor();
        try {
            check.check(0);
            if (source != null) extractor.setDataSource(source);
            else extractor.setDataSource(context, uri, null);
            MediaFormat format = selectTrack(extractor);
            long samples;
            try (PcmFile file = new PcmFile(temp, true, Vault.key(context))) {
                ensureSpace(directory);
                samples = convert(extractor, format, file, directory, check);
            }
            check.check(samples);
            Files.move(
                    temp.toPath(),
                    output.toPath(),
                    StandardCopyOption.ATOMIC_MOVE,
                    StandardCopyOption.REPLACE_EXISTING);
            return samples;
        } finally {
            temp.delete();
            extractor.release();
        }
    }

    private static void ensureSpace(File directory) throws IOException {
        if (directory.getUsableSpace() < 64L * 1024 * 1024)
            throw new IOException("Недостаточно места для декодированного аудио");
    }

    private static MediaFormat selectTrack(MediaExtractor extractor) throws IOException {
        for (int i = 0; i < extractor.getTrackCount(); i++) {
            MediaFormat format = extractor.getTrackFormat(i);
            String mime = format.getString(MediaFormat.KEY_MIME);
            if (mime != null && mime.startsWith("audio/")) {
                extractor.selectTrack(i);
                return format;
            }
        }
        throw new IOException("В файле нет поддерживаемой аудиодорожки");
    }

    private static int channels(MediaFormat format) throws IOException {
        int channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT);
        if (channels < 1 || channels > 8) throw new IOException("Неподдерживаемое число каналов");
        return channels;
    }

    private static long convert(
            MediaExtractor extractor, MediaFormat format, PcmFile file, File directory, Check check)
            throws Exception {
        int rate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE);
        int channels = channels(format);
        Sink sink = new Sink(file, directory);
        SincResampler resampler = new SincResampler(rate, sink);
        MediaCodec decoder = MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME));
        try {
            format.setInteger(MediaFormat.KEY_PCM_ENCODING, AudioFormat.ENCODING_PCM_16BIT);
            decoder.configure(format, null, null, 0);
            decoder.start();
            boolean inputDone = false;
            int encoding = AudioFormat.ENCODING_PCM_16BIT;
            MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
            long idleAt = SystemClock.elapsedRealtime();
            while (true) {
                check.check(sink.written);
                boolean queued = false;
                if (!inputDone) {
                    int index = decoder.dequeueInputBuffer(TIMEOUT_US);
                    if (index >= 0) {
                        inputDone = feed(decoder, extractor, index);
                        queued = true;
                    }
                }
                // While more compressed input is available, avoid a 10 ms output wait per packet.
                int index =
                        decoder.dequeueOutputBuffer(info, queued && !inputDone ? 0 : TIMEOUT_US);
                if (index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    MediaFormat actual = decoder.getOutputFormat();
                    if (actual.getInteger(MediaFormat.KEY_SAMPLE_RATE) != rate)
                        throw new IOException("Декодер изменил частоту аудио");
                    channels = channels(actual);
                    encoding =
                            actual.containsKey(MediaFormat.KEY_PCM_ENCODING)
                                    ? actual.getInteger(MediaFormat.KEY_PCM_ENCODING)
                                    : AudioFormat.ENCODING_PCM_16BIT;
                    if (encoding != AudioFormat.ENCODING_PCM_16BIT
                            && encoding != AudioFormat.ENCODING_PCM_FLOAT)
                        throw new IOException("Декодер вернул неподдерживаемый PCM");
                } else if (index >= 0) {
                    try {
                        if (info.size > 0
                                && (info.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0) {
                            mix(
                                    decoder.getOutputBuffer(index),
                                    info,
                                    channels,
                                    encoding,
                                    resampler);
                            idleAt = SystemClock.elapsedRealtime();
                        }
                    } finally {
                        decoder.releaseOutputBuffer(index, false);
                    }
                    if ((info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) break;
                }
                if (SystemClock.elapsedRealtime() - idleAt > 30000)
                    throw new IOException("Аудиодекодер не отвечает");
            }
            resampler.finish();
            sink.flush();
            return sink.written;
        } finally {
            Arrays.fill(sink.block, (short) 0);
            try {
                decoder.stop();
            } catch (IllegalStateException ignored) {
            }
            decoder.release();
        }
    }

    private static boolean feed(MediaCodec decoder, MediaExtractor extractor, int index)
            throws IOException {
        ByteBuffer input = decoder.getInputBuffer(index);
        if (input == null) throw new IOException("Аудиодекодер не отвечает");
        input.clear();
        int n = extractor.readSampleData(input, 0);
        if (n < 0) {
            decoder.queueInputBuffer(index, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM);
            return true;
        }
        decoder.queueInputBuffer(index, 0, n, Math.max(0, extractor.getSampleTime()), 0);
        extractor.advance();
        return false;
    }

    private static void mix(
            ByteBuffer data,
            MediaCodec.BufferInfo info,
            int channels,
            int encoding,
            SincResampler resampler)
            throws Exception {
        boolean floating = encoding == AudioFormat.ENCODING_PCM_FLOAT;
        int frameBytes = channels * (floating ? Float.BYTES : Short.BYTES);
        if (data == null
                || info.offset < 0
                || info.size > data.capacity() - info.offset
                || info.size % frameBytes != 0)
            throw new IOException("Декодер вернул неподдерживаемый PCM");
        data.order(ByteOrder.LITTLE_ENDIAN);
        data.limit(info.offset + info.size);
        data.position(info.offset);
        while (data.hasRemaining()) {
            double mixed = 0;
            for (int c = 0; c < channels; c++)
                mixed += floating ? data.getFloat() : data.getShort() / 32768.0;
            resampler.accept((float) (mixed / channels));
        }
    }

    private static final class Sink implements SincResampler.Sink {
        private final PcmFile file;
        private final File directory;
        private final short[] block = new short[2048];
        private int used;
        private long written;
        private long nextCheckpoint = PcmFile.RATE * 2;

        Sink(PcmFile file, File directory) {
            this.file = file;
            this.directory = directory;
        }

        @Override
        public void sample(float value) throws IOException {
            block[used++] = (short) Math.max(-32768, Math.min(32767, Math.round(value * 32768)));
            if (used == block.length) flush();
        }

        void flush() throws IOException {
            if (used == 0) return;
            if (written + used > MAX_SAMPLES)
                throw new IOException("Импорт ограничен шестью часами аудио");
            file.append(block, used);
            written += used;
            used = 0;
            if (written >= nextCheckpoint) {
                file.checkpoint();
                // Bound statfs calls to one per two seconds of decoded audio.
                ensureSpace(directory);
                nextCheckpoint += PcmFile.RATE * 2;
            }
        }
    }
}
