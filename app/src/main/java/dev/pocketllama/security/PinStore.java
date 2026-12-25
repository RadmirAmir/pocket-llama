package dev.pocketllama.security;

import android.content.Context;
import android.os.SystemClock;
import android.provider.Settings;
import android.util.Base64;

import org.json.*;

import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.*;

public final class PinStore {
    private final Context c;

    public PinStore(Context c) {
        this.c = c.getApplicationContext();
    }

    public boolean exists() {
        return new java.io.File(Vault.root(c), "pin.bin").isFile();
    }

    private static final Object UPDATE = new Object();

    private JSONObject read() throws Exception {
        byte[] bytes = Vault.read(c, "pin.bin", 16384);
        try {
            return new JSONObject(new String(bytes, StandardCharsets.UTF_8));
        } finally {
            Arrays.fill(bytes, (byte) 0);
        }
    }

    private void write(JSONObject j) throws Exception {
        byte[] bytes = j.toString().getBytes(StandardCharsets.UTF_8);
        try {
            Vault.write(c, "pin.bin", bytes);
        } finally {
            Arrays.fill(bytes, (byte) 0);
        }
    }

    private int boot() {
        return Settings.Global.getInt(c.getContentResolver(), "boot_count", -1);
    }

    private long remaining(JSONObject j) {
        long wall = Math.max(0, j.optLong("untilWall") - System.currentTimeMillis());
        long elapsed =
                j.optInt("boot", -2) == boot()
                        ? Math.max(0, j.optLong("untilElapsed") - SystemClock.elapsedRealtime())
                        : 0;
        return Math.min(3600000, Math.max(wall, elapsed));
    }

    // All instances run in the UI process. Serialize read-modify-write even
    // while the previous Activity's worker drains after a recreation.
    void set(char[] pin, long epoch, boolean replacing) throws Exception {
        synchronized (UPDATE) {
            checkWrite(epoch, replacing);
            byte[] salt = new byte[16];
            new SecureRandom().nextBytes(salt);
            byte[] derived = PinCrypto.derive(pin, salt);
            try {
                checkWrite(epoch, replacing);
                write(
                        new JSONObject()
                                .put("version", 1)
                                .put("iterations", PinCrypto.ITERATIONS)
                                .put("salt", Base64.encodeToString(salt, Base64.NO_WRAP))
                                .put("hash", Base64.encodeToString(derived, Base64.NO_WRAP))
                                .put("failures", 0));
            } finally {
                Arrays.fill(derived, (byte) 0);
            }
        }
    }

    private void checkWrite(long epoch, boolean replacing) throws java.io.IOException {
        boolean present = exists();
        if (!present && Vault.ready(c))
            throw new java.io.IOException("Файл кода недоступен. Существующие данные сохранены");
        if (present != replacing
                || epoch != GateSession.epoch()
                || replacing && !GateSession.accepts(epoch))
            throw new SecurityException("Сначала введите действующий код");
    }

    boolean verify(char[] pin) throws Exception {
        synchronized (UPDATE) {
            JSONObject j = read();
            if (j.optInt("iterations") != PinCrypto.ITERATIONS)
                throw new java.io.IOException("Неизвестный формат защиты");
            long wait = remaining(j);
            if (wait > 0)
                throw new java.io.IOException("Повторите через " + ((wait + 999) / 1000) + " сек");
            byte[] expected = Base64.decode(j.getString("hash"), Base64.NO_WRAP);
            boolean ok;
            try {
                byte[] derived =
                        PinCrypto.derive(pin, Base64.decode(j.getString("salt"), Base64.NO_WRAP));
                try {
                    ok = PinCrypto.matches(derived, expected);
                } finally {
                    Arrays.fill(derived, (byte) 0);
                }
            } finally {
                Arrays.fill(expected, (byte) 0);
            }
            int failures = ok ? 0 : j.optInt("failures") + 1;
            long delay = PinCrypto.delay(failures);
            j.put("failures", failures)
                    .put("untilWall", System.currentTimeMillis() + delay)
                    .put("untilElapsed", SystemClock.elapsedRealtime() + delay)
                    .put("boot", boot());
            write(j);
            return ok;
        }
    }
}
