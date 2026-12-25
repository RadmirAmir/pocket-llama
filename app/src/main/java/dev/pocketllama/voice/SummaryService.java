package dev.pocketllama.voice;

import android.app.ActivityManager;
import android.app.Notification;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.database.Cursor;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;

import dev.pocketllama.ConfigStore;
import dev.pocketllama.I18n;
import dev.pocketllama.InferenceService;
import dev.pocketllama.RuntimeState;
import dev.pocketllama.core.ServerConfig;
import dev.pocketllama.core.SummaryProfile;
import dev.pocketllama.photo.PhotoStore;
import dev.pocketllama.security.Vault;

import org.json.JSONObject;

import java.io.IOException;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

/** Owns one summary run, including the handoff between the ASR and LLM processes. */
public final class SummaryService extends Service {
    public static final String START = "dev.pocketllama.voice.SUMMARIZE";
    public static final String CANCEL = "dev.pocketllama.voice.CANCEL_SUMMARY";
    private static final int NOTICE = 4;
    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final Handler main = new Handler(Looper.getMainLooper());
    private volatile boolean cancelled;
    private volatile LocalSummary summary;
    private String id;
    private boolean ownsLlm;

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String target = intent == null ? null : intent.getStringExtra("id");
        if (intent == null || CANCEL.equals(intent.getAction())) {
            if (id == null) stopSelfResult(startId);
            else if (target == null || target.equals(id)) cancel();
            return START_NOT_STICKY;
        }
        if (id != null) return START_NOT_STICKY;
        if (!START.equals(intent.getAction()) || target == null || VoiceState.busy) {
            stopSelfResult(startId);
            return START_NOT_STICKY;
        }
        Notification notice = notice("Подготовка конспекта…");
        if (Build.VERSION.SDK_INT >= 34)
            startForeground(NOTICE, notice, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
        else startForeground(NOTICE, notice);
        id = target;
        VoiceState.id = id;
        VoiceState.busy = true;
        boolean restart = intent.getBooleanExtra("restart", false);
        executor.execute(() -> run(restart));
        return START_NOT_STICKY;
    }

    public static boolean speechAlive(Context context) {
        List<ActivityManager.RunningAppProcessInfo> processes =
                context.getSystemService(ActivityManager.class).getRunningAppProcesses();
        if (processes == null) return false;
        String speech = context.getPackageName() + ":speech";
        for (ActivityManager.RunningAppProcessInfo process : processes)
            if (speech.equals(process.processName)) return true;
        return false;
    }

    private Notification notice(String message) {
        return VoiceNotifications.build(this, message, SummaryService.class, CANCEL);
    }

    private void cancel() {
        cancelled = true;
        LocalSummary active = summary;
        if (active != null) active.cancel();
    }

    private void check() throws Exception {
        if (cancelled || Thread.currentThread().isInterrupted())
            throw new InterruptedException("Остановлено");
        if (getSystemService(PowerManager.class).getCurrentThermalStatus()
                >= PowerManager.THERMAL_STATUS_SEVERE)
            throw new IOException("Телефон перегрелся; продолжите после охлаждения");
    }

    private void progress(VoiceStore store, String text) throws Exception {
        check();
        store.state(id, "summarizing", text, 0);
        getSystemService(NotificationManager.class).notify(NOTICE, notice(text));
        VoiceState.changed();
    }

    private void run(boolean restart) {
        PowerManager.WakeLock wake = null;
        try {
            if (!Vault.ready(this) || PhotoStore.busy(this)) return;
            try (VoiceStore store = new VoiceStore(this)) {
                store.startJob(id, "summarizing");
                try {
                    wake =
                            getSystemService(PowerManager.class)
                                    .newWakeLock(
                                            PowerManager.PARTIAL_WAKE_LOCK,
                                            getPackageName() + ":summary");
                    wake.acquire(TimeUnit.HOURS.toMillis(6));
                    generate(store, restart);
                } catch (Exception | OutOfMemoryError failure) {
                    store.state(id, "interrupted", message(failure), 0);
                }
            }
        } catch (Exception ignored) {
            // A competing job may have won the database claim. Never change its state.
            // VoiceStore.recover reconciles a lost database connection on next entry.
        } finally {
            summary = null;
            try {
                if (ownsLlm) stopLlm();
            } catch (RuntimeException ignored) {
                // Android can reject service starts during shutdown.
            } finally {
                if (wake != null && wake.isHeld()) wake.release();
                main.post(
                        () -> {
                            stopForeground(STOP_FOREGROUND_REMOVE);
                            stopSelf();
                            VoiceState.id = "";
                            VoiceState.busy = false;
                            VoiceState.changed();
                        });
            }
        }
    }

    private void generate(VoiceStore store, boolean restart) throws Exception {
        check();
        JSONObject job = store.get(id);
        if (job.getInt("asr_done") == 0) throw new IOException("Сначала завершите распознавание");
        try (Cursor turns = store.turns(id)) {
            if (!turns.moveToFirst())
                throw new IOException("В записи не найдена речь для конспекта");
        }
        ConfigStore settings = new ConfigStore(this);
        ServerConfig config = settings.load();
        if (config.modelName.isEmpty())
            throw new IOException("Для конспекта импортируйте GGUF на главном экране");
        int context = SummaryProfile.context(config.contextPerSlot);
        boolean video = !job.optString("video_url").isEmpty(),
                english = I18n.language().equals("en");
        String signature =
                LocalSummary.version(video)
                        + (video ? "|video|" : "|meeting|")
                        + config.modelName
                        + "|"
                        + context
                        + (english ? "|en" : "");
        store.prepareSummary(id, signature, restart);
        progress(store, "Освобождение памяти речевых моделей…");
        awaitRelease();
        progress(store, "Загрузка локальной LLM…");
        startLlm();
        summary =
                new LocalSummary(
                        new VoiceSummarySource(store, id),
                        config.port,
                        settings.apiKey(),
                        context,
                        video,
                        english);
        check();
        String result = summary.summarize(text -> progress(store, text));
        check();
        store.publishSummary(id, signature, result);
    }

    private void awaitRelease() throws Exception {
        long until = SystemClock.elapsedRealtime() + 30_000;
        while (speechAlive(this)) {
            check();
            if (SystemClock.elapsedRealtime() > until)
                throw new IOException(
                        "Речевой процесс ещё завершает работу. Повторите через несколько секунд");
            Thread.sleep(100);
        }
        check();
        if (RuntimeState.active || InferenceService.exists) stopLlm();
        until = SystemClock.elapsedRealtime() + 30_000;
        while (RuntimeState.active || InferenceService.exists) {
            check();
            if (SystemClock.elapsedRealtime() > until)
                throw new IOException("LLM ещё завершает предыдущий запрос");
            Thread.sleep(100);
        }
    }

    private void stopLlm() {
        startService(new Intent(this, InferenceService.class).setAction(InferenceService.STOP));
    }

    private void startLlm() throws Exception {
        startForegroundService(
                new Intent(this, InferenceService.class)
                        .setAction(InferenceService.START)
                        .putExtra("voice_summary", true));
        ownsLlm = true;
        long started = SystemClock.elapsedRealtime();
        while (!RuntimeState.ready) {
            check();
            long elapsed = SystemClock.elapsedRealtime() - started;
            if (!RuntimeState.active && elapsed > 1500) throw new IOException(RuntimeState.status);
            if (elapsed > TimeUnit.MINUTES.toMillis(10))
                throw new IOException("Не удалось дождаться LLM");
            Thread.sleep(200);
        }
    }

    private String message(Throwable failure) {
        if (cancelled) return "Конспект остановлен. Промежуточные заметки сохранены.";
        String reason =
                failure.getMessage() == null
                        ? failure.getClass().getSimpleName()
                        : failure.getMessage();
        if (summary != null && ownsLlm && !RuntimeState.active && !RuntimeState.ready)
            reason =
                    "Локальная LLM остановлена: "
                            + RuntimeState.status
                            + ". Завершённые части сохранены [SUMMARY_SERVER_LOST]";
        return "Конспект прерван: " + reason;
    }

    @Override
    public void onDestroy() {
        cancel();
        // Let an already submitted task reach its finally block even if it has not started.
        executor.shutdown();
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
