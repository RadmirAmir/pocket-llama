import dev.pocketllama.MeetingScenario;

import java.nio.file.*;

public final class LocalSummaryIntegration {
    public static void main(String[] args) throws Exception {
        String key =
                new java.io.BufferedReader(
                                new java.io.InputStreamReader(
                                        System.in, java.nio.charset.StandardCharsets.US_ASCII))
                        .readLine();
        if (key == null || key.isEmpty())
            throw new IllegalArgumentException("Missing test host key");
        boolean english = args.length > 3 && "en".equals(args[3]);
        int context = args.length > 2 ? Integer.parseInt(args[2]) : 2048;
        long start = System.nanoTime();
        String result =
                MeetingScenario.verify(
                        Integer.parseInt(args[0]), key, context, english, System.out::println);
        System.out.println("Meeting elapsed_ms=" + (System.nanoTime() - start) / 1_000_000);
        System.out.println(result);
        if (args.length > 1) Files.writeString(Path.of(args[1]), result);
        System.out.println(
                "PASS: live "
                        + (english ? "EN" : "RU")
                        + " meeting decision, task, owner, deadline, unresolved issue, citations"
                        + " and checkpoint");
    }
}
