import dev.pocketllama.core.SseReader;

import java.io.*;

public final class SseBench {
    public static void main(String[] args) throws Exception {
        String data =
                (": ping\r\n"
                     + "data: {\"choices\":[{\"delta\":{\"content\":\"Москва, London\"}}]}\r\n\r\n")
                                .repeat(4000)
                        + "data: [DONE]\n\n";
        Bench.measure(
                "sse-4000",
                8,
                21,
                2,
                () -> {
                    SseReader reader = new SseReader(new StringReader(data), true);
                    String event;
                    long hash = 0;
                    while ((event = reader.next()) != null) hash = 31 * hash + event.hashCode();
                    return hash;
                });
    }
}
