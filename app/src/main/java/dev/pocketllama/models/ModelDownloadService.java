package dev.pocketllama.models;

import android.app.*;
import android.content.*;
import android.os.*;

import dev.pocketllama.DistributionConfig;
import dev.pocketllama.I18n;
import dev.pocketllama.MemorySnapshot;
import dev.pocketllama.core.GgufReader;
import dev.pocketllama.security.GateSession;
import dev.pocketllama.voice.VoiceActivity;

import org.json.*;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;

/** One foreground service, two independent transfers and a FIFO of user requests. */
public final class ModelDownloadService extends Service {
    public static final String START = "model.download", PAUSE = "model.pause";
    private static final int NOTICE = 480;
    private static final long LIMIT = TimeUnit.HOURS.toMillis(2);
    private static final int PARALLEL = 2;

    // Keep ownership through service recreation until the old readers really close their files.
    // The control thread alone admits requests, dispatches workers and writes the journal.
    private static final ExecutorService control = pool(1), workers = pool(PARALLEL);
    private static final Transfers transfers = new Transfers();
    private static ModelDownloadService owner;
    private final Handler main = new Handler(Looper.getMainLooper());
    private volatile boolean closed;
    private boolean foreground;
    private int lastStart;
    private long nextSave;

    private static ExecutorService pool(int count) {
        ThreadPoolExecutor pool = new ThreadPoolExecutor(
                count, count, 30, TimeUnit.SECONDS, new LinkedBlockingQueue<>());
        pool.allowCoreThreadTimeOut(true);
        return pool;
    }

    static final class Job {
        final String id;
        final ModelCatalog.Entry entry;
        final TinyAsrPack speech;
        final File speechDir;
        final File part;
        final VerifiedDownload transfer = new VerifiedDownload();
        volatile boolean paused;
        String state = "queued", stage = "В очереди", error = "";
        long done, total, deadline;

        Job(String id, ModelCatalog.Entry entry, File part) {
            this.id = id;
            this.entry = entry;
            speech = null;
            speechDir = null;
            this.part = part;
            if (entry != null) {
                total = entry.bytes;
                done = offset();
            }
        }

        Job(TinyAsrPack pack, File directory) {
            id = pack.id;
            entry = null;
            speech = pack;
            speechDir = directory;
            part = pack.partial(directory);
            total = pack.bytes;
            done = offset();
        }

        long reserve() {
            return total - offset() + (speech == null ? 0 : speech.plainBytes);
        }

        long offset() {
            if (speech != null) return speech.offset(speechDir);
            long length = part == null ? 0 : part.length();
            return length <= total ? length : 0;
        }

        boolean active() {
            return state.equals("queued") || state.equals("downloading") || state.equals("verifying");
        }

        void check() throws Exception {
            if (paused) throw new InterruptedException();
            if (SystemClock.elapsedRealtime() >= deadline) {
                paused = true;
                throw new InterruptedException();
            }
        }

        void stopped(Exception failure) {
            done = offset();
            if (paused || failure instanceof InterruptedException) {
                state = "paused";
                stage = "Можно продолжить загрузку";
                error = "";
            } else {
                state = "error";
                stage = "Загрузка остановлена";
                error = failure.getMessage();
                // Provider failures may contain signed redirect URLs.
                if (error == null || error.contains("://") || error.length() > 512)
                    error = "Проверьте сеть и повторите загрузку";
            }
        }

        JSONObject json() throws JSONException {
            return new JSONObject()
                    .put("active", active())
                    .put("id", id)
                    .put("state", state)
                    .put("stage", stage)
                    .put("done", done)
                    .put("total", total)
                    .put("error", error);
        }
    }

    /** No Android callbacks or network I/O under this lock. Settings reads a coherent copy. */
    static final class Transfers {
        private final LinkedHashMap<String, Job> jobs = new LinkedHashMap<>();
        private File journal;

        synchronized void load(File file) {
            if (journal != null) return;
            journal = file;
            if (!file.isFile()) return;
            boolean legacy;
            try (InputStream in = new FileInputStream(file)) {
                JSONObject data = new JSONObject(
                        new String(ModelCatalog.read(in, 512 * 1024), StandardCharsets.UTF_8));
                JSONArray rows = data.optJSONArray("downloads");
                legacy = rows == null;
                if (legacy) rows = new JSONArray().put(data);
                for (int i = 0; i < Math.min(rows.length(), 100); i++) {
                    JSONObject row = rows.optJSONObject(i);
                    if (row == null) continue;
                    String id = row.optString("id");
                    if (!id.matches("[a-z0-9_-]{1,64}")) continue;
                    // Display-only history. Neither the journal nor the old job.json authorizes
                    // a transfer. Resuming always resolves the id in the current signed catalog.
                    Job job = new Job(id, null, null);
                    job.total = Math.max(0, row.optLong("total"));
                    job.done = Math.max(0, Math.min(job.total, row.optLong("done")));
                    String state = row.optString("state");
                    if ("done".equals(state) || "error".equals(state)) {
                        job.state = state;
                        job.stage = row.optString("stage");
                        job.error = row.optString("error");
                    } else {
                        job.state = "paused";
                        job.stage = "Можно продолжить загрузку";
                    }
                    jobs.put(id, job);
                }
            } catch (IOException | JSONException ignored) {
                // A missing or damaged label cannot damage an intact .part checkpoint.
                return;
            }
            if (legacy) save();
        }

        synchronized JSONArray rows() throws JSONException {
            JSONArray rows = new JSONArray();
            for (Job job : jobs.values()) rows.put(job.json());
            return rows;
        }

        void save() {
            try {
                JSONObject state = new JSONObject().put("version", 2).put("downloads", rows());
                CatalogRepository.write(journal, state.toString().getBytes(StandardCharsets.UTF_8));
            } catch (Exception ignored) {
                // Checkpoints are independent from the progress labels.
            }
        }

        synchronized boolean active(String id) {
            Job job = jobs.get(id);
            return job != null && job.active();
        }

        synchronized void add(Job job, long free) {
            if (active(job.id)) return;
            jobs.remove(job.id);
            if (job.entry != null || job.speech != null) {
                long remaining = free - VerifiedDownload.RESERVE;
                for (Job existing : jobs.values()) {
                    if (!existing.active()) continue;
                    if (existing.entry != null && job.entry != null
                            && (existing.entry.sha256.equals(job.entry.sha256)
                                    || existing.entry.filename.equals(job.entry.filename))) {
                        job.stopped(new IOException("Сначала приостановите текущую загрузку"));
                        break;
                    }
                    remaining -= existing.reserve();
                }
                if (job.active() && job.reserve() > remaining)
                    job.stopped(new IOException("Недостаточно места для модели и рабочего запаса"));
            }
            jobs.put(job.id, job);
            if (jobs.size() > 100) {
                for (Iterator<Job> it = jobs.values().iterator(); it.hasNext();) {
                    if (!it.next().active()) {
                        it.remove();
                        break;
                    }
                }
            }
        }

        synchronized Job claim(long now) {
            int running = 0;
            Job first = null;
            for (Job job : jobs.values()) {
                if (!job.active()) continue;
                if (!job.state.equals("queued")) running++;
                else if (first == null) first = job;
            }
            if (first == null || running >= PARALLEL) return null;
            first.state = "downloading";
            first.stage = "Подготавливаем загрузку";
            first.deadline = now + LIMIT;
            return first;
        }

        synchronized void pause(String id) {
            for (Job job : jobs.values()) {
                if (!job.active() || id != null && !id.isEmpty() && !job.id.equals(id)) continue;
                job.paused = true;
                // A running worker retains its slot and file ownership until it unwinds.
                if (job.state.equals("queued")) job.stopped(new InterruptedException());
                else job.transfer.cancel();
            }
        }

        synchronized boolean progress(Job job, long done, String stage) {
            if (job.paused || jobs.get(job.id) != job || !job.active()) return false;
            String state = "Проверяем файл".equals(stage) ? "verifying" : "downloading";
            boolean changed = !state.equals(job.state);
            job.state = state;
            job.stage = stage;
            job.done = done;
            return changed;
        }

        synchronized void finish(Job job, Exception failure) {
            if (jobs.get(job.id) != job) return;
            if (failure == null) {
                job.state = "done";
                job.stage = "Модель готова. Выберите её в настройках";
                job.done = job.total;
            } else job.stopped(failure);
        }

        synchronized Totals totals() {
            Totals totals = new Totals();
            for (Job job : jobs.values()) {
                if (!job.active()) continue;
                totals.count++;
                totals.done += job.done;
                totals.total += job.total;
                if (job.state.equals("queued")) totals.waiting++;
                else if (totals.stage == null) totals.stage = job.stage;
            }
            return totals;
        }
    }

    static final class Totals {
        int count, waiting;
        long done, total;
        String stage;
    }

    private static File stateFile(Context c) {
        return new File(c.getFilesDir(), "model-downloads/job.json");
    }

    static JSONArray snapshots(Context c) throws JSONException {
        transfers.load(stateFile(c));
        return transfers.rows();
    }

    static void removeSpeech(Context c, TinyAsrPack pack) throws Exception {
        transfers.load(stateFile(c));
        synchronized (transfers) {
            if (transfers.active(pack.id))
                throw new IOException("Сначала приостановите текущую загрузку");
            pack.remove(TinyAsrModels.root(c));
            transfers.jobs.remove(pack.id);
        }
        control.execute(transfers::save);
    }

    static JSONObject primary(JSONArray rows) throws JSONException {
        JSONObject last = new JSONObject().put("active", false).put("state", "idle");
        for (int i = 0; i < rows.length(); i++) {
            last = rows.getJSONObject(i);
            if (last.optBoolean("active")) break;
        }
        return last;
    }

    public static JSONObject snapshot(Context c) throws Exception {
        return primary(snapshots(c));
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String id = intent == null ? null : intent.getStringExtra("id");
        boolean pause = intent == null || PAUSE.equals(intent.getAction());
        boolean start = !pause && START.equals(intent.getAction()) && id != null
                && id.matches("[a-z0-9_-]{1,64}") && GateSession.isOpen();
        if (!foreground) {
            if (!start || closed) {
                stopSelfResult(startId);
                return START_NOT_STICKY;
            }
            try {
                getSystemService(NotificationManager.class).createNotificationChannel(
                        new NotificationChannel("models", I18n.t("Загрузка моделей"),
                                NotificationManager.IMPORTANCE_LOW));
                startForeground(NOTICE, notification(new Totals()));
                foreground = true;
            } catch (RuntimeException denied) {
                stopSelfResult(startId);
                return START_NOT_STICKY;
            }
        }
        control.execute(() -> {
            if (closed) return;
            owner = this;
            lastStart = startId;
            transfers.load(stateFile(this));
            if (pause) transfers.pause(id);
            else if (start && !transfers.active(id)) enqueue(id);
            update(true);
        });
        return START_NOT_STICKY;
    }

    private void enqueue(String id) {
        try {
            CatalogRepository repo = new CatalogRepository(this);
            TinyAsrPack pack = TinyAsrPack.byId(id);
            if (pack != null) {
                if (!TinyAsrModels.available(this)) throw new IOException("Модель недоступна");
                File directory = TinyAsrModels.root(this);
                if (!pack.installed(directory))
                    transfers.add(new Job(pack, directory), directory.getUsableSpace());
                return;
            }
            ModelCatalog.Entry entry = repo.load().find(id);
            if (entry.minAppCode > DistributionConfig.code(this))
                throw new IOException("Обновите Pocket для этой модели");
            if (!CatalogRepository.capacity(MemorySnapshot.capture(this)).compatible(entry))
                throw new IOException("Для этой модели недостаточно оперативной памяти");
            if (repo.installed(entry)) return;
            File part = repo.partial(entry);
            transfers.add(new Job(id, entry, part), part.getParentFile().getUsableSpace());
        } catch (Exception error) {
            Job failed = new Job(id, null, null);
            failed.stopped(error);
            transfers.add(failed, 0);
        }
    }

    private static void update(boolean transition) {
        ModelDownloadService service = owner;
        if (service == null || service.closed) {
            if (transition) transfers.save();
            return;
        }
        long now = SystemClock.elapsedRealtime();
        Job next;
        while ((next = transfers.claim(now)) != null) {
            Job run = next;
            workers.execute(() -> service.download(run));
        }
        if (transition || now >= service.nextSave) {
            service.nextSave = now + 5000;
            transfers.save();
        }
        Totals totals = transfers.totals();
        int startId = service.lastStart;
        service.main.post(() -> {
            if (service.closed) return;
            if (totals.count > 0) {
                service.getSystemService(NotificationManager.class)
                        .notify(NOTICE, service.notification(totals));
            } else if (service.stopSelfResult(startId)) {
                service.stopForeground(STOP_FOREGROUND_REMOVE);
                service.foreground = false;
            }
        });
    }

    private void download(Job run) {
        PowerManager.WakeLock wake = null;
        Exception failure = null;
        try {
            run.check();
            CatalogRepository repo = new CatalogRepository(this);
            ModelCatalog.Entry entry = run.entry;
            wake = getSystemService(PowerManager.class)
                    .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Pocket:ModelDownload");
            wake.acquire(LIMIT);
            if (run.speech != null) {
                run.speech.install(run.speechDir, run.transfer,
                        (n, t, s) -> control.execute(() -> update(transfers.progress(run, n, s))),
                        run::check);
                return;
            }
            run.transfer.transfer(
                    entry.url, entry.bytes, entry.sha256, run.part, repo.target(entry),
                    (n, t, s) -> control.execute(() -> update(transfers.progress(run, n, s))),
                    run::check,
                    candidate -> {
                        if (!GgufReader.read(candidate).architecture().equals(entry.architecture))
                            throw new IOException("Неподдерживаемая архитектура модели");
                    });
            repo.markInstalled(entry);
        } catch (Exception e) {
            failure = e;
        } finally {
            Exception result = failure;
            try {
                if (wake != null && wake.isHeld()) wake.release();
            } finally {
                control.execute(() -> {
                    transfers.finish(run, result);
                    update(true);
                });
            }
        }
    }

    private Notification notification(Totals totals) {
        Intent open = new Intent(this, VoiceActivity.class).putExtra("screen", "settings");
        PendingIntent content = PendingIntent.getActivity(
                this, NOTICE, open, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        PendingIntent pause = PendingIntent.getService(
                this, NOTICE + 1, new Intent(this, ModelDownloadService.class).setAction(PAUSE),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        long done = totals.done, total = totals.total;
        String stage = totals.stage == null ? "Подготавливаем загрузку" : totals.stage;
        String units = I18n.language().equals("en") ? " MB" : " МБ";
        String title = I18n.t("Загрузка моделей") + (totals.count > 1
                ? " · " + (totals.count - totals.waiting) + " / " + totals.count : "");
        return new Notification.Builder(this, "models")
                .setSmallIcon(android.R.drawable.stat_sys_download)
                .setContentTitle(title)
                .setContentText(I18n.status(stage) + (total > 0
                        ? " · " + done / 1048576 + " / " + total / 1048576 + units : ""))
                .setContentIntent(content)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setProgress(100, total > 0 ? (int) Math.min(100, done * 100 / total) : 0,
                        total <= 0 || done == total)
                .addAction(new Notification.Action.Builder(null, I18n.t("Приостановить всё"), pause).build())
                .build();
    }

    private void closeTransfers() {
        if (closed) return;
        closed = true;
        control.execute(() -> {
            if (owner != this) return;
            owner = null;
            transfers.pause(null);
            transfers.save();
        });
    }

    @Override
    public void onDestroy() {
        closeTransfers();
        super.onDestroy();
    }

    @Override
    public void onTimeout(int startId, int fgsType) {
        closeTransfers();
        stopForeground(STOP_FOREGROUND_REMOVE);
        stopSelf();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
