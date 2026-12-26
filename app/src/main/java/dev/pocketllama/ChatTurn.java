package dev.pocketllama;

import static dev.pocketllama.UiMessage.object;

import android.content.Context;

import dev.pocketllama.agent.ChatAgent;
import dev.pocketllama.agent.SearchIntent;
import dev.pocketllama.core.BackendEnvironment;
import dev.pocketllama.core.ServerConfig;
import dev.pocketllama.photo.PhotoStore;
import dev.pocketllama.rag.RagManager;
import dev.pocketllama.rag.RagMcp;
import dev.pocketllama.search.WebSearch;
import dev.pocketllama.voice.VoiceState;

import org.json.JSONObject;

import java.io.IOException;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.function.BiConsumer;
import java.util.function.BooleanSupplier;

/**
 * One reply owns its model connection, optional tools and terminal event. Only cancel may run
 * concurrently with the worker.
 */
final class ChatTurn implements ChatAgent.Host, ChatApi.Listener {
    private final Context context;
    private final ConfigStore store;
    private final String id;
    private final BooleanSupplier unlocked, consent;
    private final BiConsumer<String, JSONObject> events;
    private final WebSearch.ParallelKey parallelKey;

    private volatile boolean stopped;
    private volatile ChatApi client;
    private volatile RagManager knowledge;
    private volatile WebSearch web;

    private boolean personal, online, news, play;
    private String outcomeType = "complete";
    private JSONObject outcome;

    ChatTurn(
            Context context,
            ConfigStore store,
            String id,
            BooleanSupplier unlocked,
            BooleanSupplier consent,
            BiConsumer<String, JSONObject> events) {
        this(context, store, id, unlocked, consent, events, null);
    }

    ChatTurn(
            Context context,
            ConfigStore store,
            String id,
            BooleanSupplier unlocked,
            BooleanSupplier consent,
            BiConsumer<String, JSONObject> events,
            WebSearch.ParallelKey parallelKey) {
        this.context = context.getApplicationContext();
        this.store = store;
        this.id = id;
        this.unlocked = unlocked;
        this.consent = consent;
        this.events = events;
        this.parallelKey = parallelKey;
    }

    void cancel() {
        stopped = true;
        ChatApi request = client;
        if (request != null) request.cancel();
        RagManager local = knowledge;
        if (local != null) local.cancel();
        WebSearch remote = web;
        if (remote != null) remote.cancel();
    }

    private boolean allowed() {
        return !stopped && unlocked.getAsBoolean() && (!online || consent.getAsBoolean());
    }

    @Override
    public void check() throws InterruptedException {
        if (!allowed()) throw new InterruptedException("Ответ остановлен");
    }

    @Override
    public String language() {
        return I18n.language();
    }

    @Override
    public void event(String type, JSONObject data) throws Exception {
        check();
        // The planner announces each generated query before the tool is called.
        if (play && "agentStep".equals(type)) PlayChatPolicy.checkText(data.optString("query"));
        events.accept(type, data.put("id", id));
    }

    @Override
    public JSONObject call(String tool, String query) throws Exception {
        check();
        if (ChatAgent.KNOWLEDGE.equals(tool) && personal) return localSources(query);
        if (ChatAgent.WEB.equals(tool) && online) {
            if (web == null) web = new WebSearch(context, this::check, play ? parallelKey : null);
            check();
            return web.search(query, language(), news ? "news" : "general");
        }
        throw new IOException("Tool is disabled");
    }

    private JSONObject localSources(String query) throws Exception {
        closeWeb();
        RagManager task =
                new RagManager(
                        context,
                        this::check,
                        data -> {
                            try {
                                event("ragProgress", data);
                            } catch (InterruptedException e) {
                                cancel();
                            } catch (Exception ignored) {
                            }
                        });
        knowledge = task;
        try {
            check();
            JSONObject reply = new RagMcp(task::search).handle(RagMcp.call(query), true);
            check();
            if (!RuntimeState.ready)
                throw new IOException(
                        I18n.t("Модель чата ещё загружается. Повторите сообщение после запуска"));
            if (reply.has("error"))
                throw new IOException(reply.getJSONObject("error").optString("message"));
            JSONObject result = reply.getJSONObject("result");
            if (result.optBoolean("isError"))
                throw new IOException(
                        result.getJSONArray("content").getJSONObject(0).optString("text"));
            return result.getJSONObject("structuredContent");
        } finally {
            knowledge = null;
        }
    }

    private void closeWeb() {
        WebSearch search = web;
        web = null;
        if (search != null) search.close();
    }

    private JSONObject augment(JSONObject body, int contextSize) throws Exception {
        news = SearchIntent.from(body).news;
        JSONObject system = body.getJSONArray("messages").getJSONObject(0);
        system.put(
                "content",
                system.getString("content")
                        + "\nCurrent device date: "
                        + LocalDate.now()
                        + ". Time zone: "
                        + ZoneId.systemDefault()
                        + ". Use this date for today/current searches; do not invent current"
                        + " events.");
        try {
            return new ChatAgent(client, this, personal, online).prepare(body, contextSize);
        } finally {
            closeWeb();
        }
    }

    private void generate(JSONObject input) throws Exception {
        check();
        if (VoiceState.busy || PhotoStore.busy(context))
            throw new IOException(I18n.t("Сначала завершите запись или конспект."));
        if (!RuntimeState.ready)
            throw new IOException(
                    I18n.t("API ещё не запущен. Откройте настройки модели и запустите сервер."));
        if (input.optBoolean("web", false) && !consent.getAsBoolean())
            throw new IOException(I18n.t("Сначала включите интернет-поиск в инструментах чата"));
        online = input.optBoolean("web", false);
        personal = input.optBoolean("rag", false);
        ServerConfig config = store.load();
        client = new ChatApi(config.port, store.apiKey());
        check();
        JSONObject caps = client.capabilities();
        check();
        JSONObject body =
                ChatApi.request(
                        input.getJSONArray("messages"),
                        input.optBoolean("thinking", false),
                        input.optInt("max_tokens", 512),
                        caps.optBoolean("vision", false),
                        RuntimeState.chatProfile);
        play = DistributionConfig.isPlay(context);
        if (play) PlayChatPolicy.prepare(body);
        if (personal || online) body = augment(body, caps.optInt("context", config.contextPerSlot));
        check();
        RuntimeState.log(
                I18n.t("Чат запрос: профиль=")
                        + RuntimeState.chatProfile.id
                        + " · thinking="
                        + input.optBoolean("thinking", false)
                        + " · min_p="
                        + body.optDouble("min_p")
                        + " · temperature="
                        + body.optDouble("temperature")
                        + " · top_p="
                        + body.optDouble("top_p")
                        + " · top_k="
                        + body.optInt("top_k")
                        + " · reasoning_budget="
                        + body.optInt("reasoning_budget_tokens", -1)
                        + " · max_tokens="
                        + body.optInt("max_tokens"));

        client.stream(body, play ? new PlayChatPolicy(this) : this);
    }

    void run(String json) {
        try {
            check();
            generate(new JSONObject(json));
        } catch (Exception e) {
            if (!allowed() || client != null && client.isCancelled())
                complete("cancelled", new JSONObject());
            else {
                String detail = useful(e);
                if (BackendEnvironment.pipelineFailure(detail)) {
                    RuntimeState.log(I18n.t("Ошибка Vulkan в чате: ") + detail);
                    detail =
                            I18n.t("Драйвер Vulkan не смог скомпилировать вычислительное ядро. ")
                                    + I18n.t(
                                            "Остановите API в настройках. Попробуйте Vulkan с"
                                                    + " включённым режимом совместимости ")
                                    + I18n.t(
                                            "или выберите CPU, затем запустите API и повторите"
                                                    + " сообщение.\n")
                                    + detail;
                }

                outcomeType = "failed";
                outcome = object("id", id, "message", detail);
            }
        } finally {
            closeWeb();
            if (client != null && outcome != null) {
                JSONObject metrics = client.statistics();
                try {
                    outcome.put("metrics", metrics);
                } catch (Exception ignored) {
                }
                RuntimeState.log(I18n.t("Чат: ") + outcomeType + " · " + metrics);
            }
            client = null;
        }
    }

    // Release the activity's single-turn slot before enabling retry in the document.
    boolean failed() {
        return "failed".equals(outcomeType);
    }

    void finish() {
        if (outcome != null && unlocked.getAsBoolean()) events.accept(outcomeType, outcome);
    }

    @Override
    public void chunk(String content, String reasoning) {
        if (!allowed()) {
            cancel();
            return;
        }
        if (!content.isEmpty() || !reasoning.isEmpty())
            events.accept("chunk", object("id", id, "content", content, "reasoning", reasoning));
    }

    @Override
    public void complete(String reason, JSONObject usage) {
        outcome = object("id", id, "reason", reason, "usage", usage);
    }

    @Override
    public void progress(JSONObject prompt, JSONObject metrics) {
        if (allowed())
            events.accept("progress", object("id", id, "prompt", prompt, "metrics", metrics));
    }

    static String useful(Exception e) {
        String message = I18n.status(e.getMessage());
        if (message == null || message.isEmpty())
            return I18n.t("Ошибка обработки. Проверьте состояние модели.");
        if (message.contains("ECONNREFUSED")
                || message.contains("Failed to connect")
                || message.contains("Connection refused"))
            return I18n.t("Сервер недоступен. Запустите API в настройках модели.");
        return message;
    }
}
