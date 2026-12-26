package dev.pocketllama.test.window;

import android.accessibilityservice.AccessibilityServiceInfo;
import android.app.Activity;
import android.app.Instrumentation;
import android.app.UiAutomation;
import android.graphics.Rect;
import android.os.Build;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.accessibility.AccessibilityNodeInfo;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

/**
 * Test-only observer in a separate UID on disposable API 29 and 36 emulators. Do not inject touches
 * or modify any fields. The host exercises the real toolbar and system keyboard.
 */
public final class ChatWindowProbe extends Instrumentation {
    private String target =
            Build.VERSION.SDK_INT == 29
                    ? "dev.pocketllama.test.minapi"
                    : "dev.pocketllama.preview.ci410";
    private String state;
    private boolean nav, focused, selection, caret, original, replacement, skipped, tabbed;
    private int count, missing;
    private boolean web, composer, editor, enabled, toolbar, input, editable, visibleInput;
    private final Rect bounds = new Rect();

    @Override
    public void onCreate(Bundle args) {
        super.onCreate(args);
        if (args != null && "community".equals(args.getString("edition")))
            target = "dev.pocketllama.community";
        start();
    }

    @Override
    public void onStart() {
        Bundle result = new Bundle();
        try {
            // A real accessibility client stays attached while a new WebView is created.
            // The host drives navigation. Only this temporary observer UID owns the mailbox.
            UiAutomation ui = getUiAutomation();
            File folder = getContext().getFilesDir();
            for (int serial = 0; serial <= 120; serial++) {
                String request = await(folder, serial);
                if ("stop".equals(request)) {
                    finish(Activity.RESULT_OK, result);
                    return;
                }
                if (!request.matches(
                        "(full|compact|tab)-(nav|new|saved|edited|back|typing|append|end)"))
                    throw new IOException();
                state = request.substring(request.indexOf('-') + 1);
                String response =
                        locate(ui, request.startsWith("compact-"), request.startsWith("tab-"));
                File temporary = new File(folder, "temp");
                Files.write(temporary.toPath(), response.getBytes(StandardCharsets.UTF_8));
                if (!temporary.renameTo(new File(folder, "answer-" + serial)))
                    throw new IOException();
            }
            throw new IOException();
        } catch (Exception e) {
            result.putString("probeError", e.getClass().getSimpleName());
            finish(Activity.RESULT_CANCELED, result);
        }
    }

    private static String await(File directory, int serial) throws IOException {
        String prefix = "request-" + serial + "-";
        long end = SystemClock.elapsedRealtime() + 90000;
        while (SystemClock.elapsedRealtime() < end) {
            String[] files = directory.list();
            if (files == null) throw new IOException();
            for (String name : files)
                if (name.startsWith(prefix)) return name.substring(prefix.length());
            SystemClock.sleep(100);
        }
        throw new IOException();
    }

    private String locate(UiAutomation ui, boolean compact, boolean tab) {
        nav = web = composer = editor = enabled = toolbar = input = editable = visibleInput = false;
        focused = selection = caret = original = replacement = skipped = tabbed = false;
        AccessibilityServiceInfo info = ui.getServiceInfo();
        int initialFlags = info.flags;
        info.flags |= AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS;
        if (compact) info.flags &= ~AccessibilityServiceInfo.FLAG_INCLUDE_NOT_IMPORTANT_VIEWS;
        else info.flags |= AccessibilityServiceInfo.FLAG_INCLUDE_NOT_IMPORTANT_VIEWS;
        if (info.flags != initialFlags) ui.setServiceInfo(info);
        long deadline = SystemClock.elapsedRealtime() + (tab ? 550 : 6000);
        boolean found;
        do {
            if (Build.VERSION.SDK_INT >= 34) ui.clearCache();
            count = missing = 0;
            // Chromium creates virtual views on demand. Query input focus
            // directly after Tab if the form is missing from the tree.
            AccessibilityNodeInfo root = ui.getRootInActiveWindow();
            found = visit(root, 0);
            if (!found && web && root != null && !"nav".equals(state) && !"back".equals(state)) {
                AccessibilityNodeInfo focused = ui.findFocus(AccessibilityNodeInfo.FOCUS_INPUT);
                if (focused != null && focused.getWindowId() == root.getWindowId())
                    found = visit(focused, 0);
            }
            if (found) break;
            SystemClock.sleep(200);
        } while (SystemClock.elapsedRealtime() < deadline);
        // Never send text, resource IDs, a window dump or a PIN to the host log.
        String trace =
                "nodes="
                        + count
                        + " missing="
                        + missing
                        + " web="
                        + web
                        + " nav="
                        + nav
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
                        + visibleInput
                        + " focused="
                        + focused
                        + " selection="
                        + selection
                        + " caret="
                        + caret
                        + " original="
                        + original
                        + " replacement="
                        + replacement
                        + " prefix="
                        + skipped
                        + " tabbed="
                        + tabbed;
        return trace + "\n" + (found ? bounds.toShortString() : "absent");
    }

    private boolean visit(AccessibilityNodeInfo node, int depth) {
        if (node == null) {
            missing++;
            return false;
        }
        if (++count > 256 || depth > 32 || !target.equals(String.valueOf(node.getPackageName())))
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
        // The WebView bundled with Android 10 can publish the label without a view ID.
        boolean tab = "navChat".equalsIgnoreCase(id) || labelled(node, "Chat", "Чат");
        nav |= tab;
        if (node.isVisibleToUser()) {
            if ("nav".equals(state)) {
                if (tab && node.isEnabled() && visible(node)) return true;
            } else if ("back".equals(state)) {
                if (("back".equals(id) || labelled(node, "Back to recordings", "Назад к записям"))
                        && node.isEnabled()
                        && visible(node)) return true;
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
            if (visit(
                    Build.VERSION.SDK_INT >= 33 ? node.getChild(i, 0) : node.getChild(i),
                    depth + 1)) return true;
        return false;
    }

    private static boolean labelled(AccessibilityNodeInfo node, String en, String ru) {
        if (Build.VERSION.SDK_INT != 29 || node.isEditable() || node.isPassword()) return false;
        String description = String.valueOf(node.getContentDescription());
        String text = String.valueOf(node.getText());
        return en.equalsIgnoreCase(description)
                || ru.equalsIgnoreCase(description)
                || en.equalsIgnoreCase(text)
                || ru.equalsIgnoreCase(text);
    }

    private boolean expectedText(AccessibilityNodeInfo node) {
        // Older automation clients have no clearCache. Refresh the editor
        // after each real keystroke, without replacing or injecting its value.
        if (Build.VERSION.SDK_INT < 34 && !node.refresh()) return false;
        focused = node.isFocused();
        int start = node.getTextSelectionStart(), end = node.getTextSelectionEnd();
        selection = start >= 0 && end >= 0 && start != end;
        caret = start == 6 && end == 6;
        String text = String.valueOf(node.getText());
        original = matches(text, "chat42");
        replacement = matches(text, "x");
        skipped = matches(text, "xchat42");
        tabbed = text.indexOf('\t') >= 0;
        if ("new".equals(state)) return true;
        if ("typing".equals(state)) return focused;
        if ("append".equals(state)) return focused && original;
        if ("end".equals(state)) return focused && original && caret;
        return "saved".equals(state) ? original : matches(text, "chat42x");
    }

    private static boolean matches(String text, String expected) {
        // WebView may expose the accessible name along with the value.
        return text.equals(expected) || text.startsWith(expected + ", ");
    }

    private boolean visible(AccessibilityNodeInfo node) {
        node.getBoundsInScreen(bounds);
        return !bounds.isEmpty();
    }
}
