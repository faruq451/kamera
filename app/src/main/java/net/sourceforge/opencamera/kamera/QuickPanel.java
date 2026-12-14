package net.sourceforge.opencamera.kamera;

import android.annotation.SuppressLint;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Insets;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.hardware.camera2.CameraExtensionCharacteristics;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.preference.PreferenceManager;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.VelocityTracker;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.animation.PathInterpolator;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.activity.OnBackPressedCallback;

import net.sourceforge.opencamera.MainActivity;
import net.sourceforge.opencamera.MyApplicationInterface;
import net.sourceforge.opencamera.MyDebug;
import net.sourceforge.opencamera.PreferenceKeys;
import net.sourceforge.opencamera.R;
import net.sourceforge.opencamera.cameracontroller.CameraController;
import net.sourceforge.opencamera.preview.Preview;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** Hızlı panel: ⋯ ile alttan açılan, sık değiştirilen çekim ayarları.
 *  Open Camera'nın açılır menüsünün yerine geçer; ayarları aynı tercihler ve aynı Preview
 *  çağrılarıyla değiştirir.
 *
 *  Stil: surface-1 zemin, üst köşeler 20dp, gölge/bulanıklık yok. Seçili çip accent zemin.
 */
public class QuickPanel {
    private static final String TAG = "QuickPanel";

    private static final int TAB_IMAGE = 0;
    private static final int TAB_MODE = 1;
    private static final int TAB_TIMER = 2;
    private static final int TAB_FRAME = 3;
    private static final String[] TAB_NAMES = {"Görüntü", "Mod", "Süre", "Çerçeve"};

    private static final long ANIM_PANEL_MS = 220;

    private final MainActivity main;
    private final float density;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final PathInterpolator easing = new PathInterpolator(0.2f, 0f, 0f, 1f);

    private final int cSurface1, cSurface2, cSurface3, cLine, cInk, cInk2, cAccent, cAccentInk;

    private FrameLayout layer;
    private PanelLayout panel;
    private LinearLayout tabBar;
    private ScrollView scroll;
    private LinearLayout content;
    private int bottomInset;

    private boolean open;
    private int tab = TAB_IMAGE;
    /** satır adı -> yatay kaydırma konumu (yeniden çizimde kaybolmasın) */
    private final Map<String, Integer> chipScroll = new HashMap<>();
    /** ilk kez çizilen satırlarda seçili çipi görünür yap */
    private final Set<String> scrolledOnce = new HashSet<>();

    private final OnBackPressedCallback backCallback = new OnBackPressedCallback(false) {
        @Override
        public void handleOnBackPressed() {
            close();
        }
    };

    private int waitTicks;
    /** Kamera yeniden açılırken bekler; hazır olunca paneli bir kez yeniden çizer. */
    private final Runnable delayedRebuild = new Runnable() {
        @Override
        public void run() {
            if( !open )
                return;
            Preview preview = main.getPreview();
            boolean ready = preview != null && preview.getCameraController() != null
                    && preview.openCameraAttempted() && preview.isPreviewStarted();
            if( ready || ++waitTicks > 40 )
                rebuild();
            else
                handler.postDelayed(this, 100);
        }
    };

    public QuickPanel(MainActivity main) {
        this.main = main;
        this.density = main.getResources().getDisplayMetrics().density;
        cSurface1 = color(R.color.k_surface_1);
        cSurface2 = color(R.color.k_surface_2);
        cSurface3 = color(R.color.k_surface_3);
        cLine = color(R.color.k_line);
        cInk = color(R.color.k_ink);
        cInk2 = color(R.color.k_ink_2);
        cAccent = color(R.color.k_accent);
        cAccentInk = color(R.color.k_accent_ink);
    }

    private int color(int id) {
        return main.getResources().getColor(id, null);
    }

    private int dp(float v) {
        return (int)(v * density + 0.5f);
    }

    // ---- kurulum ----

    /** KameraUI.attach() içinde, ana katmandan sonra çağrılır (üstte dursun). */
    @SuppressLint("ClickableViewAccessibility")
    public void attach() {
        ViewGroup contentView = main.findViewById(android.R.id.content);
        layer = new FrameLayout(main);
        layer.setVisibility(View.GONE);
        // panelin üstündeki alana (önizleme) dokunmak paneli kapatır
        layer.setOnTouchListener((v, e) -> {
            if( e.getActionMasked() == MotionEvent.ACTION_DOWN ) {
                close();
            }
            return true;
        });

        panel = new PanelLayout(main);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setClickable(true); // alttaki katmana dokunma geçmesin
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(cSurface1);
        float r = dp(20);
        bg.setCornerRadii(new float[]{r, r, r, r, 0, 0, 0, 0});
        panel.setBackground(bg);

        // tutamak
        View grab = new View(main);
        grab.setBackground(roundRect(cLine, dp(2)));
        LinearLayout.LayoutParams glp = new LinearLayout.LayoutParams(dp(36), dp(4));
        glp.gravity = Gravity.CENTER_HORIZONTAL;
        glp.topMargin = dp(8);
        glp.bottomMargin = dp(12);
        panel.addView(grab, glp);

        // sekmeler
        tabBar = new LinearLayout(main);
        tabBar.setOrientation(LinearLayout.HORIZONTAL);
        tabBar.setBackground(roundRect(cSurface2, dp(12)));
        tabBar.setPadding(dp(4), dp(4), dp(4), dp(4));
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tlp.leftMargin = dp(16);
        tlp.rightMargin = dp(16);
        tlp.bottomMargin = dp(16);
        panel.addView(tabBar, tlp);

        scroll = new ScrollView(main);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
        content = new LinearLayout(main);
        content.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(content, new ScrollView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        panel.addView(scroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        FrameLayout.LayoutParams plp = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        plp.gravity = Gravity.BOTTOM;
        layer.addView(panel, plp);

        contentView.addView(layer, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        layer.setOnApplyWindowInsetsListener((v, insets) -> {
            if( Build.VERSION.SDK_INT >= Build.VERSION_CODES.R ) {
                Insets i = insets.getInsets(WindowInsets.Type.systemBars());
                bottomInset = i.bottom;
            }
            else {
                bottomInset = insets.getSystemWindowInsetBottom();
            }
            panel.setPadding(0, 0, 0, bottomInset + dp(16));
            return insets;
        });
        layer.requestApplyInsets();
        // panel ekranın yarısı kadar
        layer.addOnLayoutChangeListener((v, l, t, rr, b, ol, ot, or, ob) -> {
            int h = panelHeight();
            ViewGroup.LayoutParams lp = panel.getLayoutParams();
            if( h > 0 && lp.height != h ) {
                lp.height = h;
                panel.setLayoutParams(lp);
            }
        });

        main.getOnBackPressedDispatcher().addCallback(main, backCallback);
    }

    private GradientDrawable roundRect(int color, float radius) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(radius);
        return d;
    }

    // ---- aç / kapa ----

    public boolean isOpen() {
        return open;
    }

    public void toggle() {
        if( open )
            close();
        else
            open();
    }

    public void open() {
        if( open || layer == null )
            return;
        Preview preview = main.getPreview();
        if( preview == null || preview.isVideoRecording() )
            return;
        // Open Camera'nın kendi menüleri açıksa kapat
        if( main.popupIsOpen() )
            main.closePopup();
        if( main.getMainUI().isExposureUIOpen() )
            main.getMainUI().closeExposureUI();

        open = true;
        backCallback.setEnabled(true);
        scrolledOnce.clear();
        chipScroll.clear();
        if( tab != TAB_IMAGE && !tabAvailable(tab) )
            tab = TAB_IMAGE;
        rebuild();
        scroll.scrollTo(0, 0);
        int h = panelHeight();
        ViewGroup.LayoutParams lp = panel.getLayoutParams();
        if( h > 0 && lp.height != h ) {
            lp.height = h;
            panel.setLayoutParams(lp);
        }
        panel.animate().cancel();
        panel.setTranslationY(h > 0 ? h : 10000);
        layer.setVisibility(View.VISIBLE);
        panel.animate().translationY(0).setDuration(ANIM_PANEL_MS).setInterpolator(easing).start();
    }

    private int panelHeight() {
        View parent = (View)layer.getParent();
        int full = parent != null && parent.getHeight() > 0 ? parent.getHeight() : main.getResources().getDisplayMetrics().heightPixels;
        return full / 2;
    }

    public void close() {
        if( !open )
            return;
        open = false;
        backCallback.setEnabled(false);
        handler.removeCallbacks(delayedRebuild);
        panel.animate().cancel();
        panel.animate().translationY(panel.getHeight()).setDuration(ANIM_PANEL_MS).setInterpolator(easing)
                .withEndAction(() -> {
                    if( !open )
                        layer.setVisibility(View.GONE);
                }).start();
    }

    /** KameraUI'nin periyodik güncellemesinden çağrılır. */
    void onTick() {
        if( !open )
            return;
        Preview preview = main.getPreview();
        if( preview == null || preview.isVideoRecording() || main.isCameraInBackground() )
            close();
    }

    public void onPause() {
        if( open ) {
            open = false;
            backCallback.setEnabled(false);
            handler.removeCallbacks(delayedRebuild);
            panel.animate().cancel();
            layer.setVisibility(View.GONE);
        }
    }

    /** Ayar değişince paneli yeniden çiz; kamera yeniden açılıyorsa bir süre sonra bir daha çiz. */
    private void afterChange(boolean cameraReopens) {
        handler.removeCallbacks(delayedRebuild);
        if( cameraReopens ) {
            // seçili çip zaten yerinde boyandı; kamera açılana kadar paneli olduğu gibi bırak
            waitTicks = 0;
            handler.postDelayed(delayedRebuild, 150);
        }
        else {
            rebuild();
        }
    }

    // ---- içerik ----

    private boolean tabAvailable(int t) {
        Preview preview = main.getPreview();
        if( t == TAB_MODE )
            return preview != null && !preview.isVideo() && photoModes().size() > 1;
        return true;
    }

    private void rebuild() {
        if( !open )
            return;
        // yatay kaydırma konumlarını sakla
        for(int i = 0; i < content.getChildCount(); i++) {
            View row = content.getChildAt(i);
            Object tag = row.getTag();
            if( tag instanceof String ) {
                HorizontalScrollView hs = row.findViewWithTag("chips");
                if( hs != null )
                    chipScroll.put((String)tag, hs.getScrollX());
            }
        }
        Preview preview = main.getPreview();
        if( preview == null || preview.getCameraController() == null ) {
            // kamera yeniden açılıyor: mevcut içeriği koru, hazır olunca tekrar dene
            if( content.getChildCount() == 0 )
                addNote("Kamera açılıyor…");
            waitTicks = 0;
            handler.removeCallbacks(delayedRebuild);
            handler.postDelayed(delayedRebuild, 100);
            return;
        }
        final int scrollY = scroll.getScrollY();
        buildTabs();
        content.removeAllViews();
        try {
            switch( tab ) {
                case TAB_MODE:
                    buildModeTab(preview);
                    break;
                case TAB_TIMER:
                    buildTimerTab(preview);
                    break;
                case TAB_FRAME:
                    buildFrameTab(preview);
                    break;
                default:
                    buildImageTab(preview);
                    break;
            }
        }
        catch(RuntimeException e) {
            // panel asla kamerayı düşürmemeli
            MyDebug.logStackTrace(TAG, "rebuild failed", e);
        }
        if( content.getChildCount() == 0 )
            addNote("Bu sekmede bu kamerada değiştirilebilecek ayar yok.");
        beforeDraw(scroll, () -> scroll.scrollTo(0, scrollY));
    }

    /** Görünüm çizilmeden hemen önce (yerleşim bitince) bir kez çalıştırır: kaydırma konumu titremeden geri gelsin. */
    private static void beforeDraw(View v, Runnable r) {
        v.getViewTreeObserver().addOnPreDrawListener(new android.view.ViewTreeObserver.OnPreDrawListener() {
            @Override
            public boolean onPreDraw() {
                if( v.getViewTreeObserver().isAlive() )
                    v.getViewTreeObserver().removeOnPreDrawListener(this);
                r.run();
                return true;
            }
        });
    }

    private void buildTabs() {
        tabBar.removeAllViews();
        for(int i = 0; i < TAB_NAMES.length; i++) {
            if( !tabAvailable(i) )
                continue;
            final int index = i;
            TextView t = new TextView(main);
            t.setText(TAB_NAMES[i]);
            t.setGravity(Gravity.CENTER);
            t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
            t.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            t.setSingleLine(true);
            t.setEllipsize(TextUtils.TruncateAt.END);
            boolean sel = i == tab;
            t.setTextColor(sel ? cInk : cInk2);
            if( sel )
                t.setBackground(roundRect(cSurface3, dp(8)));
            t.setOnClickListener(v -> {
                if( tab != index ) {
                    tab = index;
                    chipScroll.clear();
                    scrolledOnce.clear();
                    rebuild();
                    scroll.scrollTo(0, 0);
                }
            });
            tabBar.addView(t, new LinearLayout.LayoutParams(0, dp(36), 1f));
        }
    }

    private void addNote(String text) {
        TextView t = new TextView(main);
        t.setText(text);
        t.setTextColor(cInk2);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        t.setPadding(dp(16), dp(8), dp(16), dp(8));
        content.addView(t);
    }

    /** Seçenek dinleyicisi: seçilen seçeneğin sırası. */
    private interface OnPick {
        void pick(int index);
    }

    /** Bir ayar satırı: üstte ad + değer, altta yatay kayan çipler. */
    private void addSetting(String name, String valueText, List<String> labels, int selected, OnPick onPick) {
        if( labels == null || labels.isEmpty() )
            return;
        LinearLayout row = new LinearLayout(main);
        row.setOrientation(LinearLayout.VERTICAL);
        row.setTag(name);
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rlp.bottomMargin = dp(16);

        LinearLayout head = new LinearLayout(main);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.setPadding(dp(16), 0, dp(16), dp(8));
        TextView nameView = new TextView(main);
        nameView.setText(name);
        nameView.setTextColor(cInk2);
        nameView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        head.addView(nameView, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView valueView = new TextView(main);
        valueView.setText(valueText == null ? "" : valueText);
        valueView.setTextColor(cInk);
        valueView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        valueView.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        valueView.setFontFeatureSettings("tnum");
        head.addView(valueView);
        row.addView(head);

        final HorizontalScrollView hs = new HorizontalScrollView(main);
        hs.setTag("chips");
        hs.setHorizontalScrollBarEnabled(false);
        hs.setOverScrollMode(View.OVER_SCROLL_NEVER);
        LinearLayout chips = new LinearLayout(main);
        chips.setOrientation(LinearLayout.HORIZONTAL);
        chips.setPadding(dp(16), dp(6), dp(16), dp(6)); // 36dp çip, 48dp dokunma satırı
        for(int i = 0; i < labels.size(); i++) {
            final int index = i;
            TextView chip = new TextView(main);
            chip.setText(labels.get(i));
            chip.setGravity(Gravity.CENTER);
            chip.setSingleLine(true);
            chip.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
            chip.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            chip.setFontFeatureSettings("tnum");
            chip.setPadding(dp(12), 0, dp(12), 0);
            chip.setMinWidth(dp(48));
            boolean sel = i == selected;
            chip.setTextColor(sel ? cAccentInk : cInk);
            chip.setBackground(roundRect(sel ? cAccent : cSurface2, dp(18)));
            chip.setOnClickListener(v -> {
                if( v.isSelected() )
                    return;
                v.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
                for(int j = 0; j < chips.getChildCount(); j++) {
                    TextView c = (TextView)chips.getChildAt(j);
                    boolean on = c == v;
                    c.setSelected(on);
                    c.setTextColor(on ? cAccentInk : cInk);
                    c.setBackground(roundRect(on ? cAccent : cSurface2, dp(18)));
                }
                valueView.setText(labels.get(index));
                onPick.pick(index);
            });
            chip.setSelected(sel);
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(36));
            if( i > 0 )
                clp.setMarginStart(dp(8));
            chips.addView(chip, clp);
        }
        hs.addView(chips);
        row.addView(hs);
        content.addView(row, rlp);

        Integer saved = chipScroll.get(name);
        if( saved != null ) {
            beforeDraw(hs, () -> hs.scrollTo(saved, 0));
        }
        else if( !scrolledOnce.contains(name) && selected > 0 ) {
            scrolledOnce.add(name);
            beforeDraw(hs, () -> {
                View c = chips.getChildAt(selected);
                if( c != null ) {
                    int x = c.getLeft() - (hs.getWidth() - c.getWidth()) / 2;
                    hs.scrollTo(Math.max(0, x), 0);
                }
            });
        }
    }

    private SharedPreferences prefs() {
        return PreferenceManager.getDefaultSharedPreferences(main);
    }

    // ---- Görüntü: pozlama, beyaz dengesi, odak, ISO ----

    private void buildImageTab(Preview preview) {
        boolean extension = main.getApplicationInterface().isCameraExtensionPref();
        String isoPref = main.getApplicationInterface().getISOPref();
        boolean manualIso = preview.usingCamera2API() && !CameraController.ISO_DEFAULT.equals(isoPref);

        // Pozlama (EV) — elle ISO açıkken kameranın gözardı ettiği için gösterme
        if( preview.supportsExposures() && !manualIso ) {
            float step = preview.getExposureStep();
            int min = preview.getMinimumExposure();
            int max = preview.getMaximumExposure();
            if( step > 0 && max > min ) {
                final List<Integer> values = new ArrayList<>();
                List<String> labels = new ArrayList<>();
                // 1/3 EV adımları, en fazla ±3 EV
                int kMin = Math.max(-9, (int)Math.ceil(min * step * 3 - 1e-4));
                int kMax = Math.min(9, (int)Math.floor(max * step * 3 + 1e-4));
                for(int k = kMin; k <= kMax; k++) {
                    int idx = Math.round(k / 3f / step);
                    idx = Math.max(min, Math.min(max, idx));
                    if( !values.isEmpty() && values.get(values.size() - 1) == idx )
                        continue;
                    values.add(idx);
                    labels.add(formatEv(idx * step));
                }
                int current = preview.getCurrentExposure();
                int selected = nearestIndex(values, current);
                addSetting("Pozlama", formatEv(current * step) + " EV", labels, selected, i -> {
                    CameraController cc = preview.getCameraController();
                    int v = values.get(i);
                    if( cc != null && cc.setExposureCompensation(v) )
                        main.getApplicationInterface().setExposureCompensationPref(v);
                    afterChange(false);
                });
            }
        }

        // Beyaz dengesi
        List<String> wbs = extension ? null : preview.getSupportedWhiteBalances();
        if( wbs != null && !wbs.isEmpty() ) {
            String current = main.getApplicationInterface().getWhiteBalancePref();
            final List<String> values = new ArrayList<>();
            List<String> labels = new ArrayList<>();
            for(String wb : wbs) {
                // elle sıcaklık için kaydırıcı gerekir; sadece zaten seçiliyse göster
                if( wb.equals("manual") && !wb.equals(current) )
                    continue;
                values.add(wb);
                labels.add(whiteBalanceLabel(wb));
            }
            int selected = values.indexOf(current);
            addSetting("Beyaz dengesi", whiteBalanceLabel(current), labels, selected, i -> {
                String v = values.get(i);
                main.getApplicationInterface().setWhiteBalancePref(v);
                if( preview.getCameraController() != null )
                    preview.getCameraController().setWhiteBalance(v);
                afterChange(false);
            });
        }

        // Odak
        List<String> focus = preview.getSupportedFocusValues();
        boolean focusBracketing = !preview.isVideo() && main.getApplicationInterface().getPhotoMode() == MyApplicationInterface.PhotoMode.FocusBracketing;
        if( focus != null && !focusBracketing ) {
            focus = new ArrayList<>(focus);
            focus.remove(preview.isVideo() ? "focus_mode_continuous_picture" : "focus_mode_continuous_video");
            String current = preview.getCurrentFocusValue();
            final List<String> values = new ArrayList<>();
            List<String> labels = new ArrayList<>();
            for(String f : focus) {
                String label = focusLabel(f);
                if( label == null )
                    continue;
                values.add(f);
                labels.add(label);
            }
            if( values.size() > 1 ) {
                int selected = current == null ? -1 : values.indexOf(current);
                addSetting("Odak", current == null ? "" : focusLabel(current), labels, selected, i -> {
                    preview.updateFocus(values.get(i), true, true);
                    afterChange(false);
                });
            }
        }

        // ISO
        if( !extension && !preview.isVideoRecording() )
            addIsoSetting(preview, isoPref);
    }

    private void addIsoSetting(Preview preview, String currentPref) {
        final SharedPreferences sp = prefs();
        if( preview.supportsISORange() ) {
            int min = preview.getMinimumISO();
            int max = preview.getMaximumISO();
            final List<String> values = new ArrayList<>();
            List<String> labels = new ArrayList<>();
            values.add(CameraController.ISO_DEFAULT);
            labels.add("Oto");
            for(int iso : new int[]{50, 100, 200, 400, 800, 1600, 3200, 6400}) {
                if( iso >= min && iso <= max ) {
                    values.add(String.valueOf(iso));
                    labels.add(String.valueOf(iso));
                }
            }
            if( values.size() < 2 )
                return;
            int selected = 0;
            String valueText = "Oto";
            if( !CameraController.ISO_DEFAULT.equals(currentPref) ) {
                int iso = preview.parseManualISOValue(currentPref);
                valueText = iso >= 0 ? String.valueOf(iso) : currentPref;
                int best = -1;
                int bestDiff = Integer.MAX_VALUE;
                for(int i = 1; i < values.size(); i++) {
                    int diff = Math.abs(Integer.parseInt(values.get(i)) - iso);
                    if( diff < bestDiff ) {
                        bestDiff = diff;
                        best = i;
                    }
                }
                selected = best;
            }
            addSetting("ISO", valueText, labels, selected, i -> {
                String option = values.get(i);
                String old = sp.getString(PreferenceKeys.ISOPreferenceKey, CameraController.ISO_DEFAULT);
                SharedPreferences.Editor editor = sp.edit();
                editor.putString(PreferenceKeys.ISOPreferenceKey, option);
                if( option.equals(CameraController.ISO_DEFAULT) ) {
                    // otomatiğe dönünce enstantaneyi de sıfırla
                    editor.putLong(PreferenceKeys.ExposureTimePreferenceKey, CameraController.EXPOSURE_TIME_DEFAULT);
                    editor.apply();
                    main.updateForSettings(true, "");
                    afterChange(true);
                }
                else if( old.equals(CameraController.ISO_DEFAULT) ) {
                    // otomatikten elle: o anki enstantaneyi koru
                    CameraController cc = preview.getCameraController();
                    if( cc != null && cc.captureResultHasExposureTime() )
                        editor.putLong(PreferenceKeys.ExposureTimePreferenceKey, cc.captureResultExposureTime());
                    editor.apply();
                    main.updateForSettings(true, "");
                    afterChange(true);
                }
                else {
                    editor.apply();
                    CameraController cc = preview.getCameraController();
                    if( cc != null )
                        cc.setISO(Integer.parseInt(option));
                    afterChange(false);
                }
            });
        }
        else {
            List<String> isos = preview.getSupportedISOs();
            if( isos == null || isos.size() < 2 )
                return;
            final List<String> values = new ArrayList<>(isos);
            List<String> labels = new ArrayList<>();
            for(String v : values)
                labels.add(v.equals(CameraController.ISO_DEFAULT) ? "Oto" : v.replace("ISO", "").trim());
            int selected = values.indexOf(currentPref);
            addSetting("ISO", selected >= 0 ? labels.get(selected) : currentPref, labels, selected, i -> {
                String option = values.get(i);
                sp.edit().putString(PreferenceKeys.ISOPreferenceKey, option).apply();
                if( preview.getCameraController() != null )
                    preview.getCameraController().setISO(option);
                afterChange(false);
            });
        }
    }

    private static String formatEv(float ev) {
        float rounded = Math.round(ev * 10f) / 10f;
        if( Math.abs(rounded) < 0.05f )
            return "0";
        String s;
        if( Math.abs(rounded - Math.round(rounded)) < 0.05f )
            s = String.valueOf(Math.abs(Math.round(rounded)));
        else
            s = String.format(Locale.US, "%.1f", Math.abs(rounded));
        return (rounded > 0 ? "+" : "−") + s;
    }

    private static int nearestIndex(List<Integer> values, int target) {
        int best = -1;
        int bestDiff = Integer.MAX_VALUE;
        for(int i = 0; i < values.size(); i++) {
            int diff = Math.abs(values.get(i) - target);
            if( diff < bestDiff ) {
                bestDiff = diff;
                best = i;
            }
        }
        return best;
    }

    private String whiteBalanceLabel(String value) {
        if( value == null )
            return "";
        switch( value ) {
            case CameraController.WHITE_BALANCE_DEFAULT: return "Oto";
            case "daylight": return "Gün ışığı";
            case "cloudy-daylight": return "Bulutlu";
            case "shade": return "Gölge";
            case "twilight": return "Alacakaranlık";
            case "fluorescent": return "Floresan";
            case "warm-fluorescent": return "Sıcak floresan";
            case "incandescent": return "Ampul";
            case "manual": return "Elle";
            default: return main.getMainUI().getEntryForWhiteBalance(value);
        }
    }

    /** null = panelde gösterme */
    private static String focusLabel(String value) {
        if( value == null )
            return null;
        switch( value ) {
            case "focus_mode_continuous_picture":
            case "focus_mode_continuous_video": return "Sürekli";
            case "focus_mode_auto": return "Dokununca";
            case "focus_mode_macro": return "Yakın";
            case "focus_mode_infinity": return "Uzak";
            case "focus_mode_locked": return "Kilitli";
            case "focus_mode_manual2": return "Elle";
            case "focus_mode_fixed": return "Sabit";
            case "focus_mode_edof": return "EDOF";
            default: return null;
        }
    }

    // ---- Mod ----

    private static final class ModeOption {
        final MyApplicationInterface.PhotoMode mode;
        final String label;
        final String prefValue;
        ModeOption(MyApplicationInterface.PhotoMode mode, String label, String prefValue) {
            this.mode = mode;
            this.label = label;
            this.prefValue = prefValue;
        }
    }

    private List<ModeOption> photoModes() {
        List<ModeOption> list = new ArrayList<>();
        list.add(new ModeOption(MyApplicationInterface.PhotoMode.Standard, "Standart", "preference_photo_mode_std"));
        if( main.supportsHDR() )
            list.add(new ModeOption(MyApplicationInterface.PhotoMode.HDR, "HDR", "preference_photo_mode_hdr"));
        if( main.supportsNoiseReduction() )
            list.add(new ModeOption(MyApplicationInterface.PhotoMode.NoiseReduction, "Gece", "preference_photo_mode_noise_reduction"));
        if( main.supportsDRO() )
            list.add(new ModeOption(MyApplicationInterface.PhotoMode.DRO, "DRO", "preference_photo_mode_dro"));
        if( main.supportsPanorama() )
            list.add(new ModeOption(MyApplicationInterface.PhotoMode.Panorama, "Panorama", "preference_photo_mode_panorama"));
        if( main.supportsFastBurst() )
            list.add(new ModeOption(MyApplicationInterface.PhotoMode.FastBurst, "Seri", "preference_photo_mode_fast_burst"));
        if( main.supportsExpoBracketing() )
            list.add(new ModeOption(MyApplicationInterface.PhotoMode.ExpoBracketing, "Pozlama serisi", "preference_photo_mode_expo_bracketing"));
        if( main.supportsFocusBracketing() )
            list.add(new ModeOption(MyApplicationInterface.PhotoMode.FocusBracketing, "Odak serisi", "preference_photo_mode_focus_bracketing"));
        if( Build.VERSION.SDK_INT >= Build.VERSION_CODES.S ) {
            if( main.supportsCameraExtension(CameraExtensionCharacteristics.EXTENSION_AUTOMATIC) )
                list.add(new ModeOption(MyApplicationInterface.PhotoMode.X_Auto, "Sistem: Oto", "preference_photo_mode_x_auto"));
            if( main.supportsCameraExtension(CameraExtensionCharacteristics.EXTENSION_HDR) )
                list.add(new ModeOption(MyApplicationInterface.PhotoMode.X_HDR, "Sistem: HDR", "preference_photo_mode_x_hdr"));
            if( main.supportsCameraExtension(CameraExtensionCharacteristics.EXTENSION_NIGHT) )
                list.add(new ModeOption(MyApplicationInterface.PhotoMode.X_Night, "Sistem: Gece", "preference_photo_mode_x_night"));
            if( main.supportsCameraExtension(CameraExtensionCharacteristics.EXTENSION_BOKEH) )
                list.add(new ModeOption(MyApplicationInterface.PhotoMode.X_Bokeh, "Portre", "preference_photo_mode_x_bokeh"));
            if( main.supportsCameraExtension(CameraExtensionCharacteristics.EXTENSION_BEAUTY) )
                list.add(new ModeOption(MyApplicationInterface.PhotoMode.X_Beauty, "Güzellik", "preference_photo_mode_x_beauty"));
        }
        return list;
    }

    private void buildModeTab(Preview preview) {
        if( preview.isVideo() )
            return;
        final List<ModeOption> modes = photoModes();
        if( modes.size() < 2 )
            return;
        MyApplicationInterface.PhotoMode current = main.getApplicationInterface().getPhotoMode();
        List<String> labels = new ArrayList<>();
        int selected = -1;
        for(int i = 0; i < modes.size(); i++) {
            labels.add(modes.get(i).label);
            if( modes.get(i).mode == current )
                selected = i;
        }
        addSetting("Çekim modu", selected >= 0 ? labels.get(selected) : "", labels, selected, i -> changePhotoMode(modes.get(i)));

        if( current == MyApplicationInterface.PhotoMode.FastBurst ) {
            final String[] values = main.getResources().getStringArray(R.array.preference_fast_burst_n_images_values);
            String cur = prefs().getString(PreferenceKeys.FastBurstNImagesPreferenceKey, "5");
            List<String> l = new ArrayList<>();
            for(String v : values)
                l.add(v);
            addSetting("Kare sayısı", cur, l, Arrays.asList(values).indexOf(cur), i -> {
                prefs().edit().putString(PreferenceKeys.FastBurstNImagesPreferenceKey, values[i]).apply();
                afterChange(false);
            });
        }
    }

    private void changePhotoMode(ModeOption option) {
        SharedPreferences sp = prefs();
        sp.edit().putString(PreferenceKeys.PhotoModePreferenceKey, option.prefValue).apply();
        String toast = ""; // panel zaten seçimi gösteriyor
        if( option.mode == MyApplicationInterface.PhotoMode.HDR && !sp.contains(PreferenceKeys.HDRInfoPreferenceKey) ) {
            close();
            main.getMainUI().showInfoDialog(R.string.photo_mode_hdr, R.string.hdr_info, PreferenceKeys.HDRInfoPreferenceKey);
            toast = null;
        }
        else if( option.mode == MyApplicationInterface.PhotoMode.Panorama && !sp.contains(PreferenceKeys.PanoramaInfoPreferenceKey) ) {
            close();
            main.getMainUI().showInfoDialog(R.string.photo_mode_panorama_full, R.string.panorama_info, PreferenceKeys.PanoramaInfoPreferenceKey);
            toast = null;
        }
        main.getApplicationInterface().getDrawPreview().updateSettings();
        main.updateForSettings(true, toast, false, true);
        afterChange(true);
    }

    // ---- Zamanlayıcı ----

    private void buildTimerTab(Preview preview) {
        boolean panorama = !preview.isVideo() && main.getApplicationInterface().getPhotoMode() == MyApplicationInterface.PhotoMode.Panorama;
        if( panorama ) {
            addNote("Panoramada zamanlayıcı ve seri çekim kullanılamaz.");
            return;
        }
        final SharedPreferences sp = prefs();

        final String[] timerValues = main.getResources().getStringArray(R.array.preference_timer_values);
        String timer = sp.getString(PreferenceKeys.TimerPreferenceKey, "0");
        List<String> timerLabels = new ArrayList<>();
        for(String v : timerValues)
            timerLabels.add(secondsLabel(v, "Kapalı"));
        addSetting("Zamanlayıcı", secondsLabel(timer, "Kapalı"), timerLabels, Arrays.asList(timerValues).indexOf(timer), i -> {
            sp.edit().putString(PreferenceKeys.TimerPreferenceKey, timerValues[i]).apply();
            afterChange(false);
        });

        if( preview.isVideo() )
            return;

        final String[] repeatValues = main.getResources().getStringArray(R.array.preference_burst_mode_values);
        String repeat = sp.getString(PreferenceKeys.RepeatModePreferenceKey, "1");
        List<String> repeatLabels = new ArrayList<>();
        for(String v : repeatValues)
            repeatLabels.add(repeatLabel(v));
        addSetting("Tekrarlı çekim", repeatLabel(repeat), repeatLabels, Arrays.asList(repeatValues).indexOf(repeat), i -> {
            sp.edit().putString(PreferenceKeys.RepeatModePreferenceKey, repeatValues[i]).apply();
            afterChange(false);
        });

        if( !repeat.equals("1") ) {
            final String[] intervalValues = main.getResources().getStringArray(R.array.preference_burst_interval_values);
            String interval = sp.getString(PreferenceKeys.RepeatIntervalPreferenceKey, "0");
            List<String> intervalLabels = new ArrayList<>();
            for(String v : intervalValues)
                intervalLabels.add(secondsLabel(v, "Beklemesiz"));
            addSetting("Çekimler arası", secondsLabel(interval, "Beklemesiz"), intervalLabels, Arrays.asList(intervalValues).indexOf(interval), i -> {
                sp.edit().putString(PreferenceKeys.RepeatIntervalPreferenceKey, intervalValues[i]).apply();
                afterChange(false);
            });
        }
    }

    private static String repeatLabel(String v) {
        if( v.equals("1") )
            return "Kapalı";
        if( v.equals("unlimited") )
            return "Sınırsız";
        return v + "×";
    }

    /** "0" -> zero, "0.5" -> "0,5 sn", "90" -> "1,5 dk", "3600" -> "1 sa" */
    private static String secondsLabel(String v, String zero) {
        double s;
        try {
            s = Double.parseDouble(v);
        }
        catch(NumberFormatException e) {
            return v;
        }
        if( s <= 0 )
            return zero;
        if( s < 60 )
            return trimNumber(s) + " sn";
        if( s < 3600 )
            return trimNumber(s / 60) + " dk";
        return trimNumber(s / 3600) + " sa";
    }

    private static String trimNumber(double d) {
        if( Math.abs(d - Math.round(d)) < 1e-6 )
            return String.valueOf(Math.round(d));
        return String.format(Locale.US, "%.1f", d).replace('.', ',');
    }

    // ---- Çerçeve ----

    private void buildFrameTab(Preview preview) {
        final SharedPreferences sp = prefs();

        final String[] gridValues = {"preference_grid_none", "preference_grid_3x3", "preference_grid_phi_3x3",
                "preference_grid_4x2", "preference_grid_crosshair", "preference_grid_diagonals"};
        final String[] gridLabels = {"Yok", "3×3", "Altın oran", "4×2", "Artı", "Çapraz"};
        String grid = sp.getString(PreferenceKeys.ShowGridPreferenceKey, "preference_grid_none");
        int gridSel = Arrays.asList(gridValues).indexOf(grid);
        addSetting("Izgara", gridSel >= 0 ? gridLabels[gridSel] : "Diğer", Arrays.asList(gridLabels), gridSel, i -> {
            sp.edit().putString(PreferenceKeys.ShowGridPreferenceKey, gridValues[i]).apply();
            main.getApplicationInterface().getDrawPreview().updateSettings();
            afterChange(false);
        });

        if( preview.isVideo() )
            addVideoResolution(preview, sp);
        else
            addPhotoResolution(preview, sp);
    }

    private void addPhotoResolution(Preview preview, SharedPreferences sp) {
        List<CameraController.Size> sizes = preview.getSupportedPictureSizes(true);
        CameraController.Size current = preview.getCurrentPictureSize();
        if( sizes == null || sizes.size() < 2 )
            return;
        final List<CameraController.Size> list = new ArrayList<>(sizes);
        Collections.sort(list, (a, b) -> Long.compare((long)b.width * b.height, (long)a.width * a.height));
        List<String> labels = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        int selected = -1;
        for(int i = 0; i < list.size(); i++) {
            CameraController.Size s = list.get(i);
            String label = sizeLabel(s);
            if( !seen.add(label) )
                label = s.width + "×" + s.height;
            labels.add(label);
            if( current != null && s.width == current.width && s.height == current.height )
                selected = i;
        }
        addSetting("Fotoğraf çözünürlüğü", current == null ? "" : sizeLabel(current), labels, selected, i -> {
            CameraController.Size s = list.get(i);
            sp.edit().putString(PreferenceKeys.getResolutionPreferenceKey(preview.getCameraId(), main.getApplicationInterface().getCameraIdSPhysicalPref()),
                    s.width + " " + s.height).apply();
            main.updateForSettings(true, "");
            afterChange(true);
        });
    }

    private static String sizeLabel(CameraController.Size s) {
        double mp = s.width * (double)s.height / 1e6;
        String mpText = mp >= 10 ? String.valueOf(Math.round(mp)) : String.format(Locale.US, "%.1f", mp).replace('.', ',');
        double r = Math.max(s.width, s.height) / (double)Math.min(s.width, s.height);
        String ratio;
        if( Math.abs(r - 4.0 / 3.0) < 0.03 )
            ratio = "4:3";
        else if( Math.abs(r - 16.0 / 9.0) < 0.05 )
            ratio = "16:9";
        else if( Math.abs(r - 1.0) < 0.03 )
            ratio = "1:1";
        else if( Math.abs(r - 3.0 / 2.0) < 0.03 )
            ratio = "3:2";
        else
            ratio = String.format(Locale.US, "%.2f", r);
        return mpText + " MP " + ratio;
    }

    private void addVideoResolution(Preview preview, SharedPreferences sp) {
        List<String> qualities = preview.getSupportedVideoQuality(main.getApplicationInterface().getVideoFPSPref());
        if( qualities == null || qualities.isEmpty() )
            qualities = preview.getVideoQualityHander().getSupportedVideoQuality();
        if( qualities == null || qualities.size() < 2 )
            return;
        final List<String> list = new ArrayList<>(qualities); // yüksekten düşüğe
        String current = preview.getVideoQualityHander().getCurrentVideoQuality();
        List<String> labels = new ArrayList<>();
        for(String q : list)
            labels.add(preview.getCamcorderProfileDescriptionShort(q));
        int selected = current == null ? -1 : list.indexOf(current);
        addSetting("Video çözünürlüğü", selected >= 0 ? labels.get(selected) : "", labels, selected, i -> {
            sp.edit().putString(PreferenceKeys.getVideoQualityPreferenceKey(preview.getCameraId(),
                    main.getApplicationInterface().getCameraIdSPhysicalPref(), main.getApplicationInterface().fpsIsHighSpeed()), list.get(i)).apply();
            main.updateForSettings(true, "");
            afterChange(true);
        });
    }

    // ---- aşağı kaydırınca kapanan panel ----

    /** İçerik en üstteyken aşağı sürükleme hareketini yakalar, paneli parmakla birlikte indirir. */
    private class PanelLayout extends LinearLayout {
        private final int touchSlop;
        private float downX, downY;
        private boolean dragging;
        private VelocityTracker velocity;

        PanelLayout(Context context) {
            super(context);
            touchSlop = ViewConfiguration.get(context).getScaledTouchSlop();
        }

        @Override
        public boolean onInterceptTouchEvent(MotionEvent e) {
            switch( e.getActionMasked() ) {
                case MotionEvent.ACTION_DOWN:
                    downX = e.getRawX();
                    downY = e.getRawY();
                    dragging = false;
                    return false;
                case MotionEvent.ACTION_MOVE: {
                    float dx = e.getRawX() - downX;
                    float dy = e.getRawY() - downY;
                    boolean atTop = scroll.getScrollY() == 0 || downY < scrollTopOnScreen();
                    if( dy > touchSlop && dy > Math.abs(dx) * 1.5f && atTop ) {
                        dragging = true;
                        downY = e.getRawY();
                        return true;
                    }
                    return false;
                }
                default:
                    return false;
            }
        }

        private int scrollTopOnScreen() {
            int[] loc = new int[2];
            scroll.getLocationOnScreen(loc);
            return loc[1];
        }

        @SuppressLint("ClickableViewAccessibility")
        @Override
        public boolean onTouchEvent(MotionEvent e) {
            if( velocity == null )
                velocity = VelocityTracker.obtain();
            velocity.addMovement(e);
            switch( e.getActionMasked() ) {
                case MotionEvent.ACTION_DOWN:
                    downX = e.getRawX();
                    downY = e.getRawY();
                    dragging = false;
                    return true; // boş alandan da sürüklenebilsin
                case MotionEvent.ACTION_MOVE: {
                    float dy = e.getRawY() - downY;
                    if( !dragging && dy > touchSlop ) {
                        dragging = true;
                        downY = e.getRawY();
                        dy = 0;
                    }
                    if( dragging )
                        setTranslationY(Math.max(0, dy));
                    return true;
                }
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL: {
                    velocity.computeCurrentVelocity(1000);
                    float vy = velocity.getYVelocity();
                    velocity.recycle();
                    velocity = null;
                    if( dragging ) {
                        dragging = false;
                        if( getTranslationY() > getHeight() * 0.25f || vy > 1000 * density )
                            close();
                        else
                            animate().translationY(0).setDuration(120).setInterpolator(easing).start();
                    }
                    return true;
                }
            }
            return true;
        }
    }
}
