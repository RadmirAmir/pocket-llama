import android.os.Process;

import dev.pocketllama.core.AndroidServerCommand;

import java.io.File;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.TimeUnit;

/** Standalone Android parent for the real production ART launcher and a synthetic native server. */
public final class ServerJniProbe {
    public static void main(String[] args) {
        // Uncaught exceptions in an app_process main usually end with exit 137.
        // Keep the actual test assertion on this fixture's own pipe.
        try {
            exercise(new File(args[0]));
        } catch (Throwable failure) {
            failure.printStackTrace(System.err);
            System.exit(2);
        }
    }

    private static void exercise(File dir) throws Exception {
        List<String> server =
                Arrays.asList(
                        new File(dir, "libllama_vulkan.so").getAbsolutePath(),
                        "--model",
                        "/private/model with spaces.gguf",
                        "--api-key-file",
                        "/proc/self/fd/0");
        List<String> command =
                AndroidServerCommand.build(
                        new File("/system/bin/app_process64"),
                        new File(dir, "libpocket_vulkan.so"),
                        server);
        ProcessBuilder builder =
                new ProcessBuilder(command).directory(dir).redirectErrorStream(true);
        builder.environment().put("POCKET_LLAMA_PARENT_PID", Integer.toString(Process.myPid()));
        builder.environment().put("LD_LIBRARY_PATH", dir.getAbsolutePath());
        builder.environment().put("CLASSPATH", new File(dir, "probe.jar").getAbsolutePath());
        java.lang.Process child = builder.start();
        try {
            try (OutputStream pipe = child.getOutputStream()) {
                pipe.write("test-stdin-credential\n".getBytes(StandardCharsets.US_ASCII));
            }
            java.io.BufferedReader log =
                    new java.io.BufferedReader(
                            new java.io.InputStreamReader(
                                    child.getInputStream(), StandardCharsets.UTF_8));
            boolean pid = false, jni = false, stub = false;
            for (String line; (line = log.readLine()) != null; ) {
                if (line.contains("test-stdin-credential"))
                    throw new AssertionError("Fixture was logged");
                pid |= line.contains("POCKET_LLAMA_PID=");
                jni |= line.contains("Android ART/JNI runtime");
                stub |= line.contains("JNI_SERVER_STUB_OK");
                // The isolated child receives only the synthetic argument vector.
                if (!line.isEmpty())
                    System.err.println(
                            "ART fixture " + line.substring(0, Math.min(280, line.length())));
            }
            if (!child.waitFor(5, TimeUnit.SECONDS)) throw new AssertionError("ART exit timed out");
            if (child.exitValue() != 13 || !pid || !jni || !stub)
                throw new AssertionError(
                        "Exit "
                                + child.exitValue()
                                + ", pid="
                                + pid
                                + ", JNI="
                                + jni
                                + ", stub="
                                + stub);
            System.out.println("PASS ART_PARENT_CHILD_JNI");
        } finally {
            if (child.isAlive()) child.destroyForcibly();
        }
    }
}
