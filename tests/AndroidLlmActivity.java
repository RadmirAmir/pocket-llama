package dev.pocketllama;

import android.app.Activity;
import android.os.Bundle;
import android.os.SystemClock;
import android.security.NetworkSecurityPolicy;
import android.util.Log;

import dev.pocketllama.core.ModelFingerprint;
import dev.pocketllama.core.ServerConfig;
import dev.pocketllama.security.VaultMigration;
import dev.pocketllama.voice.ModelLease;

import java.io.File;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

/** Only in the disposable x86_64 test package. Model copied by the CI runner. */
public final class AndroidLlmActivity extends Activity {
    private static final String TAG = "PocketLlmTest";

    @Override
    public void onCreate(Bundle state) {
        super.onCreate(state);
        new Thread(
                        () -> {
                            try {
                                check();
                                Log.i(TAG, "PASS Android local inference");
                            } catch (Throwable error) {
                                for (Throwable cause = error;
                                        cause != null;
                                        cause = cause.getCause()) {
                                    Log.e(TAG, cause.getClass().getName());
                                    for (StackTraceElement entry : cause.getStackTrace())
                                        if (entry.getClassName().startsWith("dev.pocketllama."))
                                            Log.e(TAG, entry.toString());
                                }
                                Log.e(TAG, "FAIL Android local inference");
                            }
                        },
                        "check-llama")
                .start();
    }

    private void check() throws Exception {
        NetworkSecurityPolicy policy = NetworkSecurityPolicy.getInstance();
        if (!policy.isCleartextTrafficPermitted("127.0.0.1")
                || policy.isCleartextTrafficPermitted("example.org")
                || policy.isCleartextTrafficPermitted("192.0.2.1")
                || policy.isCleartextTrafficPermitted("sub.127.0.0.1"))
            throw new AssertionError("HTTP policy");
        Log.i(TAG, "PASS Android cleartext policy restricted to the IPv4 loopback worker");
        System.loadLibrary("sqlcipher");
        VaultMigration.run(this, step -> {});
        ConfigStore store = new ConfigStore(this);
        ServerConfig config = store.load();
        config.modelName = "fixture.gguf";
        config.contextPerSlot = 2048;
        config.systemReserveMiB = 768;
        config.threads = 2;
        config.lan = false;
        try (ServerSocket selected = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))) {
            config.port = selected.getLocalPort();
        }
        File model = new File(store.modelsDir(), config.modelName);
        if (!ModelFingerprint.sha256(model, () -> false).equals(LlmFixture.SHA256))
            throw new AssertionError("bad fixture");
        store.save(config);
        Log.i(TAG, "PASS model transfer and encrypted configuration");
        LlamaServer server =
                new LlamaServer(
                        this, false, () -> Log.i(TAG, "Native status " + RuntimeState.status));
        ExecutorService executor = Executors.newSingleThreadExecutor();
        long start = SystemClock.elapsedRealtime();
        Future<String> running = executor.submit(server::run);
        try {
            while (!RuntimeState.ready) {
                if (running.isDone()) {
                    Log.e(TAG, "Startup ended " + running.get());
                    throw new AssertionError("Server exited");
                }
                if (SystemClock.elapsedRealtime() - start > 180_000)
                    throw new AssertionError("Ready timeout");
                Thread.sleep(40);
            }
            Log.i(TAG, "PASS CPU worker ready_ms=" + (SystemClock.elapsedRealtime() - start));
            if (!RuntimeState.endpoint.startsWith("http://127.0.0.1:"))
                throw new AssertionError("Expected loopback");
            BilingualChatIntegration.verify(
                    config.port,
                    store.apiKey(),
                    RuntimeState.chatProfile,
                    line -> Log.i(TAG, line));
            long meetingStart = SystemClock.elapsedRealtime();
            MeetingScenario.verify(
                    config.port, store.apiKey(), config.contextPerSlot, false, p -> {});
            Log.i(
                    TAG,
                    "PASS Android meeting evidence and checkpoint elapsed_ms="
                            + (SystemClock.elapsedRealtime() - meetingStart));
        } finally {
            long stop = SystemClock.elapsedRealtime();
            server.cancel();
            long caller = SystemClock.elapsedRealtime() - stop;
            try {
                if (!LlamaServer.STOPPED.equals(running.get(20, TimeUnit.SECONDS)))
                    throw new AssertionError("termination");
                try (ModelLease released = new ModelLease(getFilesDir())) {
                    Log.i(
                            TAG,
                            "PASS worker released model lock cancel_return_ms="
                                    + caller
                                    + " stopped_ms="
                                    + (SystemClock.elapsedRealtime() - stop));
                }
            } finally {
                executor.shutdownNow();
            }
        }
    }
}
