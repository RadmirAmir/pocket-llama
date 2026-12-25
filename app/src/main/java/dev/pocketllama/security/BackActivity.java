package dev.pocketllama.security;

import android.app.Activity;
import android.content.Context;
import android.os.Build;
import android.window.OnBackInvokedCallback;
import android.window.OnBackInvokedDispatcher;

import dev.pocketllama.I18n;

/**
 * One handler per screen on both sides of the Android 13 back API change. Screens with no internal
 * navigation keep the platform default.
 */
abstract class BackActivity extends Activity {
    private Runnable action;
    private Runnable unregister;

    @Override
    protected final void attachBaseContext(Context base) {
        I18n.initialize(base);
        super.attachBaseContext(I18n.wrap(base));
    }

    protected final void interceptBack(Runnable action) {
        if (this.action != null) throw new IllegalStateException("Back action already installed");
        this.action = action;
        if (Build.VERSION.SDK_INT >= 33) unregister = Api33.register(this, action);
    }

    // API 29–32 dispatch Back here. Newer releases use the registered window callback above.
    @android.annotation.SuppressLint("GestureBackNavigation")
    @SuppressWarnings("deprecation")
    @Override
    public final void onBackPressed() {
        if (action == null) super.onBackPressed();
        else action.run();
    }

    @Override
    protected void onDestroy() {
        if (unregister != null) unregister.run();
        super.onDestroy();
    }

    @android.annotation.TargetApi(33)
    private static final class Api33 {
        private static Runnable register(Activity screen, Runnable action) {
            OnBackInvokedDispatcher dispatcher = screen.getOnBackInvokedDispatcher();
            OnBackInvokedCallback callback = action::run;
            dispatcher.registerOnBackInvokedCallback(
                    OnBackInvokedDispatcher.PRIORITY_DEFAULT, callback);
            return () -> dispatcher.unregisterOnBackInvokedCallback(callback);
        }
    }
}
