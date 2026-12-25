package dev.pocketllama.photo;

import android.content.Context;

import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;

/** Only for synthetic fixtures in a private benchmark directory. */
final class PhotoKey {
    static SecretKey get(Context context) {
        return new SecretKeySpec(new byte[32], "AES");
    }
}
