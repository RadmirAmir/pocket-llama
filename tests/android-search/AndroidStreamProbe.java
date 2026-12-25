package dev.pocketllama.searchtest;

import dev.pocketllama.ChatApi;

import org.json.*;

import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;

/** Exercise the actual platform HTTP stack, on both ART and the desktop JVM. */
public final class AndroidStreamProbe {
    private static final String PROMPT = "Прочитай \"стоимость\".\nRead the price.";

    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }

    private static String header(InputStream in) throws IOException {
        StringBuilder value = new StringBuilder();
        for (int c; (c = in.read()) >= 0; ) {
            if (c == '\n') return value.toString();
            if (c != '\r') value.append((char) c);
            if (value.length() > 4096) break;
        }
        throw new EOFException("incomplete header");
    }

    private static void serve(ServerSocket server, byte[] jpeg, CountDownLatch resume)
            throws Exception {
        try (Socket socket = server.accept()) {
            socket.setSoTimeout(8000);
            DataInputStream in =
                    new DataInputStream(new BufferedInputStream(socket.getInputStream()));
            check(header(in).startsWith("POST /v1/chat/completions "), "route");
            int length = -1;
            boolean authorized = false;
            for (String s; !(s = header(in)).isEmpty(); ) {
                String h = s.toLowerCase(Locale.ROOT);
                if (h.startsWith("content-length:"))
                    length = Integer.parseInt(h.substring(15).trim());
                if (h.equals("authorization: bearer fixture")) authorized = true;
            }
            check(authorized && length > 0 && length < 2 * 1024 * 1024, "headers and length");
            byte[] body = new byte[length];
            in.readFully(body);
            JSONObject request = new JSONObject(new String(body, StandardCharsets.UTF_8));
            JSONArray content =
                    request.getJSONArray("messages").getJSONObject(0).getJSONArray("content");
            String url = content.getJSONObject(0).getJSONObject("image_url").getString("url");
            check(
                    url.startsWith("data:image/jpeg;base64,")
                            && Arrays.equals(
                                    jpeg,
                                    Base64.getDecoder()
                                            .decode(url.substring(url.indexOf(',') + 1))),
                    "image bytes");
            check(content.getJSONObject(1).getString("text").equals(PROMPT), "prompt");
            OutputStream out = socket.getOutputStream();
            out.write(
                    ("HTTP/1.1 200 OK\r\n"
                         + "Content-Type: text/event-stream\r\n"
                         + "Connection: close\r\n\r\n"
                         + "\ufeff: ping\r\n"
                         + "data: {\"choices\":[{\"delta\":{\"content\":\"Счёт\"}}]}\r\n\r\n")
                            .getBytes(StandardCharsets.UTF_8));
            out.flush();
            if (resume != null) {
                out.write("data: {".getBytes(StandardCharsets.UTF_8));
                out.flush();
                resume.await(5, TimeUnit.SECONDS);
            } else {
                out.write("data: [DONE]\n\n".getBytes(StandardCharsets.UTF_8));
                out.flush();
            }
        }
    }

    private static void verify(boolean stall) throws Exception {
        byte[] jpeg = new byte[1024 * 1024 + 1];
        new Random(27).nextBytes(jpeg);
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch resume = stall ? new CountDownLatch(1) : null;
        try (ServerSocket server = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))) {
            server.setSoTimeout(8000);
            ExecutorService pool = Executors.newFixedThreadPool(3);
            try {
                ChatApi api = new ChatApi(server.getLocalPort(), "fixture", 8000);
                Future<?> handler =
                        pool.submit(
                                () -> {
                                    serve(server, jpeg, resume);
                                    return null;
                                });
                AtomicReference<String> result = new AtomicReference<>();
                Future<?> reader =
                        pool.submit(
                                () -> {
                                    api.streamImage(
                                            new JSONObject().put("stream", true),
                                            PROMPT,
                                            jpeg,
                                            new ChatApi.Listener() {
                                                public void chunk(String text, String thought) {
                                                    check(text.equals("Счёт"), "UTF-8");
                                                    entered.countDown();
                                                }

                                                public void complete(
                                                        String reason, JSONObject usage) {
                                                    check(
                                                            result.compareAndSet(null, reason),
                                                            "duplicate terminal callback");
                                                }
                                            });
                                    return null;
                                });
                if (stall) {
                    check(entered.await(10, TimeUnit.SECONDS), "no progress");
                    Thread.sleep(100);
                    pool.submit(api::cancel).get(1, TimeUnit.SECONDS);
                    resume.countDown();
                }
                handler.get(12, TimeUnit.SECONDS);
                reader.get(4, TimeUnit.SECONDS);
                check(
                        entered.getCount() == 0
                                && (stall ? "cancelled" : "stop").equals(result.get()),
                        "completion");
            } finally {
                if (resume != null) resume.countDown();
                pool.shutdownNow();
            }
        }
    }

    public static void main(String[] args) throws Exception {
        verify(false);
        verify(true);
        System.out.println("PASS: streamed image, UTF-8 response and nonblocking cancellation");
    }
}
