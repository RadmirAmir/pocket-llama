package dev.pocketllama;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.widget.*;

import dev.pocketllama.security.GateSession;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.IOException;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.Executor;

/** Reports are sent only after the user reviews an editable excerpt and presses Send. */
final class FeedbackReporter {
    private final URL url;
    private final String answer;

    private FeedbackReporter(URL url, String answer) {
        this.url = url;
        this.answer = answer;
    }

    /** Runs on the history queue so the preview matches the accepted snapshot. */
    static FeedbackReporter prepare(Context context, String messageId) throws Exception {
        String endpoint = DistributionConfig.get(context).optString("reportingUrl");
        if (endpoint.isEmpty()) return new FeedbackReporter(null, "");
        URL url = new URL(endpoint);
        if (!url.getProtocol().equals("https")
                || url.getUserInfo() != null
                || url.getHost().isEmpty())
            throw new IOException(I18n.t("Адрес обратной связи требует HTTPS"));
        return new FeedbackReporter(url, excerpt(ChatStore.history(context), messageId));
    }

    static String excerpt(JSONObject history, String messageId) throws Exception {
        JSONArray messages = history.getJSONArray("messages");
        for (int i = 0; i < messages.length(); i++) {
            JSONObject m = messages.getJSONObject(i);
            if (!messageId.equals(m.optString("id")) || !"assistant".equals(m.optString("role")))
                continue;
            String value = m.optString("content");
            if (value.isEmpty()) break;
            int end = Math.min(value.length(), 12000);
            if (Character.isHighSurrogate(value.charAt(end - 1))) end--;
            if (end > 0) return value.substring(0, end);
        }
        throw new IOException(I18n.t("Ответ не найден в сохранённой переписке"));
    }

    AlertDialog dialog(Activity activity, Executor io, long epoch) {
        GateSession.requireOpen(epoch);
        if (url == null)
            return new AlertDialog.Builder(activity)
                    .setTitle(I18n.t("Обратная связь"))
                    .setMessage(
                            I18n.t("В этой тестовой сборке отправка обращений ещё не настроена."))
                    .setPositiveButton(I18n.t("Понятно"), null)
                    .create();
        LinearLayout layout = new LinearLayout(activity);
        layout.setOrientation(LinearLayout.VERTICAL);
        int pad = (int) (20 * activity.getResources().getDisplayMetrics().density);
        layout.setPadding(pad, pad, pad, pad);
        TextView explanation = new TextView(activity);
        explanation.setText(
                I18n.t(
                        "Проверьте текст перед отправкой. Разработчику отправятся этот фрагмент"
                            + " ответа и ваш комментарий."));
        layout.addView(explanation);
        Spinner category = new Spinner(activity);
        category.setAdapter(
                new ArrayAdapter<String>(
                        activity,
                        android.R.layout.simple_spinner_dropdown_item,
                        new String[] {
                            I18n.t("Неприемлемый ответ"),
                            I18n.t("Опасный или вводящий в заблуждение ответ"),
                            I18n.t("Другая проблема")
                        }));
        layout.addView(category);
        EditText excerpt = new EditText(activity);
        excerpt.setText(answer);
        excerpt.setMinLines(3);
        excerpt.setMaxLines(6);
        excerpt.setContentDescription(I18n.t("Фрагмент ответа для отправки"));
        layout.addView(excerpt);
        EditText comment = new EditText(activity);
        comment.setHint(I18n.t("Комментарий · необязательно"));
        comment.setMaxLines(3);
        comment.setFilters(
                new android.text.InputFilter[] {new android.text.InputFilter.LengthFilter(2000)});
        layout.addView(comment);
        TextView status = new TextView(activity);
        layout.addView(status);
        ScrollView scroll = new ScrollView(activity);
        scroll.addView(layout);
        AlertDialog dialog =
                new AlertDialog.Builder(activity)
                        .setTitle(I18n.t("Сообщить о проблеме"))
                        .setView(scroll)
                        .setNegativeButton(I18n.t("Отмена"), null)
                        .setPositiveButton(I18n.t("Отправить"), null)
                        .create();
        dialog.setOnShowListener(
                v ->
                        dialog.getButton(AlertDialog.BUTTON_POSITIVE)
                                .setOnClickListener(
                                        button -> {
                                            if (!GateSession.accepts(epoch)) return;
                                            String text = excerpt.getText().toString().trim(),
                                                    note = comment.getText().toString().trim();
                                            if (text.isEmpty() || text.length() > 12000) {
                                                status.setText(
                                                        I18n.t(
                                                                "Оставьте фрагмент ответа длиной до"
                                                                    + " 12 000 символов."));
                                                return;
                                            }
                                            int selected = category.getSelectedItemPosition();
                                            dialog.getButton(AlertDialog.BUTTON_POSITIVE)
                                                    .setEnabled(false);
                                            status.setText(I18n.t("Отправляем…"));
                                            io.execute(
                                                    () -> {
                                                        if (!GateSession.accepts(epoch)) return;
                                                        String error = "";
                                                        try {
                                                            JSONObject body =
                                                                    new JSONObject()
                                                                            .put(
                                                                                    "category",
                                                                                    selected)
                                                                            .put("answer", text)
                                                                            .put("comment", note)
                                                                            .put(
                                                                                    "appVersion",
                                                                                    DistributionConfig
                                                                                            .version(
                                                                                                    activity));
                                                            byte[] data =
                                                                    body.toString()
                                                                            .getBytes(
                                                                                    StandardCharsets
                                                                                            .UTF_8);
                                                            try {
                                                                if (GateSession.accepts(epoch))
                                                                    post(url, data);
                                                            } finally {
                                                                java.util.Arrays.fill(
                                                                        data, (byte) 0);
                                                            }
                                                        } catch (Exception e) {
                                                            error =
                                                                    I18n.t(
                                                                            "Не удалось отправить"
                                                                                + " обращение."
                                                                                + " Текст сохранён"
                                                                                + " в этом окне;"
                                                                                + " можно"
                                                                                + " попробовать ещё"
                                                                                + " раз.");
                                                        }
                                                        final String failure = error;
                                                        new Handler(Looper.getMainLooper())
                                                                .post(
                                                                        () -> {
                                                                            if (activity
                                                                                            .isFinishing()
                                                                                    || activity
                                                                                            .isDestroyed()
                                                                                    || !GateSession
                                                                                            .accepts(
                                                                                                    epoch)
                                                                                    || !dialog
                                                                                            .isShowing())
                                                                                return;
                                                                            if (failure.isEmpty()) {
                                                                                dialog.dismiss();
                                                                                Toast.makeText(
                                                                                                activity,
                                                                                                I18n
                                                                                                        .t(
                                                                                                                "Обращение"
                                                                                                                    + " отправлено"),
                                                                                                Toast
                                                                                                        .LENGTH_LONG)
                                                                                        .show();
                                                                            } else {
                                                                                status.setText(
                                                                                        failure);
                                                                                dialog.getButton(
                                                                                                AlertDialog
                                                                                                        .BUTTON_POSITIVE)
                                                                                        .setEnabled(
                                                                                                true);
                                                                            }
                                                                        });
                                                    });
                                        }));
        return dialog;
    }

    private static void post(URL url, byte[] bytes) throws Exception {
        if (bytes.length > 64000) throw new IOException(I18n.t("Отчёт слишком большой"));
        HttpURLConnection c = (HttpURLConnection) url.openConnection();
        try {
            c.setInstanceFollowRedirects(false);
            c.setConnectTimeout(15000);
            c.setReadTimeout(20000);
            c.setRequestMethod("POST");
            c.setDoOutput(true);
            c.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            c.setFixedLengthStreamingMode(bytes.length);
            try (OutputStream out = c.getOutputStream()) {
                out.write(bytes);
            }
            int status = c.getResponseCode();
            if (status < 200 || status >= 300) throw new IOException("Report HTTP " + status);
        } finally {
            c.disconnect();
        }
    }
}
