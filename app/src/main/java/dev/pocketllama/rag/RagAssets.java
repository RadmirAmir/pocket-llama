package dev.pocketllama.rag;

import android.content.Context;
import android.content.res.AssetFileDescriptor;
import android.net.Uri;
import android.os.CancellationSignal;

import dev.pocketllama.core.TextAttachment;
import dev.pocketllama.models.VerifiedDownload;
import dev.pocketllama.security.Vault;

import org.json.JSONObject;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;

/** Pinned download and local GGUF import. The encrypted receipt selects one complete model. */
public final class RagAssets {
    private static final String RECEIPT = "rag-model-receipt.bin";
    private static final String ACCEPTANCE = "rag-terms-v1.bin";
    private static volatile String checked = "";
    private final Context context;
    private final File directory;
    private final String source;
    private final RagModel pinned;
    final RagModel selected;

    public RagAssets(Context c) throws Exception {
        context = c.getApplicationContext();
        directory = new File(context.getNoBackupFilesDir(), "embedding-models");
        JSONObject model;
        try (InputStream in = c.getAssets().open("rag/model.json")) {
            model = new JSONObject(new String(TextAttachment.readLimited(in, 16384), StandardCharsets.UTF_8));
        }
        String repo = model.getString("repository"), revision = model.getString("revision");
        String sha = model.getString("sha256"), name = model.getString("name");
        if (!RagText.VERSION.equals(model.getString("id"))
                || !"unsloth/embeddinggemma-300m-GGUF".equals(repo)
                || !revision.matches("[0-9a-f]{40}")
                || !"embeddinggemma-300M-Q8_0.gguf".equals(name)
                || model.getInt("dimensions") != RagText.DIMENSIONS
                || model.getInt("context") != 2048
                || !"mean".equals(model.getString("pooling"))
                || !"gemma".equals(model.getString("license"))
                || !"https://ai.google.dev/gemma/terms".equals(model.getString("licenseUrl")))
            throw new IOException("Проверьте источник и параметры EmbeddingGemma");
        source = "https://huggingface.co/" + repo + "/tree/" + revision;
        pinned = new RagModel(sha, model.getLong("bytes"), sha, name, "Q8_0");
        selected = readSelection();
    }

    private RagModel readSelection() throws Exception {
        if (!new File(Vault.root(context), RECEIPT).isFile()) return pinned;
        String receipt = new String(Vault.read(context, RECEIPT, 1024), StandardCharsets.US_ASCII);
        return RagModel.restore(receipt, pinned);
    }

    private File file(RagModel model) {
        return new File(directory, model.filename);
    }

    private File partial() {
        return new File(directory, pinned.filename + ".part");
    }

    public boolean ready() {
        File f = file(selected);
        return f.isFile() && f.length() == selected.bytes && new File(Vault.root(context), RECEIPT).isFile();
    }

    JSONObject status() throws Exception {
        return new JSONObject()
                .put("modelReady", ready())
                .put("modelBytes", selected.bytes)
                .put("modelName", selected.custom ? "EmbeddingGemma 300M · " + selected.format
                        : pinned.filename)
                .put("modelSha256", selected.sha)
                .put("custom", selected.custom)
                .put("source", selected.custom ? "local" : source)
                .put("license", "gemma")
                .put("licenseUrl", "https://ai.google.dev/gemma/terms")
                .put("downloadName", pinned.filename)
                .put("downloadBytes", pinned.bytes)
                .put("downloadSource", source)
                .put("downloadSha256", pinned.sha)
                .put("partial", Math.min(pinned.bytes, partial().length()))
                .put("dimensions", RagText.DIMENSIONS)
                .put("context", 2048)
                .put("pooling", "mean");
    }

    public File verified(RagSources.Check check) throws Exception {
        if (!ready()) throw new IOException("Сначала установите модель базы знаний");
        File f = file(selected);
        String stamp = selected.sha + ":" + f.getAbsolutePath() + ":" + f.length() + ":" + f.lastModified();
        if (!stamp.equals(checked)) {
            if (!new VerifiedDownload().sha256(f, check::run).equals(selected.sha))
                throw new IOException("Модель поиска повреждена. Повторите загрузку");
            RagModel.validate(f);
            checked = stamp;
        }
        return f;
    }

    private void requireConsent() throws Exception {
        if (!new File(Vault.root(context), ACCEPTANCE).isFile()
                || !new String(Vault.read(context, ACCEPTANCE, 1024), StandardCharsets.UTF_8)
                        .startsWith("Gemma Terms of Use / Gemma Prohibited Use Policy\nAccepted: "))
            throw new IOException("Примите условия Gemma перед установкой");
        if (!directory.isDirectory() && !directory.mkdirs() && !directory.isDirectory())
            throw new IOException("Нет места для модели поиска");
    }

    public void download(VerifiedDownload download, VerifiedDownload.Progress progress,
                         RagSources.Check check) throws Exception {
        requireConsent();
        String url = source.replace("/tree/", "/resolve/") + "/" + pinned.filename;
        download.transfer(url, pinned.bytes, pinned.sha, partial(), file(pinned), progress,
                check::run, RagModel::validate);
        check.run();
        activate(pinned);
    }

    void importModel(Uri uri, CancellationSignal cancellation, RagModel.Progress progress,
                     RagSources.Check check, VerifiedDownload.Validator probe) throws Exception {
        requireConsent();
        if (uri == null || !"content".equals(uri.getScheme()) || uri.getAuthority() == null)
            throw new IOException("Выберите файл GGUF через системное приложение «Файлы»");
        File candidate = File.createTempFile("import-", ".gguf", directory);
        try {
            String sha;
            try (AssetFileDescriptor descriptor = context.getContentResolver()
                    .openAssetFileDescriptor(uri, "r", cancellation)) {
                if (descriptor == null) throw new IOException("Не удалось открыть файл модели");
                try (InputStream in = descriptor.createInputStream()) {
                    sha = RagModel.copy(in, descriptor.getLength(), candidate, check, progress);
                }
            }
            RagModel next = new RagModel(sha, candidate.length(), pinned.sha, pinned.filename,
                    RagModel.validate(candidate));
            check.run();
            // llama.cpp validates the tensor table. A real normalized vector must be produced
            // using public sample text before the model can ever receive private passages.
            probe.verify(candidate);
            check.run();
            Files.move(candidate.toPath(), file(next).toPath(), StandardCopyOption.ATOMIC_MOVE,
                    StandardCopyOption.REPLACE_EXISTING);
            activate(next);
        } finally {
            Files.deleteIfExists(candidate.toPath());
        }
    }

    private void activate(RagModel next) throws Exception {
        Vault.write(context, RECEIPT, next.receipt().getBytes(StandardCharsets.US_ASCII));
        checked = "";
        // Remove the previous private copy only after the atomic receipt write.
        if (!selected.sha.equals(next.sha)) file(selected).delete();
    }

    void remove() throws IOException {
        // Only files owned by this installer. The source document URI is never retained.
        File[] files = directory.listFiles();
        if (files != null) {
            for (File f : files) {
                if (f.equals(file(pinned)) || f.equals(partial())
                        || f.getName().matches("custom-[0-9a-f]{64}\\.gguf|import-[0-9]+\\.gguf"))
                    Files.deleteIfExists(f.toPath());
            }
        }
        Files.deleteIfExists(new File(Vault.root(context), RECEIPT).toPath());
        checked = "";
    }

    public static synchronized void accept(Context c) throws Exception {
        Vault.write(c, ACCEPTANCE, ("Gemma Terms of Use / Gemma Prohibited Use Policy\nAccepted: "
                + System.currentTimeMillis()).getBytes(StandardCharsets.UTF_8));
    }

    public static String terms(Context c) throws Exception {
        StringBuilder out = new StringBuilder();
        for (String name : new String[]{"Gemma.txt", "Gemma-terms.txt", "Gemma-prohibited-uses.txt"}) {
            try (InputStream in = c.getAssets().open("notices/" + name)) {
                out.append(new String(TextAttachment.readLimited(in, 65536), StandardCharsets.UTF_8))
                        .append("\n\n");
            }
        }
        return out.toString();
    }
}
