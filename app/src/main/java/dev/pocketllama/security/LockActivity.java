package dev.pocketllama.security;

import android.app.KeyguardManager;
import android.content.Intent;
import android.graphics.*;
import android.os.*;
import android.text.InputType;
import android.view.*;
import android.view.inputmethod.*;
import android.widget.*;

import dev.pocketllama.I18n;

import java.util.*;
import java.util.concurrent.*;

/**
 * PIN input is native only; it never crosses a WebView, logging, saved instance state or network.
 */
public final class LockActivity extends BackActivity {
    private enum Step {
        VERIFY,
        CHOOSE,
        CONFIRM
    }

    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private EditText input;
    private TextView title, hint;
    private Button submit;
    private PinStore pins;
    private char[] first;
    private Step stage;
    private boolean busy, resumed, changing, verifiedCurrent, gone;

    @Override
    public void onCreate(Bundle state) {
        super.onCreate(state);
        interceptBack(this::navigateBack);
        GateSession.gateOpened();
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        pins = new PinStore(this);
        changing = getIntent().getBooleanExtra("change", false) && GateSession.isOpen();
        stage = initialStep();
        createContent();
    }

    private Step initialStep() {
        return pins.exists() || Vault.ready(this) ? Step.VERIFY : Step.CHOOSE;
    }

    private void createContent() {
        ScrollView scroll = new ScrollView(this);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(28), dp(54), dp(28), dp(30));
        root.setBackgroundColor(Color.rgb(247, 246, 242));
        scroll.setBackgroundColor(Color.rgb(247, 246, 242));
        scroll.addView(root, new ScrollView.LayoutParams(-1, -2));
        TextView brand = new TextView(this);
        brand.setText(dev.pocketllama.R.string.lock_brand);
        brand.setTextSize(30);
        brand.setTextColor(Color.rgb(37, 42, 39));
        brand.setTypeface(null, Typeface.BOLD);
        root.addView(brand);
        title = new TextView(this);
        title.setTextSize(26);
        title.setTypeface(null, Typeface.BOLD);
        title.setTextColor(Color.rgb(37, 42, 39));
        title.setPadding(0, dp(42), 0, dp(12));
        root.addView(title);
        hint = new TextView(this);
        hint.setTextSize(15);
        hint.setTextColor(Color.rgb(90, 98, 89));
        hint.setPadding(0, 0, 0, dp(22));
        root.addView(hint);
        input = new EditText(this);
        input.setSingleLine(true);
        input.setTextSize(30);
        input.setGravity(Gravity.CENTER);
        input.setTextColor(Color.rgb(37, 42, 39));
        input.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_VARIATION_PASSWORD);
        input.setFilters(
                new android.text.InputFilter[] {new android.text.InputFilter.LengthFilter(6)});
        input.setSaveEnabled(false);
        input.setLongClickable(false);
        input.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS);
        // FLAG_SECURE protects the entire window on API 29. Per-view opt-out starts on 30.
        if (Build.VERSION.SDK_INT >= 30)
            input.setImportantForContentCapture(
                    View.IMPORTANT_FOR_CONTENT_CAPTURE_NO_EXCLUDE_DESCENDANTS);
        input.setImeOptions(
                EditorInfo.IME_ACTION_DONE
                        | EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
                        | EditorInfo.IME_FLAG_NO_EXTRACT_UI);
        input.setContentDescription(I18n.t("Код входа, шесть цифр"));
        root.addView(input, new LinearLayout.LayoutParams(-1, dp(70)));
        submit = new Button(this);
        submit.setTextColor(Color.rgb(247, 246, 242));
        submit.setBackgroundTintList(
                android.content.res.ColorStateList.valueOf(Color.rgb(37, 42, 39)));
        LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(-1, dp(60));
        bp.topMargin = dp(24);
        root.addView(submit, bp);
        submit.setOnClickListener(v -> submit());
        input.setOnEditorActionListener(
                (v, a, event) -> {
                    if (a == EditorInfo.IME_ACTION_DONE) {
                        submit();
                        return true;
                    }
                    return false;
                });
        TextView privacy = new TextView(this);
        privacy.setText(
                I18n.t(
                        "Код остаётся на телефоне. Сбросить забытый код с сохранением записей"
                                + " нельзя.\n\n"
                                + "После включения защиты прежние записи будут перенесены"
                                + " автоматически. Не удаляйте приложение."));
        privacy.setTextSize(12);
        privacy.setTextColor(Color.rgb(90, 98, 89));
        privacy.setPadding(0, dp(26), 0, 0);
        root.addView(privacy);
        setContentView(scroll);
        render();
    }

    private boolean canUnlock(long epoch) {
        return resumed
                && !isFinishing()
                && GateSession.epoch() == epoch
                && getSystemService(PowerManager.class).isInteractive()
                && !getSystemService(KeyguardManager.class).isKeyguardLocked();
    }

    private int dp(int n) {
        return Math.round(n * getResources().getDisplayMetrics().density);
    }

    private void render() {
        title.setText(
                stage == Step.CHOOSE
                        ? I18n.t("Придумайте код")
                        : stage == Step.CONFIRM
                                ? I18n.t("Повторите код")
                                : changing ? I18n.t("Текущий код") : I18n.t("С возвращением"));
        hint.setText(
                stage == Step.VERIFY
                        ? I18n.t("Введите 6 цифр, чтобы открыть Pocket.")
                        : I18n.t("Шесть цифр для доступа к вашим записям, фото и чату."));
        submit.setText(
                stage == Step.CONFIRM
                        ? I18n.t("Сохранить код")
                        : stage == Step.VERIFY ? I18n.t("Открыть") : I18n.t("Продолжить"));
        input.setEnabled(!busy);
        submit.setEnabled(!busy);
    }

    private void submit() {
        if (busy || !resumed) return;
        android.text.Editable text = input.getText();
        char[] pin = new char[text.length()];
        text.getChars(0, pin.length, pin, 0);
        text.clear();
        if (pin.length != 6) {
            Arrays.fill(pin, '\0');
            hint.setText(I18n.t("Введите ровно шесть цифр"));
            return;
        }
        if (stage == Step.CHOOSE) {
            clearFirst();
            first = pin;
            stage = Step.CONFIRM;
            render();
            input.requestFocus();
            return;
        }
        if (stage == Step.CONFIRM) {
            boolean matches = Arrays.equals(first, pin);
            clearFirst();
            if (!matches) {
                Arrays.fill(pin, '\0');
                stage = Step.CHOOSE;
                render();
                hint.setText(I18n.t("Коды не совпали. Придумайте код ещё раз"));
                return;
            }
        }
        busy = true;
        render();
        hint.setText(stage == Step.VERIFY ? I18n.t("Проверяем код…") : I18n.t("Сохраняем защиту…"));
        input.clearFocus();
        getSystemService(InputMethodManager.class)
                .hideSoftInputFromWindow(input.getWindowToken(), 0);
        Step action = stage;
        long attemptEpoch = GateSession.epoch();
        io.execute(() -> checkOrSet(pin, action, attemptEpoch));
    }

    private void checkOrSet(char[] pin, Step action, long epoch) {
        try {
            boolean valid = true;
            try {
                if (action == Step.VERIFY) valid = pins.verify(pin);
                else pins.set(pin, epoch, changing);
            } finally {
                Arrays.fill(pin, '\0');
            }
            if (!valid) {
                complete(
                        () -> {
                            render();
                            hint.setText(
                                    I18n.t(
                                            "Неверный код. После повторных ошибок включается"
                                                    + " задержка."));
                        });
                return;
            }
            if (changing) {
                if (action == Step.VERIFY) complete(() -> chooseNewPin(epoch));
                else
                    complete(
                            () -> {
                                if (canUnlock(epoch))
                                    Toast.makeText(this, I18n.t("Код изменён"), Toast.LENGTH_SHORT)
                                            .show();
                                finish();
                            });
                return;
            }
            VaultMigration.run(
                    this,
                    text ->
                            runOnUiThread(
                                    () -> {
                                        if (!gone && resumed) hint.setText(I18n.status(text));
                                    }));
            complete(() -> open(epoch));
        } catch (Exception failure) {
            complete(
                    () -> {
                        reset();
                        hint.setText(
                                failure instanceof java.io.IOException
                                                || failure instanceof IllegalArgumentException
                                        ? I18n.status(failure.getMessage())
                                        : I18n.t(
                                                "Не удалось открыть защиту. Данные сохранены."
                                                        + " Повторите попытку; не удаляйте"
                                                        + " приложение."));
                    });
        }
    }

    private void complete(Runnable result) {
        runOnUiThread(
                () -> {
                    if (gone) return;
                    busy = false;
                    result.run();
                });
    }

    private void reset() {
        clearFirst();
        verifiedCurrent = false;
        stage = initialStep();
        render();
    }

    private void chooseNewPin(long epoch) {
        if (!canUnlock(epoch)) {
            reset();
            return;
        }
        verifiedCurrent = true;
        GateSession.unlock();
        stage = Step.CHOOSE;
        render();
        input.requestFocus();
        getSystemService(InputMethodManager.class)
                .showSoftInput(input, InputMethodManager.SHOW_IMPLICIT);
    }

    private void open(long epoch) {
        if (!canUnlock(epoch)) {
            reset();
            return;
        }
        GateSession.unlock();
        if (!getIntent().getBooleanExtra("return", false)) {
            startActivity(
                    new Intent(this, dev.pocketllama.voice.VoiceActivity.class)
                            .addFlags(
                                    Intent.FLAG_ACTIVITY_CLEAR_TOP
                                            | Intent.FLAG_ACTIVITY_SINGLE_TOP));
        }
        finish();
    }

    @Override
    protected void onResume() {
        super.onResume();
        resumed = true;
        if (!busy && changing && verifiedCurrent && !GateSession.isOpen()) reset();
    }

    private void clearFirst() {
        if (first != null) Arrays.fill(first, '\0');
        first = null;
    }

    @Override
    protected void onPause() {
        resumed = false;
        if (input != null) input.getText().clear();
        if (!busy) {
            clearFirst();
            if (stage == Step.CONFIRM) stage = Step.CHOOSE;
            render();
        }
        super.onPause();
    }

    private void navigateBack() {
        if (busy) return;
        if (changing && GateSession.isOpen()) {
            clearFirst();
            finish();
        } else {
            reset();
            moveTaskToBack(true);
        }
    }

    @Override
    protected void onDestroy() {
        gone = true;
        GateSession.gateClosed();
        io.shutdown();
        clearFirst();
        super.onDestroy();
    }
}
