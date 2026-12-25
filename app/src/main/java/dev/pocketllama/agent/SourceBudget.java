package dev.pocketllama.agent;

import dev.pocketllama.ChatApi;

import org.json.*;

import java.io.IOException;
import java.util.*;

/**
 * Fits quoted evidence against the selected model's real template and tokenizer. A prompt returned
 * here was measured with exactly the same excerpts as the corresponding citation cards.
 */
public final class SourceBudget {
    public interface Check {
        void run() throws Exception;
    }

    public interface Render {
        JSONObject apply(JSONArray results) throws Exception;
    }

    private static final int MIN_EXCERPT = 80;
    private static final int MAX_EXCERPT = 1400;
    private final ChatApi api;
    private final Check check;
    private final int budget, limit;
    private final Render render;
    private final JSONArray results = new JSONArray();
    private final List<Candidate> ordered = new ArrayList<>();
    private final Set<String> used = new HashSet<>();
    private final boolean sentenceBoundary;
    private int returned;
    private boolean shortened;
    private JSONObject accepted;

    static final class Result {
        final JSONObject body;
        final JSONArray results;
        final boolean limited;

        Result(JSONObject body, JSONArray results, boolean limited) {
            this.body = body;
            this.results = results;
            this.limited = limited;
        }
    }

    private static final class Candidate {
        final JSONArray dest;
        final JSONObject original;
        final String key;

        Candidate(JSONArray dest, JSONObject original, String key) {
            this.dest = dest;
            this.original = original;
            this.key = key;
        }
    }

    private SourceBudget(
            ChatApi api,
            Check check,
            int budget,
            int limit,
            Render render,
            boolean sentenceBoundary) {
        this.api = api;
        this.check = check;
        this.budget = budget;
        this.limit = limit;
        this.render = render;
        this.sentenceBoundary = sentenceBoundary;
    }

    /** Used by a single tool when there is no combined tool transcript. */
    public static JSONObject single(
            JSONObject body,
            JSONObject result,
            int context,
            ChatApi api,
            Check check,
            String citationPrefix,
            Render renderer,
            String contextError,
            String emptyError)
            throws Exception {
        check.run();
        int available = context - body.optInt("max_tokens", 512) - 128;
        JSONArray candidates = result.getJSONArray("sources");
        SourceBudget fit =
                new SourceBudget(
                        api,
                        check,
                        available,
                        candidates.length(),
                        renderer,
                        citationPrefix.equals("S"));
        for (int i = 0; i < candidates.length(); i++) {
            JSONObject source = EvidencePrompt.copy(candidates.getJSONObject(i));
            source.put("citation", citationPrefix + (i + 1));
            fit.ordered.add(new Candidate(fit.results, source, String.valueOf(i)));
        }
        fit.returned = candidates.length();
        Result selected = fit.choose(contextError, true);
        if (candidates.length() > 0 && selected.results.length() == 0)
            throw new IOException(emptyError);
        result.put("sources", selected.results).put("contextLimited", selected.limited);
        return selected.body;
    }

    static Result combined(
            JSONObject body,
            JSONArray observations,
            int context,
            ChatApi api,
            Check check,
            boolean webFirst,
            int limit,
            Render renderer,
            String contextError)
            throws Exception {
        check.run();
        int available = context - body.optInt("max_tokens", 512) - 128;
        SourceBudget fit = new SourceBudget(api, check, available, limit, renderer, false);
        fit.collect(observations, webFirst);
        return fit.choose(contextError, false);
    }

    private void collect(JSONArray observations, boolean webFirst) throws JSONException {
        List<Integer> order = new ArrayList<>();
        for (int i = 0; i < observations.length(); i++) {
            JSONObject observation = observations.getJSONObject(i);
            JSONObject result = new JSONObject();
            Iterator<String> fields = observation.keys();
            while (fields.hasNext()) {
                String key = fields.next();
                if (!key.equals("sources")) result.put(key, observation.get(key));
            }
            result.put("sources", new JSONArray());
            results.put(result);
            returned += observation.optInt("returned");
        }
        // Newer calls go first. Explicit web requests reserve the first chance for public evidence.
        for (int i = observations.length() - 1; i >= 0; i--) order.add(i);
        if (webFirst)
            order.sort(
                    Comparator.comparing(
                            i ->
                                    !"web_search"
                                            .equals(
                                                    observations
                                                            .optJSONObject(i)
                                                            .optString("tool"))));
        for (int rank = 0; rank < limit; rank++)
            for (int index : order) {
                JSONObject call = observations.getJSONObject(index);
                JSONArray sources = call.getJSONArray("sources");
                if (rank >= sources.length()) continue;
                JSONObject source = sources.getJSONObject(rank);
                String key = identity(call.getString("tool"), source);
                ordered.add(
                        new Candidate(
                                results.getJSONObject(index).getJSONArray("sources"), source, key));
            }
    }

    private static String identity(String tool, JSONObject source) {
        if ("web_search".equals(tool)) return tool + ":" + source.optString("url");
        String id = source.optString("sourceId", source.optString("id"));
        return tool
                + ":"
                + source.optString("kind")
                + ":"
                + id
                + ":"
                + source.optString("location")
                + ":"
                + source.optString("text");
    }

    private Result choose(String contextError, boolean single) throws Exception {
        if (budget < 256) throw new IOException(contextError);
        // Common case: the complete, deduplicated selection fits in one tokenizer round trip.
        for (Candidate entry : ordered) {
            if (used.add(entry.key)) {
                entry.dest.put(entry.original);
                shortened |= entry.original.optBoolean("excerptTruncated");
                if (used.size() == limit) break;
            }
        }
        if (fits()) return finish();
        if (used.isEmpty()) throw new IOException(contextError);
        for (Candidate entry : ordered)
            while (entry.dest.length() > 0) entry.dest.remove(entry.dest.length() - 1);
        used.clear();
        shortened = false;
        boolean onlyOne = ordered.size() == 1;
        if (!onlyOne && !fits()) throw new IOException(contextError);

        for (Candidate entry : ordered) {
            check.run();
            if (used.contains(entry.key)) continue;
            entry.dest.put(entry.original);
            if (onlyOne || !fits()) {
                entry.dest.remove(entry.dest.length() - 1);
                if (single && !used.isEmpty()) break;
                if (!excerpt(entry)) {
                    if (single) break;
                    continue;
                }
                shortened = true;
            }
            shortened |= entry.original.optBoolean("excerptTruncated");
            used.add(entry.key);
            if (used.size() == limit || single && shortened) break;
        }
        if (accepted == null && !fits()) throw new IOException(contextError);
        return finish();
    }

    /** Keep the exact accepted request. No extra tokenization of the same final prompt. */
    private boolean fits() throws Exception {
        check.run();
        JSONObject trial = render.apply(results);
        if (api.tokens(trial) > budget) return false;
        check.run();
        accepted = trial;
        return true;
    }

    private Result finish() throws Exception {
        check.run();
        return new Result(accepted, results, shortened || used.size() < returned);
    }

    private boolean excerpt(Candidate entry) throws Exception {
        String text = entry.original.optString("text");
        int low = MIN_EXCERPT, high = Math.min(MAX_EXCERPT, text.length());
        if (low > high) return false;
        if (low < text.length() && Character.isLowSurrogate(text.charAt(low))) low++;
        if (low > high) return false;
        JSONObject edited = EvidencePrompt.copy(entry.original).put("excerptTruncated", true);
        entry.dest.put(edited);
        // When even the minimum readable excerpt cannot fit, skip a full binary search.
        edited.put("text", text.substring(0, low));
        if (!fits()) {
            entry.dest.remove(entry.dest.length() - 1);
            return false;
        }
        int best = low++;
        while (low <= high) {
            int middle = (low + high) >>> 1;
            int cut = middle;
            if (cut < text.length() && Character.isLowSurrogate(text.charAt(cut))) cut--;
            edited.put("text", text.substring(0, cut));
            if (fits()) {
                best = cut;
                low = middle + 1;
            } else high = middle - 1;
        }
        if (sentenceBoundary) {
            int end = boundary(text, best);
            if (end < best) {
                edited.put("text", text.substring(0, end));
                if (fits()) best = end;
            }
        }
        edited.put("text", text.substring(0, best));
        return true;
    }

    private static int boundary(String text, int fit) {
        int sentence = -1;
        for (String separator : new String[] {"\n", ". ", "! ", "? "})
            sentence = Math.max(sentence, text.lastIndexOf(separator, fit - 1));
        if (sentence >= MIN_EXCERPT && sentence > fit * 2 / 3) return sentence + 1;
        int space = text.lastIndexOf(' ', fit - 1);
        return space >= MIN_EXCERPT ? space : fit;
    }
}
