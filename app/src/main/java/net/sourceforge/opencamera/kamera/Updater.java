package net.sourceforge.opencamera.kamera;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.preference.PreferenceManager;
import android.provider.Settings;
import android.util.Log;
import android.widget.Toast;

import androidx.core.content.FileProvider;

import net.sourceforge.opencamera.MyDebug;
import net.sourceforge.opencamera.R;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Uygulama içi güncelleme. Açılışta GitHub'daki "son-surum" sürümünün surum.json dosyasına
 *  bakar; daha yeni bir derleme varsa sorar, APK'yı indirir ve Android'in kurulum ekranını açar.
 *  (Android, mağaza dışı uygulamaların kendini sessizce güncellemesine izin vermez: son adımda
 *  "Güncelle" onayı her zaman kullanıcıdan istenir.)
 */
public class Updater {
    private static final String TAG = "KameraUpdater";
    private static final String BASE_URL = "https://github.com/faruq451/kamera/releases/download/son-surum/";
    private static final String PREF_LAST_CHECK = "kamera_update_last_check";
    private static final long CHECK_INTERVAL_MS = 5 * 60 * 1000L;
    private static final int TIMEOUT_MS = 15000;

    /** "Sonra" denen sürüm; uygulama kapanana kadar tekrar sorulmaz. */
    private static int skippedVersion = -1;

    private final Activity activity;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private volatile boolean busy;
    private File pendingApk; // indirildi, kurulum izni bekleniyor

    public Updater(Activity activity) {
        this.activity = activity;
    }

    public void onResume() {
        if( pendingApk != null && canInstall() ) {
            File apk = pendingApk;
            pendingApk = null;
            install(apk);
            return;
        }
        maybeCheck();
    }

    /** Ayarlardaki "Güncellemeleri denetle": beklemeden ve "Sonra" denmiş sürümü de sorar. */
    public void checkNow() {
        if( busy )
            return;
        Toast.makeText(activity, "Denetleniyor…", Toast.LENGTH_SHORT).show();
        check(true);
    }

    private void maybeCheck() {
        if( busy )
            return;
        SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(activity);
        long now = System.currentTimeMillis();
        if( now - prefs.getLong(PREF_LAST_CHECK, 0) < CHECK_INTERVAL_MS )
            return;
        check(false);
    }

    private void check(final boolean manual) {
        PreferenceManager.getDefaultSharedPreferences(activity).edit().putLong(PREF_LAST_CHECK, System.currentTimeMillis()).apply();
        busy = true;
        executor.execute(() -> {
            try {
                JSONObject info = new JSONObject(new String(download(BASE_URL + "surum.json"), StandardCharsets.UTF_8));
                int latest = info.getInt("versionCode");
                String name = info.optString("versionName", "");
                String notes = info.optString("notes", "");
                int installed = installedVersionCode();
                if( MyDebug.LOG )
                    Log.d(TAG, "installed " + installed + ", latest " + latest);
                if( latest > installed && (manual || latest != skippedVersion) )
                    ui.post(() -> offer(latest, name, notes));
                else if( manual )
                    ui.post(() -> Toast.makeText(activity, "Uygulama güncel.", Toast.LENGTH_SHORT).show());
            }
            catch(Exception e) {
                if( manual )
                    ui.post(() -> Toast.makeText(activity, "Denetlenemedi. İnternet bağlantını kontrol et.", Toast.LENGTH_SHORT).show());
                // çevrimdışı vb.: sessizce geç
                if( MyDebug.LOG )
                    Log.d(TAG, "update check failed: " + e);
            }
            finally {
                busy = false;
            }
        });
    }

    private int installedVersionCode() throws PackageManager.NameNotFoundException {
        PackageInfo info = activity.getPackageManager().getPackageInfo(activity.getPackageName(), 0);
        if( Build.VERSION.SDK_INT >= Build.VERSION_CODES.P )
            return (int)info.getLongVersionCode();
        return info.versionCode;
    }

    private void offer(int version, String name, String notes) {
        if( activity.isFinishing() || activity.isDestroyed() )
            return;
        StringBuilder message = new StringBuilder();
        if( !name.isEmpty() )
            message.append("Sürüm ").append(name);
        if( !notes.isEmpty() ) {
            if( message.length() > 0 )
                message.append("\n\n");
            message.append(notes);
        }
        new AlertDialog.Builder(activity)
                .setTitle(R.string.k_update_title)
                .setMessage(message.toString())
                .setPositiveButton(R.string.k_update_now, (d, w) -> downloadApk())
                .setNegativeButton(R.string.k_update_later, (d, w) -> skippedVersion = version)
                .show();
    }

    private void downloadApk() {
        final AlertDialog progress = new AlertDialog.Builder(activity)
                .setMessage(R.string.k_update_downloading)
                .setCancelable(false)
                .show();
        busy = true;
        executor.execute(() -> {
            File apk = new File(new File(activity.getCacheDir(), "updates"), "kamera.apk");
            boolean ok = false;
            try {
                File dir = apk.getParentFile();
                if( dir != null && !dir.exists() && !dir.mkdirs() )
                    throw new IOException("cannot create " + dir);
                downloadToFile(BASE_URL + "kamera.apk", apk, percent -> ui.post(() ->
                        progress.setMessage(activity.getString(R.string.k_update_downloading) + " %" + percent)));
                ok = true;
            }
            catch(Exception e) {
                MyDebug.logStackTrace(TAG, "update download failed", e);
            }
            finally {
                busy = false;
            }
            final boolean success = ok;
            ui.post(() -> {
                if( progress.isShowing() )
                    progress.dismiss();
                if( !success ) {
                    Toast.makeText(activity, R.string.k_update_failed, Toast.LENGTH_LONG).show();
                    return;
                }
                if( canInstall() )
                    install(apk);
                else
                    askInstallPermission(apk);
            });
        });
    }

    private boolean canInstall() {
        if( Build.VERSION.SDK_INT >= Build.VERSION_CODES.O )
            return activity.getPackageManager().canRequestPackageInstalls();
        return true;
    }

    private void askInstallPermission(File apk) {
        pendingApk = apk;
        new AlertDialog.Builder(activity)
                .setTitle(R.string.k_update_title)
                .setMessage(R.string.k_update_permission)
                .setPositiveButton(R.string.k_update_open_settings, (d, w) -> {
                    if( Build.VERSION.SDK_INT >= Build.VERSION_CODES.O ) {
                        Intent intent = new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                                Uri.parse("package:" + activity.getPackageName()));
                        activity.startActivity(intent);
                    }
                })
                .setNegativeButton(R.string.k_update_later, (d, w) -> pendingApk = null)
                .show();
    }

    private void install(File apk) {
        try {
            Uri uri = FileProvider.getUriForFile(activity, activity.getPackageName() + ".kameraupdates", apk);
            Intent intent = new Intent(Intent.ACTION_VIEW);
            intent.setDataAndType(uri, "application/vnd.android.package-archive");
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
            activity.startActivity(intent);
        }
        catch(RuntimeException e) {
            MyDebug.logStackTrace(TAG, "starting installer failed", e);
            Toast.makeText(activity, R.string.k_update_failed, Toast.LENGTH_LONG).show();
        }
    }

    // ---- ağ ----

    private interface Progress {
        void onProgress(int percent);
    }

    private static HttpURLConnection open(String url) throws IOException {
        HttpURLConnection conn = (HttpURLConnection)new URL(url).openConnection();
        conn.setConnectTimeout(TIMEOUT_MS);
        conn.setReadTimeout(TIMEOUT_MS);
        conn.setInstanceFollowRedirects(true);
        conn.setRequestProperty("Cache-Control", "no-cache");
        int code = conn.getResponseCode();
        if( code != HttpURLConnection.HTTP_OK ) {
            conn.disconnect();
            throw new IOException("HTTP " + code + " for " + url);
        }
        return conn;
    }

    private static byte[] download(String url) throws IOException {
        HttpURLConnection conn = open(url);
        try( InputStream in = conn.getInputStream() ) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while( (n = in.read(buf)) != -1 )
                out.write(buf, 0, n);
            return out.toByteArray();
        }
        finally {
            conn.disconnect();
        }
    }

    private static void downloadToFile(String url, File file, Progress progress) throws IOException {
        HttpURLConnection conn = open(url);
        long total = conn.getContentLengthLong();
        try( InputStream in = conn.getInputStream(); OutputStream out = new FileOutputStream(file) ) {
            byte[] buf = new byte[64 * 1024];
            long done = 0;
            int lastPercent = -1;
            int n;
            while( (n = in.read(buf)) != -1 ) {
                out.write(buf, 0, n);
                done += n;
                if( total > 0 ) {
                    int percent = (int)(done * 100 / total);
                    if( percent != lastPercent ) {
                        lastPercent = percent;
                        progress.onProgress(percent);
                    }
                }
            }
        }
        finally {
            conn.disconnect();
        }
    }
}
