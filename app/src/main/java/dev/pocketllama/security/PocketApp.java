package dev.pocketllama.security;

import android.app.*;
import android.content.*;
import android.os.*;
import android.view.WindowManager;

public final class PocketApp extends Application {
    private static final String TIMEOUT = "pinTimeoutSeconds";
    private int started;

    public static int pinTimeoutSeconds(Context context) {
        try {
            int seconds =
                    context.getSharedPreferences("access", MODE_PRIVATE)
                            .getInt(TIMEOUT, AccessSession.DEFAULT_SECONDS);
            return AccessSession.supported(seconds) ? seconds : 0;
        } catch (ClassCastException corruptPreference) {
            return 0;
        }
    }

    public static void setPinTimeout(Context context, int seconds) {
        GateSession.requireOpen();
        if (!AccessSession.supported(seconds))
            throw new IllegalArgumentException("Invalid PIN timeout");
        context.getSharedPreferences("access", MODE_PRIVATE)
                .edit()
                .putInt(TIMEOUT, seconds)
                .apply();
    }

    private boolean deviceUnlocked() {
        return getSystemService(PowerManager.class).isInteractive()
                && !getSystemService(KeyguardManager.class).isKeyguardLocked();
    }

    private void returning() {
        if (started == 0) GateSession.foreground(SystemClock.elapsedRealtime(), deviceUnlocked());
    }

    @Override
    public void onCreate() {
        super.onCreate();
        dev.pocketllama.I18n.initialize(this);
        // Only the default process hosts activities. Background OCR, video and
        // speech services have no windows or PIN session to track.
        if (!getPackageName().equals(Application.getProcessName())) return;

        registerActivityLifecycleCallbacks(
                new ActivityLifecycleCallbacks() {
                    // API 29+. The launcher checks the gate in onCreate, before onStart.
                    @Override
                    public void onActivityPreCreated(Activity a, Bundle b) {
                        returning();
                    }

                    @Override
                    public void onActivityPreStarted(Activity a) {
                        returning();
                    }

                    @Override
                    public void onActivityCreated(Activity a, Bundle b) {
                        a.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
                    }

                    @Override
                    public void onActivityStarted(Activity a) {
                        started++;
                    }

                    @Override
                    public void onActivityStopped(Activity a) {
                        started = Math.max(0, started - 1);
                        if (started == 0 && !a.isChangingConfigurations()) {
                            int seconds =
                                    a instanceof LockActivity || !deviceUnlocked()
                                            ? 0
                                            : pinTimeoutSeconds(a);
                            GateSession.background(SystemClock.elapsedRealtime(), seconds);
                        }
                    }

                    @Override
                    public void onActivityResumed(Activity a) {}

                    @Override
                    public void onActivityPaused(Activity a) {}

                    @Override
                    public void onActivitySaveInstanceState(Activity a, Bundle b) {}

                    @Override
                    public void onActivityDestroyed(Activity a) {}
                });
        BroadcastReceiver off =
                new BroadcastReceiver() {
                    @Override
                    public void onReceive(Context c, Intent i) {
                        GateSession.lock();
                    }
                };
        IntentFilter filter = new IntentFilter(Intent.ACTION_SCREEN_OFF);
        if (Build.VERSION.SDK_INT >= 33)
            registerReceiver(off, filter, Context.RECEIVER_NOT_EXPORTED);
        else registerReceiver(off, filter);
    }
}
