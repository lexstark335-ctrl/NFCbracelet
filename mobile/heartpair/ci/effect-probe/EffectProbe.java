package io.sunset.heartprobe;

import android.app.Activity;
import android.app.Instrumentation;
import android.app.UiAutomation;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.InputDevice;
import android.view.MotionEvent;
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
        inspect(String.valueOf(node.getText()) + " " + node.getContentDescription());
        for (int i = 0; i < node.getChildCount(); i++) inspectTree(node.getChild(i));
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
            ui.setOnAccessibilityEventListener(event -> {
                if (APP.contentEquals(String.valueOf(event.getPackageName())))
                    inspect(event.getText().toString() + " " + event.getContentDescription());
            });
            long ready = SystemClock.uptimeMillis() + 6000;
            AccessibilityNodeInfo root;
            do {
                root = ui.getRootInActiveWindow();
                if (root != null && APP.contentEquals(String.valueOf(root.getPackageName()))) break;
                SystemClock.sleep(80);
            } while (SystemClock.uptimeMillis() < ready);
            if (root == null || !APP.contentEquals(String.valueOf(root.getPackageName())))
                throw new AssertionError("Album is not the active window");
            boolean accepted = "accepted".equals(args.getString("expect"));
            tap(ui, Integer.parseInt(args.getString("x")), Integer.parseInt(args.getString("y")));
            long until = SystemClock.uptimeMillis() + (accepted ? 4500 : 2200);
            do {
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
