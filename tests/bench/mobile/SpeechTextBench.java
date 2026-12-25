import dev.pocketllama.tts.SpeechText;

public final class SpeechTextBench {
    public static void main(String[] args) throws Exception {
        String large = "слово".repeat(13107);
        String chunks =
                "Вывод о встрече 12.50 [#42].\n**Next step** with [docs](https://example.test) [#11].\n"
                        .repeat(515);
        String plain = "Собрание 11:30. Bring the files please.\n".repeat(245);
        Bench.measure(
                "tts-65535-long-token", 5, 15, 1, () -> SpeechText.prepare(large, true).hashCode());
        Bench.measure(
                "tts-mixed-summary", 6, 17, 2, () -> SpeechText.prepare(chunks, true).hashCode());
        Bench.measure("tts-reader", 6, 17, 3, () -> SpeechText.prepare(plain, false).hashCode());
    }
}
