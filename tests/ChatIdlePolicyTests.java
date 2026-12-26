package dev.pocketllama;

public final class ChatIdlePolicyTests {
    private static int checks, stops;

    private static void check(boolean ok) {
        if (!ok) throw new AssertionError("Failed idle check " + (checks + 1));
        checks++;
    }

    public static void main(String[] args) {
        Runnable stop = () -> stops++;
        long wait = ChatIdlePolicy.TIMEOUT_MS;
        check(wait == 180_000L);
        ChatIdlePolicy first = new ChatIdlePolicy();
        first.launch(false, false);
        check(first.check(true, 0, stop) == 0);
        first.launch(true, true);
        check(first.check(true, 0, stop) == 0);
        first.launch(false, true);
        check(first.check(true, 0, stop) == 0);
        first.launch(true, false);
        check(first.check(false, 0, stop) == 0);
        check(first.check(false, 3 * wait, stop) == 0 && stops == 0);
        check(first.check(true, 4 * wait, stop) == wait);
        check(first.check(true, 5 * wait - 1, stop) == 1 && stops == 0);
        check(first.check(true, 5 * wait, stop) == 0 && stops == 1);

        ChatIdlePolicy chat = new ChatIdlePolicy();
        chat.launch(true, false);
        check(chat.check(true, 0, stop) == wait);
        chat.begin();
        chat.begin();
        check(chat.check(true, 3 * wait, stop) == wait && stops == 1);
        chat.end(4 * wait);
        check(chat.check(true, 5 * wait, stop) == wait && stops == 1);
        chat.end(6 * wait);
        check(chat.check(true, 7 * wait - 100, stop) == 100);
        check(chat.check(false, 7 * wait, stop) == 0 && stops == 1);
        check(chat.check(true, 8 * wait, stop) == wait);
        check(chat.check(true, 9 * wait + 1, stop) == 0 && stops == 2);

        // A local search unloads chat, looks up excerpts and starts a fresh service. The
        // original worker then generates a long answer using that new model instance.
        chat.launch(true, false);
        check(chat.check(true, 10 * wait, stop) == wait);
        chat.begin();
        chat.stopped();
        check(chat.check(true, 13 * wait, stop) == 0 && stops == 2);
        chat.launch(true, false);
        check(chat.check(false, 14 * wait, stop) == 0);
        check(chat.check(true, 15 * wait, stop) == wait);
        check(chat.check(true, 19 * wait, stop) == wait && stops == 2);
        chat.end(19 * wait + 100);
        check(chat.check(true, 20 * wait, stop) == 100 && stops == 2);
        check(chat.check(true, 20 * wait + 100, stop) == 0 && stops == 3);
        System.out.println("PASS: " + checks + " chat idle policy checks");
    }
}
