package dev.pocketllama;

import android.content.Context;
import android.os.Build;
import android.os.PowerManager;

import dev.pocketllama.core.GgufMetadata;
import dev.pocketllama.core.MemoryPolicy;
import dev.pocketllama.core.ModelFingerprint;
import dev.pocketllama.core.ServerConfig;
import dev.pocketllama.core.ServerRecovery;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;

/** One memory plan per launch attempt, and one pressure sample per monitor interval. */
final class ServerMonitor {
    private final Context context;
    private final MemoryPolicy.Plan plan;
    private final MemoryPolicy.PressureGate pressure = new MemoryPolicy.PressureGate();
    private final String header;
    private final long reserve;
    private final PowerManager power;
    private final boolean cpu;

    ServerMonitor(
            Context context,
            ServerConfig c,
            File projector,
            GgufMetadata meta,
            String fingerprint,
            ServerRecovery.Mode mode) {
        this.context = context;
        reserve = c.systemReserveMiB * MemoryPolicy.MIB / 2;
        power = context.getSystemService(PowerManager.class);
        cpu = c.backend.equals("cpu");
        MemorySnapshot initialMemory = MemorySnapshot.capture(context);
        plan =
                MemoryPolicy.plan(
                        c,
                        meta,
                        initialMemory.totalBytes,
                        initialMemory.availableBytes,
                        projector == null ? 0 : projector.length(),
                        mode == ServerRecovery.Mode.VULKAN_ART);
        String modelDetails =
                "Pocket Llama "
                        + DistributionConfig.version(context)
                        + "\nМодель: "
                        + c.modelName
                        + "\nАрхитектура: "
                        + meta.architecture()
                        + " · "
                        + c.backend
                        + " · контекст "
                        + c.contextPerSlot
                        + " · слоты "
                        + c.slots
                        + "\nЗапуск: "
                        + (mode == ServerRecovery.Mode.VULKAN_ART ? "Android ART/JNI" : "native")
                        + (mode == ServerRecovery.Mode.CPU ? " · резерв после ошибки Vulkan" : "")
                        + "\nmmproj: "
                        + (projector == null ? "без изображений" : c.projectorName)
                        + "\nGGUF SHA256: "
                        + fingerprint
                        + "\nКопия: "
                        + ModelFingerprint.reference(fingerprint)
                        + "\nЧат: "
                        + RuntimeState.chatProfile.id
                        + " · Jinja · KV K="
                        + c.cacheK
                        + " / V="
                        + c.cacheV
                        + " · mmap="
                        + c.mmap
                        + "\nТокенизатор: "
                        + meta.values.getOrDefault("tokenizer.ggml.pre", "не указан");
        header = modelDetails + "\n" + plan.describe();
        RuntimeState.memory = header;
        RuntimeState.log(RuntimeState.memory);
        RuntimeState.log(initialMemory.describe());
        RuntimeState.log(
                "Устройство: "
                        + Build.MANUFACTURER
                        + " "
                        + Build.MODEL
                        + " · Android "
                        + Build.VERSION.RELEASE
                        + " · аппаратная платформа "
                        + Build.HARDWARE);
        RuntimeState.log(
                "Страница памяти: "
                        + android.system.Os.sysconf(android.system.OsConstants._SC_PAGESIZE)
                        + " байт");
        if (c.backend.equals("vulkan"))
            RuntimeState.log(
                    "Vulkan совместимость: "
                            + (c.vulkanCompatibility
                                    ? "включена: DMMV shared memory; без cooperative matrices,"
                                          + " integer-dot и Flash Attention"
                                    : "выключена: штатные ядра"));
        String blocked = plan.blockReason(c);
        if (blocked != null) throw new IllegalStateException(blocked);
        if (initialMemory.lowMemory)
            throw new IllegalStateException("Android уже сообщает о нехватке памяти");
        if (!plan.fits())
            RuntimeState.log(
                    "Предупреждение: оценка больше доступной RAM. Пробуем загрузку с контролем"
                        + " фактической памяти.");
    }

    String check(int childPid) {
        MemorySnapshot current = MemorySnapshot.capture(context);
        long rss = rssBytes(childPid);
        RuntimeState.memory =
                header
                        + (cpu ? "\nCPU-ядра: " + RuntimeState.cpuProfile : "")
                        + "\nСейчас доступно: "
                        + mib(current.availableBytes)
                        + "; RSS сервера: "
                        + (rss >= 0 ? mib(rss) : "недоступен");
        long floor = Math.max(current.thresholdBytes, reserve);
        if (pressure.shouldStop(
                current.availableBytes, floor, current.lowMemory, rss, plan.budgetBytes)) {
            String reason =
                    current.lowMemory
                            ? "Android lowMemory"
                            : current.availableBytes < floor
                                    ? "доступная RAM ниже резерва"
                                    : "RSS выше лимита";
            RuntimeState.log(RuntimeState.memory + "\n" + current.describe());
            return "Модель выгружена: " + reason;
        }
        if (power.getCurrentThermalStatus() >= PowerManager.THERMAL_STATUS_SEVERE)
            return "Модель выгружена: сильный перегрев. Дайте телефону остыть";
        return null;
    }

    private static String mib(long bytes) {
        return Math.round(bytes / (double) MemoryPolicy.MIB) + " MiB";
    }

    private static long rssBytes(int pid) {
        if (pid <= 1) return -1;
        try (BufferedReader reader =
                new BufferedReader(new FileReader("/proc/" + pid + "/status"), 2048)) {
            return MemoryPolicy.readRss(reader);
        } catch (Exception unavailable) {
            return -1; // Android may restrict /proc. Avoid interpreting a missing sample as a
                       // measurement.
        }
    }
}
