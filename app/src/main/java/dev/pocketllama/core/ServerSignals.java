package dev.pocketllama.core;

import java.io.IOException;
import java.io.Reader;
import java.util.Arrays;

/**
 * Small, per-attempt output reader. Never retain native logs: GGUF metadata and console warnings
 * can contain prompts, paths or credentials.
 */
public final class ServerSignals {
    private static final String PID = "POCKET_LLAMA_PID=";
    private final boolean vulkan;
    private volatile int pid;
    private volatile boolean pipelineFailed, fastCpu;
    private volatile String cpuProfile = "";

    public ServerSignals(boolean vulkan) {
        this.vulkan = vulkan;
    }

    public int pid() {
        return pid;
    }

    public boolean pipelineFailed() {
        return pipelineFailed;
    }

    public boolean fastCpu() {
        return fastCpu;
    }

    public String cpuProfile() {
        return cpuProfile;
    }

    public void drain(Reader source) throws IOException {
        char[] buffer = new char[4096];
        char[] line = new char[4096];
        int used = 0;
        boolean overflow = false;
        try {
            for (int n; (n = source.read(buffer)) != -1; ) {
                for (int i = 0; i < n; i++) {
                    char c = buffer[i];
                    if (c == '\n' || c == '\r') {
                        if (!overflow && used > 0) parse(line, used);
                        overflow = false;
                        used = 0;
                    } else if (used < line.length) line[used++] = c;
                    else overflow = true;
                }
            }
            if (!overflow && used > 0) parse(line, used);
        } finally {
            Arrays.fill(buffer, '\0');
            Arrays.fill(line, '\0');
        }
    }

    private void parse(char[] data, int count) {
        if (pid == 0 && data[0] == 'P') {
            String line = new String(data, 0, count);
            if (line.startsWith(PID)) {
                try {
                    int value = Integer.parseInt(line.substring(PID.length()).trim());
                    if (value > 1) pid = value;
                } catch (NumberFormatException ignored) {
                }
            } else if (line.startsWith("Pocket Llama CPU: fast")) {
                fastCpu = true;
                cpuProfile = "ускоренный";
            } else if (line.startsWith("Pocket Llama CPU: generic")) {
                // execv may have rejected the fast binary after the first marker.
                fastCpu = false;
                cpuProfile = "обычный";
            }
        }
        if (vulkan
                && !pipelineFailed
                && BackendEnvironment.pipelineFailure(new String(data, 0, count)))
            pipelineFailed = true;
    }
}
