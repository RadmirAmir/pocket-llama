package dev.pocketllama;

import android.content.Context;
import android.os.PowerManager;
import android.os.SystemClock;

import dev.pocketllama.core.AndroidServerCommand;
import dev.pocketllama.core.GenerationProfile;
import dev.pocketllama.core.GgufMetadata;
import dev.pocketllama.core.GgufReader;
import dev.pocketllama.core.LoopbackHttp;
import dev.pocketllama.core.ServerCommand;
import dev.pocketllama.core.ServerConfig;
import dev.pocketllama.core.ServerRecovery;
import dev.pocketllama.core.ServerRecovery.Failure;
import dev.pocketllama.core.ServerRecovery.Mode;
import dev.pocketllama.core.ServerRecovery.Result;
import dev.pocketllama.core.ServerSignals;
import dev.pocketllama.core.ServerTiming;
import dev.pocketllama.core.SummaryProfile;
import dev.pocketllama.inference.NativeProcess;
import dev.pocketllama.security.Vault;
import dev.pocketllama.voice.ModelLease;

import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * One service start, including any bounded fallback attempts. Only the owner worker creates or
 * reaps a process and releases the cross-process model lease.
 */
final class LlamaServer {
    static final String STOPPED = "Сервер остановлен";
    private static final String PIPELINE =
            "Vulkan: драйвер не смог скомпилировать вычислительное ядро";
    private final Context context;
    private final Runnable notifyStatus;
    private final boolean summary;
    private final AtomicBoolean stopped = new AtomicBoolean();
    private volatile Process child;
    // Only accessed by the owner worker.
    private PowerManager.WakeLock wake;
    private long acquired = -1;

    LlamaServer(Context context, boolean summary, Runnable notifyStatus) {
        this.context = context.getApplicationContext();
        this.summary = summary;
        this.notifyStatus = notifyStatus;
    }

    void cancel() {
        if (stopped.compareAndSet(false, true)) NativeProcess.requestStop(child);
    }

    boolean stopping() {
        return stopped.get();
    }

    String run() throws Exception {
        if (stopping() || !Vault.ready(context)) return STOPPED;
        try (ModelLease lease = new ModelLease(context.getFilesDir())) {
            Session session = new Session();
            if (stopping()) return STOPPED;
            RuntimeState.chatProfile = GenerationProfile.from(session.metadata);
            if (session.config.stayAwake) {
                PowerManager power = context.getSystemService(PowerManager.class);
                wake = power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "PocketLlama:API");
                wake.setReferenceCounted(false);
                renewWake();
            }
            Result result =
                    ServerRecovery.run(
                            session.config.backend,
                            session.artAvailable(),
                            () -> stopping() || Thread.currentThread().isInterrupted(),
                            session::attempt);
            return stopping() ? STOPPED : result.status;
        } finally {
            if (wake != null && wake.isHeld()) wake.release();
        }
    }

    private void renewWake() {
        if (wake == null || stopping()) return;
        long now = SystemClock.elapsedRealtime();
        if (ServerTiming.renew(now, acquired) || !wake.isHeld()) {
            wake.acquire(ServerTiming.WAKE_TIMEOUT);
            acquired = now;
        }
    }

    private void status(String status, boolean ready) {
        if (stopping()) return;
        RuntimeState.status = status;
        RuntimeState.ready = ready;
        notifyStatus.run();
    }

    private final class Session {
        private final ConfigStore store = new ConfigStore(context);
        private final ServerConfig config = store.load();
        private final File appProcess = new File("/system/bin/app_process64");
        private final File jni =
                new File(context.getApplicationInfo().nativeLibraryDir, "libpocket_vulkan.so");
        private final File model, projector;
        private final GgufMetadata metadata;
        private final String fingerprint;

        Session() throws Exception {
            if (summary) SummaryProfile.apply(config);
            config.validate();
            PowerManager power = context.getSystemService(PowerManager.class);
            config.applyPowerBudget(
                    power.isPowerSaveMode(),
                    power.getCurrentThermalStatus() >= PowerManager.THERMAL_STATUS_MODERATE,
                    Runtime.getRuntime().availableProcessors());
            model = new File(store.modelsDir(), config.modelName);
            projector =
                    config.projectorName.isEmpty()
                            ? null
                            : new File(store.projectorsDir(), config.projectorName);
            if (!model.isFile()) throw new IllegalStateException("Модель не найдена");
            if (projector != null && !projector.isFile())
                throw new IllegalStateException(
                        "mmproj не найден. Импортируйте его или выберите Без изображений.");
            status("Проверяем GGUF…", false);
            metadata = GgufReader.read(model);
            fingerprint = store.modelFingerprint(model, LlamaServer.this::stopping);
        }

        boolean artAvailable() {
            return appProcess.isFile() && appProcess.canExecute() && jni.isFile();
        }

        Result attempt(Mode mode) throws Exception {
            selectBackend(mode);
            File executable =
                    new File(
                            context.getApplicationInfo().nativeLibraryDir,
                            "libllama_" + config.backend + ".so");
            if (!executable.isFile() || !executable.canExecute())
                throw new IllegalStateException("Backend не включён в APK: " + config.backend);
            ServerMonitor monitor =
                    new ServerMonitor(context, config, projector, metadata, fingerprint, mode);
            if (stopping()) return new Result(STOPPED, Failure.NONE, false);
            List<String> args =
                    ServerCommand.build(executable, model, store.keyFile(), config, summary);
            if (mode == Mode.VULKAN_ART) args = AndroidServerCommand.build(appProcess, jni, args);
            ProcessBuilder builder = NativeProcess.builder(context, args, config);
            builder.environment()
                    .put(
                            "GGML_OPENCL_KERNEL_CACHE_DIR",
                            new File(context.getCacheDir(), "opencl").getAbsolutePath());
            if (mode == Mode.VULKAN_ART)
                builder.environment().put("CLASSPATH", context.getApplicationInfo().sourceDir);
            return new Launch(mode, config, monitor).run(builder, store);
        }

        private void selectBackend(Mode mode) {
            // Fallback adjusts this session only, never the saved preference.
            if (mode == Mode.GENERIC_CPU) {
                config.cpuAcceleration = false;
                RuntimeState.log("CPU SIGILL · ARMv8-A");
            } else if (mode == Mode.CPU) {
                config.backend = "cpu";
                RuntimeState.log(
                        "Vulkan недоступен: резервный запуск CPU. Настройка вычислений сохранена.");
            } else if (mode == Mode.VULKAN_ART) {
                RuntimeState.log(
                        "Ошибка компиляции Vulkan: повторный запуск через Android ART/JNI.");
            }
            RuntimeState.cpuProfile = "";
            RuntimeState.effectiveBackend = config.backend;
            status(
                    mode == Mode.CPU
                            ? "Vulkan недоступен · загрузка CPU…"
                            : mode == Mode.VULKAN_ART
                                    ? "Повторный запуск Vulkan через Android…"
                                    : "Загрузка GGUF…",
                    false);
        }
    }

    /**
     * All child-specific state dies with this attempt. No late log from an earlier backend can
     * change readiness or the next attempt's CPU profile.
     */
    private final class Launch {
        private final ServerMonitor monitor;
        private final ServerSignals signals;
        private final ServerConfig config;
        private final Mode mode;
        private boolean ready, resourceStop;

        Launch(Mode mode, ServerConfig config, ServerMonitor monitor) {
            this.mode = mode;
            this.config = config;
            this.monitor = monitor;
            signals = new ServerSignals("vulkan".equals(config.backend));
        }

        Result run(ProcessBuilder builder, ConfigStore store) throws InterruptedException {
            Process process = null;
            Thread logReader = null;
            String result = STOPPED;
            String secret = store.apiKey();
            try {
                if (stopping()) return new Result(STOPPED, Failure.NONE, false);
                process = builder.start();
                child = process;
                if (stopping()) return new Result(STOPPED, Failure.NONE, false);
                logReader = drain(process);
                store.writeKeyTo(process);
                RuntimeState.endpoint = "http://127.0.0.1:" + config.port + "/v1";
                result = watch(process, secret);
            } catch (IOException error) {
                result = "Не удалось запустить сервер: " + error.getMessage();
            } finally {
                if (RuntimeState.ready) {
                    RuntimeState.ready = false;
                    RuntimeState.changed();
                }
                NativeProcess.terminate(process, 5);
                child = null;
                if (logReader != null) {
                    logReader.join(5000);
                    if (logReader.isAlive()) logReader.interrupt();
                }
            }
            if (stopping()) return new Result(STOPPED, Failure.NONE, ready);
            Failure failure = classify(process);
            if (failure == Failure.PIPELINE) result = PIPELINE;
            RuntimeState.log(result);
            return new Result(result, failure, ready);
        }

        private Failure classify(Process process) {
            if (resourceStop) return Failure.RESOURCE;
            if (!ready
                    && "cpu".equals(config.backend)
                    && signals.fastCpu()
                    && process != null
                    && !process.isAlive()
                    && process.exitValue() == 132) return Failure.FAST_CPU_SIGILL;
            return signals.pipelineFailed() ? Failure.PIPELINE : Failure.STARTUP;
        }

        private Thread drain(Process process) {
            Thread reader =
                    new Thread(
                            () -> {
                                try (InputStreamReader source =
                                        new InputStreamReader(
                                                process.getInputStream(), StandardCharsets.UTF_8)) {
                                    signals.drain(source);
                                } catch (IOException ignored) {
                                    // Parent termination closes the child's streams.
                                }
                            },
                            "llama-signals");
            reader.setDaemon(true);
            reader.start();
            return reader;
        }

        private String watch(Process process, String secret) throws InterruptedException {
            ServerTiming timing = new ServerTiming(SystemClock.elapsedRealtime());
            while (!stopping() && process.isAlive()) {
                long now = SystemClock.elapsedRealtime();
                RuntimeState.cpuProfile = signals.cpuProfile();
                if (timing.sample(now)) {
                    String failure = monitor.check(signals.pid());
                    if (failure != null) {
                        resourceStop = true;
                        return failure;
                    }
                    renewWake();
                }
                if (signals.pipelineFailed()) return PIPELINE;
                if (!ready && timing.timedOut(now))
                    return "Загрузка не завершилась за 10 минут. Проверьте логи";
                // Require the wrapper's PID and the authenticated API response.
                if (!ready
                        && signals.pid() > 0
                        && health(config.port, secret)
                        && process.isAlive()
                        && !signals.pipelineFailed()
                        && !stopping()) {
                    ready = true;
                    RuntimeState.cpuProfile = signals.cpuProfile();
                    String label =
                            "API работает · "
                                    + config.backend.toUpperCase(Locale.ROOT)
                                    + (config.backend.equals("cpu")
                                            ? " · " + RuntimeState.cpuProfile
                                            : "")
                                    + (mode == Mode.CPU ? " · Vulkan недоступен" : "");
                    RuntimeState.log(label);
                    status(label, true);
                }
                if (!stopping() && !signals.pipelineFailed()) {
                    process.waitFor(
                            timing.waitMillis(SystemClock.elapsedRealtime(), ready),
                            TimeUnit.MILLISECONDS);
                }
            }
            if (stopping()) return STOPPED;
            return "Сервер завершился: код " + process.exitValue() + ". Проверьте логи";
        }
    }

    private static boolean health(int port, String apiKey) {
        HttpURLConnection connection = null;
        try {
            connection = LoopbackHttp.open(port, "/v1/models", apiKey, 750, 750);
            return connection.getResponseCode() == 200;
        } catch (IOException ignored) {
            return false;
        } finally {
            if (connection != null) connection.disconnect();
        }
    }
}
