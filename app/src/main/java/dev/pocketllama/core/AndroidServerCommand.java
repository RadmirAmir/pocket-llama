package dev.pocketllama.core;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Starts the JNI server in a supervised ART child with Android's Binder runtime. */
public final class AndroidServerCommand {
    private AndroidServerCommand() {}

    public static List<String> build(File appProcess, File library, List<String> server) {
        if (server.isEmpty()) throw new IllegalArgumentException("Empty server argv");
        File parent = library.getAbsoluteFile().getParentFile();
        if (!library.getName().equals("libpocket_vulkan.so")
                || parent == null
                || parent.getPath().indexOf(File.pathSeparatorChar) != -1)
            throw new IllegalArgumentException("Invalid installed JNI directory");
        List<String> command =
                new ArrayList<>(
                        Arrays.asList(
                                appProcess.getAbsolutePath(),
                                "-Djava.library.path=" + parent.getPath(),
                                "/system/bin",
                                "--application",
                                "--nice-name=PocketLlamaVulkan",
                                "dev.pocketllama.AndroidServerMain"));
        command.addAll(server);
        return command;
    }
}
