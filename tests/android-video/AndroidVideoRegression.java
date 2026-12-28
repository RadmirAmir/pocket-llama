import android.content.*;
import android.content.pm.ApplicationInfo;
import android.content.res.AssetManager;
import android.database.Cursor;

import dev.pocketllama.security.*;
import dev.pocketllama.video.*;
import dev.pocketllama.voice.*;

import org.json.*;

import java.io.*;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;

/**
 * Production runtime, downloader, decoder, encrypted PCM, and VoiceStore on Android ART. Synthetic
 * fixtures only; no real app data or private device keys are accessed.
 */
public final class AndroidVideoRegression {
    private static int checks;

    private static void check(boolean value, String label) {
        if (!value) throw new AssertionError(label);
        checks++;
        System.out.println("OK " + label);
    }

    private static String text(Process p) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] b = new byte[8192];
        int n;
        while ((n = p.getInputStream().read(b)) != -1) out.write(b, 0, n);
        int code = p.waitFor();
        if (code != 0)
            throw new IOException(
                    "process " + code + ": " + new String(read(p.getErrorStream()), "UTF-8"));
        return out.toString("UTF-8").trim();
    }

    private static byte[] read(InputStream in) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] b = new byte[8192];
        int n;
        while ((n = in.read(b)) != -1) out.write(b, 0, n);
        return out.toByteArray();
    }

    private static Context context(File data, File nativeDir, AssetManager assets) {
        data.mkdirs();
        return new ContextWrapper(null) {
            @Override
            public Context getApplicationContext() {
                return this;
            }

            @Override
            public File getNoBackupFilesDir() {
                return data;
            }

            @Override
            public File getFilesDir() {
                return new File(data, "files");
            }

            @Override
            public File getDatabasePath(String name) {
                File file = new File(name);
                return file.isAbsolute() ? file : new File(data, name);
            }

            @Override
            public AssetManager getAssets() {
                return assets;
            }

            @Override
            public ApplicationInfo getApplicationInfo() {
                ApplicationInfo info = new ApplicationInfo();
                info.nativeLibraryDir = nativeDir.getAbsolutePath();
                return info;
            }
        };
    }

    public static void main(String[] args) throws Exception {
        System.setOut(new PrintStream(new FileOutputStream(FileDescriptor.out), true, "UTF-8"));
        try {
            run(args);
        } catch (Throwable e) {
            e.printStackTrace(System.out);
            System.exit(1);
        }
    }

    private static void run(String[] args) throws Exception {
        File root = new File(args[0]), nativeDir = new File(root, "native");
        System.load(new File(nativeDir, "libsqlcipher.so").getAbsolutePath());
        net.zetetic.database.Logger.setTarget(new net.zetetic.database.NoopTarget());
        AssetManager assets = AssetManager.class.getDeclaredConstructor().newInstance();
        AssetManager.class
                .getMethod("addAssetPath", String.class)
                .invoke(assets, new File(root, "assets.apk").getAbsolutePath());
        Context c = context(new File(root, "fresh"), nativeDir, assets);
        VideoRuntime runtime = VideoRuntime.prepare(c);
        check(
                text(runtime.start(Arrays.asList("--version"))).equals("2026.08.19"),
                "bundled CPython executes pinned yt-dlp");
        check(
                text(new ProcessBuilder(
                                        new File(nativeDir, "libqjs.so").getAbsolutePath(),
                                        "-e",
                                        "console.log(6*7)")
                                .start())
                        .equals("42"),
                "bundled QuickJS executes");
        check(
                text(VideoRuntime.prepare(c).start(Arrays.asList("--version")))
                        .equals("2026.08.19"),
                "runtime reuse after reopen");
        File runtimeRoot = new File(c.getNoBackupFilesDir(), "video-runtime-v1");
        String program =
                "import runpy,sys,types\n"
                        + "tool=sys.argv[1];sys.path.insert(0,tool)\n"
                        + "path='"
                        + new File(runtimeRoot, "launcher.py").getAbsolutePath()
                        + "'\n"
                        + "source=open(path).read()\n"
                        + "if 'def public_resolver(' in source:\n"
                        + "    scope=runpy.run_path(path)\n"
                        + "    memory_solver=scope['memory_solver']\n"
                        + "    assert not scope['public_address']('127.0.0.1')\n"
                        + "    assert scope['public_address']('64:ff9b::808:808')\n"
                        + "else:\n"
                        // APKs through 0.16 executed yt-dlp on import.
                        + "    exec(source.split('QuickJSJCP._run_js_runtime =')[0])\n"
                        + "print(memory_solver(types.SimpleNamespace(runtime_info=types.SimpleNamespace(path='"
                        + new File(nativeDir, "libqjs.so").getAbsolutePath()
                        + "')),'console.log(6*7)'))";
        ProcessBuilder memory =
                new ProcessBuilder(
                        new File(nativeDir, "libpython.so").getAbsolutePath(),
                        "-B",
                        "-c",
                        program,
                        new File(runtimeRoot, "yt-dlp").getAbsolutePath());
        memory.environment()
                .put("PYTHONHOME", new File(runtimeRoot, "python/usr").getAbsolutePath());
        memory.environment()
                .put("LD_LIBRARY_PATH", new File(runtimeRoot, "python/usr/lib").getAbsolutePath());
        check(
                text(memory.start()).equals("42"),
                "production QuickJS adapter executes from anonymous memfd");
        String url = "http://media.fixture.test/fixture.m4a";
        VideoDownloader download = new VideoDownloader(runtime);
        JSONObject info = download.inspect(url, (done, total) -> {});
        check(
                info.optString("_type", "video").equals("video"),
                "real yt-dlp extracts public media metadata through fixture proxy");
        check(
                !info.optString("title").isEmpty()
                        && !info.has("formats")
                        && !info.has("url")
                        && !info.has("thumbnails")
                        && !info.has("http_headers"),
                "projection omits formats and private transport fields");
        File media = new File(Vault.root(c), "ba585069-fde2-4e86-ac81-4c8dddb8da6a.media");
        download.download(url, media, Vault.key(c), 0, (done, total) -> {});
        check(media.isFile(), "real native downloader streams to encrypted file");
        try (ChunkedFile encrypted = new ChunkedFile(media, false, Vault.key(c))) {
            byte[] bytes = new byte[(int) encrypted.length()];
            encrypted.read(0, bytes, 0, bytes.length);
            StringBuilder sha = new StringBuilder();
            for (byte b : MessageDigest.getInstance("SHA-256").digest(bytes))
                sha.append(String.format(Locale.ROOT, "%02x", b & 255));
            check(
                    sha.toString().equals(args[1]),
                    "decrypted download is byte-identical to fixture");
            encrypted.verifyAll();
            checks++;
        }
        File audio = Vault.audio(c, "ba585069-fde2-4e86-ac81-4c8dddb8da6a");
        long samples;
        try (EncryptedMediaSource source = new EncryptedMediaSource(media, Vault.key(c))) {
            samples = AudioImporter.decode(c, source, audio, n -> {});
        }
        check(
                samples >= 47000 && samples < 51000,
                "Android MediaExtractor/MediaCodec decode encrypted M4A at 16 kHz");
        try (PcmFile pcm = new PcmFile(audio, false, Vault.key(c))) {
            float[] sound = pcm.read(16000, 16000);
            double energy = 0;
            for (float f : sound) energy += f * f;
            check(energy > 1, "decoded signal contains fixture tone");
            check(pcm.samples() == samples, "encrypted PCM reopens after decode");
        }
        byte[] saved = Files.readAllBytes(audio.toPath());
        boolean interrupted = false;
        try (EncryptedMediaSource source = new EncryptedMediaSource(media, Vault.key(c))) {
            AudioImporter.decode(
                    c,
                    source,
                    audio,
                    n -> {
                        if (n >= 2048) throw new InterruptedException();
                    });
        } catch (InterruptedException expected) {
            interrupted = true;
        }
        check(
                interrupted
                        && !new File(audio.getParent(), audio.getName() + ".part").exists()
                        && Arrays.equals(saved, Files.readAllBytes(audio.toPath())),
                "cancelled decode keeps previous encrypted recording byte-for-byte");
        for (int old : new int[] {1, 2, 4}) {
            Context legacy = context(new File(root, "upgrade" + old), nativeDir, assets);
            String id;
            String partial = UUID.randomUUID().toString(), pending = UUID.randomUUID().toString();
            try (net.zetetic.database.sqlcipher.SQLiteOpenHelper h =
                    old == 1
                            ? new LegacyVoiceStore1(legacy)
                            : old == 2
                                    ? new LegacyVoiceStore2(legacy)
                                    : new LegacyVoiceStore4(legacy)) {
                net.zetetic.database.sqlcipher.SQLiteDatabase db = h.getWritableDatabase();
                id = UUID.randomUUID().toString();
                db.execSQL(
                        "INSERT INTO meetings(id,title,summary,created,samples,state)"
                                + " VALUES(?,?,?,?,?,?)",
                        new Object[] {
                            id, "Старая запись · тест", "Сохранённый конспект", 1, 32000, "done"
                        });
                db.execSQL(
                        "INSERT INTO turns(mid,idx,start,end,speaker,text) VALUES(?,?,?,?,?,?)",
                        new Object[] {id, 1, 0, 1000, 1, "Не потерять эту реплику"});
                for (String key : new String[] {partial, pending})
                    db.execSQL(
                            "INSERT INTO meetings(id,title,created,samples,state)"
                                    + " VALUES(?,?,?,?,?)",
                            new Object[] {key, "Пауза", 2, 16000, "interrupted"});
                db.execSQL("INSERT INTO parts(mid,idx) VALUES(?,0)", new Object[] {partial});
            }
            try (VoiceStore store = new VoiceStore(legacy)) {
                check(
                        MeetingRows.read(store, pending)
                                .getString("asr_engine")
                                .equals(VoiceStore.CURRENT_ASR),
                        "pending job uses v4");
                check(
                        MeetingRows.read(store, id).getString("asr_engine").equals("legacy"),
                        "old transcript keeps engine marker");
                check(
                        MeetingRows.read(store, partial).getString("asr_engine").equals("legacy")
                                && store.partDone(partial, 0),
                        "empty checkpoint remains legacy");
                boolean legacyBlocked = false;
                try {
                    store.prepareRecognition(partial, true, 0, null, false, "en");
                } catch (IOException expected) {
                    legacyBlocked = true;
                }
                check(
                        legacyBlocked && store.partDone(partial, 0),
                        "cross-engine checkpoint needs an explicit restart");
                store.prepareRecognition(partial, true, 0, null, true, "en");
                check(
                        MeetingRows.read(store, partial)
                                        .getString("asr_engine")
                                        .equals(VoiceStore.CURRENT_ASR)
                                && !store.partDone(partial, 0),
                        "explicit restart uses v4");
                check(
                        store.getWritableDatabase().getVersion() == 4,
                        "v" + old + " upgrades to schema 4");
                JSONObject row = MeetingRows.read(store, id);
                check(
                        row.getString("diarization_engine").equals("cam++"),
                        "legacy speaker engine preserved");
                check(
                        row.optString("asr_language").equals("ru"),
                        "legacy transcript keeps Russian ASR default");
                check(
                        row.getString("title").equals("Старая запись · тест")
                                && row.getString("summary").equals("Сохранённый конспект"),
                        "v" + old + " keeps original text and summary");
                check(
                        row.optString("video_url").isEmpty() && row.optInt("auto_summary") == 0,
                        "legacy row has neutral video defaults");
                VoiceExportRegression.check(legacy, store, id);
                try (Cursor turns = store.turns(id)) {
                    check(
                            turns.moveToFirst() && turns.getString(4).contains("Не потерять"),
                            "v" + old + " retains transcript");
                }
                store.startJob(id, "summarizing");
                store.recover(legacy, false);
                try (Cursor turns = store.turns(id)) {
                    check(
                            turns.moveToFirst() && turns.getString(4).contains("Не потерять"),
                            "v"
                                    + old
                                    + " recovery after interrupted summary preserves turns without"
                                    + " words");
                }
                check(
                        MeetingRows.read(store, id).getString("state").equals("interrupted"),
                        "summary recovery releases the worker slot");
                String video = store.create("Новый ролик", false, 0);
                ContentValues meta = new ContentValues();
                meta.put("video_url", url);
                meta.put("auto_summary", 1);
                store.update(video, meta);
                store.startJob(video, "downloading");
                check(
                        store.anyBusy() && VoiceStore.busy("downloading"),
                        "download reserves cross-process job slot");
                boolean rejected = false;
                try {
                    store.startJob(id, "processing");
                } catch (IOException e) {
                    rejected = true;
                }
                check(rejected, "ASR cannot overlap another video job");
                store.recover(legacy, false);
                check(
                        MeetingRows.read(store, video).getString("state").equals("interrupted"),
                        "dead downloader becomes resumable");
                check(
                        MeetingRows.read(store, id).getString("title").contains("Старая"),
                        "recovery preserves existing recording");
                store.startJob(video, "downloading");
                String prefix = new String(new char[119]).replace((char) 0, 'x');
                store.videoMetadata(video, prefix + "\ud83d\udcc5", "fixture", 3025);
                JSONObject projected = store.videoJob(video);
                check(
                        projected.length() == 5
                                && url.equals(projected.getString("video_url"))
                                && projected.getString("video_reference").isEmpty()
                                && projected.getString("video_stage").isEmpty()
                                && projected.getLong("video_duration") == 3025
                                && projected.getInt("video_authorized") == 0,
                        "video job returns only transfer metadata, no implicit authorization");
                check(
                        prefix.equals(MeetingRows.read(store, video).getString("title")),
                        "video title truncation preserves the prefix without a lone surrogate");
                store.videoReady(video, samples);
                VoiceExportRegression.video(legacy, store, video, url);
                JSONObject ready = MeetingRows.read(store, video);
                check(
                        !store.anyBusy()
                                && ready.getLong("samples") == samples
                                && ready.getString("video_stage").equals("ready")
                                && ready.getString("state").equals("ready")
                                && ready.getInt("auto_summary") == 1,
                        "video handoff preserves summary request");
            }
            try (VoiceStore store = new VoiceStore(legacy)) {
                check(
                        MeetingRows.read(store, id)
                                .getString("summary")
                                .equals("Сохранённый конспект"),
                        "upgraded database reopens with same key");
            }
        }
        try (VoiceStore store = new VoiceStore(c)) {
            check(store.getWritableDatabase().getVersion() == 4, "fresh schema 4 opens");
            check(
                    new VoiceQueries(store, "test")
                                    .library("", 100, 0)
                                    .getJSONArray("items")
                                    .length()
                            == 0,
                    "fresh database starts empty");
        }
        check(
                !new String(
                                Files.readAllBytes(Vault.database(c).toPath()),
                                java.nio.charset.StandardCharsets.ISO_8859_1)
                        .startsWith("SQLite format 3"),
                "database stays encrypted");
        File published = new File(root, "published.apk");
        if (published.isFile()) AndroidPublishedKnowledgeRegression.run(published);
        AndroidSettingsRegression.run(c);
        AndroidGalleryRegression.run(c);
        AndroidDiarizationRegression.run(c);
        LiveVoiceRegression.run(c);
        AndroidNotesRegression.run(c);
        AndroidKnowledgeRegression.run(c);
        System.out.println("PASS: " + checks + " Android video and migration checks");
    }
}
