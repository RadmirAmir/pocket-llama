package dev.pocketllama;

import static dev.pocketllama.UiMessage.object;

import android.content.ContentResolver;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorSpace;
import android.graphics.ImageDecoder;
import android.net.Uri;
import android.provider.OpenableColumns;
import android.util.Base64;
import android.util.Base64OutputStream;

import dev.pocketllama.core.TextAttachment;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.Locale;
import java.util.UUID;

/** Import only from the system picker. Decode small vision inputs off the UI thread. */
final class ChatAttachment {
    private ChatAttachment() {}

    static JSONObject read(ContentResolver resolver, Uri uri, boolean vision) throws Exception {
        if (uri == null || !ContentResolver.SCHEME_CONTENT.equals(uri.getScheme()))
            throw new IOException(I18n.t("Не удалось открыть файл"));
        String name = I18n.t("Вложение"), mime = resolver.getType(uri);
        long size = -1;
        try (Cursor cursor =
                resolver.query(
                        uri,
                        new String[] {OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE},
                        null,
                        null,
                        null)) {
            if (cursor != null && cursor.moveToFirst()) {
                int n = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                int s = cursor.getColumnIndex(OpenableColumns.SIZE);
                if (n >= 0 && !cursor.isNull(n)) name = cursor.getString(n);
                if (s >= 0 && !cursor.isNull(s)) size = cursor.getLong(s);
            }
        }
        if (name.length() > 180)
            name = name.substring(0, Character.isHighSurrogate(name.charAt(179)) ? 179 : 180);
        name = name.replaceAll("[\\p{Cc}\\u2028\\u2029]", " ");
        String lower = name.toLowerCase(Locale.ROOT);
        boolean image =
                (mime != null && mime.startsWith("image/"))
                        || lower.matches(".*\\.(png|jpg|jpeg|webp|heic|heif|avif|gif|bmp)$");
        byte[] bytes = null;
        try {
            try (InputStream input = resolver.openInputStream(uri)) {
                if (input == null) throw new IOException(I18n.t("Не удалось открыть файл"));
                bytes =
                        TextAttachment.readLimited(
                                input, image ? 20 * 1024 * 1024 : TextAttachment.MAX_BYTES, size);
            }
            JSONObject result =
                    object("id", UUID.randomUUID().toString(), "name", name, "bytes", bytes.length);
            if (!image && !imageSignature(bytes))
                return result.put("kind", "text").put("text", TextAttachment.decode(bytes));
            if (!vision)
                throw new IOException(
                        I18n.t(
                                "Запущенная модель не принимает картинки. Загрузите совместимый"
                                    + " mmproj и перезапустите API."));
            return jpeg(result, bytes);
        } catch (OutOfMemoryError memory) {
            throw new IOException(I18n.t("Не удалось подготовить изображение"), memory);
        } finally {
            if (bytes != null) Arrays.fill(bytes, (byte) 0);
        }
    }

    private static boolean imageSignature(byte[] bytes) {
        return bytes.length >= 8
                && ((bytes[0] == (byte) 0xff && bytes[1] == (byte) 0xd8)
                        || (bytes[0] == (byte) 0x89
                                && bytes[1] == 'P'
                                && bytes[2] == 'N'
                                && bytes[3] == 'G'));
    }

    private static JSONObject jpeg(JSONObject result, byte[] bytes) throws Exception {
        Bitmap decoded = null, flattened = null;
        try {
            decoded =
                    ImageDecoder.decodeBitmap(
                            ImageDecoder.createSource(ByteBuffer.wrap(bytes)),
                            (decoder, info, source) -> {
                                int width = info.getSize().getWidth(),
                                        height = info.getSize().getHeight();
                                if (width <= 0
                                        || height <= 0
                                        || (long) width * height > 500_000_000L)
                                    throw new IllegalArgumentException(
                                            I18n.t("Неподдерживаемый размер изображения"));
                                double scale = Math.min(1.0, 1024.0 / Math.max(width, height));
                                decoder.setTargetSize(
                                        Math.max(1, (int) Math.round(width * scale)),
                                        Math.max(1, (int) Math.round(height * scale)));
                                decoder.setAllocator(ImageDecoder.ALLOCATOR_SOFTWARE);
                                decoder.setTargetColorSpace(ColorSpace.get(ColorSpace.Named.SRGB));
                            });

            Bitmap output = decoded;
            if (decoded.hasAlpha()) {
                flattened =
                        Bitmap.createBitmap(
                                decoded.getWidth(), decoded.getHeight(), Bitmap.Config.ARGB_8888);
                Canvas canvas = new Canvas(flattened);
                canvas.drawColor(Color.WHITE);
                canvas.drawBitmap(decoded, 0, 0, null);
                output = flattened;
            }
            ByteArrayOutputStream encoded = new ByteArrayOutputStream();
            try (Base64OutputStream base64 = new Base64OutputStream(encoded, Base64.NO_WRAP)) {
                if (!output.compress(Bitmap.CompressFormat.JPEG, 85, base64))
                    throw new IOException(I18n.t("Не удалось подготовить изображение"));
            }
            String url = "data:image/jpeg;base64," + encoded.toString("US-ASCII");
            return result.put("kind", "image")
                    .put("data_url", url)
                    .put("width", output.getWidth())
                    .put("height", output.getHeight());
        } finally {
            if (decoded != null) decoded.recycle();
            if (flattened != null) flattened.recycle();
        }
    }
}
