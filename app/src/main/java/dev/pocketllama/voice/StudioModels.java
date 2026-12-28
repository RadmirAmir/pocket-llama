package dev.pocketllama.voice;

import static dev.pocketllama.UiMessage.object;

import android.content.Context;

import dev.pocketllama.*;
import dev.pocketllama.core.*;
import dev.pocketllama.models.CatalogRepository;
import dev.pocketllama.models.TinyAsrModels;
import dev.pocketllama.photo.PhotoStore;

import org.json.*;

import java.io.*;
import java.util.*;

/** Handles model configuration on Studio's serial I/O executor. */
final class StudioModels {
    private final Context context;
    private final VoiceStore store;
    private final ConfigStore config;
    private final CatalogRepository catalog;

    StudioModels(Context context, VoiceStore store, ConfigStore config) {
        this.context = context.getApplicationContext();
        this.store = store;
        this.config = config;
        catalog = new CatalogRepository(this.context);
    }

    boolean hasSummaryModel() {
        try {
            return !config.load().modelName.isEmpty();
        } catch (IllegalStateException unavailable) {
            // The offline picker still works. Never overwrite a failed settings read.
            return false;
        }
    }

    void requireIdleModels() throws IOException {
        if (RuntimeState.active
                || store.anyBusy()
                || PhotoStore.busy(context)
                || VoiceState.busy
                || ModelImporter.current() != null)
            throw new IOException(I18n.t("Сначала остановите модель и завершите текущую задачу"));
    }

    JSONObject handle(String action, JSONObject a) throws Exception {
        switch (action) {
            case "cancelModelImport":
                return object("cancelled", ModelImporter.cancel(a.getString("id")));
            case "config":
                return settings();
            case "catalogue":
                return catalog.snapshot();
            case "refreshCatalogue":
                catalog.refresh();
                return settings();
            case "useCatalogueModel":
                requireIdleModels();
                catalog.activate(a.getString("id"));
                return settings();
            case "saveConfig":
                save(a);
                return settings();
            case "saveAsrPreference":
                return TinyAsrModels.savePreference(context, a);
            case "deleteAsrModel":
                requireIdleModels();
                TinyAsrModels.remove(context, a.getString("id"));
                return settings();
            case "deleteModel":
                delete(a);
                return settings();
            case "inspect":
                return inspect();
            case "logs":
                return object(
                        "logs",
                        RuntimeState.logText(),
                        "memory",
                        RuntimeState.memory,
                        "endpoint",
                        RuntimeState.endpoint,
                        "cpuProfile",
                        RuntimeState.cpuProfile);
            default:
                throw new IOException(I18n.t("Неизвестное действие"));
        }
    }

    private void save(JSONObject a) throws Exception {
        requireIdleModels();
        ServerConfig c = config.load();
        c.modelName = a.optString("modelName", c.modelName);
        c.projectorName = a.optString("projectorName", c.projectorName);
        c.backend = a.optString("backend", c.backend);
        c.contextPerSlot = a.optInt("contextPerSlot", c.contextPerSlot);
        c.slots = a.optInt("slots", c.slots);
        c.threads = a.optInt("threads", c.threads);
        c.gpuLayers = a.optInt("gpuLayers", c.gpuLayers);
        c.budgetMiB = a.optInt("budgetMiB", c.budgetMiB);
        c.systemReserveMiB = a.optInt("systemReserveMiB", c.systemReserveMiB);
        c.unknownKvMiB = a.optInt("unknownKvMiB", c.unknownKvMiB);
        c.port = a.optInt("port", c.port);
        c.cacheK = a.optString("cacheK", c.cacheK);
        c.cacheV = a.optString("cacheV", c.cacheV);
        c.mmap = a.optBoolean("mmap", c.mmap);
        c.lan = !DistributionConfig.isPlay(context) && a.optBoolean("lan", c.lan);
        c.stayAwake = a.optBoolean("stayAwake", c.stayAwake);
        c.strictMemory = a.optBoolean("strictMemory", c.strictMemory);
        c.vulkanCompatibility = a.optBoolean("vulkanCompatibility", c.vulkanCompatibility);
        c.cpuAcceleration = a.optBoolean("cpuAcceleration", c.cpuAcceleration);
        // Empty selection is valid before the first import. All other parameters still use the
        // native validator.
        String model = c.modelName;
        if (model.isEmpty()) c.modelName = "empty.gguf";
        c.validate();
        c.modelName = model;
        if (!model.isEmpty() && !new File(config.modelsDir(), model).isFile())
            throw new IOException(I18n.t("Выберите импортированную модель"));
        if (!c.projectorName.isEmpty()
                && !new File(config.projectorsDir(), c.projectorName).isFile())
            throw new IOException(I18n.t("mmproj не найден"));
        config.save(c);
    }

    private void delete(JSONObject a) throws Exception {
        requireIdleModels();
        boolean projector = a.optBoolean("projector");
        String name = a.getString("name");
        if (!name.matches("[A-Za-z0-9._-]+\\.gguf"))
            throw new IOException(I18n.t("Некорректный файл"));
        if (!new File(projector ? config.projectorsDir() : config.modelsDir(), name).delete())
            throw new IOException(I18n.t("Не удалось удалить файл"));
        ServerConfig c = config.load();
        if (projector && c.projectorName.equals(name)) c.projectorName = "";
        if (!projector && c.modelName.equals(name)) {
            c.modelName = "";
            c.projectorName = "";
        }
        config.save(c);
    }

    private JSONObject inspect() throws Exception {
        ServerConfig c = config.load();
        c.validate();
        GgufMetadata meta = GgufReader.read(new File(config.modelsDir(), c.modelName));
        MemorySnapshot m = MemorySnapshot.capture(context);
        long projector =
                c.projectorName.isEmpty()
                        ? 0
                        : new File(config.projectorsDir(), c.projectorName).length();
        return object(
                "model",
                c.modelName,
                "architecture",
                meta.architecture(),
                "bytes",
                meta.fileBytes,
                "memory",
                MemoryPolicy.plan(c, meta, m.totalBytes, m.availableBytes, projector).describe(),
                "metadata",
                new JSONObject(meta.values));
    }

    String downloadId(JSONObject a) throws Exception {
        String requested = a.getString("id");
        JSONObject snapshot = catalog.snapshot();
        boolean allowed = false;
        JSONArray models = snapshot.getJSONArray(
                TinyAsrModels.source(requested) == null ? "models" : "asr");
        for (int i = 0; i < models.length(); i++) {
            JSONObject m = models.getJSONObject(i);
            if (m.getString("id").equals(requested)) {
                if (!m.getBoolean("compatible")) throw new IOException(m.optString("warning"));
                if (!m.getBoolean("hasSpace"))
                    throw new IOException(I18n.t("Недостаточно места для модели"));
                allowed = true;
            }
        }
        if (!allowed) throw new IOException(I18n.t("Модель недоступна"));
        return requested;
    }

    String source(String id) throws Exception {
        String speech = TinyAsrModels.source(id);
        return speech != null ? speech : catalog.load().find(id).source;
    }

    static JSONObject importStatus(ModelImporter.Progress p) {
        return p == null
                ? new JSONObject()
                : object("id", p.id, "done", p.done, "total", p.total, "stopping", p.stopping);
    }

    private JSONObject settings() throws Exception {
        ModelImporter.Progress transfer = ModelImporter.current();
        ServerConfig c = config.load();
        JSONObject values = new JSONObject();
        values.put("modelName", c.modelName);
        values.put("projectorName", c.projectorName);
        values.put("backend", c.backend);
        values.put("contextPerSlot", c.contextPerSlot);
        values.put("slots", c.slots);
        values.put("threads", c.threads);
        values.put("gpuLayers", c.gpuLayers);
        values.put("budgetMiB", c.budgetMiB);
        values.put("systemReserveMiB", c.systemReserveMiB);
        values.put("unknownKvMiB", c.unknownKvMiB);
        values.put("port", c.port);
        values.put("cacheK", c.cacheK);
        values.put("cacheV", c.cacheV);
        values.put("mmap", c.mmap);
        values.put("lan", c.lan);
        values.put("stayAwake", c.stayAwake);
        values.put("strictMemory", c.strictMemory);
        values.put("vulkanCompatibility", c.vulkanCompatibility);
        values.put("cpuAcceleration", c.cpuAcceleration);
        MemorySnapshot memory = MemorySnapshot.capture(context);
        JSONArray backends = new JSONArray().put("cpu");
        File libs = new File(context.getApplicationInfo().nativeLibraryDir);
        if (new File(libs, "libllama_vulkan.so").isFile()) backends.put("vulkan");
        if (new File(libs, "libllama_opencl.so").isFile()) backends.put("opencl");
        return object(
                "config",
                values,
                "models",
                modelFiles(config.modelsDir()),
                "projectors",
                modelFiles(config.projectorsDir()),
                "backends",
                backends,
                "active",
                RuntimeState.active,
                "ready",
                RuntimeState.ready,
                "status",
                RuntimeState.status,
                "availableBytes",
                memory.availableBytes,
                "totalBytes",
                memory.totalBytes,
                "importing",
                transfer != null,
                "importProgress",
                importStatus(transfer),
                "appearance",
                UiHost.appearance(context),
                "pinTimeoutSeconds",
                dev.pocketllama.security.PocketApp.pinTimeoutSeconds(context),
                "busy",
                PhotoStore.busy(context) || store.anyBusy() || VoiceState.busy,
                "isPlay", DistributionConfig.isPlay(context),
                "version",
                DistributionConfig.version(context),
                "catalogue",
                catalog.snapshot(memory, c.modelName));
    }

    private JSONArray modelFiles(File dir) throws Exception {
        JSONArray result = new JSONArray();
        File[] list = dir.listFiles((d, n) -> n.endsWith(".gguf"));
        if (list != null) {
            Arrays.sort(list, Comparator.comparing(File::getName));
            for (File file : list)
                result.put(object("name", file.getName(), "bytes", file.length()));
        }
        return result;
    }
}
