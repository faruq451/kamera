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

    private View root;
    private View topbar;
    private View bottom;
    private View topLeft;
    private View topRight;
    private View rec;
    private LinearLayout zoomRow;
    private ImageButton flash;
    private TextView timer;
    private TextView hdr;
    private ImageButton settings;
    private ImageButton flip;
    private TextView ratio;
    private TextView recTime;
    private ImageView thumb;
    private ShutterView shutter;
    private HorizontalScrollView topStrip;
    private HorizontalScrollView bottomStrip;
    private LinearLayout bottomRow;
    private View modeBar;
    private LinearLayout modesRow;

    private int bottomBasePadding;
    private boolean running;
    private OrientationEventListener orientationListener;
    private int deviceOrientation = 0; // 0, 90, 180, 270 (saat yönünde)

    private final List<Float> zoomStops = new ArrayList<>();
    private String zoomStopsKey = "";
    private String lastFlashValue = "";

    // açık olan şeritler
    private Options.Kind topKind;      // üst şeritte açık ayar
    private boolean quickOpen;         // yukarı kaydırınca gelen hızlı ayar satırı
    private Options.Kind quickKind;    // hızlı ayar satırında açık ayar
    private Options.Kind proKind;      // Pro satırında açık ayar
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
        topRight = root.findViewById(R.id.k_top_right);
        rec = root.findViewById(R.id.k_rec);
        recTime = root.findViewById(R.id.k_rec_time);
        zoomRow = root.findViewById(R.id.k_zoom_row);
        flash = root.findViewById(R.id.k_flash);
        timer = root.findViewById(R.id.k_timer);
        hdr = root.findViewById(R.id.k_hdr);
        settings = root.findViewById(R.id.k_settings);
        flip = root.findViewById(R.id.k_flip);
        ratio = root.findViewById(R.id.k_ratio);
        thumb = root.findViewById(R.id.k_thumb);
        shutter = root.findViewById(R.id.k_shutter);
        topStrip = root.findViewById(R.id.k_top_strip);
        bottomStrip = root.findViewById(R.id.k_bottom_strip);
        bottomRow = root.findViewById(R.id.k_bottom_row);
        modeBar = root.findViewById(R.id.k_mode_bar);
        modesRow = root.findViewById(R.id.k_modes);
        bottomBasePadding = bottom.getPaddingBottom();

        thumb.setClipToOutline(true);

        shutter.setOnClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
            closeAll();
            main.clickedTakePhoto(null);
        });
        flash.setOnClickListener(v -> toggleTop(Options.Kind.FLASH));
        timer.setOnClickListener(v -> toggleTop(Options.Kind.TIMER));
        ratio.setOnClickListener(v -> toggleTop(main.getPreview().isVideo() ? Options.Kind.VIDEO_RES : Options.Kind.RATIO));
        hdr.setOnClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
            closeAll();
            try {
                modes.setHdr(!modes.hdrOn());
            }
            catch(RuntimeException e) {
                MyDebug.logStackTrace(TAG, "hdr failed", e);
            }
        });
        settings.setOnClickListener(v -> {
            closeAll();
            main.clickedSettings(null);
        });
        flip.setOnClickListener(v -> {
            closeAll();
            main.clickedSwitchCamera(null);
        });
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
        bottom.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> positionZoomRow());
        modeBar.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> centerModes(false));

        main.getOnBackPressedDispatcher().addCallback(main, backCallback);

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
        if( root != null )
            closeAll();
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
        boolean hidden = main.isCameraInBackground();
        root.setVisibility(hidden ? View.GONE : View.VISIBLE);
        if( hidden )
            return;

        boolean video = preview.isVideo();
        boolean recording = preview.isVideoRecording();
        Modes.Mode mode = modes.current();

        shutter.setState(recording ? ShutterView.State.RECORDING : video ? ShutterView.State.VIDEO : ShutterView.State.PHOTO);

        if( recording && anythingOpen() )
            closeAll();

        // kayıt sırasında sadece kayıt süresi ve deklanşör kalır
        int normal = recording ? View.INVISIBLE : View.VISIBLE;
        topLeft.setVisibility(normal);
        topRight.setVisibility(normal);
        modeBar.setVisibility(normal);
        thumb.setVisibility(normal);
        flip.setVisibility(normal);
        rec.setVisibility(recording ? View.VISIBLE : View.GONE);
        if( recording )
            recTime.setText(formatDuration(preview.getVideoTime(false)));

        if( !recording ) {
            refreshTimer(mode);
            refreshModes(mode);
        }
        if( preview.getCameraController() == null ) {
            // kamera yeniden açılıyor: son görünüm kalsın, hazır olunca güncellenir
            backCallback.setEnabled(anythingOpen());
            return;
        }
        if( !recording ) {
            refreshFlash();
            refreshHdr(mode);
        }
        refreshRatio(preview, video, mode, recording);
        refreshBottomRow(mode);
        refreshZoom(preview, recording);
        backCallback.setEnabled(anythingOpen());
    }

    private void refreshFlash() {
        Preview preview = main.getPreview();
        String value = preview.supportsFlash() ? preview.getCurrentFlashValue() : null;
        if( value == null || options.flash() == null ) {
            flash.setVisibility(View.GONE);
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

    private void refreshTimer(Modes.Mode mode) {
        boolean show = mode != Modes.Mode.PANORAMA;
        timer.setVisibility(show ? View.VISIBLE : View.GONE);
        if( !show )
            return;
        String v = options.timerValue();
        boolean on = !v.equals("0");
        String text = "";
        if( on ) {
            String label = Options.secondsLabel(v); // "3 sn" -> "3"
            text = label.endsWith(" sn") ? label.substring(0, label.length() - 3) : label;
        }
        if( !text.contentEquals(timer.getText()) )
            timer.setText(text);
        int c = on ? colorAccent : colorInk;
        timer.setTextColor(c);
        timer.setCompoundDrawableTintList(ColorStateList.valueOf(c));
        timer.setPaddingRelative(on ? dp(8) : 0, 0, on ? dp(8) : 0, 0);
    }

    private void refreshHdr(Modes.Mode mode) {
        boolean show = mode == Modes.Mode.PHOTO && modes.hdrAvailable();
        hdr.setVisibility(show ? View.VISIBLE : View.GONE);
        if( show )
            hdr.setTextColor(modes.hdrOn() ? colorAccent : colorInk2);
    }

    private void refreshRatio(Preview preview, boolean video, Modes.Mode mode, boolean recording) {
        String label = "";
        try {
            if( mode != Modes.Mode.PANORAMA )
                label = video ? options.currentVideoRes() : options.currentRatio();
        }
        catch(RuntimeException e) {
            MyDebug.logStackTrace(TAG, "ratio failed", e);
        }
        boolean show = !recording && !label.isEmpty();
        ratio.setVisibility(show ? View.VISIBLE : View.INVISIBLE);
        if( !label.contentEquals(ratio.getText()) )
            ratio.setText(label);
        Options.Kind k = video ? Options.Kind.VIDEO_RES : Options.Kind.RATIO;
        ratio.setTextColor(topKind == k ? colorAccent : colorInk);
    }

    // ---- seçenek şeritleri ----

    private boolean anythingOpen() {
        return topKind != null || quickOpen || proKind != null;
    }

    private void closeAll() {
        topKind = null;
        quickOpen = false;
        quickKind = null;
        proKind = null;
        topStrip.setVisibility(View.GONE);
        bottomStrip.setVisibility(View.GONE);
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
        refreshRatio(main.getPreview(), main.getPreview().isVideo(), modes.current(), false);
    }

    private List<Options.Group> groupsFor(Options.Kind kind) {
        List<Options.Group> list = new ArrayList<>();
        Options.Group g = options.group(kind);
        if( g != null )
            list.add(g);
        if( kind == Options.Kind.RATIO ) {
            Options.Group mp = options.megapixel();
            if( mp != null )
                list.add(mp);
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
                row.addView(chip, clp);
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
        if( quickKind != null ) {
            quickKind = null;
            bottomStrip.setVisibility(View.GONE);
        }
        refreshBottomRowSafe();
        backCallback.setEnabled(anythingOpen());
    }

    // ---- alt satır: hızlı ayarlar (yukarı kaydırınca) ya da Pro kontrolleri ----

    private static final String K_HDR = "HDR";

    private List<String> quickKeys(Modes.Mode mode) {
        List<String> keys = new ArrayList<>();
        if( options.flash() != null )
            keys.add(Options.Kind.FLASH.name());
        if( mode != Modes.Mode.PANORAMA ) {
            keys.add(Options.Kind.TIMER.name());
            keys.add(mode == Modes.Mode.VIDEO ? Options.Kind.VIDEO_RES.name() : Options.Kind.RATIO.name());
        }
        if( mode == Modes.Mode.PHOTO && modes.hdrAvailable() )
            keys.add(K_HDR);
        return keys;
    }

    private List<String> proKeys() {
        List<String> keys = new ArrayList<>();
        Preview p = main.getPreview();
        if( p.supportsExposures() )
            keys.add(Options.Kind.EV.name());
        if( options.supportsManualExposure() ) {
            keys.add(Options.Kind.ISO.name());
            if( p.supportsExposureTime() )
                keys.add(Options.Kind.SHUTTER.name());
        }
        if( options.whiteBalance() != null )
            keys.add(Options.Kind.WB.name());
        if( options.focus() != null )
            keys.add(Options.Kind.FOCUS.name());
        return keys;
    }

    private static String keyLabel(String key) {
        switch( key ) {
            case "FLASH": return "Flaş";
            case "TIMER": return "Süre";
            case "RATIO": return "Oran";
            case "VIDEO_RES": return "Kalite";
            case "HDR": return "HDR";
            case "EV": return "Pozlama";
            case "ISO": return "ISO";
            case "SHUTTER": return "Hız";
            case "WB": return "Beyaz";
            case "FOCUS": return "Odak";
            default: return key;
        }
    }

    private String keyValue(String key) {
        if( K_HDR.equals(key) )
            return modes.hdrOn() ? "Açık" : "Kapalı";
        return options.valueLabel(Options.Kind.valueOf(key));
    }

    private void refreshBottomRow(Modes.Mode mode) {
        boolean recording = main.getPreview().isVideoRecording();
        List<String> keys;
        Options.Kind active;
        if( recording ) {
            keys = new ArrayList<>();
            active = null;
        }
        else if( quickOpen ) {
            keys = quickKeys(mode);
            active = quickKind;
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
                label.setText(keyLabel(key));
                label.setTextColor(colorInk2);
                label.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
                label.setSingleLine(true);
                TextView value = new TextView(main);
                value.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
                value.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
                value.setFontFeatureSettings("tnum");
                value.setSingleLine(true);
                item.addView(label);
                item.addView(value);
                item.setOnClickListener(v -> onRowItem(key));
                bottomRow.addView(item, new LinearLayout.LayoutParams(0, dp(52), 1f));
            }
        }
        bottomRow.setVisibility(View.VISIBLE);
        boolean evLocked = !options.isoAuto();
        for(int i = 0; i < bottomRow.getChildCount(); i++) {
            LinearLayout item = (LinearLayout)bottomRow.getChildAt(i);
            String key = (String)item.getTag();
            TextView value = (TextView)item.getChildAt(1);
            String text = keyValue(key);
            if( !text.contentEquals(value.getText()) )
                value.setText(text);
            boolean isActive = active != null && active.name().equals(key);
            boolean disabled = key.equals("EV") && evLocked;
            value.setTextColor(isActive ? colorAccent : disabled ? colorInk3 : colorInk);
            ((TextView)item.getChildAt(0)).setTextColor(isActive ? colorAccent : colorInk2);
        }
    }

    private void onRowItem(String key) {
        Preview p = main.getPreview();
        if( p.isVideoRecording() || p.getCameraController() == null )
            return;
        bottomRow.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
        if( K_HDR.equals(key) ) {
            try {
                modes.setHdr(!modes.hdrOn());
            }
            catch(RuntimeException e) {
                MyDebug.logStackTrace(TAG, "hdr failed", e);
            }
            refreshBottomRowSafe();
            return;
        }
        Options.Kind kind = Options.Kind.valueOf(key);
        if( quickOpen ) {
            quickKind = quickKind == kind ? null : kind;
            showBottomStrip(quickKind, true);
        }
        else {
            proKind = proKind == kind ? null : kind;
            showBottomStrip(proKind, false);
        }
        refreshBottomRowSafe();
        backCallback.setEnabled(anythingOpen());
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

    private void openQuick() {
        if( main.getPreview().isVideoRecording() || main.getPreview().getCameraController() == null )
            return;
        topKind = null;
        topStrip.setVisibility(View.GONE);
        proKind = null;
        quickKind = null;
        bottomStrip.setVisibility(View.GONE);
        quickOpen = true;
        refreshBottomRowSafe();
        backCallback.setEnabled(true);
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
            if( mode != Modes.Mode.PRO )
                proKind = null;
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

    private int gState; // 0: yok, 1: izleniyor (önizlemeye geçiyor), 2: bizde, 3: bırakıldı
    private float gx, gy;
    private boolean closeOnUp;

    private boolean inPreviewZone(float x, float y) {
        int[] loc = new int[2];
        topbar.getLocationOnScreen(loc);
        float top = loc[1] + topbar.getHeight();
        bottom.getLocationOnScreen(loc);
        float bot = loc[1];
        if( y <= top || y >= bot )
            return false;
        if( zoomRow.getVisibility() == View.VISIBLE ) {
            zoomRow.getLocationOnScreen(loc);
            float pad = dp(8);
            if( x >= loc[0] - pad && x <= loc[0] + zoomRow.getWidth() + pad
                    && y >= loc[1] - pad && y <= loc[1] + zoomRow.getHeight() + pad )
                return false;
        }
        return true;
    }

    public int onActivityTouch(MotionEvent e) {
        if( root == null || root.getVisibility() != View.VISIBLE )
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
                return TOUCH_PASS;
            case MotionEvent.ACTION_POINTER_DOWN:
                if( gState == 1 )
                    gState = 3; // iki parmak: zoom önizlemenin
                return gState == 2 ? TOUCH_CONSUME : TOUCH_PASS;
            case MotionEvent.ACTION_MOVE:
                if( gState == 1 ) {
                    float dx = e.getRawX() - gx;
                    float dy = e.getRawY() - gy;
                    if( Math.hypot(dx, dy) > dp(16) ) {
                        gState = 2;
                        closeOnUp = false;
                        return TOUCH_START_CONSUME;
                    }
                    return TOUCH_PASS;
                }
                return gState == 2 ? TOUCH_CONSUME : TOUCH_PASS;
            case MotionEvent.ACTION_UP:
                if( gState == 2 ) {
                    gState = 0;
                    onSwipe(e.getRawX() - gx, e.getRawY() - gy);
                    return TOUCH_CONSUME;
                }
                gState = 0;
                return TOUCH_PASS;
            case MotionEvent.ACTION_CANCEL:
                if( gState == 2 ) {
                    gState = 0;
                    return TOUCH_CONSUME;
                }
                gState = 0;
                return TOUCH_PASS;
            default:
                return gState == 2 ? TOUCH_CONSUME : TOUCH_PASS;
        }
    }

    private void onSwipe(float dx, float dy) {
        float min = dp(48);
        if( Math.abs(dy) > Math.abs(dx) * 1.2f && Math.abs(dy) > min ) {
            if( dy < 0 ) {
                if( !quickOpen )
                    openQuick();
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

    private void refreshZoom(Preview preview, boolean recording) {
        if( preview.getCameraController() == null )
            return;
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
        if( preview.getCameraController() == null )
            return true;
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
        View[] views = {flash, timer, ratio, hdr, settings, thumb, flip, rec};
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
