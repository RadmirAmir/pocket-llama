import dev.pocketllama.photo.*;

import org.json.*;

public final class SuryaBench {
    public static void main(String[] args) throws Exception {
        StringBuilder blocks = new StringBuilder();
        for (int i = 0; i < 130; i++)
            blocks.append("<div data-label='Text' data-bbox='0 ")
                    .append(i * 7)
                    .append(" 1000 ")
                    .append(i * 7 + 6)
                    .append("'><p>Строка ")
                    .append(i)
                    .append(" для анализа. Text 2026</p></div>");
        String html = blocks.toString();
        Bench.measure(
                "surya-130-blocks",
                5,
                11,
                1,
                () -> {
                    JSONArray items = SuryaPageHtml.parse(html, 1400, 2500, true);
                    long sum = 0;
                    for (int i = 0; i < items.length(); i++) {
                        JSONObject b = items.getJSONObject(i);
                        sum = sum * 31 + b.getString("text").hashCode();
                        sum = sum * 31 + b.getJSONArray("bbox").toString().hashCode();
                    }
                    return sum;
                });
        String whitespace = " ".repeat(5000);
        Bench.measure(
                "surya-guard-spaces",
                2,
                7,
                1,
                () -> {
                    SuryaOutputGuard guard = new SuryaOutputGuard(false);
                    for (int i = 0; i < whitespace.length(); i += 4)
                        guard.append(whitespace.substring(i, i + 4));
                    return 1;
                });
    }
}
