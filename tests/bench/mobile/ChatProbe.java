package dev.pocketllama;

import dev.pocketllama.core.GenerationProfile;
import dev.pocketllama.core.GgufReader;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/** Synthetic prompts using the shipped GGUF reader, sampling profile and streaming client. */
public final class ChatProbe implements ChatApi.Listener {
    private final StringBuilder answer = new StringBuilder();
    private int reasoning;
    private final JSONObject result = new JSONObject();

    public void chunk(String content, String thought) {
        answer.append(content);
        reasoning += thought.length();
    }

    public void complete(String reason, JSONObject usage) {
        result.put("finish", reason).put("usage", usage);
    }

    public static void main(String[] args) throws Exception {
        String key =
                new BufferedReader(new InputStreamReader(System.in, StandardCharsets.US_ASCII))
                        .readLine();
        int port = Integer.parseInt(args[0]);
        GenerationProfile profile = GenerationProfile.from(GgufReader.read(new File(args[1])));
        JSONArray tasks = new JSONArray(Files.readString(Path.of(args[2])));
        int seed = Integer.parseInt(args[3]);
        for (int i = 0; i < tasks.length(); i++) {
            JSONObject task = tasks.getJSONObject(i);
            ChatApi api = new ChatApi(port, key);
            ChatProbe receiver = new ChatProbe();
            JSONArray messages =
                    new JSONArray()
                            .put(
                                    new JSONObject()
                                            .put("role", "system")
                                            .put("content", task.getString("system")))
                            .put(
                                    new JSONObject()
                                            .put("role", "user")
                                            .put("content", task.getString("prompt")));
            JSONObject request =
                    ChatApi.request(messages, false, 96, false, profile).put("seed", seed);
            api.stream(request, receiver);
            System.out.println(
                    receiver.result
                            .put("answer", receiver.answer.toString())
                            .put("reasoning", receiver.reasoning)
                            .put("metrics", api.statistics())
                            .put("profile", profile.id)
                            .put("task", task.getString("id")));
        }
    }
}
