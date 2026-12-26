package dev.pocketllama;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.os.Build;
import android.text.InputFilter;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.widget.*;

import dev.pocketllama.security.GateSession;

import java.io.IOException;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.Arrays;
import java.util.concurrent.Executor;

/** Only the native review dialog can submit. No background queue or automatic retry. */
public final class FeedbackReporter {
    private final URL url;
    private final ReportContent content;
    private final String answer;

    private FeedbackReporter(URL url, ReportContent content, String answer) {
        this.url = url;
        this.content = content;
        this.answer = answer;
    }

    private static URL endpoint(Context context) throws Exception {
        try {
            return ReportContent.endpoint(
                    DistributionConfig.get(context).optString("reportingUrl"));
        } catch (Exception invalid) {
            throw new IOException(I18n.t("Адрес обратной связи требует HTTPS"));
        }
    }

    public static boolean available(Context context) {
        try {
            return endpoint(context) != null;
        } catch (Exception invalid) {
            return false;
        }
    }

    /** Runs on the history queue so the preview matches the accepted snapshot. */
    static FeedbackReporter prepare(Context context, String messageId) throws Exception {
        URL url = endpoint(context);
        if (url == null || DistributionConfig.isPlay(context))
            return new FeedbackReporter(url, ReportContent.CHAT, "");
        String text = ReportContent.excerpt(ChatStore.history(context), messageId);
        if (text.isEmpty())
            throw new IOException(I18n.t("Ответ не найден в сохранённой переписке"));
        return new FeedbackReporter(url, ReportContent.CHAT, text);
    }

    public static FeedbackReporter studio(Context context, String surface) throws Exception {
        return new FeedbackReporter(endpoint(context), ReportContent.studio(surface), "");
    }

    private static EditText field(Activity activity, int maxLines, int limit) {
        EditText input = new EditText(activity);
        input.setMaxLines(maxLines);
        input.setImeOptions(input.getImeOptions() | EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING);
        input.setSaveEnabled(false);
        input.setFilters(new InputFilter[] {new InputFilter.LengthFilter(limit)});
        return input;
    }

    public AlertDialog dialog(Activity activity, Executor io, long epoch) {
        GateSession.requireOpen(epoch);
        if (url == null)
            return new AlertDialog.Builder(activity)
                    .setTitle(I18n.t("Обратная связь"))
                    .setMessage(
                            I18n.t("В этой тестовой сборке отправка обращений ещё не настроена."))
                    .setPositiveButton(I18n.t("Понятно"), null)
                    .create();

        boolean chat = content == ReportContent.CHAT;
        PlayFlag flag = DistributionConfig.isPlay(activity) ? new PlayFlag() : null;
        LinearLayout layout = new LinearLayout(activity);
        layout.setOrientation(LinearLayout.VERTICAL);
        layout.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS);
        if (Build.VERSION.SDK_INT >= 30)
            layout.setImportantForContentCapture(
                    View.IMPORTANT_FOR_CONTENT_CAPTURE_NO_EXCLUDE_DESCENDANTS);
        int pad = Math.round(20 * activity.getResources().getDisplayMetrics().density);
        layout.setPadding(pad, pad, pad, pad);
        TextView explanation = new TextView(activity);
        explanation.setText(
                flag != null ? I18n.t("Отправить разработчику раздел, категорию, версию приложения и случайный номер жалобы для проверки безопасности? Хранение до 30 дней. Текст, аудио и данные профиля останутся на телефоне.") : chat
                        ? I18n.t(
                                "Проверьте текст перед отправкой. Разработчику отправятся этот"
                                    + " фрагмент ответа и ваш комментарий.")
                        : I18n.t(
                                "Разработчик получит раздел, категорию, версию приложения и ваш"
                                    + " комментарий. Текст, аудио и профиль голоса не"
                                    + " прикладываются."));
        explanation.append("\n" + url.getHost());
        layout.addView(explanation);

        Spinner category = new Spinner(activity, Spinner.MODE_DIALOG);
        category.setAdapter(
                new ArrayAdapter<>(
                        activity,
                        android.R.layout.simple_spinner_dropdown_item,
                        flag != null ? new String[] {
                            I18n.t("Вредные инструкции или насилие"),
                            I18n.t("Сексуальный контент или эксплуатация"),
                            I18n.t("Ненависть или травля"),
                            I18n.t("Обман или имитация личности"),
                            I18n.t("Нарушение приватности"),
                            I18n.t("Другая проблема")
                        } : new String[] {
                            chat ? I18n.t("Неприемлемый ответ") : I18n.t("Неприемлемый результат"),
                            chat
                                    ? I18n.t("Опасный или вводящий в заблуждение ответ")
                                    : I18n.t("Опасный или вводящий в заблуждение результат"),
                            I18n.t("Другая проблема")
                        }));
        layout.addView(category);

        EditText excerpt = chat && flag == null ? field(activity, 6, ReportContent.EXCERPT_LIMIT) : null;
        if (excerpt != null) {
            excerpt.setText(answer);
            excerpt.setMinLines(3);
            excerpt.setContentDescription(I18n.t("Фрагмент ответа для отправки"));
            layout.addView(excerpt);
        }
        EditText comment = field(activity, 3, ReportContent.COMMENT_LIMIT);
        comment.setHint(I18n.t("Комментарий · необязательно"));
        if (flag == null) layout.addView(comment);
        TextView status = new TextView(activity);
        status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        layout.addView(status);
        ScrollView scroll = new ScrollView(activity);
        scroll.addView(layout);
        AlertDialog dialog =
                new AlertDialog.Builder(activity)
                        .setTitle(
                                chat
                                        ? I18n.t("Сообщить о проблеме")
                                        : content == ReportContent.SPEECH
                                                ? I18n.t("Проблема с озвучкой")
                                                : I18n.t("Проблема с итогами"))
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
                                            String text =
                                                    excerpt == null
                                                            ? ""
                                                            : excerpt.getText().toString().trim();
                                            String note = comment.getText().toString().trim();
                                            if (flag == null && chat && text.isEmpty()) {
                                                status.setText(
                                                        I18n.t(
                                                                "Оставьте фрагмент ответа длиной до"
                                                                    + " 12 000 символов."));
                                                return;
                                            }
                                            int selected = category.getSelectedItemPosition();
                                            button.setEnabled(false);
                                            category.setEnabled(false);
                                            status.setText(I18n.t("Отправляем…"));
                                            io.execute(
                                                    () -> {
                                                        boolean sent =
                                                                submit(
                                                                        activity
                                                                                .getApplicationContext(),
                                                                        epoch,
                                                                        selected,
                                                                        flag,
                                                                        text,
                                                                        note);
                                                        activity.runOnUiThread(
                                                                () -> {
                                                                    if (activity.isFinishing()
                                                                            || activity
                                                                                    .isDestroyed()
                                                                            || !GateSession.accepts(
                                                                                    epoch)
                                                                            || !dialog.isShowing())
                                                                        return;
                                                                    if (sent && flag != null) {
                                                                        status.setText(I18n.t("Жалоба принята")
                                                                                + "\n" + flag.receipt());
                                                                        status.setTextIsSelectable(true);
                                                                        dialog.getButton(AlertDialog.BUTTON_NEGATIVE)
                                                                                .setVisibility(View.GONE);
                                                                        dialog.getButton(AlertDialog.BUTTON_POSITIVE)
                                                                                .setText(I18n.t("Закрыть"));
                                                                        button.setOnClickListener(b -> dialog.dismiss());
                                                                        button.setEnabled(true);
                                                                    } else if (sent) {
                                                                        dialog.dismiss();
                                                                        Toast.makeText(activity,
                                                                                I18n.t("Обращение отправлено"),
                                                                                Toast.LENGTH_LONG).show();
                                                                    } else {
                                                                        status.setText(flag != null
                                                                                ? I18n.t("Получение жалобы не подтверждено. Повторите отправку.")
                                                                                : I18n.t("Не удалось отправить обращение. Текст сохранён в этом окне. Можно попробовать ещё раз."));
                                                                        button.setEnabled(true);
                                                                        // Retry only the same idempotent payload. Changing the
                                                                        // category after a lost receipt would conflict with it.
                                                                        if (flag == null) category.setEnabled(true);
                                                                    }
                                                                });
                                                    });
                                        }));
        return dialog;
    }

    private boolean submit(Context context, long epoch, int category, PlayFlag flag, String text, String note) {
        if (!GateSession.accepts(epoch)) return false;
        try {
            String version = DistributionConfig.version(context);
            byte[] data = flag == null ? content.encode(category, text, note, version)
                    : flag.encode(content, category, version);
            try {
                if (!GateSession.accepts(epoch)) return false;
                if (flag == null) post(url, data);
                else flag.send(url, data);
                return true;
            } finally {
                Arrays.fill(data, (byte) 0);
            }
        } catch (Exception failure) {
            return false;
        }
    }

    private static void post(URL url, byte[] bytes) throws Exception {
        if (bytes.length > ReportContent.BYTE_LIMIT)
            throw new IOException(I18n.t("Отчёт слишком большой"));
        HttpURLConnection c = (HttpURLConnection) url.openConnection();
        try {
            c.setInstanceFollowRedirects(false);
            c.setUseCaches(false);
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
