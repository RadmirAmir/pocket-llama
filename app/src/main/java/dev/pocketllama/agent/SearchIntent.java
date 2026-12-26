package dev.pocketllama.agent;

import org.json.*;

import java.util.regex.Pattern;

/** Request-local routing constraints. The model still writes every external query. */
public final class SearchIntent {
    private static final Pattern NEWS =
            Pattern.compile(
                    "новост|\\bnews\\b|что (?:происходит|произошло)",
                    Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    private static final Pattern SEARCH =
            pattern(
                    "найди|найти|поищи|(?:по|за)гугли|(?:проверь|посмотри|глянь).{0,30}"
                        + "(?:интернет|сети|сайт|онлайн)|(?:через|выполни|используй|запусти)"
                        + " (?:интернет-)?поиск|\\b(?:search|browse|look up|google it)\\b");
    // Only a topic-free instruction can reuse the previous search category.
    private static final Pattern SEARCH_FOLLOW_UP =
            pattern(
                    "(?:\\b(?:а|ну|тогда|теперь|пожалуйста|поищи|найди|погугли|загугли|проверь"
                        + "|посмотри|глянь|используй|выполни|запусти|поиск|через|в|интернете|сети"
                        + "|онлайн|ещ[её]|раз|снова|это|про|там|его|е[её]|их|please|then|use|the"
                        + "|web|search|browse|look|up|google|online|for|it|this|that|again)\\b"
                        + "|[\\s,.!?…])+");
    // A new topic can still refer to a person or item from an earlier private task.
    private static final Pattern REFERENCE =
            pattern(
                    "\\b(?:его|е[её]|их|них|ним|нему|него|не[её]|из этого|оттуда|об этом"
                        + "|по этому|из предыдущего|their|them|from (?:it|that)|in it)\\b");
    private static final Pattern CURRENT =
            pattern(
                    "сегодня|сейчас|последни[йехм]|актуальн|свежи[йехм]|текущ|\\bпогод[аыуе]\\b"
                        + "|\\bкурс(?:ы|а)? (?:валют|доллар|евро|рубл|юан|фунт|usd|eur|rub|cny)"
                        + "|\\b(?:latest|current|today|recent|now|weather|exchange rates?)\\b");
    private static final Pattern OFFLINE =
            pattern(
                    "без (?:интернета|сети|поиска|выхода в (?:сеть|интернет))|не"
                        + " (?:ищи|гугли|смотри в (?:интернете|сети)|выходи в (?:интернет|сеть)"
                        + "|пользуйся (?:интернетом|поиском)|используй (?:интернет|(?:веб-)?поиск|сеть))|только"
                        + " (?:оф+лайн|локально|на устройстве)|\\b(?:do not|don['’]t)"
                        + " (?:search|browse|look up|google|use (?:the )?(?:web|internet)|go"
                        + " online)|\\b(?:without|no) (?:the )?(?:search|internet|web|online"
                        + " search)\\b|\\b(?:offline only|stay offline|only offline)\\b");
    private static final Pattern PERSONAL =
            pattern(
                    "(?:моих|моей|мои|моя|мою|моём|моем|моим|моими|мой|личных) (?:сохран[её]нных"
                        + " )?(?:замет(?:к|ок)|запис|баз|документ|расшифров|файл|чертеж|скан|конспект|аудио|диктофон|голосов)|в"
                        + " (?:этом|прикрепл[её]нном|приложенном)"
                        + " (?:документе|файле|тексте|коде)|\\bmy (?:saved |personal"
                        + " )?(?:notes?|documents?|transcripts?|recordings?|scans?|files?|voice"
                        + " memos?)\\b|\\bin (?:this|the attached) (?:file|document|text)");
    private static final Pattern PUBLIC =
            pattern(
                    "в интернете|онлайн|погугли|поиск.{0,20}интернет|\\bweb\\b|\\bonline\\b|public"
                        + " (?:docs|documentation)");
    private static final Pattern DEFINITION =
            pattern(
                    "^(?:что такое|как работает|объясни (?:что|как)|what is(?! the"
                        + " (?:current )?(?:weather|exchange rate))|how"
                        + " does|переведи|перефразируй|сочини|напиши"
                        + " (?:стих|рассказ|письмо)|translate|rewrite|write (?:a"
                        + " )?(?:poem|story|email))");
    private static final Pattern GREETING =
            pattern("(?:привет|здравствуй(?:те)?|спасибо|hello|hi|thanks|thank you)[!.,\\s]*");

    private static Pattern pattern(String regex) {
        return Pattern.compile(regex, Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    }

    public final boolean required, news, forbidden, greeting;

    private SearchIntent(boolean required, boolean news, boolean forbidden, boolean greeting) {
        this.required = required;
        this.news = news;
        this.forbidden = forbidden;
        this.greeting = greeting;
    }

    public static SearchIntent from(JSONObject body) throws JSONException {
        JSONArray messages = body.getJSONArray("messages");
        String latest = "", topic = "";
        boolean forbidden = false;
        for (int i = messages.length() - 1; i >= 0; i--) {
            JSONObject message = messages.getJSONObject(i);
            if (!"user".equals(message.optString("role"))) continue;
            String question = text(message).trim();
            if (question.isEmpty()) continue;
            boolean first = latest.isEmpty();
            if (first) latest = question;
            // A bare retry must not turn a local or offline task into an external request.
            forbidden |=
                    OFFLINE.matcher(question).find()
                            || PERSONAL.matcher(question).find()
                                    && (!first || !PUBLIC.matcher(question).find());
            boolean retry =
                    question.length() <= 160
                            && SEARCH.matcher(question).find()
                            && SEARCH_FOLLOW_UP.matcher(question).matches();
            if (topic.isEmpty() && !retry) topic = question;
            if (!retry && !REFERENCE.matcher(question).find()) break;
        }
        boolean search = SEARCH.matcher(latest).find();
        boolean definition = DEFINITION.matcher(topic).find();
        boolean news = !forbidden && !definition && NEWS.matcher(topic).find();
        boolean greeting = GREETING.matcher(latest).matches();
        return new SearchIntent(
                !forbidden && (search || news || CURRENT.matcher(topic).find() && !definition),
                news,
                forbidden,
                greeting);
    }

    public static String text(JSONObject message) {
        Object content = message.opt("content");
        if (content instanceof String) return (String) content;
        StringBuilder out = new StringBuilder();
        if (content instanceof JSONArray) {
            JSONArray parts = (JSONArray) content;
            for (int i = 0; i < parts.length(); i++) {
                JSONObject part = parts.optJSONObject(i);
                if (part != null && "text".equals(part.optString("type")))
                    out.append(part.optString("text")).append('\n');
            }
        }
        return out.toString();
    }
}
