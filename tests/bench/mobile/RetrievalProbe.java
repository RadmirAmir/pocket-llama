package dev.pocketllama.rag;

import org.json.JSONArray;
import org.json.JSONObject;

import java.nio.file.Files;
import java.nio.file.Path;

/** Run the actual ranker with benchmark vectors. User stores and receipts are never opened. */
public final class RetrievalProbe {
    private static float[] vector(JSONArray source, int size) {
        if (size > RagText.DIMENSIONS || source.length() != size)
            throw new IllegalArgumentException("Unexpected embedding dimensions");
        // Zero extension preserves cosine in this experiment. App indexes cannot mix models.
        float[] data = new float[RagText.DIMENSIONS];
        for (int i = 0; i < size; i++) data[i] = (float) source.getDouble(i);
        return RagText.normalize(data);
    }

    private static JSONArray rank(JSONObject task) throws Exception {
        JSONObject inputs = new JSONObject(Files.readString(Path.of(task.getString("path"))));
        int size = task.getInt("size");
        JSONArray docs = inputs.getJSONArray("documents");
        JSONArray queries = inputs.getJSONArray("queries");
        JSONArray matches = task.getJSONArray("matches");
        if (matches.length() != queries.length()) throw new AssertionError();
        JSONArray sources = task.optJSONArray("sources");
        String[] source = new String[docs.length()];
        for (int i = 0; i < source.length; i++)
            source[i] = Integer.toString(sources == null ? i : sources.getInt(i));
        byte[][] vectors = new byte[docs.length()][];
        for (int i = 0; i < docs.length(); i++)
            vectors[i] = RagRanker.encode(vector(docs.getJSONArray(i), size));
        JSONArray result = new JSONArray();
        for (int i = 0; i < queries.length(); i++) {
            RagRanker ranker = new RagRanker(vector(queries.getJSONArray(i), size));
            for (int j = 0; j < vectors.length; j++) ranker.semantic(j, source[j], vectors[j]);
            ranker.finishSemantic();
            JSONArray keywords = matches.getJSONArray(i);
            for (int k = 0; k < keywords.length() && k < RagRanker.WINDOW; k++) {
                JSONArray match = keywords.getJSONArray(k);
                int j = match.getInt(0);
                ranker.keyword(j, source[j], vectors[j], match.getDouble(1));
            }
            JSONArray ids = new JSONArray();
            while (ids.length() < 5) {
                RagRanker.Hit hit = ranker.next();
                if (hit == null) break;
                ids.put(hit.id);
                ranker.accept(hit);
            }
            result.put(ids);
        }
        return result;
    }

    public static void main(String[] args) throws Exception {
        JSONObject task = new JSONObject(Files.readString(Path.of(args[0])));
        if (task.has("paragraphs")) {
            JSONArray chunks = new JSONArray();
            JSONArray paragraphs = task.getJSONArray("paragraphs");
            for (int i = 0; i < paragraphs.length(); i++) {
                for (RagText.Passage passage : RagText.split(paragraphs.getString(i)))
                    chunks.put(
                            new JSONObject()
                                    .put("source", i)
                                    .put("title", "")
                                    .put("text", passage.text));
            }
            Files.writeString(Path.of(args[1]), chunks.toString());
            return;
        }
        if (task.has("path")) {
            Files.writeString(Path.of(args[1]), rank(task).toString());
            return;
        }
        JSONArray docs = task.getJSONArray("documents"), questions = task.getJSONArray("queries");
        for (int i = 0; i < docs.length(); i++) {
            JSONObject doc = docs.getJSONObject(i);
            for (String key : new String[] {"title", "text"})
                doc.put(key, RagText.fold(doc.getString(key)));
        }
        for (int i = 0; i < questions.length(); i++) {
            JSONObject query = questions.getJSONObject(i);
            query.put("match", RagText.match(query.getString("text")));
        }
        Files.writeString(Path.of(args[1]), task.toString());
    }
}
