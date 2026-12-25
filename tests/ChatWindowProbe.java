package dev.pocketllama.test.window;

import android.accessibilityservice.AccessibilityServiceInfo;
import android.app.Activity;
import android.app.Instrumentation;
import android.app.UiAutomation;
import android.graphics.Rect;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.accessibility.AccessibilityNodeInfo;

/**
 * Test-only observer in a separate UID on the disposable API 36 emulator. Do not inject touches or
 * modify any fields. The host exercises the real toolbar and system keyboard.
 */
public final class ChatWindowProbe extends Instrumentation {
    private static final String TARGET = "dev.pocketllama.preview.mobile17";
    private String state;
    private boolean compact;
    private int count, missing;
    private boolean web, composer, editor, enabled, toolbar, input, editable, visibleInput;
    private final Rect bounds = new Rect();

    @Override
    public void onCreate(Bundle args) {
        super.onCreate(args);
        state = args.getString("state", "");
        compact = "compact".equals(args.getString("tree"));
        start();
    }

    @Override
    public void onStart() {
        Bundle result = new Bundle();
        boolean ok = false;
        try {
            if (!("new".equals(state)
                    || "saved".equals(state)
                    || "edited".equals(state)
                    || "back".equals(state))) throw new IllegalArgumentException();
            UiAutomation ui = getUiAutomation();
            AccessibilityServiceInfo info = ui.getServiceInfo();
            info.flags |= AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS;
            if (compact) info.flags &= ~AccessibilityServiceInfo.FLAG_INCLUDE_NOT_IMPORTANT_VIEWS;
            else info.flags |= AccessibilityServiceInfo.FLAG_INCLUDE_NOT_IMPORTANT_VIEWS;
            ui.setServiceInfo(info);
            long deadline = SystemClock.elapsedRealtime() + 12000;
            // Keep one service connected as Chromium initializes its virtual tree.
            // Request individual descendants, so an incomplete prefetch is not definitive.
            do {
                ui.clearCache();
                count = 0;
                missing = 0;
                if (visit(ui.getRootInActiveWindow(), 0)) {
                    result.putString("pocketBounds", bounds.toShortString());
                    ok = true;
                    break;
                }
                SystemClock.sleep(200);
            } while (SystemClock.elapsedRealtime() < deadline);
        } catch (RuntimeException error) {
            result.putString("probeError", error.getClass().getSimpleName());
        }
        result.putString(
                "pocketTrace",
                "nodes="
                        + count
                        + " missing="
                        + missing
                        + " web="
                        + web
                        + " toolbar="
                        + toolbar
                        + " composer="
                        + composer
                        + " editor="
                        + editor
                        + " enabled="
                        + enabled
                        + " input="
                        + input
                        + " editable="
                        + editable
                        + " visible="
                        + visibleInput);
        finish(ok ? Activity.RESULT_OK : Activity.RESULT_CANCELED, result);
    }

    private boolean visit(AccessibilityNodeInfo node, int depth) {
        if (node == null) {
            missing++;
            return false;
        }
        if (++count > 256 || depth > 32 || !TARGET.equals(String.valueOf(node.getPackageName())))
            return false;
        String id = node.getViewIdResourceName();
        if (id != null) id = id.substring(id.lastIndexOf('/') + 1);
        String name = String.valueOf(node.getClassName());
        web |= name.endsWith("WebView");
        composer |= "composer".equals(id);
        toolbar |= "back".equals(id);
        if ("input".equals(id) || (id == null && name.endsWith("EditText"))) {
            input = true;
            editable |= node.isEditable();
            visibleInput |= node.isVisibleToUser();
        }
        if (node.isVisibleToUser()) {
            if ("back".equals(state)) {
                if ("back".equals(id) && node.isEnabled() && visible(node)) return true;
            } else if (name.endsWith("EditText")
                    && ("input".equals(id) || id == null)
                    && node.isEditable()
                    && !node.isPassword()) {
                editor = true;
                enabled |= node.isEnabled();
                if (node.isEnabled() && visible(node) && expectedText(node)) return true;
            }
        }
        for (int i = 0; i < node.getChildCount() && count < 256; i++)
            if (visit(node.getChild(i, 0), depth + 1)) return true;
        return false;
    }

    private boolean expectedText(AccessibilityNodeInfo node) {
        if ("new".equals(state)) return true;
        String expected = "saved".equals(state) ? "chat42" : "chat42x";
        String text = String.valueOf(node.getText());
        // WebView may expose the accessible name along with the value.
        return text.equals(expected) || text.startsWith(expected + ", ");
    }

    private boolean visible(AccessibilityNodeInfo node) {
        node.getBoundsInScreen(bounds);
        return !bounds.isEmpty();
    }
}
