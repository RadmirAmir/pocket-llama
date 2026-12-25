package dev.pocketllama.inference;

import android.content.Context;

import dev.pocketllama.core.BackendEnvironment;
import dev.pocketllama.core.ServerConfig;

import java.io.IOException;
import java.io.InputStream;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/** Common child environment. The owner must reap the child before releasing its model lease. */
public final class NativeProcess {
    private NativeProcess() {}

    public static ProcessBuilder builder(
            Context context, List<String> command, ServerConfig config) {
        ProcessBuilder pb =
                new ProcessBuilder(command)
                        .directory(context.getFilesDir())
                        .redirectErrorStream(true);
        Map<String, String> env = pb.environment();
        env.put("LD_LIBRARY_PATH", context.getApplicationInfo().nativeLibraryDir);
        env.put("TMPDIR", context.getCacheDir().getAbsolutePath());
        env.put("POCKET_LLAMA_PARENT_PID", Integer.toString(android.os.Process.myPid()));
        BackendEnvironment.apply(env, config);
        env.remove("LLAMA_API_KEY");
        env.remove("CLASSPATH");
        return pb;
    }

    /**
     * Process.destroy may close a pipe while the output reader owns its lock. Never do this on the
     * main thread.
     */
    public static void requestStop(Process process) {
        if (process == null || !process.isAlive()) return;
        Thread stop = new Thread(process::destroyForcibly, "native-stop");
        stop.setDaemon(true);
        stop.start();
    }

    /** Never retain raw child output. It can contain personal text or grow without a newline. */
    public static Thread discard(InputStream stream, String name) {
        Thread drain =
                new Thread(
                        () -> {
                            byte[] bytes = new byte[8192];
                            try (InputStream in = stream) {
                                while (in.read(bytes) != -1) {}
                            } catch (IOException stopped) {
                                /* Child closed. */
                            } finally {
                                Arrays.fill(bytes, (byte) 0);
                            }
                        },
                        name);
        drain.setDaemon(true);
        drain.start();
        return drain;
    }

    public static void terminate(Process process, int graceSeconds) {
        if (process == null || !process.isAlive()) return;
        boolean interrupted = Thread.interrupted();
        try {
            if (!interrupted) {
                process.destroy();
                try {
                    if (process.waitFor(graceSeconds, TimeUnit.SECONDS)) return;
                } catch (InterruptedException e) {
                    interrupted = true;
                }
            }
            process.destroyForcibly();
            while (process.isAlive())
                try {
                    process.waitFor();
                } catch (InterruptedException e) {
                    interrupted = true;
                }
        } finally {
            if (interrupted) Thread.currentThread().interrupt();
        }
    }
}
