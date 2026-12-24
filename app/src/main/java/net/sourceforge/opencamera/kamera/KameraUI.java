package net.sourceforge.opencamera.kamera;

import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.Insets;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.LayoutInflater;
import android.view.MotionEvent;
import android.view.OrientationEventListener;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.animation.PathInterpolator;
import android.widget.HorizontalScrollView;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.activity.OnBackPressedCallback;

import net.sourceforge.opencamera.MainActivity;
import net.sourceforge.opencamera.MyApplicationInterface;
import net.sourceforge.opencamera.cameracontroller.CameraController;
import net.sourceforge.opencamera.MyDebug;
import net.sourceforge.opencamera.R;
import net.sourceforge.opencamera.preview.Preview;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Kamera ana ekranı: Open Camera'nın düğmelerinin yerine geçen katman.
 *  Stil: https://claude.ai/artifact/2xKqqZp5PWQuATTcm8ksba
 *
 *  Düzen:
 *  - Üst şerit: flaş, süre, oran/çözünürlük, HDR, ayarlar. Birine dokununca seçenekleri hemen
 *    altında tek satır çip olarak açılır; seçince kapanır (sırayla dolaşma yok).
 *  - Önizlemede yukarı kaydır: aynı hızlı ayarlar başparmağın yanında, mod şeridinin üstünde açılır.
 *    Aşağı kaydır ya da önizlemeye dokun: kapanır.
 *  - Önizlemede sağa/sola kaydır ya da mod adına dokun: mod değişir (Gece, Fotoğraf, Video, Pro…).
 *  - Pro modda pozlama, ISO, hız, beyaz dengesi ve odak alt satırda; dokununca çipleri açılır.
 */
public class KameraUI {
    private static final String TAG = "KameraUI";
    private static final long TICK_MS = 200;

    public static final int TOUCH_PASS = 0;
    public static final int TOUCH_CONSUME = 1;
    public static final int TOUCH_START_CONSUME = 2;

    private final MainActivity main;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final float density;
    private final int colorInk;
    private final int colorInk2;
    private final int colorInk3;
    private final int colorAccent;
    private final int colorAccentInk;
    private final int colorSurface2;
    private final int colorLine;
    private final PathInterpolator easing = new PathInterpolator(0.2f, 0f, 0f, 1f);

    private final Options options;
    private final Modes modes;
    private SettingsScreen settingsScreen;

    private View root;
    private View topbar;
    private View bottom;
    private View topLeft;
    private View rec;
    private LinearLayout zoomRow;
    private ImageButton flash;
    private ImageButton timer;
    private ImageButton smart;
    private LinearLayout hand;
    private ImageButton mp;
    private ImageButton menu;
    private View evHandle;
    private TextView evHandleText;
    private ImageButton flip;
    private ImageButton recPause;
    private ImageButton recSnap;
    private ImageButton ratio;
    private TextView recTime;
    private ImageView thumb;
    private ShutterView shutter;
    private HorizontalScrollView topStrip;
    private HorizontalScrollView bottomStrip;
    private RulerView ruler;
    private boolean smartSynced;
    private Options.Group rulerGroup;
    private String rulerApplied;
    private LinearLayout bottomRow;
    private View modeBar;
    private LinearLayout modesRow;

    private int bottomBasePadding;
    private boolean running;
    private OrientationEventListener orientationListener;
    private int deviceOrientation = 0; // 0, 90, 180, 270 (saat yönünde)

    /** Zoom düğmesi: gösterilen değer (ana kameraya göre), hangi kamera ve o kamerada hangi zoom. */
    private static final class ZoomStop {
        final float display;
        final int cameraId;
        final float ratio;

        ZoomStop(float display, int cameraId, float ratio) {
            this.display = display;
            this.cameraId = cameraId;
            this.ratio = ratio;
        }
    }

    private final List<ZoomStop> zoomStops = new ArrayList<>();
    private Lenses lenses;
    private float pendingZoom = 0; // lens değişince yeni kamerada uygulanacak zoom
    private String zoomStopsKey = "";

    // açık olan şeritler
    private Options.Kind topKind;      // üst şeritte açık ayar
    private Options.Kind proKind;      // Pro satırında açık ayar
    private boolean menuOpen;          // sağ üstteki menü (HDR, ızgara, ses, ayarlar)
    private List<String> rowKeys = new ArrayList<>();
    private List<Modes.Mode> shownModes = new ArrayList<>();
    private Modes.Mode shownMode;

    private final OnBackPressedCallback backCallback = new OnBackPressedCallback(false) {
        @Override
        public void handleOnBackPressed() {
            closeAll();
        }
    };

    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            safeRefresh();
            if( running )
                handler.postDelayed(this, TICK_MS);
        }
    };

    /** Arayüz güncellemesi asla uygulamayı düşürmemeli (kamera yeniden açılırken bazı değerler okunamaz). */
    private void safeRefresh() {
        try {
            refresh();
        }
        catch(RuntimeException e) {
            MyDebug.logStackTrace(TAG, "refresh failed", e);
        }
    }

    public KameraUI(MainActivity main) {
        this.main = main;
        this.density = main.getResources().getDisplayMetrics().density;
        this.colorInk = main.getResources().getColor(R.color.k_ink, null);
        this.colorInk2 = main.getResources().getColor(R.color.k_ink_2, null);
        this.colorInk3 = main.getResources().getColor(R.color.k_ink_3, null);
        this.colorAccent = main.getResources().getColor(R.color.k_accent, null);
        this.colorAccentInk = main.getResources().getColor(R.color.k_accent_ink, null);
        this.colorSurface2 = main.getResources().getColor(R.color.k_surface_2, null);
        this.colorLine = main.getResources().getColor(R.color.k_line, null);
        this.options = new Options(main);
        this.modes = new Modes(main, options);
        modes.syncNrMode();
    }

    private int dp(float v) {
        return (int)(v * density + 0.5f);
    }

    /** onCreate'te, setContentView'dan sonra çağrılır. */
    public void attach() {
        ViewGroup content = main.findViewById(android.R.id.content);
        root = LayoutInflater.from(main).inflate(R.layout.kamera_controls, content, false);
        content.addView(root);

        topbar = root.findViewById(R.id.k_topbar);
        bottom = root.findViewById(R.id.k_bottom);
        topLeft = root.findViewById(R.id.k_top_left);
        rec = root.findViewById(R.id.k_rec);
        recTime = root.findViewById(R.id.k_rec_time);
        zoomRow = root.findViewById(R.id.k_zoom_row);
        flash = root.findViewById(R.id.k_flash);
        timer = root.findViewById(R.id.k_timer);
        smart = root.findViewById(R.id.k_smart);
        mp = root.findViewById(R.id.k_mp);
        menu = root.findViewById(R.id.k_menu);
        flip = root.findViewById(R.id.k_flip);
        recPause = root.findViewById(R.id.k_rec_pause);
        recSnap = root.findViewById(R.id.k_rec_snap);
        recPause.setOnClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
            main.pauseVideo();
            refreshRecButtons(true);
        });
        recSnap.setOnClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
            main.clickedTakePhotoVideoSnapshot(null);
        });
        ratio = root.findViewById(R.id.k_ratio);
        thumb = root.findViewById(R.id.k_thumb);
        shutter = root.findViewById(R.id.k_shutter);
        topStrip = root.findViewById(R.id.k_top_strip);
        bottomStrip = root.findViewById(R.id.k_bottom_strip);
        bottomRow = root.findViewById(R.id.k_bottom_row);
        ruler = root.findViewById(R.id.k_ruler);
        ruler.setListener(new RulerView.Listener() {
            @Override
            public void onValue(int index, boolean finished) {
                onRulerValue(index, finished);
            }
            @Override
            public void onReset() {
                Options.Group g = rulerGroup;
                if( g == null )
                    return;
                onRulerValue(g.resetIndex, true);
                ruler.setSelected(g.resetIndex);
            }
        });
        modeBar = root.findViewById(R.id.k_mode_bar);
        modesRow = root.findViewById(R.id.k_modes);
        bottomBasePadding = bottom.getPaddingBottom();
        createEvHandle();

        thumb.setClipToOutline(true);

        shutter.setOnClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
            closeAll();
            main.clickedTakePhoto(null);
        });
        flash.setOnClickListener(v -> onKey(T_FLASH, false));
        timer.setOnClickListener(v -> onKey(T_TIMER, false));
        smart.setOnClickListener(v -> onKey(T_SMART, false));
        ratio.setOnClickListener(v -> onKey(T_RATIO, false));
        mp.setOnClickListener(v -> onKey(T_MP, false));
        menu.setOnClickListener(v -> onKey(T_MORE, false));
        hand = root.findViewById(R.id.k_hand);
        handStrip = root.findViewById(R.id.k_hand_strip);
        flip.setOnClickListener(v -> {
            closeAll();
            main.clickedSwitchCamera(null);
        });
        // küçük resim her zaman kaydedilmiş son fotoğrafı gösterir; işlenenler arkasında kart olarak bekler
        thumb.setOnClickListener(v -> main.clickedGallery(null));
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
        topbar.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> alignPreviewTop());
        bottom.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> positionZoomRow());
        modeBar.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> centerModes(false));

        main.getOnBackPressedDispatcher().addCallback(main, backCallback);

        // ayarlar ekranı en üstte (kamera katmanının da üstünde)
        settingsScreen = new SettingsScreen(main);
        settingsScreen.attach();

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
        if( orientationListener != null )
            orientationListener.disable();
        if( root != null ) {
            closeAll();
            clearPendingCards();
            unfreeze();
            hideZoomDial();
            if( aeafLocked )
                unlockAeAf();
        }
    }

    /** Çekim kaydı için: hangi kamera, hangi mod, akıllı fotoğraf, sahne değerleri. */
    public String shotContext() {
        StringBuilder sb = new StringBuilder();
        try {
            Preview p = main.getPreview();
            CameraController cc = p.getCameraController();
            if( cc == null )
                return "";
            int id = cc.getCameraId();
            boolean front = cc.getFacing() == CameraController.Facing.FACING_FRONT;
            Lenses l = lenses();
            String lens = front ? "Ön" : id == l.ultraWide ? "Arka geniş açı (.6)" : id == l.main ? "Arka ana" : "Arka";
            sb.append("Kamera: ").append(lens).append(" (id ").append(id).append(")");
            sb.append(" · zoom ").append(String.format(java.util.Locale.US, "%.1f", p.getZoomRatio()).replace('.', ',')).append("×");
            CameraController.Size size = p.getCurrentPictureSize();
            if( size != null )
                sb.append(" · ").append(size.width).append("x").append(size.height);
            sb.append('\n');
            MyApplicationInterface ai = main.getApplicationInterface();
            sb.append("Mod: ").append(modes.current().label);
            sb.append(" · Akıllı fotoğraf: ").append(modes.smartOn() ? "açık" : "kapalı");
            sb.append(" · İşlem: ").append(ai.getPhotoMode().name());
            if( ai.getPhotoMode() == MyApplicationInterface.PhotoMode.NoiseReduction )
                sb.append(ai.getNRModePref() == net.sourceforge.opencamera.preview.ApplicationInterface.NRModePref.NRMODE_LOW_LIGHT ? " (düşük ışık)" : " (normal)");
            sb.append(" · HDR: ").append(modes.hdrOn() ? "açık" : "kapalı");
            String flash = p.getCurrentFlashValue();
            if( flash != null )
                sb.append(" · Flaş: ").append(flash.replace("flash_", ""));
            sb.append('\n');
            sb.append("Sahne:");
            if( cc.captureResultHasIso() )
                sb.append(" ISO ").append(cc.captureResultIso());
            if( cc.captureResultHasExposureTime() )
                sb.append(" · ").append(Options.formatShutter(cc.captureResultExposureTime()));
            sb.append(" · ISO ").append(options.isoAuto() ? "oto" : "elle");
            sb.append(" · JPEG ").append(ai.getImageQualityPref()).append('\n');
        }
        catch(RuntimeException e) {
            sb.append("(ayrıntı alınamadı)\n");
        }
        return sb.toString();
    }

    // ---- işlenen fotoğraflar: galeri küçük resminin arkasında kart yığını ----

    /** En eskisi başta; her kart bir öncekinin arkasında, biraz yukarıda ve küçük durur. */
    private final List<ImageView> pendingCards = new ArrayList<>();
    private boolean popOnNextThumb;
    private static final int MAX_VISIBLE_CARDS = 3;

    public int pendingCardCount() {
        return pendingCards.size();
    }

    /** Çok kareli çekimin ilk karesinden yapılan küçük resim: büyükten küçülerek yığının en arkasına girer. */
    public void addPendingCard(Bitmap bitmap) {
        if( thumb == null || !(thumb.getParent() instanceof ViewGroup) ) {
            bitmap.recycle();
            return;
        }
        ViewGroup row = (ViewGroup)thumb.getParent();
        row.setClipChildren(false);
        if( row.getParent() instanceof ViewGroup )
            ((ViewGroup)row.getParent()).setClipChildren(false);
        ImageView card = new ImageView(main);
        card.setScaleType(ImageView.ScaleType.CENTER_CROP);
        card.setBackgroundResource(R.drawable.k_bg_thumb);
        card.setClipToOutline(true);
        card.setImageBitmap(bitmap);
        card.setLayoutParams(new android.widget.FrameLayout.LayoutParams((android.widget.FrameLayout.LayoutParams)thumb.getLayoutParams()));
        card.setRotation(uiRotationDegrees());
        card.setVisibility(thumb.getVisibility());
        row.addView(card, 0); // en arkaya
        pendingCards.add(card);
        int depth = pendingCards.size();
        card.setScaleX(1.6f);
        card.setScaleY(1.6f);
        card.setTranslationY(-dp(96));
        card.setAlpha(0f);
        card.animate().scaleX(cardScale(depth)).scaleY(cardScale(depth)).translationY(cardOffset(depth))
                .alpha(cardAlpha(depth)).setInterpolator(easing).setDuration(220).start();
    }

    /** Fotoğraf kaydedilince MyApplicationInterface çağırır; hemen ardından gelen küçük resim yığından düşer. */
    public void onPhotoSaving() {
        popOnNextThumb = !pendingCards.isEmpty();
    }

    /** En eski kart aşağı kayıp galerinin içine girer; diğerleri bir sıra öne gelir. */
    private void popPendingCard() {
        if( pendingCards.isEmpty() )
            return;
        final ImageView card = pendingCards.remove(0);
        card.bringToFront();
        card.animate().cancel();
        card.animate().scaleX(1f).scaleY(1f).translationY(0f).alpha(1f).setInterpolator(easing).setDuration(220)
                .withEndAction(() -> removeCard(card)).start();
        for(int i = 0; i < pendingCards.size(); i++) {
            int depth = i + 1;
            pendingCards.get(i).animate().scaleX(cardScale(depth)).scaleY(cardScale(depth)).translationY(cardOffset(depth))
                    .alpha(cardAlpha(depth)).setInterpolator(easing).setDuration(220).start();
        }
    }

    private void removeCard(ImageView card) {
        if( card.getParent() instanceof ViewGroup )
            ((ViewGroup)card.getParent()).removeView(card);
        android.graphics.drawable.Drawable d = card.getDrawable();
        card.setImageDrawable(null);
        if( d instanceof android.graphics.drawable.BitmapDrawable ) {
            Bitmap b = ((android.graphics.drawable.BitmapDrawable)d).getBitmap();
            if( b != null && !b.isRecycled() )
                b.recycle();
        }
    }

    private long cardsStaleSince;

    /** Güvenlik: kaydedilecek fotoğraf kalmadığı hâlde kart kaldıysa (ör. birleştirme hata verdi) yığını boşalt. */
    private void checkStaleCards(Preview preview) {
        if( pendingCards.isEmpty() || preview.isTakingPhoto() || main.getApplicationInterface().getImageSaver().getNRealImagesToSave() > 0 ) {
            cardsStaleSince = 0;
            return;
        }
        long now = System.currentTimeMillis();
        if( cardsStaleSince == 0 )
            cardsStaleSince = now;
        else if( now - cardsStaleSince > 2000 ) {
            cardsStaleSince = 0;
            while( !pendingCards.isEmpty() )
                popPendingCard();
        }
    }

    private void clearPendingCards() {
        for(ImageView card : pendingCards) {
            card.animate().cancel();
            removeCard(card);
        }
        pendingCards.clear();
        popOnNextThumb = false;
    }

    private static float cardScale(int depth) {
        return 1f - 0.1f * Math.min(depth, MAX_VISIBLE_CARDS);
    }

    /** Kartın üst kenarı galeri küçük resminin üstünden depth × 5dp görünsün. */
    private float cardOffset(int depth) {
        int d = Math.min(depth, MAX_VISIBLE_CARDS);
        float size = thumb.getLayoutParams().height;
        return -(d * dp(5) + size * (1f - cardScale(depth)) / 2f);
    }

    private static float cardAlpha(int depth) {
        return depth > MAX_VISIBLE_CARDS ? 0f : 1f;
    }

    public View getThumbnailView() {
        return thumb;
    }

    /** Open Camera galeri küçük resmini güncellediğinde çağrılır (null = boş). */
    public void setThumbnail(Bitmap bitmap) {
        if( thumb != null )
            thumb.setImageBitmap(bitmap);
        if( popOnNextThumb ) {
            popOnNextThumb = false;
            popPendingCard();
        }
    }

    // ---- akıllı fotoğraf düğmesi ----

    private void toggleSmart() {
        boolean on = !modes.smartOn();
        try {
            if( !modes.setSmart(on) )
                return;
        }
        catch(RuntimeException e) {
            MyDebug.logStackTrace(TAG, "smart toggle failed", e);
            return;
        }
        refreshKeysSafe();
        hint(on ? "Akıllı fotoğraf açık" : "Akıllı fotoğraf kapalı · hızlı çekim");
    }

    // ---- durum güncelleme ----

    private void refresh() {
        Preview preview = main.getPreview();
        if( preview == null )
            return;
        boolean hidden = main.isCameraInBackground();
        root.setVisibility(hidden ? View.GONE : View.VISIBLE);
        if( hidden )
            return;

        if( !smartSynced && preview.getCameraController() != null && !preview.isVideo() ) {
            // bir kereliğine: Fotoğraf modu akıllı (çok kareli) çekime geçsin
            smartSynced = true;
            try {
                modes.syncPhotoMode();
            }
            catch(RuntimeException e) {
                MyDebug.logStackTrace(TAG, "sync photo mode failed", e);
            }
            return;
        }

        boolean video = preview.isVideo();
        boolean recording = preview.isVideoRecording();
        Modes.Mode mode = modes.current();

        shutter.setState(recording ? ShutterView.State.RECORDING : video ? ShutterView.State.VIDEO : ShutterView.State.PHOTO);

        if( recording && anythingOpen() )
            closeAll();
        if( recording && evHandle.getVisibility() == View.VISIBLE )
            evHandle.setVisibility(View.GONE);

        // kayıt sırasında sadece kayıt süresi ve deklanşör kalır
        int normal = recording ? View.INVISIBLE : View.VISIBLE;
        if( !handOpen )
            topLeft.setVisibility(normal);
        modeBar.setVisibility(normal);
        thumb.setVisibility(normal);
        for(ImageView card : pendingCards)
            card.setVisibility(normal);
        flip.setVisibility(normal);
        refreshRecButtons(recording);
        rec.setVisibility(recording ? View.VISIBLE : View.GONE);
        if( recording )
            recTime.setText(formatDuration(preview.getVideoTime(false)));

        if( !recording )
            refreshModes(mode);
        if( preview.getCameraController() == null ) {
            // kamera yeniden açılıyor: son görünüm kalsın, hazır olunca güncellenir
            backCallback.setEnabled(anythingOpen());
            return;
        }
        if( video && !recording )
            options.fixVideoResOnce();
        if( !recording )
            refreshKeys(mode);
        refreshBottomRow(mode);
        refreshZoom(preview, recording);
        backCallback.setEnabled(anythingOpen());
        checkStaleCards(preview);
        checkLockStale();
    }

    // ---- üst çubuk simgeleri (aynı simgeler tek el panelinde ve ek ayarlar sırasında da) ----

    private static final String T_FLASH = "T_FLASH";
    private static final String T_TIMER = "T_TIMER";
    private static final String T_SMART = "T_SMART";
    private static final String T_RATIO = "T_RATIO";
    private static final String T_MP = "T_MP";
    private static final String T_MORE = "T_MORE";
    private static final String T_HDR = "T_HDR";
    private static final String T_GRID = "T_GRID";
    private static final String T_SOUND = "T_SOUND";
    private static final String T_SETTINGS = "T_SETTINGS";
    private static final String[] MAIN_KEYS = {T_FLASH, T_TIMER, T_SMART, T_RATIO, T_MP, T_MORE};
    private static final String[] EXTRA_KEYS = {T_HDR, T_GRID, T_SOUND, T_SETTINGS};

    /** Bir simgenin son çizilen durumu (her 200 ms'de yeniden çizmemek için). */
    private final java.util.Map<ImageButton, String> shownKey = new java.util.HashMap<>();
    /** Kodla oluşturulan simgeler (döndürme için). */
    private final List<ImageButton> extraCells = new ArrayList<>();

    private float density() {
        return main.getResources().getDisplayMetrics().density;
    }

    private String ratioLabel(Modes.Mode mode) {
        if( mode == Modes.Mode.PANORAMA )
            return "";
        try {
            return main.getPreview().isVideo() ? options.valueLabel(Options.Kind.VIDEO_RES) : options.currentRatio();
        }
        catch(RuntimeException e) {
            MyDebug.logStackTrace(TAG, "ratio failed", e);
            return "";
        }
    }

    private boolean keyAvailable(String key, Modes.Mode mode) {
        Preview p = main.getPreview();
        switch( key ) {
            case T_FLASH: return p.supportsFlash() && p.getCurrentFlashValue() != null && options.flash() != null;
            case T_TIMER: return mode != Modes.Mode.PANORAMA;
            case T_SMART: return modes.smartAvailable();
            case T_RATIO: return !ratioLabel(mode).isEmpty();
            case T_MP: return (mode == Modes.Mode.PHOTO || mode == Modes.Mode.PRO) && options.highResLabel() != null;
            case T_HDR: return mode == Modes.Mode.PHOTO && modes.hdrAvailable();
            default: return true;
        }
    }

    /** Simgeyi durumuna göre çizer: çizgi simge (beyaz/sarı) ya da çerçeveli kısa yazı ("4:3", "3s", "HDR"). */
    private void bindKey(ImageButton b, String key, Modes.Mode mode, boolean inHand) {
        boolean show = keyAvailable(key, mode);
        // tek el kutusunda yeri sabit kalsın: kullanılamayan simgenin yeri boş durur, ızgara kaymaz
        int vis = show ? View.VISIBLE : inHand ? View.INVISIBLE : View.GONE;
        if( b.getVisibility() != vis )
            b.setVisibility(vis);
        if( !show )
            return;
        Options.Kind open = inHand ? handKind : topKind;
        int icon = 0;
        String badge = null;
        boolean on = false;
        switch( key ) {
            case T_FLASH: {
                String value = main.getPreview().getCurrentFlashValue();
                switch( value ) {
                    case "flash_auto":
                    case "flash_frontscreen_auto":
                        icon = R.drawable.k_ic_flash_auto;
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
                        break;
                }
                on |= open == Options.Kind.FLASH;
                break;
            }
            case T_TIMER: {
                String v = options.timerValue();
                if( !v.equals("0") ) {
                    String label = Options.secondsLabel(v); // "3 sn" -> "3s"
                    badge = (label.endsWith(" sn") ? label.substring(0, label.length() - 3) : label) + "s";
                    on = true;
                }
                else
                    icon = R.drawable.k_ic_timer;
                on |= open == Options.Kind.TIMER;
                break;
            }
            case T_SMART:
                icon = R.drawable.k_ic_smart;
                on = modes.smartOn();
                break;
            case T_RATIO:
                badge = ratioLabel(mode);
                on = open == Options.Kind.RATIO || open == Options.Kind.VIDEO_RES;
                break;
            case T_MP:
                badge = options.highResLabel();
                on = options.highResOn();
                break;
            case T_MORE:
                on = inHand ? handMore : menuOpen;
                icon = on ? R.drawable.k_ic_less : R.drawable.k_ic_more;
                break;
            case T_HDR:
                badge = "HDR";
                on = modes.hdrOn();
                break;
            case T_GRID:
                icon = R.drawable.k_ic_grid;
                on = options.gridOn();
                break;
            case T_SOUND:
                icon = options.soundOn() ? R.drawable.k_ic_sound : R.drawable.k_ic_sound_off;
                break;
            case T_SETTINGS:
                icon = R.drawable.k_ic_settings;
                break;
        }
        int color = on ? colorAccent : colorInk;
        String state = icon + "|" + badge + "|" + color;
        if( state.equals(shownKey.get(b)) )
            return;
        shownKey.put(b, state);
        if( badge != null ) {
            b.setImageTintList(null);
            b.setImageDrawable(new BadgeDrawable(badge, color, density()));
        }
        else {
            b.setImageResource(icon);
            b.setImageTintList(ColorStateList.valueOf(color));
        }
    }

    private void refreshKeys(Modes.Mode mode) {
        ImageButton[] top = {flash, timer, smart, ratio, mp, menu};
        for(int i = 0; i < top.length; i++)
            bindKey(top[i], MAIN_KEYS[i], mode, false);
        if( menuOpen )
            refreshExtrasRow(topExtrasRow, topExtras, mode, false, top);
        if( handOpen ) {
            refreshHandGrid(mode);
        }
    }

    private void refreshKeysSafe() {
        if( main.getPreview() == null || main.getPreview().getCameraController() == null )
            return;
        try {
            refreshKeys(modes.current());
        }
        catch(RuntimeException e) {
            MyDebug.logStackTrace(TAG, "keys failed", e);
        }
    }

    /** Ek ayarlar sırası üstteki sıranın sütunlarına oturur: aynı sayıda eşit kutu, soldan başlar. */
    private void refreshExtrasRow(LinearLayout row, List<ImageButton> cells, Modes.Mode mode, boolean inHand, ImageButton[] mainRow) {
        int cols = 0;
        for(ImageButton b : mainRow)
            if( b.getVisibility() == View.VISIBLE )
                cols++;
        StringBuilder sig = new StringBuilder().append(cols);
        for(int i = 0; i < cells.size(); i++) {
            bindKey(cells.get(i), EXTRA_KEYS[i], mode, inHand);
            sig.append(cells.get(i).getVisibility() == View.VISIBLE ? '1' : '0');
        }
        if( sig.toString().equals(row.getTag()) )
            return;
        row.setTag(sig.toString());
        row.removeAllViews();
        int used = 0;
        for(ImageButton b : cells) {
            if( b.getVisibility() != View.VISIBLE )
                continue;
            row.addView(b, new LinearLayout.LayoutParams(0, dp(48), 1f));
            used++;
        }
        for(; used < cols; used++)
            row.addView(new View(main), new LinearLayout.LayoutParams(0, dp(48), 1f));
    }

    private ImageButton makeCell(String key, boolean inHand) {
        ImageButton b = new ImageButton(main);
        b.setBackground(null);
        b.setScaleType(ImageView.ScaleType.CENTER);
        b.setRotation(uiRotationDegrees());
        b.setOnClickListener(v -> onKey(key, inHand));
        extraCells.add(b);
        return b;
    }

    private LinearLayout newRow() {
        LinearLayout row = new LinearLayout(main);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        return row;
    }

    /** Üst çubukta ya da tek el panelinde bir simgeye dokunuldu. */
    private void onKey(String key, boolean inHand) {
        Preview p = main.getPreview();
        if( p.isVideoRecording() || p.getCameraController() == null )
            return;
        root.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
        switch( key ) {
            case T_FLASH:
                kindKey(Options.Kind.FLASH, inHand);
                break;
            case T_TIMER:
                kindKey(Options.Kind.TIMER, inHand);
                break;
            case T_RATIO:
                kindKey(p.isVideo() ? Options.Kind.VIDEO_RES : Options.Kind.RATIO, inHand);
                break;
            case T_SMART:
                toggleSmart();
                break;
            case T_MP:
                if( !inHand )
                    closeAll();
                toggleHighRes();
                break;
            case T_MORE:
                if( inHand ) {
                    handMore = !handMore;
                    handKind = null;
                    bottomStrip.setVisibility(View.GONE);
                }
                else
                    toggleMenu();
                break;
            case T_HDR:
                toggleHdr();
                toast(modes.hdrOn() ? "HDR açık" : "HDR kapalı");
                break;
            case T_GRID:
                options.toggleGrid();
                toast(options.gridOn() ? "Izgara açık" : "Izgara kapalı");
                break;
            case T_SOUND:
                options.toggleSound();
                toast(options.soundOn() ? "Deklanşör sesi açık" : "Deklanşör sesi kapalı");
                break;
            case T_SETTINGS:
                closeAll();
                main.kameraRequireUnlock(() -> settingsScreen.open());
                return;
        }
        refreshKeysSafe();
        backCallback.setEnabled(anythingOpen());
    }

    private void toast(String text) {
        hint(text);
    }

    // ---- kısa bilgi kapsülü (sistem baloncuğu yerine): üst çubuğun altında ortada, kendiliğinden kaybolur ----

    private TextView hintView;
    private final Runnable hideHint = () -> {
        if( hintView != null )
            hintView.animate().alpha(0f).setDuration(220).setInterpolator(easing)
                    .withEndAction(() -> hintView.setVisibility(View.GONE)).start();
    };

    public void hint(String message) {
        if( root == null || message == null || message.trim().isEmpty() )
            return;
        if( hintView == null ) {
            hintView = new TextView(main);
            hintView.setTextColor(colorInk);
            hintView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
            hintView.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            hintView.setGravity(Gravity.CENTER);
            hintView.setMaxLines(3);
            hintView.setMaxWidth(dp(300));
            hintView.setPadding(dp(14), dp(7), dp(14), dp(7));
            hintView.setBackground(roundRect(main.getResources().getColor(R.color.k_scrim, null), dp(999)));
            hintView.setVisibility(View.GONE);
            ((ViewGroup)root).addView(hintView, new android.widget.FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP | Gravity.CENTER_HORIZONTAL));
        }
        hintView.setText(message.trim());
        placeCapsule(hintView, 0);
        hintView.bringToFront();
        handler.removeCallbacks(hideHint);
        hintView.animate().cancel();
        if( hintView.getVisibility() != View.VISIBLE ) {
            hintView.setAlpha(0f);
            hintView.setVisibility(View.VISIBLE);
        }
        hintView.animate().alpha(1f).setDuration(120).setInterpolator(easing).withEndAction(null).start();
        handler.postDelayed(hideHint, 1600);
    }

    // ---- geçişler: kamera yeniden kurulurken son kare donar (siyah ekran yerine), yeni görüntü gelince yumuşakça kaybolur ----

    private ImageView freezeView;
    private View blinkView;
    private Object freezeController;
    private long freezeAt, lastFrameAt, flipEndsAt;
    private boolean freezeGap;
    private final Runnable freezeTimeout = this::unfreeze;

    public void freezePreview(boolean flip) {
        if( root == null )
            return;
        Preview p = main.getPreview();
        if( p == null || p.getCameraController() == null )
            return;
        long now = System.currentTimeMillis();
        if( freezeView != null && freezeView.getVisibility() == View.VISIBLE && p.kameraFrameListener != null ) {
            // zaten donmuş (ör. mod değişimi iki adım): bekleme süresini uzat
            freezeAt = now;
            lastFrameAt = now;
            freezeGap = false;
            freezeController = p.getCameraController();
            handler.removeCallbacks(freezeTimeout);
            handler.postDelayed(freezeTimeout, 3000);
            return;
        }
        View pv = p.getView();
        if( !(pv instanceof android.view.TextureView) || pv.getWidth() == 0 || pv.getHeight() == 0 )
            return;
        Bitmap bm;
        try {
            // küçük alınır: büyütülünce yumuşak görünür (telefonların kendi kamerasındaki gibi bulanık geçiş)
            bm = ((android.view.TextureView)pv).getBitmap(Math.max(1, pv.getWidth() / 8), Math.max(1, pv.getHeight() / 8));
        }
        catch(RuntimeException e) {
            return;
        }
        if( bm == null )
            return;
        if( freezeView == null ) {
            freezeView = new ImageView(main);
            freezeView.setScaleType(ImageView.ScaleType.FIT_XY);
            freezeView.setVisibility(View.GONE);
            ((ViewGroup)root).addView(freezeView, 0, new android.widget.FrameLayout.LayoutParams(0, 0));
        }
        placeOverPreview(freezeView, pv);
        freezeView.animate().cancel();
        freezeBitmap = bm;
        freezeView.setImageBitmap(bm);
        // eski kare elle silinmez (recycle): görünüm o an hâlâ onu çiziyor olabilir, çöp toplayıcı halleder
        freezeView.setColorFilter(0x40000000, android.graphics.PorterDuff.Mode.SRC_ATOP);
        freezeView.setAlpha(1f);
        freezeView.setRotationY(0f);
        freezeView.setVisibility(View.VISIBLE);
        flipEndsAt = now;
        if( flip ) {
            freezeView.setCameraDistance(8000 * density());
            freezeView.animate().rotationY(180f).setDuration(420).setInterpolator(easing).withEndAction(null).start();
            flipEndsAt = now + 420;
        }
        freezeController = p.getCameraController();
        freezeAt = now;
        lastFrameAt = now;
        freezeGap = false;
        p.kameraFrameListener = this::onPreviewFrame;
        handler.removeCallbacks(freezeTimeout);
        handler.postDelayed(freezeTimeout, 3000);
    }

    private Bitmap freezeBitmap;

    private void placeOverPreview(View overlay, View pv) {
        int[] a = new int[2];
        int[] b = new int[2];
        pv.getLocationOnScreen(a);
        root.getLocationOnScreen(b);
        android.widget.FrameLayout.LayoutParams lp = (android.widget.FrameLayout.LayoutParams)overlay.getLayoutParams();
        lp.width = pv.getWidth();
        lp.height = pv.getHeight();
        lp.leftMargin = a[0] - b[0];
        lp.topMargin = a[1] - b[1];
        overlay.setLayoutParams(lp);
    }

    /** Yeni kare geldi: kamera gerçekten yeniden kurulduysa (kare akışında boşluk oldu ya da kamera değişti) donmuş kare kalkar. */
    private void onPreviewFrame() {
        long now = System.currentTimeMillis();
        if( now - lastFrameAt > 120 )
            freezeGap = true;
        lastFrameAt = now;
        Object cc = main.getPreview().getCameraController();
        boolean changed = cc != null && cc != freezeController;
        if( (changed || freezeGap) && now - freezeAt > 120 )
            unfreezeSoon();
        else if( !changed && !freezeGap && now - freezeAt > 700 )
            unfreeze(); // hiçbir şey yeniden kurulmadı
    }

    private void unfreezeSoon() {
        Preview p = main.getPreview();
        if( p.kameraFrameListener == null )
            return;
        p.kameraFrameListener = null;
        // ilk kareler henüz pozlanmamış olabilir: kısa bekle; çevirme bitmeden de kaldırma
        long wait = Math.max(120, flipEndsAt - System.currentTimeMillis());
        handler.removeCallbacks(freezeTimeout);
        handler.postDelayed(freezeTimeout, wait);
    }

    private void unfreeze() {
        handler.removeCallbacks(freezeTimeout);
        if( main.getPreview() != null )
            main.getPreview().kameraFrameListener = null;
        if( freezeView == null || freezeView.getVisibility() != View.VISIBLE )
            return;
        freezeView.animate().cancel();
        freezeView.animate().alpha(0f).setDuration(240).setInterpolator(easing).withEndAction(() -> {
            freezeView.setVisibility(View.GONE);
            freezeView.setImageDrawable(null);
            freezeView.setRotationY(0f);
            freezeBitmap = null;
        }).start();
    }

    /** Çekim anı: önizleme bir an kararıp açılır. */
    public void onCaptureStarted() {
        if( root == null )
            return;
        View pv = main.getPreview() == null ? null : main.getPreview().getView();
        if( pv == null || pv.getWidth() == 0 )
            return;
        if( blinkView == null ) {
            blinkView = new View(main);
            blinkView.setBackgroundColor(0xff000000);
            blinkView.setVisibility(View.GONE);
            ((ViewGroup)root).addView(blinkView, 0, new android.widget.FrameLayout.LayoutParams(0, 0));
        }
        placeOverPreview(blinkView, pv);
        blinkView.animate().cancel();
        blinkView.setAlpha(0f);
        blinkView.setVisibility(View.VISIBLE);
        blinkView.animate().alpha(0.75f).setDuration(50).withEndAction(() ->
                blinkView.animate().alpha(0f).setDuration(160).setInterpolator(easing)
                        .withEndAction(() -> blinkView.setVisibility(View.GONE)).start()).start();
    }

    private void kindKey(Options.Kind kind, boolean inHand) {
        if( !inHand ) {
            toggleTop(kind);
            return;
        }
        handKind = handKind == kind ? null : kind;
        List<Options.Group> groups = handKind == null ? new ArrayList<>() : groupsFor(handKind);
        if( groups.isEmpty() ) {
            handKind = null;
            handStrip.setVisibility(View.GONE);
            return;
        }
        fillStrip(handStrip, groups, true);
        handStrip.setVisibility(View.VISIBLE);
    }

    private void toggleHighRes() {
        if( main.getPreview().getCameraController() == null || main.getPreview().isTakingPhotoOrOnTimer() )
            return;
        try {
            options.toggleHighRes();
        }
        catch(RuntimeException e) {
            MyDebug.logStackTrace(TAG, "high res failed", e);
        }
    }

    private void toggleHdr() {
        try {
            modes.setHdr(!modes.hdrOn());
        }
        catch(RuntimeException e) {
            MyDebug.logStackTrace(TAG, "hdr failed", e);
        }
    }

    // ---- seçenek şeritleri ----

    private boolean anythingOpen() {
        return topKind != null || proKind != null || menuOpen || handOpen;
    }

    private void closeAll() {
        topKind = null;
        menuOpen = false;
        proKind = null;
        if( handOpen )
            closeHand();
        handKind = null;
        topStrip.setVisibility(View.GONE);
        bottomStrip.setVisibility(View.GONE);
        hideRuler();
        refreshBottomRowSafe();
        backCallback.setEnabled(false);
    }

    private void refreshBottomRowSafe() {
        if( main.getPreview() == null || main.getPreview().getCameraController() == null )
            return;
        try {
            refreshBottomRow(modes.current());
        }
        catch(RuntimeException e) {
            MyDebug.logStackTrace(TAG, "bottom row failed", e);
        }
    }

    /** Üst şeritteki bir ayara dokunuldu: seçenekleri şeridin hemen altında aç ya da kapat. */
    private void toggleTop(Options.Kind kind) {
        if( main.getPreview().isVideoRecording() || main.getPreview().getCameraController() == null )
            return;
        boolean wasOpen = topKind == kind;
        closeAll();
        if( wasOpen )
            return;
        List<Options.Group> groups = groupsFor(kind);
        if( groups.isEmpty() )
            return;
        topKind = kind;
        fillStrip(topStrip, groups, true);
        topStrip.setVisibility(View.VISIBLE);
        backCallback.setEnabled(true);
        refreshKeysSafe();
    }

    private List<Options.Group> groupsFor(Options.Kind kind) {
        List<Options.Group> list = new ArrayList<>();
        Options.Group g = options.group(kind);
        if( g != null )
            list.add(g);
        if( kind == Options.Kind.VIDEO_RES ) {
            Options.Group fps = options.fps();
            if( fps != null )
                list.add(fps);
        }
        return list;
    }

    private GradientDrawable roundRect(int color, float radius) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(radius);
        return d;
    }

    private TextView makeChip(String label, boolean selected) {
        TextView chip = new TextView(main);
        chip.setText(label);
        chip.setGravity(Gravity.CENTER);
        chip.setSingleLine(true);
        chip.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        chip.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        chip.setFontFeatureSettings("tnum");
        chip.setPadding(dp(12), 0, dp(12), 0);
        chip.setMinWidth(dp(48));
        setChipSelected(chip, selected);
        return chip;
    }

    private void setChipSelected(TextView chip, boolean selected) {
        chip.setSelected(selected);
        chip.setTextColor(selected ? colorAccentInk : colorInk);
        chip.setBackground(roundRect(selected ? colorAccent : colorSurface2, dp(18)));
    }

    /** Çipleri tek satıra dizer; gruplar arasında ince çizgi. closeAfterPick: seçince şerit kapanır. */
    private void fillStrip(HorizontalScrollView host, List<Options.Group> groups, boolean closeAfterPick) {
        host.removeAllViews();
        LinearLayout row = new LinearLayout(main);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER);
        row.setPadding(dp(16), dp(6), dp(16), dp(6));
        View firstSelected = null;
        for(int gi = 0; gi < groups.size(); gi++) {
            final Options.Group g = groups.get(gi);
            if( gi > 0 ) {
                View line = new View(main);
                line.setBackgroundColor(colorLine);
                LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(dp(1), dp(20));
                llp.setMarginStart(dp(12));
                llp.setMarginEnd(dp(4));
                row.addView(line, llp);
            }
            final List<TextView> chips = new ArrayList<>();
            for(int i = 0; i < g.size(); i++) {
                final int index = i;
                TextView chip = makeChip(g.labels.get(i), i == g.selected);
                chips.add(chip);
                if( i == g.selected && firstSelected == null )
                    firstSelected = chip;
                chip.setOnClickListener(v -> {
                    if( v.isSelected() ) {
                        if( closeAfterPick )
                            closeAll();
                        return;
                    }
                    v.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
                    for(TextView c : chips)
                        setChipSelected(c, c == v);
                    try {
                        options.apply(g.kind, g.values.get(index));
                    }
                    catch(RuntimeException e) {
                        MyDebug.logStackTrace(TAG, "apply failed", e);
                    }
                    if( closeAfterPick ) {
                        // seçim görünsün, sonra kapansın
                        handler.postDelayed(this::closeStripsAfterPick, 120);
                    }
                    refreshBottomRowSafe();
                });
                LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(36));
                if( row.getChildCount() > 0 )
                    clp.setMarginStart(dp(8));
                chip.setTag(R.id.k_chip_tag, Boolean.TRUE);
                row.addView(chip, clp);
                orientChip(chip, uiRotationDegrees());
            }
        }
        host.addView(row, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        host.scrollTo(0, 0);
        final View sel = firstSelected;
        if( sel != null ) {
            host.post(() -> {
                int x = sel.getLeft() - (host.getWidth() - sel.getWidth()) / 2;
                host.scrollTo(Math.max(0, x), 0);
            });
        }
    }

    /** Elle ISO açıkken pozlamaya dokunulunca: açıklama + tek dokunuşla otomatiğe dönüş. */
    private void fillEvLockedStrip(HorizontalScrollView host) {
        host.removeAllViews();
        LinearLayout row = new LinearLayout(main);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER);
        row.setPadding(dp(16), dp(6), dp(16), dp(6));
        TextView note = new TextView(main);
        note.setText("ISO elle ayarlıyken parlaklığı Hız belirler");
        note.setTextColor(colorInk2);
        note.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        row.addView(note);
        TextView chip = makeChip("ISO: Oto", false);
        chip.setOnClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
            options.applyIso(Options.AUTO);
            proKind = null;
            bottomStrip.setVisibility(View.GONE);
            hideRuler();
            refreshBottomRowSafe();
        });
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(36));
        clp.setMarginStart(dp(12));
        row.addView(chip, clp);
        host.addView(row);
    }

    private void closeStripsAfterPick() {
        if( topKind != null ) {
            topKind = null;
            topStrip.setVisibility(View.GONE);
        }
        if( handKind != null ) {
            handKind = null;
            handStrip.setVisibility(View.GONE);
        }
        refreshKeysSafe();
        refreshBottomRowSafe();
        backCallback.setEnabled(anythingOpen());
    }

    // ---- alt satır: hızlı ayarlar (yukarı kaydırınca) ya da Pro kontrolleri ----

    private static final String K_HDR = "HDR";
    private static final String K_MP = "MP";

    /** Xiaomi Pro sırası: BD, odak, hız, ISO, EV. */
    private List<String> proKeys() {
        List<String> keys = new ArrayList<>();
        Preview p = main.getPreview();
        if( options.whiteBalance() != null )
            keys.add(Options.Kind.WB.name());
        if( options.focus() != null )
            keys.add(Options.Kind.FOCUS.name());
        if( options.supportsManualExposure() ) {
            if( p.supportsExposureTime() )
                keys.add(Options.Kind.SHUTTER.name());
            keys.add(Options.Kind.ISO.name());
        }
        if( p.supportsExposures() )
            keys.add(Options.Kind.EV.name());
        return keys;
    }

    private static String keyLabel(String key) {
        switch( key ) {
            case "FLASH": return "Flaş";
            case "TIMER": return "Süre";
            case "RATIO": return "Oran";
            case "VIDEO_RES": return "Kalite";
            case "HDR": return "HDR";
            case "MP": return "Çözünürlük";
            case "EV": return "EV";
            case "ISO": return "ISO";
            case "SHUTTER": return "Hız";
            case "WB": return "BD";
            case "FOCUS": return "Odak";
            default: return key;
        }
    }

    private String keyValue(String key) {
        if( K_HDR.equals(key) )
            return modes.hdrOn() ? "Açık" : "Kapalı";
        if( K_MP.equals(key) ) {
            String l = options.highResLabel();
            return options.highResOn() && l != null ? l : "Normal";
        }
        return options.valueLabel(Options.Kind.valueOf(key));
    }

    private void refreshBottomRow(Modes.Mode mode) {
        boolean recording = main.getPreview().isVideoRecording();
        List<String> keys;
        Options.Kind active;
        if( recording ) {
            keys = new ArrayList<>();
            active = null;
            if( ruler.getVisibility() != View.GONE )
                hideRuler();
        }
        else if( topKind != null || menuOpen || handOpen ) {
            // üstte bir şey açıkken altta Pro satırı görünmesin (aynı anda iki taraf açık olmasın)
            keys = new ArrayList<>();
            active = null;
            if( ruler.getVisibility() != View.GONE )
                hideRuler();
        }
        else if( mode == Modes.Mode.PRO ) {
            keys = proKeys();
            active = proKind;
        }
        else {
            keys = new ArrayList<>();
            active = null;
        }
        if( keys.isEmpty() ) {
            bottomRow.setVisibility(View.GONE);
            rowKeys = keys;
            return;
        }
        if( !keys.equals(rowKeys) ) {
            rowKeys = keys;
            bottomRow.removeAllViews();
            for(String key : keys) {
                LinearLayout item = new LinearLayout(main);
                item.setOrientation(LinearLayout.VERTICAL);
                item.setGravity(Gravity.CENTER);
                item.setTag(key);
                TextView label = new TextView(main);
                label.setGravity(Gravity.CENTER_HORIZONTAL);
                label.setText(keyLabel(key));
                label.setTextColor(colorInk2);
                label.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
                label.setSingleLine(true);
                TextView value = new TextView(main);
                value.setGravity(Gravity.CENTER_HORIZONTAL);
                value.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
                value.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
                value.setFontFeatureSettings("tnum");
                value.setSingleLine(true);
                item.addView(label, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
                item.addView(value, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
                item.setOnClickListener(v -> onRowItem(key));
                bottomRow.addView(item, new LinearLayout.LayoutParams(0, dp(52), 1f));
                item.setRotation(uiRotationDegrees());
            }
        }
        bottomRow.setVisibility(View.VISIBLE);
        boolean evLocked = !options.isoAuto();
        // Pro: alan sabit yükseklikte; cetvel açıkken sadece sekme adları kalır (önizlemeyi örtmesin, zıplamasın)
        boolean pro = mode == Modes.Mode.PRO;
        boolean compact = pro && proKind != null;
        int itemH = !pro ? dp(52) : compact ? dp(PRO_TABS_H) : dp(PRO_TABS_H + PRO_RULER_H);
        for(int i = 0; i < bottomRow.getChildCount(); i++) {
            LinearLayout item = (LinearLayout)bottomRow.getChildAt(i);
            if( item.getLayoutParams().height != itemH ) {
                item.getLayoutParams().height = itemH;
                item.requestLayout();
            }
            String key = (String)item.getTag();
            TextView value = (TextView)item.getChildAt(1);
            value.setVisibility(compact ? View.GONE : View.VISIBLE);
            String text = keyValue(key);
            boolean auto = false;
            if( pro && !key.equals("EV") ) {
                String live = options.liveLabel(Options.Kind.valueOf(key));
                if( live != null ) {
                    text = "A " + live;
                    auto = true;
                }
            }
            if( !text.contentEquals(value.getText()) )
                value.setText(text);
            boolean isActive = active != null && active.name().equals(key);
            boolean disabled = key.equals("EV") && evLocked;
            value.setTextColor(isActive ? colorAccent : disabled || auto ? colorInk2 : colorInk);
            ((TextView)item.getChildAt(0)).setTextColor(isActive ? colorAccent : colorInk2);
        }
    }

    private void onRowItem(String key) {
        Preview p = main.getPreview();
        if( p.isVideoRecording() || p.getCameraController() == null )
            return;
        bottomRow.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
        if( K_HDR.equals(key) ) {
            toggleHdr();
            refreshBottomRowSafe();
            return;
        }
        if( K_MP.equals(key) ) {
            toggleHighRes();
            refreshBottomRowSafe();
            return;
        }
        Options.Kind kind = Options.Kind.valueOf(key);
        proKind = proKind == kind ? null : kind;
        showRuler(proKind);
        refreshBottomRowSafe();
        backCallback.setEnabled(anythingOpen());
    }

    // ---- Pro cetveli ----

    private static final int PRO_TABS_H = 28;   // dp
    private static final int PRO_RULER_H = 56;  // dp: 48 cetvel + 8 boşluk

    private void hideRuler() {
        if( ruler != null )
            ruler.setVisibility(View.GONE);
        rulerGroup = null;
        rulerApplied = null;
    }

    private void showRuler(Options.Kind kind) {
        bottomStrip.setVisibility(View.GONE);
        hideRuler();
        if( kind == null )
            return;
        if( kind == Options.Kind.EV && !options.isoAuto() ) {
            fillEvLockedStrip(bottomStrip);
            bottomStrip.setVisibility(View.VISIBLE);
            return;
        }
        Options.Group g = options.group(kind);
        if( g == null || g.size() < 2 )
            return;
        rulerGroup = g;
        int sel = g.selected >= 0 ? g.selected : g.resetIndex;
        rulerApplied = g.values.get(sel);
        ruler.setValues(g.labels, sel, g.resetIndex);
        ruler.setVisibility(View.VISIBLE);
    }

    private void onRulerValue(int index, boolean finished) {
        Options.Group g = rulerGroup;
        Preview p = main.getPreview();
        if( g == null || index < 0 || index >= g.size() || p.getCameraController() == null || p.isVideoRecording() )
            return;
        String v = g.values.get(index);
        if( v.equals(rulerApplied) )
            return;
        // otomatik <-> elle geçişi kamerayı yeniden kurar: sürüklerken değil, bırakınca uygula
        boolean handover = (g.kind == Options.Kind.ISO || g.kind == Options.Kind.SHUTTER)
                && (Options.AUTO.equals(v) || options.isoAuto());
        if( handover && !finished )
            return;
        rulerApplied = v;
        try {
            options.apply(g.kind, v);
        }
        catch(RuntimeException e) {
            MyDebug.logStackTrace(TAG, "ruler apply failed", e);
        }
        refreshBottomRowSafe();
    }

    private void showBottomStrip(Options.Kind kind, boolean closeAfterPick) {
        if( kind == null ) {
            bottomStrip.setVisibility(View.GONE);
            return;
        }
        if( kind == Options.Kind.EV && !options.isoAuto() ) {
            fillEvLockedStrip(bottomStrip);
        }
        else {
            List<Options.Group> groups = groupsFor(kind);
            if( groups.isEmpty() ) {
                bottomStrip.setVisibility(View.GONE);
                return;
            }
            fillStrip(bottomStrip, groups, closeAfterPick);
        }
        bottomStrip.setVisibility(View.VISIBLE);
    }

    // ---- ek ayarlar (üstte ˅ ile bir kat aşağı açılır) ve tek el paneli (önizlemede aşağı kaydırınca) ----

    private boolean handOpen;          // üst çubuk simgeleri altta
    private boolean handMore;          // tek el panelinde ek ayarlar sırası açık
    private Options.Kind handKind;     // tek el panelinde seçenekleri açık ayar
    private LinearLayout topExtrasRow;
    private final List<ImageButton> topExtras = new ArrayList<>();
    private static final String[] HAND_KEYS = {T_FLASH, T_TIMER, T_SMART, T_RATIO, T_MP, T_HDR, T_GRID, T_SOUND, T_SETTINGS};
    private static final int HAND_CELL_H = 52; // dp
    private final List<ImageButton> handCells = new ArrayList<>();
    private HorizontalScrollView handStrip;   // seçenekler (flaş, süre, oran): ayrı kutu, ızgaranın hemen üstünde
    private LinearLayout handGrid;

    private void toggleMenu() {
        if( main.getPreview().isVideoRecording() )
            return;
        boolean wasOpen = menuOpen;
        closeAll();
        if( wasOpen ) {
            refreshKeysSafe();
            return;
        }
        menuOpen = true;
        if( topExtrasRow == null ) {
            topExtrasRow = newRow();
            View bar = ((ViewGroup)topbar).getChildAt(0);
            topExtrasRow.setPadding(bar.getPaddingStart(), 0, bar.getPaddingEnd(), dp(4));
            for(String key : EXTRA_KEYS)
                topExtras.add(makeCell(key, false));
        }
        topStrip.removeAllViews();
        topExtrasRow.setTag(null);
        topStrip.addView(topExtrasRow, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        refreshKeysSafe();
        topStrip.setVisibility(View.VISIBLE);
        backCallback.setEnabled(true);
    }

    /** İki sabit sıra: üstte çekim ayarları, altta ek ayarlar. */
    private static final String[] HAND_ROW1 = {T_FLASH, T_TIMER, T_SMART, T_RATIO, T_MP};
    private static final String[] HAND_ROW2 = {T_HDR, T_GRID, T_SOUND, T_SETTINGS};
    private final java.util.Map<String, ImageButton> handByKey = new java.util.HashMap<>();
    private int handCols;

    private void buildHand() {
        if( !handCells.isEmpty() )
            return;
        handGrid = new LinearLayout(main);
        handGrid.setOrientation(LinearLayout.VERTICAL);
        hand.addView(handGrid, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        for(String key : HAND_KEYS) {
            ImageButton b = makeCell(key, true);
            handCells.add(b);
            handByKey.put(key, b);
        }
    }

    /** Sütun sayısı kameraya göre bir kez belirlenir (yüksek çözünürlük yoksa 4, varsa 5) ve dokunuşlarla değişmez:
     *  böylece sağda boş sütun kalmaz, simgelerin yeri de kaymaz. */
    private void layoutHandGrid(int cols) {
        handCols = cols;
        for(int r = 0; r < handGrid.getChildCount(); r++)
            ((ViewGroup)handGrid.getChildAt(r)).removeAllViews();
        handGrid.removeAllViews();
        for(String[] keys : new String[][]{HAND_ROW1, HAND_ROW2}) {
            LinearLayout row = newRow();
            handGrid.addView(row, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(HAND_CELL_H)));
            int n = 0;
            for(String key : keys) {
                if( n == cols )
                    break;
                if( key.equals(T_MP) && cols < 5 )
                    continue;
                row.addView(handByKey.get(key), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f));
                n++;
            }
            for(; n < cols; n++)
                row.addView(new View(main), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f));
        }
    }

    private void refreshHandGrid(Modes.Mode mode) {
        int cols = keyAvailable(T_MP, mode) ? 5 : 4;
        if( cols != handCols )
            layoutHandGrid(cols);
        for(int i = 0; i < handCells.size(); i++)
            bindKey(handCells.get(i), HAND_KEYS[i], mode, true);
    }

    /** Kutunun alt kenarı zoom düğmelerinin 12dp üstünde sabit; yüksekliği de sabit (ölçülmeyi beklemez,
     *  ilk açılışta da doğru yerde). Seçenekler kutusu onun 8dp üstünde. */
    private void positionHand() {
        if( hand == null || root.getHeight() == 0 || zoomRowY <= 0 )
            return;
        int bottomGap = Math.max(0, root.getHeight() - Math.round(zoomRowY) + dp(12));
        android.widget.FrameLayout.LayoutParams lp = (android.widget.FrameLayout.LayoutParams)hand.getLayoutParams();
        if( lp.bottomMargin != bottomGap ) {
            lp.bottomMargin = bottomGap;
            hand.setLayoutParams(lp);
        }
        int rows = 2;
        int handH = rows * dp(HAND_CELL_H) + hand.getPaddingTop() + hand.getPaddingBottom();
        android.widget.FrameLayout.LayoutParams sp = (android.widget.FrameLayout.LayoutParams)handStrip.getLayoutParams();
        int stripGap = bottomGap + handH + dp(8);
        if( sp.bottomMargin != stripGap ) {
            sp.bottomMargin = stripGap;
            handStrip.setLayoutParams(sp);
        }
    }

    /** Üst çubuktaki simgeler aşağı iner (tek elle ulaşılsın); üstte görünmezler. */
    private void openHand() {
        Preview p = main.getPreview();
        if( p.isVideoRecording() || p.getCameraController() == null )
            return;
        closeAll();
        buildHand();
        handOpen = true;
        handMore = false;
        handKind = null;
        handStrip.setVisibility(View.GONE);
        positionHand();
        refreshKeysSafe();
        refreshBottomRowSafe();
        hand.animate().cancel();
        hand.setVisibility(View.VISIBLE);
        hand.setAlpha(0f);
        hand.setTranslationY(-dp(48));
        hand.animate().alpha(1f).translationY(0f).setInterpolator(easing).setDuration(220).withEndAction(null).start();
        topLeft.animate().cancel();
        topLeft.animate().alpha(0f).translationY(dp(24)).setInterpolator(easing).setDuration(160)
                .withEndAction(() -> {
                    if( handOpen )
                        topLeft.setVisibility(View.INVISIBLE);
                    topLeft.setAlpha(1f);
                    topLeft.setTranslationY(0f);
                }).start();
        backCallback.setEnabled(true);
    }

    /** Simgeler üst çubuğa geri çıkar. */
    private void closeHand() {
        handOpen = false;
        handMore = false;
        handKind = null;
        handStrip.setVisibility(View.GONE);
        hand.animate().cancel();
        hand.animate().alpha(0f).translationY(-dp(48)).setInterpolator(easing).setDuration(160)
                .withEndAction(() -> {
                    if( !handOpen )
                        hand.setVisibility(View.GONE);
                }).start();
        topLeft.animate().cancel();
        topLeft.setVisibility(View.VISIBLE);
        topLeft.setAlpha(0f);
        topLeft.setTranslationY(dp(24));
        topLeft.animate().alpha(1f).translationY(0f).setInterpolator(easing).setDuration(220).withEndAction(null).start();
    }

    // ---- mod şeridi ----

    private void refreshModes(Modes.Mode mode) {
        List<Modes.Mode> list = modes.available();
        if( !list.equals(shownModes) ) {
            shownModes = new ArrayList<>(list);
            modesRow.removeAllViews();
            for(Modes.Mode m : list) {
                TextView t = new TextView(main);
                t.setText(m.label);
                t.setTag(m);
                t.setGravity(Gravity.CENTER);
                t.setTextSize(TypedValue.COMPLEX_UNIT_PX, main.getResources().getDimension(R.dimen.k_text_mode));
                t.setTypeface(Typeface.DEFAULT_BOLD);
                t.setLetterSpacing(0.08f);
                t.setPadding(dp(12), 0, dp(12), 0);
                t.setOnClickListener(v -> selectMode(m));
                modesRow.addView(t, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.MATCH_PARENT));
            }
            shownMode = null;
        }
        if( mode != shownMode ) {
            boolean animate = shownMode != null;
            shownMode = mode;
            for(int i = 0; i < modesRow.getChildCount(); i++) {
                TextView t = (TextView)modesRow.getChildAt(i);
                t.setTextColor(t.getTag() == mode ? colorAccent : colorInk2);
            }
            if( mode != Modes.Mode.PRO ) {
                proKind = null;
                hideRuler();
            }
            modesRow.post(() -> centerModes(animate));
        }
    }

    /** Seçili mod adı ekranın ortasına gelecek şekilde şeridi kaydırır. */
    private void centerModes(boolean animate) {
        if( shownMode == null || modeBar.getWidth() == 0 )
            return;
        for(int i = 0; i < modesRow.getChildCount(); i++) {
            View t = modesRow.getChildAt(i);
            if( t.getTag() != shownMode )
                continue;
            if( t.getWidth() == 0 )
                return;
            float target = modeBar.getWidth() / 2f - (t.getLeft() + t.getWidth() / 2f);
            if( animate )
                modesRow.animate().translationX(target).setDuration(220).setInterpolator(easing).start();
            else
                modesRow.setTranslationX(target);
            return;
        }
    }

    private void selectMode(Modes.Mode m) {
        Preview p = main.getPreview();
        if( p.isVideoRecording() || p.isTakingPhotoOrOnTimer() || m == modes.current() )
            return;
        modeBar.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
        closeAll();
        evHandle.setVisibility(View.GONE);
        try {
            modes.switchTo(m);
        }
        catch(RuntimeException e) {
            MyDebug.logStackTrace(TAG, "mode switch failed", e);
        }
        safeRefresh();
    }

    private void stepMode(int dir) {
        List<Modes.Mode> list = modes.available();
        int idx = list.indexOf(modes.current());
        int next = idx + dir;
        if( idx < 0 || next < 0 || next >= list.size() )
            return;
        selectMode(list.get(next));
    }

    // ---- önizleme hareketleri (MainActivity.dispatchTouchEvent'ten) ----

    private int gState; // 0: yok, 1: izleniyor (önizlemeye geçiyor), 2: bizde, 3: bırakıldı, 4: pozlama sürükleniyor
    private float gx, gy;
    private boolean closeOnUp;
    private boolean evDragPossible;
    private int evStartIdx;
    private float evStartY;

    // ---- uzun basınca AE/AF kilidi (iPhone): odak ve pozlama o noktada sabitlenir ----

    private long longPressDownTime;
    private boolean aeafLocked;
    private Object lockController;
    private String lockPrevFocus;
    private TextView lockBadge;
    private final Runnable longPress = this::onLongPressPreview;
    private final Runnable applyLock = this::applyAeAfLock;

    private void onLongPressPreview() {
        Preview p = main.getPreview();
        if( gState != 1 || p.getCameraController() == null || p.isTakingPhotoOrOnTimer() || p.isVideoRecording() )
            return;
        gState = 5;
        root.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
        if( aeafLocked )
            unlockAeAf();
        // önce o noktaya odaklan (önizlemeye o noktada bir dokunuş bitmiş gibi bildir)
        View pv = p.getView();
        int[] loc = new int[2];
        pv.getLocationOnScreen(loc);
        MotionEvent up = MotionEvent.obtain(longPressDownTime, android.os.SystemClock.uptimeMillis(), MotionEvent.ACTION_UP, gx - loc[0], gy - loc[1], 0);
        try {
            p.touchEvent(up);
        }
        catch(RuntimeException ex) {
            MyDebug.logStackTrace(TAG, "lock focus touch failed", ex);
        }
        up.recycle();
        try {
            onPreviewTap(gx, gy);
        }
        catch(RuntimeException ex) {
            MyDebug.logStackTrace(TAG, "tap failed", ex);
        }
        showLockBadge("AE/AF KİLİDİ", true);
        handler.removeCallbacks(applyLock);
        handler.postDelayed(applyLock, 700); // odak otursun, sonra kilitle
    }

    private void applyAeAfLock() {
        Preview p = main.getPreview();
        if( p.getCameraController() == null )
            return;
        try {
            String cur = p.getCurrentFocusValue();
            if( cur != null && !cur.equals("focus_mode_locked") && !cur.equals("focus_mode_manual2") && p.kameraSetFocusTemporary("focus_mode_locked") )
                lockPrevFocus = cur;
            if( p.supportsExposureLock() && !p.isExposureLocked() )
                p.toggleExposureLock();
        }
        catch(RuntimeException ex) {
            MyDebug.logStackTrace(TAG, "aeaf lock failed", ex);
        }
        aeafLocked = true;
        lockController = p.getCameraController();
        showLockBadge("AE/AF KİLİDİ", false);
    }

    private void unlockAeAf() {
        handler.removeCallbacks(applyLock);
        Preview p = main.getPreview();
        if( p != null && p.getCameraController() != null && p.getCameraController() == lockController ) {
            try {
                if( lockPrevFocus != null )
                    p.kameraSetFocusTemporary(lockPrevFocus);
                if( p.isExposureLocked() )
                    p.toggleExposureLock();
            }
            catch(RuntimeException ex) {
                MyDebug.logStackTrace(TAG, "aeaf unlock failed", ex);
            }
        }
        aeafLocked = false;
        lockPrevFocus = null;
        lockController = null;
        if( lockBadge != null )
            lockBadge.animate().alpha(0f).setDuration(160).withEndAction(() -> lockBadge.setVisibility(View.GONE)).start();
    }

    /** Kamera yeniden açıldıysa (mod, lens) kilit de gitmiştir. */
    private void checkLockStale() {
        if( !aeafLocked )
            return;
        if( main.getPreview().getCameraController() != lockController ) {
            aeafLocked = false;
            lockPrevFocus = null;
            lockController = null;
            if( lockBadge != null )
                lockBadge.setVisibility(View.GONE);
        }
    }

    /** Sarı kapsül (iPhone'daki gibi), kilit açılana kadar durur. pulse: kilitleniyor. */
    private void showLockBadge(String text, boolean pulse) {
        if( lockBadge == null ) {
            lockBadge = new TextView(main);
            lockBadge.setTextColor(main.getResources().getColor(R.color.k_accent_ink, null));
            lockBadge.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
            lockBadge.setTypeface(Typeface.DEFAULT_BOLD);
            lockBadge.setLetterSpacing(0.06f);
            lockBadge.setPadding(dp(10), dp(4), dp(10), dp(4));
            lockBadge.setBackground(roundRect(colorAccent, dp(4)));
            lockBadge.setVisibility(View.GONE);
            ((ViewGroup)root).addView(lockBadge, new android.widget.FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP | Gravity.CENTER_HORIZONTAL));
        }
        lockBadge.setText(text);
        placeCapsule(lockBadge, 0);
        lockBadge.animate().cancel();
        lockBadge.setVisibility(View.VISIBLE);
        if( pulse ) {
            lockBadge.setAlpha(0f);
            lockBadge.setScaleX(1.25f);
            lockBadge.setScaleY(1.25f);
            lockBadge.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(220).setInterpolator(easing).withEndAction(null).start();
        }
        else
            lockBadge.setAlpha(1f);
    }

    // ---- video kaydı düğmeleri ----

    private void refreshRecButtons(boolean recording) {
        Preview p = main.getPreview();
        boolean pauseOk = recording && Build.VERSION.SDK_INT >= Build.VERSION_CODES.N;
        boolean snapOk = recording && p.supportsPhotoVideoRecording() && main.getApplicationInterface().usePhotoVideoRecording();
        recPause.setVisibility(pauseOk ? View.VISIBLE : View.GONE);
        recSnap.setVisibility(snapOk ? View.VISIBLE : View.GONE);
        if( pauseOk ) {
            boolean paused = p.isVideoRecordingPaused();
            Object tag = recPause.getTag();
            if( !Boolean.valueOf(paused).equals(tag) ) {
                recPause.setTag(paused);
                recPause.setImageResource(paused ? R.drawable.k_ic_play : R.drawable.k_ic_pause);
                recPause.setContentDescription(paused ? "Kayda devam et" : "Kaydı duraklat");
            }
        }
    }

    // ---- zoom çarkı: zoom düğmelerinde sürükleyince ya da uzun basınca açılır ----

    private RulerView zoomDial;
    private final List<Float> dialRatios = new ArrayList<>();
    private final Runnable hideDial = this::hideZoomDial;
    private final Runnable zoomLongPress = () -> {
        if( !this.dragging )
            showZoomDial();
    };

    private void showZoomDial() {
        Preview p = main.getPreview();
        if( p.getCameraController() == null || !p.supportsZoom() )
            return;
        float min = p.getMinZoomRatio(), max = p.getMaxZoomRatio();
        if( max - min < 0.2f )
            return;
        dialRatios.clear();
        List<String> labels = new ArrayList<>();
        float r = Math.round(min * 10f) / 10f;
        while( r <= max + 0.001f ) {
            dialRatios.add(r);
            labels.add(String.format(Locale.US, "%.1f×", r));
            r = Math.round((r + (r < 10f ? 0.1f : 0.5f)) * 10f) / 10f;
        }
        if( dialRatios.size() < 2 )
            return;
        if( zoomDial == null ) {
            zoomDial = new RulerView(main);
            zoomDial.setVisibility(View.GONE);
            android.widget.FrameLayout.LayoutParams lp = new android.widget.FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(48), Gravity.TOP);
            lp.leftMargin = dp(16);
            lp.rightMargin = dp(16);
            ((ViewGroup)root).addView(zoomDial, lp);
            zoomDial.setListener(new RulerView.Listener() {
                @Override
                public void onValue(int index, boolean finished) {
                    if( index >= 0 && index < dialRatios.size() )
                        zoomToRatio(dialRatios.get(index), false);
                    scheduleHideDial();
                }
                @Override
                public void onReset() {
                    int i = nearestDialIndex(1f);
                    zoomDial.setSelected(i);
                    zoomToRatio(dialRatios.get(i), true);
                    scheduleHideDial();
                }
            });
        }
        zoomDial.setValues(labels, nearestDialIndex(p.getZoomRatio()), nearestDialIndex(1f));
        zoomDial.setTranslationY(zoomRowY + (zoomRow.getHeight() - dp(48)) / 2f);
        zoomDial.setRotation(0f);
        zoomDial.setTextRotation(uiRotationDegrees());
        if( zoomDial.getVisibility() != View.VISIBLE ) {
            zoomDial.setVisibility(View.VISIBLE);
            zoomDial.setAlpha(0f);
            zoomDial.animate().alpha(1f).setDuration(160).setInterpolator(easing).start();
            zoomRow.animate().alpha(0f).setDuration(120).start();
        }
        handler.removeCallbacks(hideDial);
    }

    private int nearestDialIndex(float ratio) {
        int best = 0;
        for(int i = 1; i < dialRatios.size(); i++)
            if( Math.abs(dialRatios.get(i) - ratio) < Math.abs(dialRatios.get(best) - ratio) )
                best = i;
        return best;
    }

    private void scheduleHideDial() {
        handler.removeCallbacks(hideDial);
        handler.postDelayed(hideDial, 1800);
    }

    private void hideZoomDial() {
        handler.removeCallbacks(hideDial);
        if( zoomDial == null || zoomDial.getVisibility() != View.VISIBLE )
            return;
        zoomDial.animate().alpha(0f).setDuration(160).withEndAction(() -> zoomDial.setVisibility(View.GONE)).start();
        zoomRow.animate().alpha(1f).setDuration(160).start();
    }

    private boolean dialVisible() {
        return zoomDial != null && zoomDial.getVisibility() == View.VISIBLE;
    }

    // ---- dokun-odakla pozlama güneşi (iPhone ve Xiaomi'de ortak) ----

    private final Runnable hideEvHandle = () -> {
        if( evHandle != null && gState != 4 )
            evHandle.setVisibility(View.GONE);
    };

    private void createEvHandle() {
        LinearLayout h = new LinearLayout(main);
        h.setOrientation(LinearLayout.HORIZONTAL);
        h.setGravity(Gravity.CENTER_VERTICAL);
        ImageView sun = new ImageView(main);
        sun.setImageResource(R.drawable.k_ic_sun);
        sun.setImageTintList(ColorStateList.valueOf(colorAccent));
        h.addView(sun, new LinearLayout.LayoutParams(dp(24), dp(24)));
        evHandleText = new TextView(main);
        evHandleText.setTextColor(colorAccent);
        evHandleText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        evHandleText.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        evHandleText.setFontFeatureSettings("tnum");
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tlp.setMarginStart(dp(4));
        h.addView(evHandleText, tlp);
        h.setVisibility(View.GONE);
        ((ViewGroup)root).addView(h, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        evHandle = h;
    }

    private boolean evAvailable() {
        Preview p = main.getPreview();
        return p != null && p.getCameraController() != null && !p.isVideoRecording()
                && p.supportsExposures() && options.isoAuto();
    }

    /** Önizlemeye dokunuldu (odak önizlemede): güneşi odak noktasının yanında göster. */
    private void onPreviewTap(float rawX, float rawY) {
        handler.removeCallbacks(hideEvHandle);
        if( !evAvailable() ) {
            evHandle.setVisibility(View.GONE);
            return;
        }
        // iPhone gibi: yeni odak noktası pozlama ayarını sıfırlar (Pro modda elle ayar korunur)
        if( modes.current() != Modes.Mode.PRO && main.getPreview().getCurrentExposure() != 0 )
            options.setEvSteps(0);
        evHandleText.setText("");
        int[] rootLoc = new int[2];
        root.getLocationOnScreen(rootLoc);
        evHandle.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED);
        float w = evHandle.getMeasuredWidth() + dp(40); // değer yazısına yer
        float x = rawX - rootLoc[0] + dp(44);
        if( x + w > root.getWidth() - dp(8) )
            x = rawX - rootLoc[0] - dp(44) - dp(24);
        evHandle.setTranslationX(x);
        evHandle.setTranslationY(rawY - rootLoc[1] - dp(12));
        evHandle.setVisibility(View.VISIBLE);
        handler.postDelayed(hideEvHandle, 3000);
    }

    /** Güneş görünürken önizlemede yukarı/aşağı sürüklemek parlaklığı değiştirir (80dp = 1 EV). */
    private void onEvDrag(float rawY) {
        Preview p = main.getPreview();
        if( p.getCameraController() == null )
            return;
        float step = p.getExposureStep();
        if( step <= 0 )
            return;
        float evDelta = -(rawY - evStartY) / dp(80);
        int idx = evStartIdx + Math.round(evDelta / step);
        idx = Math.max(p.getMinimumExposure(), Math.min(p.getMaximumExposure(), idx));
        if( idx != p.getCurrentExposure() ) {
            int beforeWhole = (int)Math.floor(p.getCurrentExposure() * step + 1e-4);
            options.setEvSteps(idx);
            int afterWhole = (int)Math.floor(idx * step + 1e-4);
            if( beforeWhole != afterWhole || idx == 0 )
                evHandle.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
        }
        evHandleText.setText(Options.formatEv(idx * step));
    }

    private boolean inPreviewZone(float x, float y) {
        int[] loc = new int[2];
        topbar.getLocationOnScreen(loc);
        float top = loc[1] + topbar.getHeight();
        bottom.getLocationOnScreen(loc);
        float bot = loc[1];
        if( y <= top || y >= bot )
            return false;
        for(View box : new View[]{hand, handStrip}) {
            if( box == null || box.getVisibility() != View.VISIBLE )
                continue;
            box.getLocationOnScreen(loc);
            if( x >= loc[0] && x <= loc[0] + box.getWidth() && y >= loc[1] && y <= loc[1] + box.getHeight() )
                return false;
        }
        if( zoomRow.getVisibility() == View.VISIBLE ) {
            zoomRow.getLocationOnScreen(loc);
            float pad = dp(8);
            if( x >= loc[0] - pad && x <= loc[0] + zoomRow.getWidth() + pad
                    && y >= loc[1] - pad && y <= loc[1] + zoomRow.getHeight() + pad )
                return false;
        }
        return true;
    }

    public boolean isSettingsOpen() {
        return settingsScreen != null && settingsScreen.isOpen();
    }

    public int onActivityTouch(MotionEvent e) {
        if( root == null || root.getVisibility() != View.VISIBLE || isSettingsOpen() )
            return TOUCH_PASS;
        switch( e.getActionMasked() ) {
            case MotionEvent.ACTION_DOWN:
                gState = 0;
                if( !inPreviewZone(e.getRawX(), e.getRawY()) )
                    return TOUCH_PASS;
                gx = e.getRawX();
                gy = e.getRawY();
                if( anythingOpen() ) {
                    // açık bir şerit varken önizlemeye dokunmak sadece kapatır (odaklamaz)
                    gState = 2;
                    closeOnUp = true;
                    return TOUCH_CONSUME;
                }
                if( main.getPreview().isVideoRecording() )
                    return TOUCH_PASS;
                gState = 1;
                evDragPossible = evHandle.getVisibility() == View.VISIBLE && evAvailable();
                longPressDownTime = e.getDownTime();
                handler.removeCallbacks(longPress);
                if( modes.current() != Modes.Mode.PRO )
                    handler.postDelayed(longPress, 550);
                return TOUCH_PASS;
            case MotionEvent.ACTION_POINTER_DOWN:
                handler.removeCallbacks(longPress);
                if( gState == 5 ) {
                    gState = 6;
                    return TOUCH_START_CONSUME;
                }
                if( gState == 1 )
                    gState = 3; // iki parmak: zoom önizlemenin
                return gState == 2 || gState == 4 ? TOUCH_CONSUME : TOUCH_PASS;
            case MotionEvent.ACTION_MOVE:
                if( gState == 5 ) {
                    gState = 6; // kilit kuruldu: önizlemenin kendi dokunuşu iptal (tekrar odaklamasın)
                    return TOUCH_START_CONSUME;
                }
                if( gState == 6 )
                    return TOUCH_CONSUME;
                if( gState == 1 && Math.hypot(e.getRawX() - gx, e.getRawY() - gy) > dp(10) )
                    handler.removeCallbacks(longPress);
                if( gState == 1 ) {
                    float dx = e.getRawX() - gx;
                    float dy = e.getRawY() - gy;
                    if( Math.hypot(dx, dy) > dp(16) ) {
                        if( evDragPossible && Math.abs(dy) > Math.abs(dx) ) {
                            gState = 4;
                            handler.removeCallbacks(hideEvHandle);
                            evStartIdx = main.getPreview().getCurrentExposure();
                            evStartY = e.getRawY();
                            return TOUCH_START_CONSUME;
                        }
                        gState = 2;
                        closeOnUp = false;
                        return TOUCH_START_CONSUME;
                    }
                    return TOUCH_PASS;
                }
                if( gState == 4 ) {
                    try {
                        onEvDrag(e.getRawY());
                    }
                    catch(RuntimeException ex) {
                        MyDebug.logStackTrace(TAG, "ev drag failed", ex);
                    }
                    return TOUCH_CONSUME;
                }
                return gState == 2 ? TOUCH_CONSUME : TOUCH_PASS;
            case MotionEvent.ACTION_UP:
                handler.removeCallbacks(longPress);
                if( gState == 5 || gState == 6 ) {
                    int st = gState;
                    gState = 0;
                    return st == 5 ? TOUCH_START_CONSUME : TOUCH_CONSUME;
                }
                if( gState == 1 && aeafLocked )
                    unlockAeAf(); // yeni dokunuş kilidi açar, odak oraya gider
                if( gState == 2 ) {
                    gState = 0;
                    onSwipe(e.getRawX() - gx, e.getRawY() - gy);
                    return TOUCH_CONSUME;
                }
                if( gState == 4 ) {
                    gState = 0;
                    handler.postDelayed(hideEvHandle, 3000);
                    return TOUCH_CONSUME;
                }
                if( gState == 1 ) {
                    // dokunma: önizleme odaklar, biz güneşi gösteririz
                    try {
                        onPreviewTap(e.getRawX(), e.getRawY());
                    }
                    catch(RuntimeException ex) {
                        MyDebug.logStackTrace(TAG, "tap failed", ex);
                    }
                }
                gState = 0;
                return TOUCH_PASS;
            case MotionEvent.ACTION_CANCEL:
                handler.removeCallbacks(longPress);
                if( gState == 5 || gState == 6 ) {
                    gState = 0;
                    return TOUCH_CONSUME;
                }
                if( gState == 4 ) {
                    gState = 0;
                    handler.postDelayed(hideEvHandle, 3000);
                    return TOUCH_CONSUME;
                }
                if( gState == 2 ) {
                    gState = 0;
                    return TOUCH_CONSUME;
                }
                gState = 0;
                return TOUCH_PASS;
            default:
                return gState == 2 || gState == 4 ? TOUCH_CONSUME : TOUCH_PASS;
        }
    }

    private void onSwipe(float dx, float dy) {
        float min = dp(48);
        if( Math.abs(dy) > Math.abs(dx) * 1.2f && Math.abs(dy) > min ) {
            // yukarıdan aşağı: diğer ayarlar menüsü üstten iner; aşağıdan yukarı: kapanır
            if( dy > 0 ) {
                if( !handOpen )
                    openHand();
            }
            else {
                closeAll();
            }
        }
        else if( Math.abs(dx) > Math.abs(dy) * 1.2f && Math.abs(dx) > min ) {
            stepMode(dx < 0 ? 1 : -1);
        }
        else if( closeOnUp ) {
            closeAll();
        }
    }

    // ---- zoom ----

    private Lenses lenses() {
        if( lenses == null )
            lenses = Lenses.detect(main);
        return lenses;
    }

    /** Geniş açıdayken gösterilen zoom ana kameraya göre (ör. 0.6 × kamera zoom'u). */
    private float displayBase(int cameraId) {
        Lenses l = lenses();
        return l.hasUltraWide() && cameraId == l.ultraWide ? l.ultraWideFactor : 1f;
    }

    private void refreshZoom(Preview preview, boolean recording) {
        if( preview.getCameraController() == null )
            return;
        int camId = preview.getCameraId();
        Lenses l = lenses();
        boolean lensStops = l.hasUltraWide() && (camId == l.main || camId == l.ultraWide);

        // lens değişti: bekleyen zoom'u yeni kamerada uygula (ör. geniş açıdan "2"ye dokunuldu)
        if( pendingZoom > 0 && camId == l.main && preview.supportsZoom() ) {
            float z = pendingZoom;
            pendingZoom = 0;
            zoomToRatio(z, false);
        }

        if( !preview.supportsZoom() && !lensStops ) {
            zoomRow.setVisibility(View.GONE);
            zoomStopsKey = "";
            return;
        }
        float min = preview.supportsZoom() ? preview.getMinZoomRatio() : 1f;
        float max = preview.supportsZoom() ? preview.getMaxZoomRatio() : 1f;
        String key = camId + ":" + min + ":" + max;
        if( !key.equals(zoomStopsKey) ) {
            zoomStopsKey = key;
            rebuildZoomStops(camId, min, max, lensStops);
        }
        if( zoomStops.size() < 2 ) {
            zoomRow.setVisibility(View.GONE);
            return;
        }
        if( zoomRow.getVisibility() == View.GONE )
            zoomRow.setVisibility(View.INVISIBLE); // konum hesaplanınca görünür olur

        float current = displayBase(camId) * (preview.supportsZoom() ? preview.getZoomRatio() : 1f);
        // seçili: bu lensteki, şu anki zoom'u geçmeyen en büyük düğme
        int selected = -1;
        for(int i = 0; i < zoomStops.size(); i++) {
            ZoomStop st = zoomStops.get(i);
            if( st.cameraId != camId )
                continue;
            if( selected < 0 || current + 0.01f >= st.display )
                selected = i;
        }
        if( selected < 0 )
            selected = 0;
        for(int i = 0; i < zoomRow.getChildCount(); i++) {
            TextView pill = (TextView)zoomRow.getChildAt(i);
            boolean isSel = i == selected;
            String text = isSel ? formatZoom(current) + "×" : formatZoom(zoomStops.get(i).display);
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

    private void rebuildZoomStops(int camId, float min, float max, boolean lensStops) {
        zoomStops.clear();
        Lenses l = lenses();
        if( lensStops ) {
            // iPhone/Xiaomi: geniş açı lensi, 1× ve 2× (ana kamerada)
            zoomStops.add(new ZoomStop(l.ultraWideFactor, l.ultraWide, 1f));
            zoomStops.add(new ZoomStop(1f, l.main, 1f));
            boolean mainHas2x = camId != l.main || max >= 2.0f;
            if( mainHas2x )
                zoomStops.add(new ZoomStop(2f, l.main, 2f));
        }
        else {
            if( min < 0.95f )
                zoomStops.add(new ZoomStop(min, camId, min));
            zoomStops.add(new ZoomStop(1f, camId, 1f));
            if( max >= 2.0f )
                zoomStops.add(new ZoomStop(2f, camId, 2f));
        }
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

    /** Zoom düğmesine dokunuldu: aynı lensteyse zoom yap, başka lensse o kameraya geç. */
    private void onZoomStop(ZoomStop st) {
        Preview preview = main.getPreview();
        if( st.cameraId == preview.getCameraId() ) {
            zoomToRatio(st.ratio, true);
            return;
        }
        if( preview.isVideoRecording() || preview.isTakingPhotoOrOnTimer() )
            return; // kayıt/çekim sırasında lens değiştirilemez
        closeAll();
        evHandle.setVisibility(View.GONE);
        pendingZoom = st.ratio > 1.01f ? st.ratio : 0;
        main.userSwitchToCamera(st.cameraId, null);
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
        if( preview.getCameraController() == null )
            return true;
        switch( e.getActionMasked() ) {
            case MotionEvent.ACTION_DOWN:
                dragStartX = e.getRawX();
                dragStartRatio = preview.supportsZoom() ? preview.getZoomRatio() : 1f;
                lastDetent = (int)Math.floor(dragStartRatio);
                dragging = false;
                handler.removeCallbacks(zoomLongPress);
                handler.postDelayed(zoomLongPress, 350);
                return true;
            case MotionEvent.ACTION_MOVE: {
                float dx = e.getRawX() - dragStartX;
                if( !dragging && Math.abs(dx) > 8 * density && preview.supportsZoom() ) {
                    dragging = true;
                    handler.removeCallbacks(zoomLongPress);
                    showZoomDial(); // sürüklerken çark görünsün
                }
                if( dragging ) {
                    float target = dragStartRatio * (float)Math.exp(dx / (120f * density));
                    target = Math.max(preview.getMinZoomRatio(), Math.min(preview.getMaxZoomRatio(), target));
                    zoomToRatio(target, false);
                    if( dialVisible() )
                        zoomDial.setSelected(nearestDialIndex(target));
                    int detent = (int)Math.floor(target);
                    if( detent != lastDetent ) {
                        lastDetent = detent;
                        v.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
                    }
                }
                return true;
            }
            case MotionEvent.ACTION_UP:
                handler.removeCallbacks(zoomLongPress);
                if( dialVisible() ) {
                    dragging = false;
                    scheduleHideDial(); // çark biraz açık kalır, parmakla da çevrilebilir
                    return true;
                }
                if( !dragging ) {
                    float x = e.getX();
                    for(int i = 0; i < zoomRow.getChildCount() && i < zoomStops.size(); i++) {
                        View child = zoomRow.getChildAt(i);
                        if( x <= child.getRight() + 4 * density || i == zoomRow.getChildCount() - 1 ) {
                            v.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
                            onZoomStop(zoomStops.get(i));
                            break;
                        }
                    }
                }
                dragging = false;
                return true;
            case MotionEvent.ACTION_CANCEL:
                handler.removeCallbacks(zoomLongPress);
                dragging = false;
                if( dialVisible() )
                    scheduleHideDial();
                return true;
        }
        return false;
    }

    /** Zoom düğmelerini önizlemenin alt kenarının (ya da alt alanın) 16dp üstüne koyar. */
    /** Önizleme ortalanmasın, iPhone/Xiaomi gibi üst çubuğun hemen altından başlasın. */
    private void alignPreviewTop() {
        View pc = main.findViewById(R.id.preview);
        if( pc == null || !(pc.getLayoutParams() instanceof android.widget.RelativeLayout.LayoutParams) )
            return;
        View bar = ((ViewGroup)topbar).getChildCount() > 0 ? ((ViewGroup)topbar).getChildAt(0) : topbar;
        int margin = topbar.getPaddingTop() + bar.getHeight();
        android.widget.RelativeLayout.LayoutParams lp = (android.widget.RelativeLayout.LayoutParams)pc.getLayoutParams();
        if( lp.topMargin == margin && lp.getRule(android.widget.RelativeLayout.ALIGN_PARENT_TOP) != 0 )
            return;
        lp.removeRule(android.widget.RelativeLayout.CENTER_IN_PARENT);
        lp.addRule(android.widget.RelativeLayout.ALIGN_PARENT_TOP);
        lp.addRule(android.widget.RelativeLayout.CENTER_HORIZONTAL);
        lp.topMargin = margin;
        pc.post(() -> pc.setLayoutParams(lp));
    }

    private float zoomRowY;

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
        zoomRowY = y;
        positionHand();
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
        View[] views = {flash, timer, smart, ratio, mp, menu, thumb, flip, rec, recPause, recSnap};
        for(View view : views)
            rotateTo(view, target);
        for(View card : pendingCards)
            rotateTo(card, target);
        for(View cell : extraCells)
            rotateTo(cell, target);
        for(int i = 0; i < zoomRow.getChildCount(); i++)
            rotateTo(zoomRow.getChildAt(i), target);
        if( evHandle != null )
            rotateTo(evHandle, target);
        // cetveller (Pro ve zoom çarkı): değer yazısı döner
        if( ruler != null )
            ruler.setTextRotation(target);
        if( zoomDial != null )
            zoomDial.setTextRotation(target);
        // seçenek şeritlerindeki çipler
        for(ViewGroup host : new ViewGroup[]{topStrip, bottomStrip, handStrip})
            orientChipsIn(host, target);
        // Pro sekmeleri
        orientProTabs(target);
        // kısa bilgi ve kilit kapsülleri: kullanıcının "üst" kenarına geçer
        if( hintView != null && hintView.getVisibility() == View.VISIBLE )
            placeCapsule(hintView, 0);
        if( lockBadge != null && lockBadge.getVisibility() == View.VISIBLE )
            placeCapsule(lockBadge, hintView != null && hintView.getVisibility() == View.VISIBLE ? 1 : 0);
    }

    private static boolean sideways(float rot) {
        return Math.round(rot) % 180 != 0;
    }

    private void orientChipsIn(ViewGroup host, float rot) {
        if( host == null )
            return;
        for(int i = 0; i < host.getChildCount(); i++) {
            View c = host.getChildAt(i);
            if( c instanceof TextView && Boolean.TRUE.equals(c.getTag(R.id.k_chip_tag)) )
                orientChip((TextView)c, rot);
            else if( c instanceof ViewGroup )
                orientChipsIn((ViewGroup)c, rot);
        }
    }

    /** Yan tutulunca çip kare olur ve yazısı döner (dikey şeritte sığsın). */
    private void orientChip(TextView chip, float rot) {
        ViewGroup.LayoutParams lp = chip.getLayoutParams();
        if( lp == null )
            return;
        if( sideways(rot) ) {
            chip.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED);
            int size = Math.max(chip.getMeasuredWidth(), dp(36));
            if( lp.width != size || lp.height != size ) {
                lp.width = size;
                lp.height = size;
                chip.setLayoutParams(lp);
            }
        }
        else if( lp.width != ViewGroup.LayoutParams.WRAP_CONTENT || lp.height != dp(36) ) {
            lp.width = ViewGroup.LayoutParams.WRAP_CONTENT;
            lp.height = dp(36);
            chip.setLayoutParams(lp);
        }
        chip.setRotation(rot);
    }

    private void orientProTabs(float rot) {
        if( bottomRow == null )
            return;
        bottomRow.setClipChildren(false);
        if( bottomRow.getParent() instanceof ViewGroup )
            ((ViewGroup)bottomRow.getParent()).setClipChildren(false);
        for(int i = 0; i < bottomRow.getChildCount(); i++)
            rotateTo(bottomRow.getChildAt(i), rot);
    }

    /** Kapsülü telefonun o anki "üst" kenarına koyar: dikeyde üst çubuğun altı, yan tutulunca önizlemenin o kenarı.
     *  slot: aynı kenarda ikinci kapsül için bir sıra içeri. */
    private void placeCapsule(View v, int slot) {
        float rot = uiRotationDegrees();
        v.setRotation(rot);
        v.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED);
        int w = v.getMeasuredWidth(), h = v.getMeasuredHeight();
        float gap = dp(12) + slot * (h + dp(8));
        int rw = root.getWidth(), rh = root.getHeight();
        float previewTop = topbar.getBottom(), previewBottom = bottom.getTop();
        float midY = (previewTop + previewBottom) / 2f;
        float cx, cy;
        int r = Math.round(rot) % 360;
        if( r == 270 ) {          // kullanıcının üstü ekranın sol kenarı
            cx = gap + h / 2f;
            cy = midY;
        }
        else if( r == 90 ) {      // sağ kenar
            cx = rw - gap - h / 2f;
            cy = midY;
        }
        else if( r == 180 ) {     // ters: alt alanın üstü
            cx = rw / 2f;
            cy = previewBottom - gap - h / 2f;
        }
        else {
            cx = rw / 2f;
            cy = previewTop + gap + h / 2f;
        }
        android.widget.FrameLayout.LayoutParams lp = (android.widget.FrameLayout.LayoutParams)v.getLayoutParams();
        if( lp.gravity != (Gravity.TOP | Gravity.START) || lp.topMargin != 0 || lp.leftMargin != 0 ) {
            lp.gravity = Gravity.TOP | Gravity.START;
            lp.topMargin = 0;
            lp.leftMargin = 0;
            v.setLayoutParams(lp);
        }
        v.setTranslationX(cx - w / 2f);
        v.setTranslationY(cy - h / 2f);
        if( rh == 0 )
            v.post(() -> placeCapsule(v, slot));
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
