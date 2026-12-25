package dev.pocketllama;

import dev.pocketllama.voice.LocalSummary;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/** Once per process, load the loopback credential on stdin. The parent keeps only aggregates. */
public final class MeetingBench {
    public static void main(String[] args) throws Exception {
        String key =
                new BufferedReader(new InputStreamReader(System.in, StandardCharsets.US_ASCII))
                        .readLine();
        if (key == null || key.isEmpty())
            throw new IllegalArgumentException("Missing test host key");
        int port = Integer.parseInt(args[0]), context = Integer.parseInt(args[1]);
        try (BufferedReader in = Files.newBufferedReader(Path.of(args[2]))) {
            for (String line; (line = in.readLine()) != null; ) {
                JSONObject job = new JSONObject(line);
                String name = job.getString("name");
                MeetingScenario.Source source = new MeetingScenario.Source();
                for (String turn : job.getString("text").split("\n")) source.turns.add(turn + "\n");
                LocalSummary engine =
                        new LocalSummary(
                                source, port, key, context, false, !name.startsWith("ru-"));
                long start = System.nanoTime();
                String summary = engine.summarize(progress -> {});
                long elapsed = (System.nanoTime() - start) / 1000000;
                int calls =
                        source.saved.entrySet().stream()
                                .filter(e -> e.getKey() <= -2)
                                .mapToInt(e -> e.getValue().size())
                                .sum();
                System.out.println(
                        new JSONObject()
                                .put("case", name)
                                .put("status", "ok")
                                .put("calls", calls)
                                .put("ms", elapsed)
                                .put("summary", summary));
                System.err.println(name + " ms=" + elapsed + " chunks=" + calls);
            }
        }
    }
}
