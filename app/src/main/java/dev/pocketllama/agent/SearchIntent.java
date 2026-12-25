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
            Pattern.compile(
                    "найди|найти|поищи|погугли|проверь.{0,30}(?:интернет|сети|сайт)|через"
                        + " поиск|\\b(?:search|browse|look up|google it)\\b",
                    Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    private static final Pattern CURRENT =
            Pattern.compile(
                    "сегодня|сейчас|последни[йехм]|актуальн|свежи[йехм]|текущ|\\b(?:latest|current|today|recent|now)\\b",
                    Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    private static final Pattern OFFLINE =
            pattern(
                    "без (?:интернета|сети|поиска|выхода в (?:сеть|интернет))|не"
                        + " (?:ищи|гугли|выходи в (?:интернет|сеть)|пользуйся"
                        + " (?:интернетом|поиском)|используй (?:интернет|поиск|сеть))|только"
                        + " (?:оф+лайн|локально|на устройстве)|\\b(?:do not|don['’]t)"
                        + " (?:search|browse|use (?:the )?(?:web|internet)|go"
                        + " online)|\\b(?:without|no) (?:the )?(?:search|internet|web|online"
                        + " search)\\b|\\b(?:offline only|stay offline|only offline)\\b");
    private static final Pattern PERSONAL =
            pattern(
                    "(?:моих|моей|мои|моя|мою|моём|моем|моим|моими|мой|личных) (?:сохран[её]нных"
                        + " )?(?:заметк|запис|баз|документ|расшифров|файл|чертеж|скан|конспект|аудио|диктофон|голосов)|в"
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
                    "^(?:что такое|как работает|объясни (?:что|как)|what is|how"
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
        String latest = "", previous = "";
        for (int i = messages.length() - 1; i >= 0; i--) {
            JSONObject message = messages.getJSONObject(i);
            if (!"user".equals(message.optString("role"))) continue;
            String question = text(message).trim();
            if (question.isEmpty()) continue;
            if (latest.isEmpty()) latest = question;
            else {
                previous = question;
                break;
            }
        }
        // Follow-up "use search" refers to the previous task, not the assistant's
        // often incorrect refusal. A new, standalone task does not inherit it.
        boolean search = SEARCH.matcher(latest).find();
        String task = latest;
        if (search
                && latest.length() < 100
                && !NEWS.matcher(latest).find()
                && !CURRENT.matcher(latest).find()) task += "\n" + previous;
        boolean forbidden = OFFLINE.matcher(latest).find();
        boolean definition = DEFINITION.matcher(latest).find();
        boolean localScope = PERSONAL.matcher(task).find() && !PUBLIC.matcher(latest).find();
        boolean news = NEWS.matcher(task).find() && !definition && !localScope;
        boolean greeting = GREETING.matcher(latest).matches();
        return new SearchIntent(
                !forbidden
                        && !localScope
                        && (search || news || CURRENT.matcher(task).find() && !definition),
                news,
                forbidden || localScope,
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
