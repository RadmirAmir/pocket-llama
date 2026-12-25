package dev.pocketllama.core;

import java.net.HttpURLConnection;

public final class HttpConnections {
    private HttpConnections() {}

    /**
     * A platform connection can hold its stream lock while waiting for the next byte. Never wait
     * for that lock on the UI or service callback thread. Call once per cancellation, only after
     * marking the owner as stopped.
     */
    public static void disconnectAsync(HttpURLConnection connection) {
        if (connection == null) return;
        Thread shutdown =
                new Thread(
                        () -> {
                            try {
                                connection.disconnect();
                            } catch (RuntimeException alreadyClosed) {
                                /* The reader also releases it in finally. */
                            }
                        },
                        "http-cancel");
        shutdown.setDaemon(true);
        shutdown.start();
    }
}
