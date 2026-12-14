package net.sourceforge.opencamera.kamera;

import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.graphics.Insets;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.preference.PreferenceManager;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.animation.PathInterpolator;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.activity.OnBackPressedCallback;

import net.sourceforge.opencamera.MainActivity;
import net.sourceforge.opencamera.MyDebug;
import net.sourceforge.opencamera.PreferenceKeys;
import net.sourceforge.opencamera.R;

import java.util.ArrayList;
import java.util.List;

/** Ayarlar ekranı: kamera üstünde tam ekran, siyah zemin, gruplanmış kartlar.
 *  Düzen iPhone (Ayarlar → Kamera) ve Xiaomi kamera ayarlarının ortak yapısı: kısa başlık,
 *  altında bir satır açıklama, sağda düğme ya da seçili değer. Seçenekli ayarlar ayrı sayfada
 *  onay işaretiyle seçilir. Sadece işe yarayan ayarlar burada; geri kalanı "Gelişmiş ayarlar"da.
 */
public class SettingsScreen {
    private static final String TAG = "SettingsScreen";

    private interface Getter {
        String get();
    }

    private interface Setter {
        void set(String value);
    }

    private interface BoolGetter {
        boolean get();
    }

    private interface BoolSetter {
        void set(boolean value);
    }

    private final MainActivity main;
    private final float density;
    private final PathInterpolator easing = new PathInterpolator(0.2f, 0f, 0f, 1f);
    private final int cBg, cSurface1, cLine, cInk, cInk2, cAccent;

    private FrameLayout host;
    private final List<View> stack = new ArrayList<>();
    private int insetTop, insetBottom;
    private boolean open;
    private boolean changed;
    private boolean locationTurnedOn;
    private ScrollView mainScroll;

    private final OnBackPressedCallback backCallback = new OnBackPressedCallback(false) {
        @Override
        public void handleOnBackPressed() {
            back();
        }
    };

    public SettingsScreen(MainActivity main) {
        this.main = main;
        this.density = main.getResources().getDisplayMetrics().density;
        cBg = main.getResources().getColor(R.color.k_bg, null);
        cSurface1 = main.getResources().getColor(R.color.k_surface_1, null);
        cLine = main.getResources().getColor(R.color.k_line, null);
        cInk = main.getResources().getColor(R.color.k_ink, null);
        cInk2 = main.getResources().getColor(R.color.k_ink_2, null);
        cAccent = main.getResources().getColor(R.color.k_accent, null);
    }

    private int dp(float v) {
        return (int)(v * density + 0.5f);
    }

    private SharedPreferences prefs() {
        return PreferenceManager.getDefaultSharedPreferences(main);
    }

    /** KameraUI.attach() içinde, en son (en üstte dursun). */
    public void attach() {
        ViewGroup content = main.findViewById(android.R.id.content);
        host = new FrameLayout(main);
        host.setBackgroundColor(cBg);
        host.setClickable(true); // alttaki kameraya dokunma geçmesin
        host.setVisibility(View.GONE);
        content.addView(host, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        host.setOnApplyWindowInsetsListener((v, insets) -> {
            if( Build.VERSION.SDK_INT >= Build.VERSION_CODES.R ) {
                Insets i = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                insetTop = i.top;
                insetBottom = i.bottom;
            }
            else {
                insetTop = insets.getSystemWindowInsetTop();
                insetBottom = insets.getSystemWindowInsetBottom();
            }
            for(View page : stack)
                applyInsets(page);
            return insets;
        });
        host.requestApplyInsets();
        main.getOnBackPressedDispatcher().addCallback(main, backCallback);
    }

    public boolean isOpen() {
        return open;
    }

    public void open() {
        if( open || host == null )
            return;
        open = true;
        changed = false;
        locationTurnedOn = false;
        host.removeAllViews();
        stack.clear();
        View page = buildMainPage();
        push(page, false);
        host.setVisibility(View.VISIBLE);
        host.setTranslationX(host.getWidth() > 0 ? host.getWidth() : main.getResources().getDisplayMetrics().widthPixels);
        host.animate().translationX(0).setDuration(220).setInterpolator(easing).start();
        backCallback.setEnabled(true);
    }

    public void close() {
        if( !open )
            return;
        open = false;
        backCallback.setEnabled(false);
        host.animate().translationX(host.getWidth()).setDuration(220).setInterpolator(easing)
                .withEndAction(() -> {
                    if( !open ) {
                        host.setVisibility(View.GONE);
                        host.removeAllViews();
                        stack.clear();
                    }
                }).start();
        applyChanges();
    }

    /** Ayarlar kapanınca kamerayı yeni ayarlarla kur (Open Camera kendi ayar ekranından dönünce de bunu yapar). */
    private void applyChanges() {
        if( !changed )
            return;
        changed = false;
        try {
            main.getApplicationInterface().getDrawPreview().updateSettings();
            main.updateForSettings(true, "");
            if( locationTurnedOn )
                main.initLocation();
        }
        catch(RuntimeException e) {
            MyDebug.logStackTrace(TAG, "apply settings failed", e);
        }
    }

    private void back() {
        if( stack.size() > 1 )
            pop();
        else
            close();
    }

    // ---- sayfalar ----

    private void push(View page, boolean animate) {
        View below = stack.isEmpty() ? null : stack.get(stack.size() - 1);
        stack.add(page);
        applyInsets(page);
        host.addView(page, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        if( animate ) {
            float w = host.getWidth();
            page.setTranslationX(w);
            page.animate().translationX(0).setDuration(220).setInterpolator(easing).start();
            if( below != null )
                below.animate().translationX(-w * 0.25f).setDuration(220).setInterpolator(easing).start();
        }
    }

    private void pop() {
        if( stack.size() <= 1 )
            return;
        final View top = stack.remove(stack.size() - 1);
        View below = stack.get(stack.size() - 1);
        float w = host.getWidth();
        top.animate().translationX(w).setDuration(220).setInterpolator(easing)
                .withEndAction(() -> host.removeView(top)).start();
        below.animate().translationX(0).setDuration(220).setInterpolator(easing).start();
        if( stack.size() == 1 )
            refreshMainPage();
    }

    private void applyInsets(View page) {
        page.setPadding(0, insetTop, 0, 0);
        View body = page.findViewWithTag("body");
        if( body != null )
            body.setPadding(0, dp(8), 0, insetBottom + dp(32));
    }

    /** Başlık çubuğu + kaydırılabilir gövde. */
    private LinearLayout page(String title, LinearLayout[] bodyOut) {
        LinearLayout page = new LinearLayout(main);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setBackgroundColor(cBg);
        page.setClickable(true);

        FrameLayout bar = new FrameLayout(main);
        ImageButton backBtn = new ImageButton(main);
        backBtn.setImageResource(R.drawable.k_ic_back);
        backBtn.setBackground(null);
        backBtn.setContentDescription("Geri");
        backBtn.setOnClickListener(v -> back());
        FrameLayout.LayoutParams blp = new FrameLayout.LayoutParams(dp(48), dp(48), Gravity.START | Gravity.CENTER_VERTICAL);
        blp.setMarginStart(dp(4));
        bar.addView(backBtn, blp);
        TextView t = new TextView(main);
        t.setText(title);
        t.setTextColor(cInk);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17);
        t.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        bar.addView(t, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER));
        page.addView(bar, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(52)));

        ScrollView scroll = new ScrollView(main);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
        LinearLayout body = new LinearLayout(main);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setTag("body");
        scroll.addView(body, new ScrollView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        page.addView(scroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        bodyOut[0] = body;
        page.setTag(scroll);
        return page;
    }

    private void refreshMainPage() {
        if( stack.isEmpty() )
            return;
        View old = stack.get(0);
        int y = mainScroll != null ? mainScroll.getScrollY() : 0;
        View fresh = buildMainPage();
        stack.set(0, fresh);
        applyInsets(fresh);
        host.addView(fresh, 0, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        host.removeView(old);
        final ScrollView sv = mainScroll;
        sv.post(() -> sv.scrollTo(0, y));
    }

    // ---- ana sayfa ----

    private View buildMainPage() {
        LinearLayout[] b = new LinearLayout[1];
        LinearLayout page = page("Ayarlar", b);
        mainScroll = (ScrollView)page.getTag();
        LinearLayout body = b[0];
        final SharedPreferences sp = prefs();

        // Fotoğraf
        LinearLayout card = section(body, "Fotoğraf");
        choiceRow(card, "Fotoğraf kalitesi", "Yüksek kalite daha büyük dosya demek.",
                new String[]{"Çok yüksek", "Yüksek", "Normal"}, new String[]{"100", "95", "90"},
                () -> sp.getString(PreferenceKeys.QualityPreferenceKey, "95"),
                v -> putString(PreferenceKeys.QualityPreferenceKey, v));
        switchRow(card, "Akıllı fotoğraf", "Birkaç kare çekip birleştirir: daha az gürültü, daha net ayrıntı. Kapalıyken tek kare çeker (daha hızlı).",
                () -> sp.getBoolean(Modes.PREF_SMART, true),
                on -> {
                    putBoolean(Modes.PREF_SMART, on);
                    // Fotoğraf modundaysak kayıtlı çekim türünü hemen değiştir (kapanınca uygulanır)
                    String pm = sp.getString(PreferenceKeys.PhotoModePreferenceKey, "preference_photo_mode_std");
                    boolean inPhoto = !sp.getBoolean("kamera_pro", false) && !sp.getBoolean("kamera_night", false);
                    if( inPhoto && on && pm.equals("preference_photo_mode_std") && main.supportsNoiseReduction() )
                        putString(PreferenceKeys.PhotoModePreferenceKey, "preference_photo_mode_noise_reduction");
                    else if( inPhoto && !on && pm.equals("preference_photo_mode_noise_reduction") )
                        putString(PreferenceKeys.PhotoModePreferenceKey, "preference_photo_mode_std");
                });
        switchRow(card, "Hızlı işleme (GPU)", "Akıllı fotoğrafın son adımını ekran kartında yapar. Kapalıyken işlemci kullanılır (daha yavaş).",
                () -> sp.getBoolean(GpuBrighten.PREF, true),
                on -> putBoolean(GpuBrighten.PREF, on));
        switchRow(card, "Ön kamerayı aynala", "Selfie, ekranda gördüğün gibi kaydedilir.",
                () -> "preference_front_camera_mirror_photo".equals(sp.getString(PreferenceKeys.FrontCameraMirrorKey, "preference_front_camera_mirror_no")),
                on -> putString(PreferenceKeys.FrontCameraMirrorKey, on ? "preference_front_camera_mirror_photo" : "preference_front_camera_mirror_no"));
        switchRow(card, "Konum bilgisi", "Fotoğraflara çekildiği yeri ekler.",
                () -> sp.getBoolean(PreferenceKeys.LocationPreferenceKey, false),
                on -> {
                    putBoolean(PreferenceKeys.LocationPreferenceKey, on);
                    if( on )
                        locationTurnedOn = true;
                });
        switchRow(card, "Tarih damgası", "Fotoğrafın köşesine tarih ve saati yazar.",
                () -> "preference_stamp_yes".equals(sp.getString(PreferenceKeys.StampPreferenceKey, "preference_stamp_no")),
                on -> putString(PreferenceKeys.StampPreferenceKey, on ? "preference_stamp_yes" : "preference_stamp_no"));

        // Çekim
        card = section(body, "Çekim");
        choiceRow(card, "Ses tuşları", "Telefonun ses tuşlarına basınca ne olsun.",
                new String[]{"Deklanşör", "Zoom", "Ses düzeyi"}, new String[]{"volume_take_photo", "volume_zoom", "volume_nothing"},
                () -> sp.getString(PreferenceKeys.VolumeKeysPreferenceKey, "volume_take_photo"),
                v -> putString(PreferenceKeys.VolumeKeysPreferenceKey, v));
        switchRow(card, "Deklanşör sesi", "Fotoğraf çekerken ses çıkarır.",
                () -> sp.getBoolean(PreferenceKeys.ShutterSoundPreferenceKey, true),
                on -> putBoolean(PreferenceKeys.ShutterSoundPreferenceKey, on));
        String[] repeatValues = main.getResources().getStringArray(R.array.preference_burst_mode_values);
        String[] repeatLabels = new String[repeatValues.length];
        for(int i = 0; i < repeatValues.length; i++)
            repeatLabels[i] = repeatValues[i].equals("1") ? "Kapalı" : repeatValues[i].equals("unlimited") ? "Sınırsız" : repeatValues[i] + " fotoğraf";
        choiceRow(card, "Tekrarlı çekim", "Deklanşöre bir basışta art arda birden çok fotoğraf çeker.",
                repeatLabels, repeatValues,
                () -> sp.getString(PreferenceKeys.RepeatModePreferenceKey, "1"),
                v -> putString(PreferenceKeys.RepeatModePreferenceKey, v));
        if( !"1".equals(sp.getString(PreferenceKeys.RepeatModePreferenceKey, "1")) ) {
            String[] intervalValues = main.getResources().getStringArray(R.array.preference_burst_interval_values);
            String[] intervalLabels = new String[intervalValues.length];
            for(int i = 0; i < intervalValues.length; i++)
                intervalLabels[i] = intervalValues[i].equals("0") ? "Beklemesiz" : intervalLabel(intervalValues[i]);
            choiceRow(card, "Çekimler arası süre", "Tekrarlı çekimde iki fotoğraf arasında beklenecek süre.",
                    intervalLabels, intervalValues,
                    () -> sp.getString(PreferenceKeys.RepeatIntervalPreferenceKey, "0"),
                    v -> putString(PreferenceKeys.RepeatIntervalPreferenceKey, v));
        }

        // Video
        card = section(body, "Video");
        switchRow(card, "Görüntü sabitleme", "Yürürken çekimde titremeyi azaltır; görüntüyü biraz kırpar.",
                () -> sp.getBoolean(PreferenceKeys.VideoStabilizationPreferenceKey, true),
                on -> putBoolean(PreferenceKeys.VideoStabilizationPreferenceKey, on));
        switchRow(card, "Ses kaydı", "Videoya mikrofondan ses kaydeder.",
                () -> sp.getBoolean(PreferenceKeys.RecordAudioPreferenceKey, true),
                on -> putBoolean(PreferenceKeys.RecordAudioPreferenceKey, on));
        choiceRow(card, "Video biçimi", "Verimli: aynı kalitede daha küçük dosya, eski cihazlarda açılmayabilir.",
                new String[]{"Uyumlu (H.264)", "Verimli (HEVC)"},
                new String[]{"preference_video_output_format_default", "preference_video_output_format_mpeg4_hevc"},
                () -> {
                    String v = sp.getString(PreferenceKeys.VideoFormatPreferenceKey, "preference_video_output_format_default");
                    return v.equals("preference_video_output_format_mpeg4_hevc") ? v : "preference_video_output_format_default";
                },
                v -> putString(PreferenceKeys.VideoFormatPreferenceKey, v));

        // Ekran
        card = section(body, "Ekran");
        choiceRow(card, "Izgara", "Kadrajı dengelemek için önizlemede çizgiler.",
                new String[]{"Kapalı", "3×3", "Altın oran", "4×2", "Çapraz"},
                new String[]{"preference_grid_none", "preference_grid_3x3", "preference_grid_phi_3x3", "preference_grid_4x2", "preference_grid_diagonals"},
                () -> sp.getString(PreferenceKeys.ShowGridPreferenceKey, "preference_grid_none"),
                v -> putString(PreferenceKeys.ShowGridPreferenceKey, v));
        switchRow(card, "Seviye çizgisi", "Telefonun yatay olup olmadığını gösteren çizgi.",
                () -> sp.getBoolean(PreferenceKeys.ShowAngleLinePreferenceKey, false),
                on -> putBoolean(PreferenceKeys.ShowAngleLinePreferenceKey, on));

        // Genel
        card = section(body, "Genel");
        actionRow(card, "Güncellemeleri denetle", "Sürüm " + versionName(), () -> {
            if( main.getKameraUpdater() != null )
                main.getKameraUpdater().checkNow();
        });
        actionRow(card, "Çekim kaydı", "Her fotoğrafın süresi ve ayrıntıları. Kopyalayıp gönderebilirsin.",
                () -> push(buildLogPage(), true));
        actionRow(card, "Gelişmiş ayarlar", "Open Camera'nın bütün ayarları.", () -> {
            close();
            main.clickedSettings(null);
        });
        return page;
    }

    private View buildLogPage() {
        LinearLayout[] b = new LinearLayout[1];
        LinearLayout page = page("Çekim kaydı", b);
        LinearLayout body = b[0];
        String log = ShotTimer.read(main);

        LinearLayout buttons = new LinearLayout(main);
        buttons.setOrientation(LinearLayout.HORIZONTAL);
        buttons.setPadding(dp(16), dp(8), dp(16), dp(8));
        TextView copy = pill("Kopyala", true);
        TextView clear = pill("Temizle", false);
        LinearLayout.LayoutParams p1 = new LinearLayout.LayoutParams(0, dp(44), 1f);
        LinearLayout.LayoutParams p2 = new LinearLayout.LayoutParams(0, dp(44), 1f);
        p2.setMarginStart(dp(12));
        buttons.addView(copy, p1);
        buttons.addView(clear, p2);
        body.addView(buttons);

        TextView text = new TextView(main);
        text.setTextColor(log.isEmpty() ? cInk2 : cInk);
        text.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        text.setTypeface(Typeface.MONOSPACE);
        text.setTextIsSelectable(true);
        text.setPadding(dp(16), dp(8), dp(16), dp(24));
        text.setText(log.isEmpty() ? "Henüz kayıt yok. Fotoğraf çektikçe buraya eklenir." : log);
        body.addView(text);

        copy.setOnClickListener(v -> {
            String all = ShotTimer.read(main);
            if( all.isEmpty() ) {
                android.widget.Toast.makeText(main, "Kayıt boş.", android.widget.Toast.LENGTH_SHORT).show();
                return;
            }
            android.content.ClipboardManager cm = (android.content.ClipboardManager)main.getSystemService(android.content.Context.CLIPBOARD_SERVICE);
            cm.setPrimaryClip(android.content.ClipData.newPlainText("Kamera çekim kaydı", ShotTimer.header(versionName()) + all));
            android.widget.Toast.makeText(main, "Kopyalandı.", android.widget.Toast.LENGTH_SHORT).show();
        });
        clear.setOnClickListener(v -> {
            ShotTimer.clear(main);
            text.setTextColor(cInk2);
            text.setText("Henüz kayıt yok. Fotoğraf çektikçe buraya eklenir.");
        });
        return page;
    }

    private TextView pill(String label, boolean primary) {
        TextView t = new TextView(main);
        t.setText(label);
        t.setGravity(Gravity.CENTER);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        t.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        t.setTextColor(primary ? main.getResources().getColor(R.color.k_accent_ink, null) : cInk);
        t.setBackground(roundRect(primary ? cAccent : cSurface1, dp(22)));
        return t;
    }

    private static String intervalLabel(String v) {
        double s;
        try {
            s = Double.parseDouble(v);
        }
        catch(NumberFormatException e) {
            return v;
        }
        String unit;
        double n;
        if( s < 60 ) {
            n = s;
            unit = " sn";
        }
        else if( s < 3600 ) {
            n = s / 60;
            unit = " dk";
        }
        else {
            n = s / 3600;
            unit = " sa";
        }
        String num = Math.abs(n - Math.round(n)) < 1e-6 ? String.valueOf(Math.round(n)) : String.valueOf(n).replace('.', ',');
        return num + unit;
    }

    private String versionName() {
        try {
            PackageInfo info = main.getPackageManager().getPackageInfo(main.getPackageName(), 0);
            return info.versionName;
        }
        catch(Exception e) {
            return "";
        }
    }

    private void putString(String key, String value) {
        prefs().edit().putString(key, value).apply();
        changed = true;
    }

    private void putBoolean(String key, boolean value) {
        prefs().edit().putBoolean(key, value).apply();
        changed = true;
    }

    // ---- satırlar ----

    private GradientDrawable roundRect(int color, float radius) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(radius);
        return d;
    }

    private LinearLayout section(LinearLayout body, String title) {
        TextView h = new TextView(main);
        h.setText(title);
        h.setTextColor(cInk2);
        h.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        h.setPadding(dp(32), dp(16), dp(32), dp(8));
        body.addView(h);
        LinearLayout card = new LinearLayout(main);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(roundRect(cSurface1, dp(12)));
        card.setClipToOutline(true);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.leftMargin = dp(16);
        lp.rightMargin = dp(16);
        body.addView(card, lp);
        return card;
    }

    /** Satır iskeleti: solda başlık + açıklama, sağda verilen görünüm. Kartta önceki satır varsa araya çizgi. */
    private LinearLayout row(LinearLayout card, String title, String subtitle, View right) {
        if( card.getChildCount() > 0 ) {
            View line = new View(main);
            line.setBackgroundColor(cLine);
            LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, dp(0.5f)));
            llp.setMarginStart(dp(16));
            card.addView(line, llp);
        }
        LinearLayout row = new LinearLayout(main);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(dp(56));
        row.setPadding(dp(16), dp(10), dp(16), dp(10));

        LinearLayout texts = new LinearLayout(main);
        texts.setOrientation(LinearLayout.VERTICAL);
        TextView t = new TextView(main);
        t.setText(title);
        t.setTextColor(cInk);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        texts.addView(t);
        if( subtitle != null ) {
            TextView s = new TextView(main);
            s.setText(subtitle);
            s.setTextColor(cInk2);
            s.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
            s.setMaxLines(2);
            s.setEllipsize(TextUtils.TruncateAt.END);
            LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            slp.topMargin = dp(2);
            texts.addView(s, slp);
        }
        row.addView(texts, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        if( right != null ) {
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            rlp.setMarginStart(dp(16));
            row.addView(right, rlp);
        }
        card.addView(row);
        return row;
    }

    private void switchRow(LinearLayout card, String title, String subtitle, BoolGetter get, BoolSetter set) {
        KSwitch sw = new KSwitch(main);
        sw.setChecked(get.get(), false);
        LinearLayout row = row(card, title, subtitle, sw);
        row.setOnClickListener(v -> {
            boolean now = !sw.isChecked();
            sw.setChecked(now, true);
            set.set(now);
        });
    }

    private TextView valueWithChevron(String value) {
        TextView v = new TextView(main);
        v.setText(value + "  ›");
        v.setTextColor(cInk2);
        v.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        v.setSingleLine(true);
        return v;
    }

    private void choiceRow(LinearLayout card, String title, String subtitle, String[] labels, String[] values, Getter get, Setter set) {
        String cur = get.get();
        String curLabel = "";
        for(int i = 0; i < values.length; i++) {
            if( values[i].equals(cur) )
                curLabel = labels[i];
        }
        LinearLayout row = row(card, title, subtitle, valueWithChevron(curLabel));
        row.setOnClickListener(v -> push(buildChoicePage(title, subtitle, labels, values, get, set), true));
    }

    private void actionRow(LinearLayout card, String title, String subtitle, Runnable action) {
        LinearLayout row = row(card, title, subtitle, valueWithChevron(""));
        row.setOnClickListener(v -> action.run());
    }

    /** Seçenek sayfası: her seçenek bir satır, seçili olanın yanında sarı onay işareti. */
    private View buildChoicePage(String title, String subtitle, String[] labels, String[] values, Getter get, Setter set) {
        LinearLayout[] b = new LinearLayout[1];
        LinearLayout page = page(title, b);
        LinearLayout body = b[0];
        if( subtitle != null ) {
            TextView s = new TextView(main);
            s.setText(subtitle);
            s.setTextColor(cInk2);
            s.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
            s.setPadding(dp(32), dp(8), dp(32), dp(8));
            body.addView(s);
        }
        LinearLayout card = section(body, "");
        ((View)body.getChildAt(body.getChildCount() - 2)).setVisibility(View.GONE); // boş başlık
        String cur = get.get();
        for(int i = 0; i < values.length; i++) {
            final String value = values[i];
            ImageView check = new ImageView(main);
            check.setImageResource(R.drawable.k_ic_check);
            check.setImageTintList(android.content.res.ColorStateList.valueOf(cAccent));
            check.setVisibility(value.equals(cur) ? View.VISIBLE : View.INVISIBLE);
            LinearLayout row = row(card, labels[i], null, check);
            row.setOnClickListener(v -> {
                set.set(value);
                pop();
            });
        }
        return page;
    }
}
