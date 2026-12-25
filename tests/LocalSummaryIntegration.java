import dev.pocketllama.MeetingScenario;

import java.nio.file.*;

public final class LocalSummaryIntegration {
    public static void main(String[] args) throws Exception {
        boolean english = args.length > 3 && "en".equals(args[3]);
        int context = args.length > 2 ? Integer.parseInt(args[2]) : 2048;
        String result =
                MeetingScenario.verify(
                        Integer.parseInt(args[0]),
                        "test-voice",
                        context,
                        english,
                        System.out::println);
        System.out.println(result);
        if (args.length > 1) Files.writeString(Path.of(args[1]), result);
        System.out.println(
                "PASS: live "
                        + (english ? "EN" : "RU")
                        + " meeting decision, task, owner, deadline, unresolved issue, citations"
                        + " and checkpoint");
    }
}
