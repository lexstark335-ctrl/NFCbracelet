package io.sunset.heartprobe;

import android.accessibilityservice.AccessibilityServiceInfo;
import android.app.Activity;
import android.app.Instrumentation;
import android.app.UiAutomation;
import android.graphics.Rect;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.InputDevice;
import android.view.MotionEvent;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import java.util.concurrent.atomic.AtomicReference;

/** Observes the real signed app from a separate, disposable emulator instrumentation package. */
public final class EffectProbe extends Instrumentation {
    private static final String APP = "io.sunset.heartpair";
    private static final String[] NAMES = {"心跳涟漪", "双心相遇", "粉色情书"};
    private final AtomicReference<String> observed = new AtomicReference<>();
    private volatile boolean setup;
    private Bundle args;

    @Override public void onCreate(Bundle arguments) {
        super.onCreate(arguments);
        args = arguments;
        start();
    }

    private void inspect(String label) {
        for (String name : NAMES) {
            if (label.contains(name) && label.contains("想你")) observed.set(name);
        }
        if (label.contains("先和对方交换配对码") || label.equals("返回相册")) setup = true;
    }

    private void inspectTree(AccessibilityNodeInfo node) {
        if (node == null) return;
        inspect(String.valueOf(node.getText()));
        inspect(String.valueOf(node.getContentDescription()));
        for (int i = 0; i < node.getChildCount(); i++) inspectTree(node.getChild(i));
    }

    private static boolean isHeartLabel(CharSequence value) {
        return "心动".contentEquals(String.valueOf(value).trim())
                || "心动 💓".contentEquals(String.valueOf(value).trim());
    }

    // getRootInActiveWindow() can return the Activity before Chromium exposes its virtual descendants.
    private static boolean hasSendTarget(AccessibilityNodeInfo node, int x, int y) {
        if (node == null) return false;
        if (isHeartLabel(node.getText()) || isHeartLabel(node.getContentDescription())) {
            Rect bounds = new Rect();
            node.getBoundsInScreen(bounds);
            if (bounds.contains(x, y)) return true;
        }
        for (int i = 0; i < node.getChildCount(); i++) {
            if (hasSendTarget(node.getChild(i), x, y)) return true;
        }
        return false;
    }

    private void tap(UiAutomation ui, int x, int y) {
        long start = SystemClock.uptimeMillis();
        for (int action : new int[]{MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP}) {
            MotionEvent event = MotionEvent.obtain(start, SystemClock.uptimeMillis(), action, x, y, 0);
            event.setSource(InputDevice.SOURCE_TOUCHSCREEN);
            try {
                if (!ui.injectInputEvent(event, true)) throw new AssertionError("Touch injection failed");
            } finally {
                event.recycle();
            }
            SystemClock.sleep(45);
        }
    }

    @Override public void onStart() {
        Bundle result = new Bundle();
        try {
            UiAutomation ui = getUiAutomation();
            AccessibilityServiceInfo service = ui.getServiceInfo();
            service.flags |= AccessibilityServiceInfo.FLAG_INCLUDE_NOT_IMPORTANT_VIEWS;
            service.eventTypes = AccessibilityEvent.TYPES_ALL_MASK;
            service.feedbackType |= AccessibilityServiceInfo.FEEDBACK_SPOKEN;
            service.notificationTimeout = 0;
            ui.setServiceInfo(service);
            ui.setOnAccessibilityEventListener(event -> {
                if (!APP.contentEquals(String.valueOf(event.getPackageName()))) return;
                inspect(event.getText().toString() + " " + event.getContentDescription());
                AccessibilityNodeInfo source = event.getSource();
                if (source != null) {
                    inspect(String.valueOf(source.getText()));
                    inspect(String.valueOf(source.getContentDescription()));
                }
            });
            int x = Integer.parseInt(args.getString("x"));
            int y = Integer.parseInt(args.getString("y"));
            long ready = SystemClock.uptimeMillis() + 6000;
            boolean found = false;
            do {
                ui.clearCache();
                AccessibilityNodeInfo root = ui.getRootInActiveWindow();
                found = root != null && APP.contentEquals(String.valueOf(root.getPackageName()))
                        && hasSendTarget(root, x, y);
                if (found) break;
                SystemClock.sleep(80);
            } while (SystemClock.uptimeMillis() < ready);
            if (!found) throw new AssertionError("Send button was not accessible at the requested tap position");
            boolean accepted = "accepted".equals(args.getString("expect"));
            setup = false;
            observed.set(null);
            tap(ui, x, y);
            long until = SystemClock.uptimeMillis() + (accepted ? 4500 : 2200);
            do {
                ui.clearCache();
                inspectTree(ui.getRootInActiveWindow());
                if (accepted && observed.get() != null) break;
                SystemClock.sleep(80);
            } while (SystemClock.uptimeMillis() < until);
            if (accepted ? observed.get() == null : observed.get() != null || !setup)
                throw new AssertionError("Unexpected effect or setup transition: " + observed.get() + "/" + setup);
            result.putString("heart_probe", accepted ? "accepted/" + observed.get() : "rejected/no effect");
            finish(Activity.RESULT_OK, result);
        } catch (Throwable failure) {
            result.putString("heart_probe_error", failure.toString());
            finish(Activity.RESULT_CANCELED, result);
        }
    }
}
