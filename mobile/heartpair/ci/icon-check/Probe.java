package io.sunset.iconqa;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.drawable.AdaptiveIconDrawable;
import android.graphics.drawable.Drawable;
import android.os.Bundle;
import java.io.FileOutputStream;

public final class Probe extends Instrumentation {
    @Override public void onCreate(Bundle args) {
        super.onCreate(args);
        start();
    }

    private static Bitmap render(Drawable icon, int size) {
        Bitmap bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
        icon.setBounds(0, 0, size, size);
        icon.draw(new Canvas(bitmap));
        return bitmap;
    }

    @Override public void onStart() {
        Bundle result = new Bundle();
        try {
            Context context = getTargetContext();
            String pkg = "io.sunset.heartpair";
            PackageManager pm = context.getPackageManager();
            ResolveInfo resolved = pm.resolveActivity(new Intent(Intent.ACTION_MAIN)
                    .addCategory(Intent.CATEGORY_LAUNCHER).setPackage(pkg), 0);
            if (resolved == null || !pkg.equals(resolved.activityInfo.packageName))
                throw new AssertionError("Launcher entry missing");
            Drawable icon = resolved.loadIcon(pm);
            if (!(icon instanceof AdaptiveIconDrawable))
                throw new AssertionError("Launcher did not load an adaptive icon: " + icon);
            AdaptiveIconDrawable adaptive = (AdaptiveIconDrawable) icon;
            if (adaptive.getForeground() == null || adaptive.getBackground() == null || adaptive.getMonochrome() == null)
                throw new AssertionError("An adaptive or themed layer is missing");
            int notificationIcon = pm.getResourcesForApplication(pkg).getIdentifier("ic_heart", "drawable", pkg);
            if (notificationIcon == 0 || notificationIcon == resolved.activityInfo.applicationInfo.icon)
                throw new AssertionError("Launcher and notification icons must be separate");
            Bitmap image = render(icon, 192);
            int berry = 0, rose = 0, blush = 0;
            for (int y = 0; y < image.getHeight(); y++) {
                for (int x = 0; x < image.getWidth(); x++) {
                    int c = image.getPixel(x, y);
                    if (Color.alpha(c) < 220) continue;
                    int r = Color.red(c), g = Color.green(c), b = Color.blue(c);
                    if (r > 100 && r < 177 && g < 86 && b > g + 19) berry++;
                    if (r >= 185 && r < 239 && g < 150 && b > g + 20) rose++;
                    if (r >= 236 && g >= 176 && b > g + 3) blush++;
                }
            }
            if (berry < 450 || rose < 450 || blush < 3000)
                throw new AssertionError("Unexpected launcher colors: " + berry + "," + rose + "," + blush);
            Bitmap mono = render(adaptive.getMonochrome(), 108);
            int opaque = 0, clear = 0;
            for (int y = 0; y < 108; y++) for (int x = 0; x < 108; x++) {
                int a = Color.alpha(mono.getPixel(x, y));
                if (a >= 220) opaque++;
                if (a <= 15) clear++;
            }
            if (opaque < 300 || clear < 300) throw new AssertionError("Monochrome shape lost its transparent openings");
            try (FileOutputStream out = context.openFileOutput("launcher-icon.png", Context.MODE_PRIVATE)) {
                image.compress(Bitmap.CompressFormat.PNG, 100, out);
            }
            result.putString("summary", "Pink adaptive launcher icon: two heart colors, pale pink background, themed silhouette, separate notification icon");
            finish(Activity.RESULT_OK, result);
        } catch (Throwable failure) {
            result.putString("failure", failure.toString());
            finish(Activity.RESULT_CANCELED, result);
        }
    }
}
