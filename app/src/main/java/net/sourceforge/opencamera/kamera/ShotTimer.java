package net.sourceforge.opencamera.kamera;

import android.app.Activity;
import android.widget.Toast;

import java.util.Locale;

/** Geçici ölçüm: bir fotoğrafın hangi adımda ne kadar sürdüğünü gösterir (yavaşlığın kaynağını bulmak için). */
public final class ShotTimer {
    private static volatile long press, captured, ready, mergeStart, mergeEnd;
    private static volatile int frames;

    private ShotTimer() {
    }

    private static long now() {
        return System.currentTimeMillis();
    }

    public static void press() {
        press = now();
        captured = ready = mergeStart = mergeEnd = 0;
        frames = 0;
    }

    public static void captured(int n) {
        if( press != 0 && captured == 0 ) {
            captured = now();
            frames = n;
        }
    }

    public static void ready() {
        if( press != 0 && ready == 0 )
            ready = now();
    }

    public static void mergeStart() {
        if( press != 0 )
            mergeStart = now();
    }

    public static void mergeEnd() {
        if( press != 0 )
            mergeEnd = now();
    }

    private static String sec(long ms) {
        return String.format(Locale.US, "%.1f", ms / 1000f).replace('.', ',') + " sn";
    }

    /** Fotoğraf kaydedilip küçük resim güncellenince. */
    public static void saved(Activity activity) {
        if( press == 0 )
            return;
        long end = now();
        StringBuilder sb = new StringBuilder();
        sb.append(frames <= 1 ? "1 kare" : frames + " kare");
        if( captured != 0 )
            sb.append("\nÇekim: ").append(sec(captured - press));
        if( ready != 0 )
            sb.append("\nYeni çekime hazır: ").append(sec(ready - press));
        if( mergeStart != 0 && mergeEnd != 0 )
            sb.append("\nBirleştirme: ").append(sec(mergeEnd - mergeStart));
        if( mergeStart != 0 && captured != 0 )
            sb.append("\nSırada bekleme: ").append(sec(mergeStart - captured));
        sb.append("\nFotoğraf hazır: ").append(sec(end - press));
        press = 0;
        final String text = sb.toString();
        activity.runOnUiThread(() -> Toast.makeText(activity, text, Toast.LENGTH_LONG).show());
    }
}
