package dev.pocketllama.tts;

import java.io.*;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.util.*;
import java.util.concurrent.*;

import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;

/** Protocol limits, malformed streams and Markdown to speech. No Android classes needed. */
public final class PokkaTests {
    private static int count;

    private static void check(boolean ok) {
        if (!ok) throw new AssertionError("check " + (count + 1));
        count++;
    }

    private static void invalidText(String value, boolean summary) {
        try {
            SpeechText.prepare(value, summary);
            throw new AssertionError();
        } catch (IllegalArgumentException ok) {
            count++;
        }
    }

    private static byte[] packet(int... words) throws Exception {
        ByteArrayOutputStream raw = new ByteArrayOutputStream();
        DataOutputStream out = new DataOutputStream(raw);
        for (int n : words) out.writeInt(n);
        return raw.toByteArray();
    }

    private static void invalidPacket(int... words) throws Exception {
        try {
            SpeechFrames.read(new ByteArrayInputStream(packet(words)), 2, (index, pcm, n) -> {});
            throw new AssertionError("accepted invalid stream");
        } catch (IOException ok) {
            count++;
        }
    }

    private static void saveAfterCancel(File dir, SecretKey key, byte[] saved) throws Exception {
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch proceed = new CountDownLatch(1);
        VoiceProfiles store =
                new VoiceProfiles(
                        dir,
                        () -> {
                            started.countDown();
                            if (!proceed.await(5, TimeUnit.SECONDS))
                                throw new AssertionError("timed out");
                            return key;
                        });
        byte[] obsolete = saved.clone();
        obsolete[9]++;
        byte[] current = saved.clone();
        current[10]++;
        store.stage(4, obsolete);
        store.completedPreview(store.beginPreview(4));
        FutureTask<Boolean> save =
                new FutureTask<>(
                        () -> {
                            try {
                                store.accept(4);
                                return false;
                            } catch (IOException cancelled) {
                                return true;
                            }
                        });
        new Thread(save, "profile-test").start();
        try {
            check(started.await(5, TimeUnit.SECONDS));
            store.discard();
            store.stage(4, current); // same ticket, different audition
        } finally {
            proceed.countDown();
        }
        check(save.get(5, TimeUnit.SECONDS));
        check(Arrays.equals(store.read(0), saved));
        check(Arrays.equals(store.read(4), current));
        check(dir.list().length == 1);
        store.discard();
    }

    private static void profile() throws Exception {
        File dir = Files.createTempDirectory("pokka-test").toFile();
        SecretKey key = KeyGenerator.getInstance("AES").generateKey();
        VoiceProfiles store = new VoiceProfiles(dir, () -> key);
        byte[] data = new byte[VoiceProfiles.MAX_BYTES];
        ByteBuffer fields = ByteBuffer.wrap(data);
        fields.putInt(0x504b5631).putInt(63).order(ByteOrder.LITTLE_ENDIAN).putFloat(0.125f);
        try {
            store.stage(1, data);
            check(!store.available() && dir.list().length == 0);
            check(Arrays.equals(store.read(1), data));
            try {
                store.accept(2);
                throw new AssertionError();
            } catch (IOException expected) {
                count++;
            }
            store.accept(1);
            check(store.available() && dir.list().length == 1);
            byte[] ciphertext = Files.readAllBytes(dir.listFiles()[0].toPath());
            check(ciphertext.length > data.length && ciphertext[2] != 'V');
            check(Arrays.equals(new VoiceProfiles(dir, () -> key).read(0), data));
            store.stage(2, data);
            store.discard();
            try {
                store.accept(2);
                throw new AssertionError();
            } catch (IOException expected) {
                count++;
            }
            check(Arrays.equals(store.read(0), data));
            saveAfterCancel(dir, key, data);
            check(!VoiceProfiles.isZonos(store.read(0)));
            byte[] enrolled = new byte[8 + 192 * 4];
            ByteBuffer speaker = ByteBuffer.wrap(enrolled);
            speaker.putInt(0x5a335631).putInt(192).order(ByteOrder.LITTLE_ENDIAN).putFloat(0.25f);
            store.stage(5, enrolled);
            check(VoiceProfiles.isZonos(store.read(5)));
            check(Arrays.equals(store.read(0), data)); // no overwrite on audition
            long stale = store.beginPreview(5);
            long retry = store.beginPreview(5);
            store.completedPreview(stale);
            check(store.needsPreview(5));
            try {
                store.accept(5);
                throw new AssertionError("saved an unplayed candidate");
            } catch (IOException rejected) {
                check(Arrays.equals(store.read(0), data));
            }
            store.completedPreview(retry);
            check(!store.needsPreview(5));
            store.accept(5);
            check(Arrays.equals(new VoiceProfiles(dir, () -> key).read(0), enrolled));
            saveAfterCancel(dir, key, enrolled);
            for (byte[] invalid :
                    new byte[][] {
                        Arrays.copyOf(enrolled, enrolled.length - 1),
                        Arrays.copyOf(enrolled, enrolled.length + 4),
                        ByteBuffer.wrap(enrolled.clone()).putInt(4, 191).array(),
                        ByteBuffer.wrap(enrolled.clone())
                                .order(ByteOrder.LITTLE_ENDIAN)
                                .putFloat(8, Float.POSITIVE_INFINITY)
                                .array(),
                        ByteBuffer.wrap(enrolled.clone()).putInt(8, 0).array(),
                        ByteBuffer.wrap(enrolled.clone()).putInt(0, 0x504b5631).array()
                    }) {
                try {
                    store.stage(6, invalid);
                    throw new AssertionError("accepted malformed voice embedding");
                } catch (IOException expected) {
                    count++;
                }
            }
            check(Arrays.equals(store.read(0), enrolled));
            fields.putFloat(8, Float.NaN);
            try {
                store.stage(3, data);
                throw new AssertionError();
            } catch (IOException expected) {
                count++;
            }
            try {
                store.stage(3, new byte[28]);
                throw new AssertionError();
            } catch (IOException expected) {
                count++;
            }
            store.delete();
            check(!store.available() && dir.list().length == 0);
        } finally {
            store.delete();
            Files.delete(dir.toPath());
        }
    }

    public static void main(String[] args) throws Exception {
        profile();
        File weight = Files.createTempFile("zonos-test", ".gguf").toFile();
        try {
            long reserve = ZonosPolicy.DISK_RESERVE;
            check(!ZonosPolicy.fits(reserve - 1, 0));
            check(!ZonosPolicy.fits(reserve + 999, ZonosPolicy.additionalBytes(weight, 1000)));
            check(ZonosPolicy.fits(reserve + 1000, ZonosPolicy.additionalBytes(weight, 1000)));
            Files.write(weight.toPath(), new byte[1000]);
            check(ZonosPolicy.fits(reserve, ZonosPolicy.additionalBytes(weight, 1000)));
            check(!ZonosPolicy.fits(reserve + 1000, ZonosPolicy.additionalBytes(weight, 1001)));
        } finally {
            Files.delete(weight.toPath());
        }
        ZonosPolicy policy = new ZonosPolicy();
        policy.arrived(4000, 4000);
        policy.sent(10000);
        policy.arrived(13000, 2 * ZonosPolicy.RATE);
        check(ZonosPolicy.retryAllowed(13000));
        policy.sent(20000);
        policy.arrived(21500, ZonosPolicy.RATE);
        check(!ZonosPolicy.retryAllowed(21500));
        check(ZonosPolicy.retryAllowed(21500 + 15 * 60000));
        check(
                ZonosText.normalize(List.of("Встреча 26.12.2026.", "2024-02-29"), "ru", "ru")
                        .equals(
                                List.of(
                                        "Встреча двадцать шестое декабря две тысячи двадцать"
                                                + " шестого года.",
                                        "двадцать девятое февраля две тысячи двадцать четвёртого"
                                                + " года")));
        check(
                ZonosText.normalize(List.of("Meeting 12/26/2026."), "auto", "ru")
                        .equals(List.of("Meeting December twenty six, two thousand twenty six.")));
        check(!ZonosText.normalize(List.of("29.02.2023"), "ru", "ru").get(0).contains("февраля"));
        check(
                ZonosText.normalize(
                                Arrays.asList("Цена 42.", "Код 007.", "Today is day 21.", "1001"),
                                "auto",
                                "en")
                        .equals(
                                Arrays.asList(
                                        "Цена сорок два.",
                                        "Код ноль ноль семь.",
                                        "Today is day twenty one.",
                                        "one thousand one")));
        check(
                ZonosText.normalize(
                                Arrays.asList("21000", "11000", "2000000", "4000000000"),
                                "ru",
                                "en")
                        .equals(
                                Arrays.asList(
                                        "двадцать одна тысяча",
                                        "одиннадцать тысяч",
                                        "два миллиона",
                                        "четыре миллиарда")));
        check(
                ZonosText.normalize(List.of("1".repeat(250)), "en", "ru").stream()
                        .allMatch(s -> s.length() <= 251));
        check(
                SpeechText.prepare("Бюджет 42 тыс. ₽. Утвердили.", true)
                        .equals(Arrays.asList("Бюджет 42 тыс. ₽.", "Утвердили.")));
        check(
                SpeechText.prepare("Платёж 15 руб. 50 коп. завтра.", false)
                        .equals(Arrays.asList("Платёж 15 руб. 50 коп. завтра.")));
        check(
                SpeechText.prepare("Dr. Lee visited on Dec. 14. Next.", false)
                        .equals(Arrays.asList("Dr. Lee visited on Dec. 14.", "Next.")));
        check(
                SpeechText.prepare("В 2025 г. вернулись. Сообщили 8 руб. Письменно.", true)
                        .equals(
                                Arrays.asList(
                                        "В 2025 г. вернулись.", "Сообщили 8 руб.", "Письменно.")));
        check(SpeechText.prepare("42 тыс.\nрублей", true).size() == 2);
        check(
                SpeechText.prepare("г. Москва, ул. Лесная, д. 7, кв. 23. Позвонить.", true)
                        .equals(
                                Arrays.asList(
                                        "г. Москва, ул. Лесная, д. 7, кв. 23.", "Позвонить.")));
        check(SpeechText.prepare("д.\n7", false).equals(Arrays.asList("д.", "7")));
        String summary =
                "## Главное\r\n"
                        + "- **Бюджет** утвердили. [#18] [#19]\n"
                        + "1. Read [the notes](https://example.org).";
        check(
                SpeechText.prepare(summary, true)
                        .equals(Arrays.asList("Главное.", "Бюджет утвердили.", "Read the notes.")));
        check(
                SpeechText.prepare("Привет!\nHello world.", false)
                        .equals(Arrays.asList("Привет!", "Hello world.")));
        check(SpeechText.prepare("Сумма 12.50 [#11]", false).get(0).equals("Сумма 12.50 [#11]"));
        for (String spaces :
                Arrays.asList(" ", "  ", "\t", "\u00a0", "\u202f", " \t \u2002\u3000")) {
            String sentence = " Один" + spaces + "two!\n🌕\n 42" + spaces + "числа ";
            check(
                    SpeechText.prepare(sentence, false)
                            .equals(Arrays.asList("Один two!", "42 числа")));
            check(
                    SpeechText.prepare(sentence, true)
                            .equals(Arrays.asList("Один two!", "42 числа.")));
        }
        check(
                SpeechText.prepare(
                                "## Задачи\n"
                                        + "- Я отправлю отчёт до среды. · Ответственный: Спикер 2 ·"
                                        + " Срок: до среды [#4]",
                                true)
                        .equals(
                                Arrays.asList(
                                        "Задачи.",
                                        "Ответственный: Спикер 2.",
                                        "Я отправлю отчёт до среды.")));
        check(
                SpeechText.prepare(
                                "- I will deliver. · Owner: Sam $5 · Due: tomorrow [#3] [#4]", true)
                        .equals(
                                Arrays.asList(
                                        "Owner: Sam $5.", "I will deliver.", "Due: tomorrow.")));
        check(
                SpeechText.prepare(
                                "- Review. · Owner: not specified · Due: not specified [#1]", true)
                        .equals(Arrays.asList("Review.")));
        check(
                SpeechText.prepare("Original. · Something!", true)
                        .equals(Arrays.asList("Original.", "Something!")));
        check(
                SpeechText.prepare("Original. · Something!", false)
                        .equals(Arrays.asList("Original.", "· Something!")));
        String placeholders =
                "Встреча в пять.\n## Решения\nНе зафиксировано.\n\n## Tasks\nNot recorded.\n";
        check(SpeechText.prepare(placeholders, true).equals(Arrays.asList("Встреча в пять.")));
        check(SpeechText.prepare(placeholders, false).size() == 5);
        char[] letters = new char[SpeechText.TEXT_LIMIT];
        Arrays.fill(letters, 'я');
        String large = new String(letters);
        check(String.join("", SpeechText.prepare(large, false)).equals(large));
        invalidText(large + "x", false);
        invalidText(null, true);
        invalidText("## [#12]\n***", true);
        invalidText("     ", false);
        check(SpeechText.prepare(large + "x", true).size() > 1);
        String unicode = large.substring(0, 249) + "🌍x";
        check(SpeechText.prepare(unicode, false).get(0).length() == 249);
        check(String.join("", SpeechText.prepare(unicode, false)).equals(unicode));
        String run = "я".repeat(SpeechText.SUMMARY_LIMIT - 1);
        check(String.join("", SpeechText.prepare(run, true)).equals(run + "."));
        invalidText(run + "xy", true);
        invalidText("Hi! ".repeat(4097), true);
        List<Integer> parts = new ArrayList<>();
        SpeechFrames.read(
                new ByteArrayInputStream(
                        packet(0, 4, 0x01020304, 0, 4, 0x01020304, 1, 4, 0x01020304, -1, 0)),
                2,
                (index, pcm, size) -> {
                    check(size == 4 && pcm[0] == 1 && pcm[3] == 4);
                    parts.add(index);
                });
        check(parts.equals(Arrays.asList(0, 0, 1)));
        byte[][] leaked = new byte[1][];
        try {
            SpeechFrames.read(
                    new ByteArrayInputStream(packet(1, 4, 0x01020304, -1, 0)),
                    2,
                    (index, pcm, n) -> {
                        leaked[0] = pcm;
                        throw new EOFException();
                    });
            throw new AssertionError("lost write exception");
        } catch (EOFException expected) {
            check(leaked[0] != null && Arrays.equals(leaked[0], new byte[leaked[0].length]));
        }
        invalidPacket(-1, 0);
        invalidPacket(0, 4, 1);
        invalidPacket(0, 4, 1, 1, 4);
        invalidPacket(1, 4, 1, 0, 4, 1, -1, 0);
        invalidPacket(0, 0);
        invalidPacket(0, -1);
        invalidPacket(0, 16386);
        invalidPacket(0, 3);
        invalidPacket(2, 4, 1, -1, 0);
        invalidPacket(-1, 4, 1);
        System.out.println("PASS: " + count + " Zonos/Pokka text, PCM and private profile checks");
    }
}
