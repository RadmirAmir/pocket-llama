import dev.pocketllama.photo.SafeOcrHtml;

import org.json.*;

import java.util.Random;

public class TableBench {
    private static final String[] PARTS = {
        "<div>",
        "</div>",
        "<p>Hello мир \u00a0",
        " </p>",
        "<script>secret</script>",
        "<b data-x=1>да</b>",
        "<i>\n\t\n\n\n</i>",
        "<img>",
        "<svg><desc>REMOVE</desc></svg>",
        "<embed src=example.test>",
        "<input checked>",
        "<inPUT disabled>",
        "<INPUT>",
        "<TeXtarea>secret</textarea>",
        "<td>",
        "</tr>",
        "<th>",
        "<math><mi>pi</mi></math>",
        "\n",
        "   ",
        " ",
        "\t",
        "Привет",
        "<ul><li>one<li>two</ul>",
        "<table><tr><th rowspan='00123'>A</th><td colspan=0>B</td></tr></table>",
        "<table>",
        "<tr><td colspan=2 rowspan=2>x</td><td>y</td></tr>",
        "<form><input checked></form>",
        "<h2 onclick='none()'>Heading</h2>",
        "<button>X</button>",
        "<object>take out</object>",
        "<table><tr><td>Main<table><tr><td>note</td></tr></table></td></tr></table>",
        "<a href='bad'>без ссылки</a>",
        "<!-- <td> -->",
        "<script>bad",
        "&lt;img&gt;",
        "<br>",
        "<hr>"
    };

    // Run once outside the timed measurements, on identical generated input for each tree.
    private static void corpus() throws Exception {
        Random r = new Random(5551);
        for (int i = 0; i < 5000; i++) {
            StringBuilder s = new StringBuilder();
            for (int j = r.nextInt(17) + 1; j > 0; j--) s.append(PARTS[r.nextInt(PARTS.length)]);
            if (i % 12 == 0) {
                s.insert(0, "```html\n");
                s.append("\n```");
            }
            try {
                System.out.println(SafeOcrHtml.parse(s.toString()));
            } catch (java.io.IOException | IllegalArgumentException expected) {
                System.out.println(new JSONObject().put("error", expected.getClass().getName()));
            }
        }
    }

    static int evaluate(String input) throws Exception {
        JSONObject result = SafeOcrHtml.parse(input);
        return result.getString("text").hashCode() * 31 + result.getJSONArray("tables").length();
    }

    public static void main(String[] args) throws Exception {
        if (args.length == 1 && args[0].equals("--corpus")) {
            corpus();
            return;
        }
        String one =
                "<table><tr><th rowspan=2>Заказ</th><th"
                    + " colspan=2>Бюджет</th></tr><tr><td>11200</td><td>13000</td></tr></table>";
        String page = "<div><i>Примечание</i><div>" + one.repeat(30) + "</div></div>";
        String noise = "<p>Test" + " ".repeat(6000) + "X</p>";
        String body = "<div>Страница 1 <b>текст</b><p>Number 56</p></div>".repeat(100);
        Bench.measure("html-30-tables", 10, 15, 2, () -> evaluate(page));
        Bench.measure("html-spaces", 3, 7, 1, () -> evaluate(noise));
        Bench.measure("html-body", 8, 13, 4, () -> evaluate(body));
    }
}
