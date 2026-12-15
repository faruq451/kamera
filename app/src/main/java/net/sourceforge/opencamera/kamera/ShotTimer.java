package net.sourceforge.opencamera.kamera;

import android.app.Activity;
import android.content.Context;
import android.os.Build;
import android.widget.Toast;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/** Geçici ölçüm: her fotoğrafın adım adım süresini ve çekim ayrıntılarını bir kayıt dosyasına yazar.
 *  Kayıt, Ayarlar → Genel → Çekim kaydı'ndan görülüp kopyalanır.
 */
public final class ShotTimer {
    private static final String FILE = "kamera_cekim_kaydi.txt";
    private static final int MAX_BYTES = 64 * 1024;

    private static volatile long press, captured, ready, mergeStart, mergeEnd;
    private static volatile int frames;
    private static volatile long quickThumb;
    private static volatile boolean quickClaimed;
    private static volatile String context = "";
    private static final java.util.LinkedHashMap<String, Long> stages = new java.util.LinkedHashMap<>();
    private static volatile String note = "";

    private ShotTimer() {
    }

    private static long now() {
        return System.currentTimeMillis();
    }

    /** @param ctx çekim ayrıntıları (kamera, mod, akıllı fotoğraf, sahne) */
    public static void press(String ctx) {
        press = now();
        captured = ready = mergeStart = mergeEnd = quickThumb = 0;
        quickClaimed = false;
        frames = 0;
        context = ctx == null ? "" : ctx;
        synchronized( stages ) {
            stages.clear();
        }
        note = "";
        extra = "";
    }

    public static long pressTime() {
        return press;
    }

    /** Uygulama açıldığından beri gelen toplam kare (çekimler üst üste binse de doğru sayar). */
    private static volatile long totalFrames;

    public static long totalFrames() {
        return totalFrames;
    }

    public static void captured(int n) {
        // çok kareli çekimde kareler tek tek gelebilir: sayıyı topla, süreyi son kareye göre al
        totalFrames += n;
        if( press != 0 ) {
            captured = now();
            frames += n;
        }
    }

    /** Bu çekim için hızlı küçük resim bir kez yapılır. */
    public static synchronized boolean claimQuickThumb() {
        if( press == 0 || quickClaimed )
            return false;
        quickClaimed = true;
        return true;
    }

    public static void quickThumb() {
        if( press != 0 && quickThumb == 0 )
            quickThumb = now();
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

    /** Birleştirmenin alt adımı (aynı adım birden çok kez olursa toplanır). */
    public static void stage(String name, long ms) {
        if( press == 0 )
            return;
        synchronized( stages ) {
            Long old = stages.get(name);
            stages.put(name, (old == null ? 0 : old) + ms);
        }
    }

    private static volatile String extra = "";

    public static void extra(String e) {
        if( press != 0 )
            extra = e;
    }

    public static void note(String n) {
        if( press != 0 )
            note = n;
    }

    private static String sec(long ms) {
        return String.format(Locale.US, "%.1f", ms / 1000f).replace('.', ',') + " sn";
    }

    /** Fotoğraf kaydedilip küçük resim güncellenince. */
    public static void saved(Activity activity) {
        if( press == 0 )
            return;
        long end = now();
        long total = end - press;
        StringBuilder sb = new StringBuilder();
        sb.append("— ").append(new SimpleDateFormat("dd.MM HH:mm:ss", Locale.US).format(new Date(press))).append('\n');
        sb.append(context);
        sb.append("Süre: ").append(frames <= 1 ? "1 kare" : frames + " kare");
        if( captured != 0 )
            sb.append(" · çekim ").append(sec(captured - press));
        if( ready != 0 )
            sb.append(" · yeni çekime hazır ").append(sec(ready - press));
        if( quickThumb != 0 )
            sb.append(" · küçük resim ").append(sec(quickThumb - press));
        if( mergeStart != 0 && captured != 0 )
            sb.append(" · sırada bekleme ").append(sec(mergeStart - captured));
        if( mergeStart != 0 && mergeEnd != 0 )
            sb.append(" · birleştirme ").append(sec(mergeEnd - mergeStart));
        if( mergeEnd != 0 )
            sb.append(" · kaydetme ").append(sec(end - mergeEnd));
        sb.append(" · toplam ").append(sec(total)).append("\n");
        synchronized( stages ) {
            if( !stages.isEmpty() || !note.isEmpty() ) {
                sb.append("Birleştirme ayrıntısı:");
                if( !note.isEmpty() )
                    sb.append(" ").append(note);
                for(java.util.Map.Entry<String, Long> e : stages.entrySet())
                    sb.append(" · ").append(e.getKey()).append(" ").append(sec(e.getValue()));
                sb.append("\n");
            }
        }
        if( !extra.isEmpty() )
            sb.append(extra).append("\n");
        sb.append("\n");
        press = 0;
        final String entry = sb.toString();
        final Context app = activity.getApplicationContext();
        new Thread(() -> append(app, entry)).start();
        final String toast = (frames <= 1 ? "1 kare" : frames + " kare") + " · " + sec(total) + " (kayda eklendi)";
        // (ölçüm kaydı sessizce tutulur; ekranda bildirim göstermez)
    }

    private static synchronized void append(Context c, String entry) {
        File f = new File(c.getFilesDir(), FILE);
        try {
            if( f.exists() && f.length() > MAX_BYTES ) {
                // eskileri at: son yarıyı tut
                String all = new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
                int cut = all.indexOf("— ", all.length() / 2);
                all = cut > 0 ? all.substring(cut) : "";
                try(FileOutputStream out = new FileOutputStream(f, false)) {
                    out.write(all.getBytes(StandardCharsets.UTF_8));
                }
            }
            try(FileOutputStream out = new FileOutputStream(f, true)) {
                out.write(entry.getBytes(StandardCharsets.UTF_8));
            }
        }
        catch(IOException e) {
            // kayıt tutulamadı: ölçüm isteğe bağlı, uygulamayı etkilemesin
        }
    }

    /** Kayıt metni (en yeni en üstte değil, çekim sırasıyla). */
    /** Tek satırlık olay (ör. deklanşör neden beklemede). */
    public static void event(Context c, String text) {
        append(c.getApplicationContext(), "• " + new java.text.SimpleDateFormat("dd.MM HH:mm:ss", java.util.Locale.US).format(new java.util.Date()) + " " + text + "\n");
    }

    /** Uygulama çökerse hatanın ayrıntısı da kayda yazılır (Ayarlar → Gelişmiş → Çekim kaydı'ndan kopyalanabilir). */
    public static void installCrashLog(Context context) {
        final Context app = context.getApplicationContext();
        final Thread.UncaughtExceptionHandler prev = Thread.getDefaultUncaughtExceptionHandler();
        if( prev != null && prev.getClass().getName().startsWith(ShotTimer.class.getName()) )
            return;
        Thread.setDefaultUncaughtExceptionHandler(new Thread.UncaughtExceptionHandler() {
            @Override
            public void uncaughtException(Thread t, Throwable e) {
                try {
                    java.io.StringWriter sw = new java.io.StringWriter();
                    e.printStackTrace(new java.io.PrintWriter(sw));
                    String trace = sw.toString();
                    if( trace.length() > 4000 )
                        trace = trace.substring(0, 4000);
                    append(app, "!! ÇÖKME (" + new java.text.SimpleDateFormat("dd.MM HH:mm:ss", java.util.Locale.US).format(new java.util.Date())
                            + ", iş parçacığı " + t.getName() + ")\n" + trace + "\n");
                }
                catch(Throwable ignored) {
                }
                if( prev != null )
                    prev.uncaughtException(t, e);
            }
        });
    }

    public static synchronized String read(Context c) {
        File f = new File(c.getFilesDir(), FILE);
        if( !f.exists() )
            return "";
        try {
            return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
        }
        catch(IOException e) {
            return "";
        }
    }

    public static synchronized void clear(Context c) {
        File f = new File(c.getFilesDir(), FILE);
        //noinspection ResultOfMethodCallIgnored
        f.delete();
    }

    /** Kopyalanan metnin başına: cihaz ve sürüm. */
    public static String header(String version) {
        return "Kamera çekim kaydı · sürüm " + version + "\n"
                + "Cihaz: " + Build.MANUFACTURER + " " + Build.MODEL + " · Android " + Build.VERSION.RELEASE + " (API " + Build.VERSION.SDK_INT + ")\n\n";
    }
}
