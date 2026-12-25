package dev.pocketllama.security;

import android.app.AlertDialog;
import android.os.Bundle;
import android.view.*;

import java.util.*;

/** Native opaque gate covers every sensitive screen before any store or WebView is initialized. */
public abstract class SecureActivity extends BackActivity {
    private boolean initialized, resumed;
    private AlertDialog currentDialog;
    private Bundle restored;
    private final List<Runnable> deferred = new ArrayList<>();

    @Override
    public final void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        restored = state;
        GateSession.register(this);
    }

    protected abstract void onSecureCreate(Bundle state);

    @Override
    protected void onDestroy() {
        dismissSecureDialog();
        GateSession.unregister(this);
        synchronized (deferred) {
            deferred.clear();
        }
        super.onDestroy();
    }

    // Dialogs own separate windows. Protect them before the first frame and
    // discard editable excerpts and pending confirmations as soon as we lock.
    protected final void showSecureDialog(AlertDialog next) {
        if (isFinishing() || isDestroyed() || !GateSession.isOpen()) return;
        dismissSecureDialog();
        Window window = next.getWindow();
        if (window == null) return;
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        currentDialog = next;
        next.setOnDismissListener(
                ignored -> {
                    if (currentDialog == next) currentDialog = null;
                });
        next.show();
    }

    private void dismissSecureDialog() {
        AlertDialog previous = currentDialog;
        currentDialog = null;
        if (previous != null) previous.dismiss();
    }

    protected final void secureBack(Runnable action) {
        interceptBack(
                () -> {
                    if (!GateSession.isOpen()) {
                        lockNow();
                        return;
                    }
                    if (resumed && !isFinishing()) action.run();
                });
    }

    protected final boolean secureInitialized() {
        return initialized;
    }

    @Override
    protected void onResume() {
        super.onResume();
        resumed = true;
        if (!GateSession.isOpen() || !Vault.ready(this)) {
            hideForLock();
            GateSession.show(this);
            return;
        }
        if (!initialized) {
            onSecureCreate(restored);
            initialized = true;
            restored = null;
        }
        View content = findViewById(android.R.id.content);
        if (content != null) content.setVisibility(View.VISIBLE);
        ArrayList<Runnable> work;
        synchronized (deferred) {
            work = new ArrayList<>(deferred);
            deferred.clear();
        }
        for (Runnable r : work) r.run();
    }

    @Override
    protected void onPause() {
        resumed = false;
        super.onPause();
    }

    protected void onVaultLocked() {}

    public final void hideForLock() {
        dismissSecureDialog();
        onVaultLocked();
        View content = findViewById(android.R.id.content);
        if (content != null) content.setVisibility(View.INVISIBLE);
    }

    protected final boolean deferResult(Runnable r) {
        if (initialized && GateSession.isOpen()) return false;
        synchronized (deferred) {
            deferred.add(r);
        }
        return true;
    }

    public final void lockNow() {
        GateSession.lock();
        if (resumed) GateSession.show(this);
    }
}
