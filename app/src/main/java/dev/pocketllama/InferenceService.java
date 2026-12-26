package dev.pocketllama;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.SystemClock;

import dev.pocketllama.photo.PhotoStore;
import dev.pocketllama.security.Vault;
import dev.pocketllama.voice.VoiceStore;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Android lifecycle and foreground notification only. Database access, model verification and all
 * process I/O belong to the server worker.
 */
public final class InferenceService extends Service {
    public static volatile boolean exists;
    public static final String START = "dev.pocketllama.START", STOP = "dev.pocketllama.STOP";
    private static final String CHANNEL = "inference";
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final Handler main = new Handler(Looper.getMainLooper());
    private static final ChatIdlePolicy CHAT_IDLE = new ChatIdlePolicy();
    private final Runnable idleCheck = this::checkIdle;
    private LlamaServer server;
    private boolean foreground;
    private String stopStatus;

    static void beginTurn() {
        CHAT_IDLE.begin();
    }

    static void endTurn() {
        CHAT_IDLE.end(SystemClock.elapsedRealtime());
    }

    private void clearIdle() {
        main.removeCallbacks(idleCheck);
        CHAT_IDLE.stopped();
    }

    private void checkIdle() {
        main.removeCallbacks(idleCheck);
        if (server == null || server.stopping()) return;
        long delay =
                CHAT_IDLE.check(
                        RuntimeState.ready,
                        SystemClock.elapsedRealtime(),
                        () -> requestStop(I18n.t("Модель остановлена после 3 минут бездействия.")));
        if (delay > 0) main.postDelayed(idleCheck, delay);
    }

    private void requestStop(String status) {
        stopStatus = status;
        RuntimeState.ready = false;
        clearIdle();
        server.cancel();
        RuntimeState.status = "Остановка сервера…";
        publish();
    }

    @Override
    public void onCreate() {
        super.onCreate();
        exists = true;
        getSystemService(NotificationManager.class)
                .createNotificationChannel(
                        new NotificationChannel(
                                CHANNEL,
                                I18n.t("Локальный LLM API"),
                                NotificationManager.IMPORTANCE_LOW));
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent == null || STOP.equals(intent.getAction())) {
            if (server == null) finish(LlamaServer.STOPPED);
            else requestStop(LlamaServer.STOPPED);
            return START_NOT_STICKY;
        }
        if (server != null) return START_NOT_STICKY;
        RuntimeState.clearLogs();
        RuntimeState.memory = "";
        RuntimeState.endpoint = "";
        RuntimeState.cpuProfile = "";
        RuntimeState.effectiveBackend = "";
        RuntimeState.status = "Подготовка…";
        RuntimeState.active = true;
        RuntimeState.ready = false;
        Notification initial = notification("Подготовка модели…");
        if (Build.VERSION.SDK_INT >= 34)
            startForeground(1, initial, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
        else startForeground(1, initial);
        foreground = true;
        RuntimeState.changed();
        boolean summary = intent.getBooleanExtra("voice_summary", false);
        stopStatus = LlamaServer.STOPPED;
        CHAT_IDLE.launch(DistributionConfig.isPlay(this), summary);
        LlamaServer launch = new LlamaServer(this, summary, this::notifyFromWorker);
        server = launch;
        worker.execute(() -> run(launch, summary));
        // Never automatically reload a large model on system restart.
        return START_NOT_STICKY;
    }

    private boolean busy(boolean summary) {
        if (PhotoStore.busy(this)) return true;
        if (summary) return false;
        try (VoiceStore voices = new VoiceStore(this)) {
            return voices.anyBusy();
        }
    }

    private void run(LlamaServer launch, boolean summary) {
        String result = LlamaServer.STOPPED;
        try {
            if (launch.stopping() || !Vault.ready(this)) return;
            result =
                    busy(summary)
                            ? "Сначала завершите запись, распознавание или конспект"
                            : launch.run();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (Exception e) {
            if (!launch.stopping()) {
                result = "Ошибка: " + e.getMessage();
                RuntimeState.log(result);
            }
        } finally {
            String complete = result;
            main.post(
                    () -> {
                        if (server == launch) finish(launch.stopping() ? stopStatus : complete);
                    });
        }
    }

    private void notifyFromWorker() {
        main.post(
                () -> {
                    if (server == null || server.stopping()) return;
                    checkIdle();
                    publish();
                });
    }

    private void publish() {
        RuntimeState.changed();
        if (foreground)
            getSystemService(NotificationManager.class)
                    .notify(1, notification(RuntimeState.status));
    }

    private Notification notification(String text) {
        PendingIntent open =
                PendingIntent.getActivity(
                        this,
                        0,
                        new Intent(this, MainActivity.class),
                        PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        PendingIntent stop =
                PendingIntent.getService(
                        this,
                        1,
                        new Intent(this, InferenceService.class).setAction(STOP),
                        PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        return new Notification.Builder(this, CHANNEL)
                .setSmallIcon(R.drawable.ic_llama)
                .setContentTitle(I18n.t("Pocket Llama · локальный API"))
                .setContentText(I18n.status(text))
                .setContentIntent(open)
                .setVisibility(Notification.VISIBILITY_SECRET)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .addAction(
                        new Notification.Action.Builder(null, I18n.t("Остановить"), stop).build())
                .build();
    }

    private void finish(String status) {
        clearIdle();
        server = null;
        RuntimeState.ready = false;
        RuntimeState.status = status;
        RuntimeState.active = false;
        RuntimeState.changed();
        if (foreground) {
            stopForeground(STOP_FOREGROUND_REMOVE);
            foreground = false;
        }
        stopSelf();
    }

    @Override
    public void onDestroy() {
        clearIdle();
        if (server != null) {
            server.cancel();
            server = null;
            RuntimeState.status = LlamaServer.STOPPED;
        }
        worker.shutdownNow();
        RuntimeState.ready = false;
        RuntimeState.active = false;
        RuntimeState.changed();
        exists = false;
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
