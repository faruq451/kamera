package net.sourceforge.opencamera.kamera;

import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.Insets;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.preference.PreferenceManager;
import android.util.Log;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.LayoutInflater;
import android.view.MotionEvent;
import android.view.OrientationEventListener;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import net.sourceforge.opencamera.MainActivity;
import net.sourceforge.opencamera.MyDebug;
import net.sourceforge.opencamera.PreferenceKeys;
import net.sourceforge.opencamera.R;
import net.sourceforge.opencamera.cameracontroller.CameraController;
import net.sourceforge.opencamera.preview.Preview;
import net.sourceforge.opencamera.preview.VideoProfile;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Kamera ana ekranı: Open Camera'nın düğmelerinin yerine geçen katman.
 *  Stil: https://claude.ai/artifact/2xKqqZp5PWQuATTcm8ksba
 *
 *  Kamera mantığına dokunmaz; MainActivity'nin mevcut clicked...() metotlarını çağırır ve
 *  durumu (mod, kayıt, flaş, zoom, en-boy oranı) kısa aralıklarla Preview'dan okur.
 */
public class KameraUI {
    private static final String TAG = "KameraUI";
    private static final long TICK_MS = 200;

    private final MainActivity main;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final float density;
    private final int colorInk;
    private final int colorInk2;
    private final int colorAccent;

    private View root;
    private View topbar;
    private View bottom;
    private View topRight;
    private View rec;
    private View modeRow;
    private LinearLayout zoomRow;
    private ImageButton flash;
    private ImageButton more;
    private ImageButton settings;
    private ImageButton flip;
    private TextView ratio;
    private TextView recTime;
    private TextView modePhoto;
    private TextView modeVideo;
    private ImageView thumb;
    private ShutterView shutter;
    private QuickPanel quickPanel;

    private int bottomBasePadding;
    private boolean running;
    private OrientationEventListener orientationListener;
    private int deviceOrientation = 0; // 0, 90, 180, 270 (saat yönünde)

    private final List<Float> zoomStops = new ArrayList<>();
    private String zoomStopsKey = "";
    private String lastFlashValue = "";

    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            try {
                refresh();
            }
            catch(RuntimeException e) {
                // arayüz güncellemesi asla kamerayı düşürmemeli
                MyDebug.logStackTrace(TAG, "refresh failed", e);
            }
            if( running )
                handler.postDelayed(this, TICK_MS);
        }
    };

    public KameraUI(MainActivity main) {
        this.main = main;
        this.density = main.getResources().getDisplayMetrics().density;
        this.colorInk = main.getResources().getColor(R.color.k_ink, null);
        this.colorInk2 = main.getResources().getColor(R.color.k_ink_2, null);
        this.colorAccent = main.getResources().getColor(R.color.k_accent, null);
    }

    /** onCreate'te, setContentView'dan sonra çağrılır. */
    public void attach() {
        ViewGroup content = main.findViewById(android.R.id.content);
        root = LayoutInflater.from(main).inflate(R.layout.kamera_controls, content, false);
        content.addView(root);

        topbar = root.findViewById(R.id.k_topbar);
        bottom = root.findViewById(R.id.k_bottom);
        topRight = root.findViewById(R.id.k_top_right);
        rec = root.findViewById(R.id.k_rec);
        recTime = root.findViewById(R.id.k_rec_time);
        zoomRow = root.findViewById(R.id.k_zoom_row);
        flash = root.findViewById(R.id.k_flash);
        more = root.findViewById(R.id.k_more);
        settings = root.findViewById(R.id.k_settings);
        flip = root.findViewById(R.id.k_flip);
        ratio = root.findViewById(R.id.k_ratio);
        modePhoto = root.findViewById(R.id.k_mode_photo);
        modeVideo = root.findViewById(R.id.k_mode_video);
        modeRow = (View)modePhoto.getParent();
        thumb = root.findViewById(R.id.k_thumb);
        shutter = root.findViewById(R.id.k_shutter);
        bottomBasePadding = bottom.getPaddingBottom();

        thumb.setClipToOutline(true);

        shutter.setOnClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
            main.clickedTakePhoto(null);
        });
        flash.setOnClickListener(v -> {
            main.clickedCycleFlash(null);
            refreshFlash();
        });
        more.setOnClickListener(v -> quickPanel.toggle());
        settings.setOnClickListener(v -> main.clickedSettings(null));
        flip.setOnClickListener(v -> main.clickedSwitchCamera(null));
        thumb.setOnClickListener(v -> main.clickedGallery(null));
        modePhoto.setOnClickListener(v -> {
            if( main.getPreview().isVideo() && !main.getPreview().isVideoRecording() )
                main.clickedSwitchVideo(null);
        });
        modeVideo.setOnClickListener(v -> {
            if( !main.getPreview().isVideo() )
                main.clickedSwitchVideo(null);
        });
        ratio.setOnClickListener(v -> cycleAspectRatio());
        zoomRow.setOnTouchListener(this::onZoomTouch);

        root.setOnApplyWindowInsetsListener((v, insets) -> {
            int top, bot;
            if( Build.VERSION.SDK_INT >= Build.VERSION_CODES.R ) {
                Insets i = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                top = i.top;
                bot = i.bottom;
            }
            else {
                top = insets.getSystemWindowInsetTop();
                bot = insets.getSystemWindowInsetBottom();
            }
            topbar.setPadding(0, top, 0, 0);
            bottom.setPadding(0, 0, 0, bottomBasePadding + bot);
            return insets;
        });
        root.requestApplyInsets();
        root.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> positionZoomRow());

        quickPanel = new QuickPanel(main);
        quickPanel.attach(); // ana katmanın üstünde

        orientationListener = new OrientationEventListener(main) {
            @Override
            public void onOrientationChanged(int orientation) {
                if( orientation == ORIENTATION_UNKNOWN )
                    return;
                // dönüş eşiği: mevcut yönden 60°'den fazla sapınca değiştir (titremesin)
                int diff = Math.abs(orientation - deviceOrientation) % 360;
                if( diff > 180 )
                    diff = 360 - diff;
                if( diff < 60 )
                    return;
                int snapped = ((orientation + 45) / 90 * 90) % 360;
                if( snapped != deviceOrientation ) {
                    deviceOrientation = snapped;
                    applyUiRotation();
                }
            }
        };
    }

    public void onResume() {
        if( root == null )
            return;
        running = true;
        handler.removeCallbacks(tick);
        handler.post(tick);
        if( orientationListener.canDetectOrientation() )
            orientationListener.enable();
    }

    public void onPause() {
        running = false;
        handler.removeCallbacks(tick);
        if( quickPanel != null )
            quickPanel.onPause();
        if( orientationListener != null )
            orientationListener.disable();
    }

    public View getThumbnailView() {
        return thumb;
    }

    /** Open Camera galeri küçük resmini güncellediğinde çağrılır (null = boş). */
    public void setThumbnail(Bitmap bitmap) {
        if( thumb != null )
            thumb.setImageBitmap(bitmap);
    }

    // ---- durum güncelleme ----

    private void refresh() {
        Preview preview = main.getPreview();
        if( preview == null )
            return;
        quickPanel.onTick();
        boolean hidden = main.isCameraInBackground();
        root.setVisibility(hidden ? View.GONE : View.VISIBLE);
        if( hidden )
            return;

        boolean video = preview.isVideo();
        boolean recording = preview.isVideoRecording();

        shutter.setState(recording ? ShutterView.State.RECORDING : video ? ShutterView.State.VIDEO : ShutterView.State.PHOTO);
        modePhoto.setTextColor(video ? colorInk2 : colorAccent);
        modeVideo.setTextColor(video ? colorAccent : colorInk2);

        // kayıt sırasında sadece kayıt süresi ve deklanşör kalır
        int normal = recording ? View.INVISIBLE : View.VISIBLE;
        ratio.setVisibility(normal);
        topRight.setVisibility(normal);
        modeRow.setVisibility(normal);
        thumb.setVisibility(normal);
        flip.setVisibility(normal);
        rec.setVisibility(recording ? View.VISIBLE : View.GONE);
        if( recording )
            recTime.setText(formatDuration(preview.getVideoTime(false)));

        more.setImageTintList(ColorStateList.valueOf(quickPanel.isOpen() ? colorAccent : colorInk));

        if( recording )
            flash.setVisibility(View.INVISIBLE);
        else
            refreshFlash();
        refreshAspectRatio(preview, video);
        refreshZoom(preview, recording);
    }

    private void refreshFlash() {
        Preview preview = main.getPreview();
        String value = preview.supportsFlash() ? preview.getCurrentFlashValue() : null;
        if( value == null ) {
            flash.setVisibility(View.INVISIBLE);
            lastFlashValue = "";
            return;
        }
        flash.setVisibility(View.VISIBLE);
        if( value.equals(lastFlashValue) )
            return;
        lastFlashValue = value;
        int icon;
        boolean on;
        switch( value ) {
            case "flash_auto":
            case "flash_frontscreen_auto":
                icon = R.drawable.k_ic_flash_auto;
                on = false;
                break;
            case "flash_on":
            case "flash_red_eye":
            case "flash_frontscreen_on":
                icon = R.drawable.k_ic_flash_on;
                on = true;
                break;
            case "flash_torch":
            case "flash_frontscreen_torch":
                icon = R.drawable.k_ic_flash_torch;
                on = true;
                break;
            default:
                icon = R.drawable.k_ic_flash_off;
                on = false;
                break;
        }
        flash.setImageResource(icon);
        flash.setImageTintList(ColorStateList.valueOf(on ? colorAccent : colorInk));
    }

    // ---- en-boy oranı ----

    private void refreshAspectRatio(Preview preview, boolean video) {
        String label = null;
        try {
            if( video ) {
                VideoProfile profile = preview.getVideoProfile();
                if( profile != null )
                    label = aspectLabel(profile.videoFrameWidth, profile.videoFrameHeight);
            }
            else {
                CameraController.Size size = preview.getCurrentPictureSize();
                if( size != null )
                    label = aspectLabel(size.width, size.height);
            }
        }
        catch(RuntimeException e) {
            MyDebug.logStackTrace(TAG, "aspect ratio failed", e);
        }
        if( label == null )
            label = "";
        if( !label.contentEquals(ratio.getText()) )
            ratio.setText(label);
    }

    private static String aspectLabel(int w, int h) {
        if( w <= 0 || h <= 0 )
            return null;
        double r = Math.max(w, h) / (double)Math.min(w, h);
        if( Math.abs(r - 4.0/3.0) < 0.03 )
            return "4:3";
        if( Math.abs(r - 16.0/9.0) < 0.05 )
            return "16:9";
        if( Math.abs(r - 1.0) < 0.03 )
            return "1:1";
        if( Math.abs(r - 3.0/2.0) < 0.03 )
            return "3:2";
        if( Math.abs(r - 2.0) < 0.05 )
            return "2:1";
        return String.format(Locale.US, "%.2f:1", r);
    }

    /** Fotoğraf modunda en-boy oranını sırayla değiştirir (4:3 → 16:9 → 1:1 …).
     *  Yeni oranda, şu anki çözünürlüğe en yakın megapiksel seçilir.
     */
    private void cycleAspectRatio() {
        Preview preview = main.getPreview();
        if( preview.isVideo() || preview.isTakingPhotoOrOnTimer() )
            return;
        CameraController.Size current = preview.getCurrentPictureSize();
        List<CameraController.Size> sizes = preview.getSupportedPictureSizes(true);
        if( current == null || sizes == null || sizes.isEmpty() )
            return;

        Map<String, List<CameraController.Size>> groups = new LinkedHashMap<>();
        for(String preferred : new String[]{"4:3", "16:9", "1:1"})
            groups.put(preferred, new ArrayList<>());
        for(CameraController.Size s : sizes) {
            String label = aspectLabel(s.width, s.height);
            if( label == null )
                continue;
            List<CameraController.Size> g = groups.get(label);
            if( g == null ) {
                g = new ArrayList<>();
                groups.put(label, g);
            }
            g.add(s);
        }
        List<String> labels = new ArrayList<>();
        for(Map.Entry<String, List<CameraController.Size>> e : groups.entrySet()) {
            if( !e.getValue().isEmpty() )
                labels.add(e.getKey());
        }
        if( labels.size() < 2 )
            return;
        String currentLabel = aspectLabel(current.width, current.height);
        int idx = labels.indexOf(currentLabel);
        String next = labels.get((idx + 1) % labels.size());

        double currentMp = Math.log((double)current.width * current.height);
        CameraController.Size best = null;
        double bestDiff = Double.MAX_VALUE;
        for(CameraController.Size s : groups.get(next)) {
            double diff = Math.abs(Math.log((double)s.width * s.height) - currentMp);
            if( diff < bestDiff ) {
                bestDiff = diff;
                best = s;
            }
        }
        if( best == null )
            return;
        if( MyDebug.LOG )
            Log.d(TAG, "aspect ratio -> " + next + " " + best.width + "x" + best.height);
        SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(main);
        prefs.edit().putString(PreferenceKeys.getResolutionPreferenceKey(preview.getCameraId(), main.getApplicationInterface().getCameraIdSPhysicalPref()),
                best.width + " " + best.height).apply();
        ratio.setText(next);
        main.updateForSettings(true, "");
    }

    // ---- zoom ----

    private void refreshZoom(Preview preview, boolean recording) {
        if( !preview.supportsZoom() ) {
            zoomRow.setVisibility(View.GONE);
            zoomStopsKey = "";
            return;
        }
        float min = preview.getMinZoomRatio();
        float max = preview.getMaxZoomRatio();
        String key = preview.getCameraId() + ":" + min + ":" + max;
        if( !key.equals(zoomStopsKey) ) {
            zoomStopsKey = key;
            rebuildZoomStops(min, max);
        }
        if( zoomStops.size() < 2 ) {
            zoomRow.setVisibility(View.GONE);
            return;
        }
        if( zoomRow.getVisibility() == View.GONE )
            zoomRow.setVisibility(View.INVISIBLE); // konum hesaplanınca görünür olur

        float current = preview.getZoomRatio();
        int selected = 0;
        for(int i = 0; i < zoomStops.size(); i++) {
            if( current + 0.01f >= zoomStops.get(i) )
                selected = i;
        }
        for(int i = 0; i < zoomRow.getChildCount(); i++) {
            TextView pill = (TextView)zoomRow.getChildAt(i);
            boolean isSel = i == selected;
            String text = isSel ? formatZoom(current) + "×" : formatZoom(zoomStops.get(i));
            if( !text.contentEquals(pill.getText()) )
                pill.setText(text);
            pill.setTextColor(isSel ? colorAccent : colorInk);
            int size = (int)((isSel ? 40 : 36) * density + 0.5f);
            ViewGroup.LayoutParams lp = pill.getLayoutParams();
            if( lp.width != size ) {
                lp.width = size;
                lp.height = size;
                pill.setLayoutParams(lp);
                pill.setTextSize(TypedValue.COMPLEX_UNIT_SP, isSel ? 13 : 12);
            }
        }
    }

    private void rebuildZoomStops(float min, float max) {
        zoomStops.clear();
        if( min < 0.95f )
            zoomStops.add(min);
        zoomStops.add(1.0f);
        if( max >= 2.0f )
            zoomStops.add(2.0f);
        zoomRow.removeAllViews();
        int size = (int)(36 * density + 0.5f);
        int gap = (int)(8 * density + 0.5f);
        for(int i = 0; i < zoomStops.size(); i++) {
            TextView pill = new TextView(main);
            pill.setBackgroundResource(R.drawable.k_bg_zoom_pill);
            pill.setGravity(Gravity.CENTER);
            pill.setTextColor(colorInk);
            pill.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
            pill.setTypeface(pill.getTypeface(), android.graphics.Typeface.BOLD);
            pill.setFontFeatureSettings("tnum");
            pill.setRotation(uiRotationDegrees());
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(size, size);
            if( i > 0 )
                lp.setMarginStart(gap);
            zoomRow.addView(pill, lp);
        }
    }

    private static String formatZoom(float r) {
        if( r < 0.995f ) {
            int tenths = Math.round(r * 10f);
            if( tenths >= 10 )
                return "1";
            return "." + tenths;
        }
        float rounded = Math.round(r * 10f) / 10f;
        if( Math.abs(rounded - Math.round(rounded)) < 0.05f )
            return String.valueOf(Math.round(rounded));
        return String.format(Locale.US, "%.1f", rounded);
    }

    private void zoomToRatio(float target, boolean smooth) {
        Preview preview = main.getPreview();
        if( !preview.supportsZoom() )
            return;
        int best = 0;
        float bestDiff = Float.MAX_VALUE;
        for(int i = 0; i <= preview.getMaxZoom(); i++) {
            float diff = Math.abs(preview.getZoomRatio(i) - target);
            if( diff < bestDiff ) {
                bestDiff = diff;
                best = i;
            }
        }
        preview.zoomTo(best, false, smooth);
    }

    private float dragStartX;
    private float dragStartRatio;
    private boolean dragging;
    private int lastDetent;

    /** Zoom düğmeleri: dokun = o değere geç; sağa-sola sürükle = serbest zoom. */
    private boolean onZoomTouch(View v, MotionEvent e) {
        Preview preview = main.getPreview();
        switch( e.getActionMasked() ) {
            case MotionEvent.ACTION_DOWN:
                dragStartX = e.getRawX();
                dragStartRatio = preview.getZoomRatio();
                lastDetent = (int)Math.floor(dragStartRatio);
                dragging = false;
                return true;
            case MotionEvent.ACTION_MOVE: {
                float dx = e.getRawX() - dragStartX;
                if( !dragging && Math.abs(dx) > 8 * density )
                    dragging = true;
                if( dragging ) {
                    float target = dragStartRatio * (float)Math.exp(dx / (120f * density));
                    target = Math.max(preview.getMinZoomRatio(), Math.min(preview.getMaxZoomRatio(), target));
                    zoomToRatio(target, false);
                    int detent = (int)Math.floor(target);
                    if( detent != lastDetent ) {
                        lastDetent = detent;
                        v.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
                    }
                }
                return true;
            }
            case MotionEvent.ACTION_UP:
                if( !dragging ) {
                    float x = e.getX();
                    for(int i = 0; i < zoomRow.getChildCount() && i < zoomStops.size(); i++) {
                        View child = zoomRow.getChildAt(i);
                        if( x <= child.getRight() + 4 * density || i == zoomRow.getChildCount() - 1 ) {
                            v.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
                            zoomToRatio(zoomStops.get(i), true);
                            break;
                        }
                    }
                }
                dragging = false;
                return true;
            case MotionEvent.ACTION_CANCEL:
                dragging = false;
                return true;
        }
        return false;
    }

    /** Zoom düğmelerini önizlemenin alt kenarının (ya da alt alanın) 16dp üstüne koyar. */
    private void positionZoomRow() {
        if( zoomRow == null || zoomRow.getVisibility() == View.GONE || zoomRow.getHeight() == 0 )
            return;
        View pv = main.getPreview() == null ? null : main.getPreview().getView();
        int limit = bottom.getTop();
        if( pv != null && pv.getHeight() > 0 ) {
            int[] pvLoc = new int[2];
            int[] rootLoc = new int[2];
            pv.getLocationOnScreen(pvLoc);
            root.getLocationOnScreen(rootLoc);
            int previewBottom = pvLoc[1] - rootLoc[1] + pv.getHeight();
            limit = Math.min(limit, previewBottom);
        }
        float y = limit - 16 * density - zoomRow.getHeight();
        if( zoomRow.getTranslationY() != y )
            zoomRow.setTranslationY(y);
        if( zoomRow.getVisibility() != View.VISIBLE )
            zoomRow.setVisibility(View.VISIBLE);
    }

    // ---- cihaz yönü: ekran dikey kalır, ikonlar döner ----

    private float uiRotationDegrees() {
        return (360 - deviceOrientation) % 360;
    }

    private void applyUiRotation() {
        float target = uiRotationDegrees();
        View[] views = {flash, ratio, more, settings, thumb, flip, rec};
        for(View view : views)
            rotateTo(view, target);
        for(int i = 0; i < zoomRow.getChildCount(); i++)
            rotateTo(zoomRow.getChildAt(i), target);
    }

    private static void rotateTo(View view, float target) {
        float current = view.getRotation();
        float delta = ((target - current) % 360 + 540) % 360 - 180;
        view.animate().rotation(current + delta).setDuration(200).start();
    }

    private static String formatDuration(long ms) {
        long s = Math.max(0, ms / 1000);
        long h = s / 3600, m = (s / 60) % 60, sec = s % 60;
        if( h > 0 )
            return String.format(Locale.US, "%d:%02d:%02d", h, m, sec);
        return String.format(Locale.US, "%02d:%02d", m, sec);
    }
}
