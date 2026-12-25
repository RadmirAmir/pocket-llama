package dev.pocketllama.probe;

import android.app.Activity;
import android.app.ActivityManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.WindowManager;

/** Start an emulator probe once, after a cold-boot relaunch and its UID transition have settled. */
public abstract class ForegroundProbe extends Activity {
    private final Handler startup = new Handler(Looper.getMainLooper());
    private static boolean started; // Main thread only. Never restart a failed scenario.
    private boolean top, observed;

    protected abstract String probeTag();

    protected abstract void beginProbe();

    @Override
    public void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        startup.post(this::waitForFocus);
    }

    protected final boolean isTop() {
        return top;
    }

    @Override
    public void onTopResumedActivityChanged(boolean isTop) {
        super.onTopResumedActivityChanged(isTop);
        Log.i(probeTag(), "Top activity " + isTop);
        top = isTop;
        if (!top) observed = false;
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        Log.i(probeTag(), "Focused window " + hasFocus);
        if (!hasFocus) observed = false;
    }

    // API 35 checks foreground UID state for audio. Window focus may arrive first.
    private void waitForFocus() {
        if (started || isDestroyed() || isFinishing()) return;
        ActivityManager.RunningAppProcessInfo info = new ActivityManager.RunningAppProcessInfo();
        ActivityManager.getMyMemoryState(info);
        boolean ready =
                top
                        && hasWindowFocus()
                        && getWindow().getDecorView().isShown()
                        && info.importance
                                == ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND;
        if (!ready || !observed) {
            observed = ready;
            startup.postDelayed(this::waitForFocus, 400);
            return;
        }
        started = true;
        Log.i(probeTag(), "Foreground probe started importance=" + info.importance);
        beginProbe();
    }

    @Override
    public void onDestroy() {
        startup.removeCallbacksAndMessages(null);
        super.onDestroy();
    }
}
