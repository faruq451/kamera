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
    /** Her sayfanın kurucusu: geri dönünce sayfa yeniden kurulur (bağlı ayarlar görünsün/gizlensin). null = yeniden kurulmaz. */
    private final List<PageBuilder> builders = new ArrayList<>();

    private interface PageBuilder {
        View build();
    }
    private int insetTop, insetBottom;
    private boolean open;
    private boolean changed;
    private boolean locationTurnedOn;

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
        builders.clear();
        pushBuilt(this::buildMainPage, false);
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
                        builders.clear();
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
        builders.add(null);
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
        builders.remove(builders.size() - 1);
        // alttaki sayfa yeni değerlerle yeniden kurulur, sonra yerine kayar
        rebuildAt(stack.size() - 1);
        View below = stack.get(stack.size() - 1);
        float w = host.getWidth();
        top.animate().translationX(w).setDuration(220).setInterpolator(easing)
                .withEndAction(() -> host.removeView(top)).start();
        below.animate().translationX(0).setDuration(220).setInterpolator(easing).start();
    }

    private void pushBuilt(PageBuilder builder, boolean animate) {
        push(builder.build(), animate);
        builders.set(builders.size() - 1, builder);
    }

    private void pushBuilt(PageBuilder builder) {
        pushBuilt(builder, true);
    }

    /** Sayfayı yerinde yeniden kur, kaydırma konumu korunur. */
    private void rebuildAt(int index) {
        if( index < 0 || index >= stack.size() || builders.get(index) == null )
            return;
        View old = stack.get(index);
        int y = old.getTag() instanceof ScrollView ? ((ScrollView)old.getTag()).getScrollY() : 0;
        View fresh = builders.get(index).build();
        fresh.setTranslationX(old.getTranslationX());
        stack.set(index, fresh);
        applyInsets(fresh);
        host.addView(fresh, host.indexOfChild(old), new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        host.removeView(old);
        if( fresh.getTag() instanceof ScrollView ) {
            final ScrollView sv = (ScrollView)fresh.getTag();
            sv.post(() -> sv.scrollTo(0, y));
        }
    }

    /** Bağlı ayarları olan bir anahtar değişince: anahtar animasyonu bitsin, sonra sayfa yeniden kurulsun. */
    private void rebuildTopSoon() {
        final int index = stack.size() - 1;
        host.postDelayed(() -> {
            if( open && stack.size() - 1 == index )
                rebuildAt(index);
        }, 180);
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

    // ---- ana sayfa ----

    private View buildMainPage() {
        LinearLayout[] b = new LinearLayout[1];
        LinearLayout page = page("Ayarlar", b);
        LinearLayout body = b[0];
        final SharedPreferences sp = prefs();

        // Sık kullanılanlar burada; ayrıntılar "Gelişmiş ayarlar"da konularına göre.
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

        card = section(body, "Çekim");
        boolPref(card, "Yüz algılama", "Yüzleri bulup odağı ve pozlamayı onlara göre ayarlar.", "preference_face_detection", false);
        choiceRow(card, "Ses tuşları", "Telefonun ses tuşlarına basınca ne olsun.",
                new String[]{"Deklanşör", "Zoom", "Ses düzeyi"}, new String[]{"volume_take_photo", "volume_zoom", "volume_nothing"},
                () -> sp.getString(PreferenceKeys.VolumeKeysPreferenceKey, "volume_take_photo"),
                v -> putString(PreferenceKeys.VolumeKeysPreferenceKey, v));
        switchRow(card, "Deklanşör sesi", "Fotoğraf çekerken ses çıkarır.",
                () -> sp.getBoolean(PreferenceKeys.ShutterSoundPreferenceKey, true),
                on -> putBoolean(PreferenceKeys.ShutterSoundPreferenceKey, on));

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

        card = section(body, "Ekran");
        choiceRow(card, "Izgara", "Kadrajı dengelemek için önizlemede çizgiler.",
                new String[]{"Kapalı", "3×3", "Altın oran", "4×2", "Çapraz"},
                new String[]{"preference_grid_none", "preference_grid_3x3", "preference_grid_phi_3x3", "preference_grid_4x2", "preference_grid_diagonals"},
                () -> sp.getString(PreferenceKeys.ShowGridPreferenceKey, "preference_grid_none"),
                v -> putString(PreferenceKeys.ShowGridPreferenceKey, v));
        switchRow(card, "Seviye çizgisi", "Telefonun yatay olup olmadığını gösteren çizgi.",
                () -> sp.getBoolean(PreferenceKeys.ShowAngleLinePreferenceKey, false),
                on -> putBoolean(PreferenceKeys.ShowAngleLinePreferenceKey, on));

        card = section(body, "Genel");
        actionRow(card, "Güncellemeleri denetle", "Sürüm " + versionName(), () -> {
            if( main.getKameraUpdater() != null )
                main.getKameraUpdater().checkNow();
        });
        actionRow(card, "Gelişmiş ayarlar", "Damga, video sınırları, önizleme yardımcıları, dosya adları ve daha fazlası.",
                () -> pushBuilt(this::buildAdvancedPage));
        return page;
    }

    // ---- gelişmiş ayarlar: konu sayfaları ----

    private View buildAdvancedPage() {
        LinearLayout[] b = new LinearLayout[1];
        LinearLayout page = page("Gelişmiş ayarlar", b);
        LinearLayout body = b[0];

        LinearLayout card = section(body, "Çekim ve görüntü");
        actionRow(card, "Çekim", "Dokunarak ve sesle çekim, tekrarlı çekim, zamanlayıcı.", () -> pushBuilt(this::buildAdvCapturePage));
        actionRow(card, "Fotoğraf", "Dosya biçimi, odak önceliği, HDR, panorama, işleme.", () -> pushBuilt(this::buildAdvPhotoPage));
        actionRow(card, "Damga", "Fotoğrafa tarih, saat, konum ya da kendi yazını ekle.", () -> pushBuilt(this::buildAdvStampPage));
        actionRow(card, "Video", "Renk profili, ses kaynağı, süre ve boyut sınırları.", () -> pushBuilt(this::buildAdvVideoPage));

        card = section(body, "Ekran");
        actionRow(card, "Önizleme yardımcıları", "Odak vurgusu, zebra, histogram, kadraj yardımcıları.", () -> pushBuilt(this::buildAdvPreviewPage));
        actionRow(card, "Ekran ve cihaz", "Ekran parlaklığı, kilit ekranı, titreşim, yön kilidi.", () -> pushBuilt(this::buildAdvDevicePage));

        card = section(body, "Kayıt");
        actionRow(card, "Kayıt", "Kayıt klasörü ve dosya adları.", () -> pushBuilt(this::buildAdvFilesPage));
        actionRow(card, "Konum ve gizlilik", "Pusula yönü, cihaz bilgisi, sanatçı ve telif hakkı.", () -> pushBuilt(this::buildAdvPrivacyPage));

        card = section(body, "Diğer");
        actionRow(card, "Çekim kaydı", "Her fotoğrafın süresi ve ayrıntıları. Kopyalayıp gönderebilirsin.",
                () -> pushBuilt(this::buildLogPage));
        actionRow(card, "Ayarları sıfırla", "Bütün ayarlar ilk kurulumdaki haline döner.", this::confirmReset);
        infoRow(card, "Sürüm", versionName());
        infoRow(card, "Temel", "Open Camera 1.57 · GPL v3");
        return page;
    }

    private View buildAdvCapturePage() {
        LinearLayout[] b = new LinearLayout[1];
        LinearLayout page = page("Çekim", b);
        LinearLayout body = b[0];
        final SharedPreferences sp = prefs();

        LinearLayout card = section(body, "Deklanşörsüz çekim");
        listPref(card, "Dokunarak çek", "Önizlemeye dokununca ya da iki kez dokununca fotoğraf çeker.",
                "preference_touch_capture", R.array.preference_touch_capture_entries, R.array.preference_touch_capture_values, "none");
        listPref(card, "Sesle çekim", "Alkış gibi yüksek bir ses duyunca fotoğraf çeker.",
                "preference_audio_control", R.array.preference_audio_control_entries, R.array.preference_audio_control_values, "none");
        if( !"none".equals(sp.getString("preference_audio_control", "none")) )
            listPref(card, "Sesle çekim hassasiyeti", "Yüksek hassasiyet daha hafif seslerde de çeker.",
                    "preference_audio_noise_control_sensitivity", R.array.preference_audio_noise_control_sensitivity_entries, R.array.preference_audio_noise_control_sensitivity_values, "0");

        card = section(body, "Tekrarlı çekim");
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

        card = section(body, "Zamanlayıcı");
        boolPref(card, "Bip sesi", "Geri sayımda her saniye bip sesi çıkarır.", "preference_timer_beep", true);
        boolPref(card, "Geri sayımı sesli söyle", "Kalan saniyeleri sesli okur.", "preference_timer_speak", false);

        card = section(body, "Odak");
        boolPref(card, "Açılışta otomatik odakla", "Kamera açılınca bir kez odaklanır.", "preference_startup_focus", true);
        boolPref(card, "Çekimden sonra önizlemeyi beklet", "Çektiğin fotoğraf ekranda kalır; devam etmek için dokunursun.", "preference_pause_preview", false);
        return page;
    }

    private View buildAdvPhotoPage() {
        LinearLayout[] b = new LinearLayout[1];
        LinearLayout page = page("Fotoğraf", b);
        LinearLayout body = b[0];
        final SharedPreferences sp = prefs();

        LinearLayout card = section(body, "Kayıt");
        listPref(card, "Dosya biçimi", "JPEG her yerde açılır. WebP daha küçük, PNG kayıpsız ama çok büyük.",
                "preference_image_format", R.array.preference_image_format_entries, R.array.preference_image_format_values, "preference_image_format_jpeg");
        listPref(card, "Odak önceliği", "Hız: basınca hemen çeker. Netlik: önce odaklanmayı bekler.",
                "preference_photo_optimise_focus", R.array.preference_photo_optimise_focus_entries, R.array.preference_photo_optimise_focus_values, "preference_photo_optimise_focus_latency");

        card = section(body, "İşleme");
        switchRow(card, "Hızlı işleme (GPU)", "Akıllı fotoğrafın son adımını ekran kartında yapar. Kapalıyken işlemci kullanılır (daha yavaş).",
                () -> sp.getBoolean(GpuBrighten.PREF, true),
                on -> putBoolean(GpuBrighten.PREF, on));

        card = section(body, "HDR");
        listPref(card, "Ton eşleme", "Parlak ve karanlık bölgelerin tek fotoğrafta nasıl birleştirileceği.",
                "preference_hdr_tonemapping", R.array.preference_hdr_tonemapping_entries, R.array.preference_hdr_tonemapping_values, "preference_hdr_tonemapping_default");
        listPref(card, "Kontrast artırma", "Akıllı: sadece gerektiğinde uygular.",
                "preference_hdr_contrast_enhancement", R.array.preference_hdr_contrast_enhancement_entries, R.array.preference_hdr_contrast_enhancement_values, "preference_hdr_contrast_enhancement_smart");
        boolPref(card, "Ayrı kareleri de kaydet", "HDR'yi oluşturan farklı pozlamalı kareleri de saklar.", "preference_hdr_save_expo", false);

        card = section(body, "Panorama");
        listPref(card, "Otomatik kırpma", "Panoramanın eğri kenarlarını keser.",
                "preference_panorama_crop", R.array.preference_panorama_crop_entries, R.array.preference_panorama_crop_values, "preference_panorama_crop_on");
        return page;
    }

    private View buildAdvStampPage() {
        LinearLayout[] b = new LinearLayout[1];
        LinearLayout page = page("Damga", b);
        LinearLayout body = b[0];
        final SharedPreferences sp = prefs();
        boolean dateOn = "preference_stamp_yes".equals(sp.getString(PreferenceKeys.StampPreferenceKey, "preference_stamp_no"));
        boolean textOn = !sp.getString("preference_textstamp", "").isEmpty();

        LinearLayout card = section(body, "Tarih ve saat");
        switchRowRebuild(card, "Tarih ve saat damgası", "Fotoğrafın köşesine tarih ve saati yazar.",
                () -> "preference_stamp_yes".equals(sp.getString(PreferenceKeys.StampPreferenceKey, "preference_stamp_no")),
                on -> putString(PreferenceKeys.StampPreferenceKey, on ? "preference_stamp_yes" : "preference_stamp_no"));
        if( dateOn ) {
            listPref(card, "Tarih biçimi", null, "preference_stamp_dateformat", R.array.preference_stamp_dateformat_entries, R.array.preference_stamp_dateformat_values, "preference_stamp_dateformat_default");
            listPref(card, "Saat biçimi", null, "preference_stamp_timeformat", R.array.preference_stamp_timeformat_entries, R.array.preference_stamp_timeformat_values, "preference_stamp_timeformat_default");
            listPref(card, "Konum biçimi", "Konum bilgisi açıksa koordinatlar da yazılır.", "preference_stamp_gpsformat", R.array.preference_stamp_gpsformat_entries, R.array.preference_stamp_gpsformat_values, "preference_stamp_gpsformat_default");
            listPref(card, "Mesafe birimi", null, "preference_units_distance", R.array.preference_units_distance_entries, R.array.preference_units_distance_values, "preference_units_distance_m");
        }

        card = section(body, "Kendi yazın");
        textPref(card, "Metin damgası", "Her fotoğrafa eklenecek yazı (ör. adın).", "preference_textstamp", "");

        if( dateOn || textOn ) {
            card = section(body, "Görünüm");
            listPref(card, "Yazı boyutu", null, "preference_stamp_fontsize", R.array.preference_stamp_fontsize_entries, R.array.preference_stamp_fontsize_values, "12");
            listPref(card, "Yazı rengi", null, "preference_stamp_font_color", R.array.preference_angle_highlight_color_entries, R.array.preference_angle_highlight_color_values, "#ffffff");
            listPref(card, "Yazı stili", null, "preference_stamp_style", R.array.preference_stamp_style_entries, R.array.preference_stamp_style_values, "preference_stamp_style_shadowed");
        }
        return page;
    }

    private View buildAdvVideoPage() {
        LinearLayout[] b = new LinearLayout[1];
        LinearLayout page = page("Video", b);
        LinearLayout body = b[0];
        final SharedPreferences sp = prefs();

        LinearLayout card = section(body, "Görüntü");
        listPref(card, "Renk profili", "Log profilleri sonradan renk düzenlemek için daha düz görüntü verir.",
                "preference_video_log", R.array.preference_video_log_entries, R.array.preference_video_log_values, "off");
        boolPref(card, "Kayıtta ekranı kilitle", "Kayıt sırasında yanlışlıkla dokunmaları engeller.", "preference_lock_video", false);

        card = section(body, "Ses");
        listPref(card, "Ses kaynağı", null, "preference_record_audio_src", R.array.preference_record_audio_src_entries, R.array.preference_record_audio_src_values, "audio_src_camcorder");
        listPref(card, "Ses kanalları", null, "preference_record_audio_channels", R.array.preference_record_audio_channels_entries, R.array.preference_record_audio_channels_values, "audio_default");
        boolPref(card, "Ses seviyesi göstergesi", "Kayıt sırasında mikrofonun duyduğu seviyeyi gösterir.", "preference_show_video_max_amp", false);

        card = section(body, "Sınırlar");
        listPref(card, "En uzun süre", "Bu süre dolunca kayıt durur.", "preference_video_max_duration", R.array.preference_video_max_duration_entries, R.array.preference_video_max_duration_values, "0");
        if( !"0".equals(sp.getString("preference_video_max_duration", "0")) )
            listPref(card, "Süre dolunca yeniden başlat", "Kaç kez yeni bir dosyayla devam edileceği.", "preference_video_restart", R.array.preference_video_restart_entries, R.array.preference_video_restart_values, "0");
        listPref(card, "En büyük dosya boyutu", null, "preference_video_max_filesize", R.array.preference_video_max_filesize_entries, R.array.preference_video_max_filesize_values, "0");
        if( !"0".equals(sp.getString("preference_video_max_filesize", "0")) )
            boolPref(card, "Sınırda yeni dosyaya geç", "Boyut dolunca kayıt yeni bir dosyada sürer.", "preference_video_restart_max_filesize", true);

        card = section(body, "Altyazı");
        String[] subValues = main.getResources().getStringArray(R.array.preference_video_subtitle_values);
        if( subValues.length == 2 )
            choiceRow(card, "Tarih ve konum altyazısı", "Videonun yanına zaman ve konum bilgisini altyazı dosyası olarak kaydeder.",
                    new String[]{"Kapalı", "Açık"}, subValues,
                    () -> sp.getString("preference_video_subtitle", subValues[0]),
                    v -> putString("preference_video_subtitle", v));
        return page;
    }

    private View buildAdvPreviewPage() {
        LinearLayout[] b = new LinearLayout[1];
        LinearLayout page = page("Önizleme yardımcıları", b);
        LinearLayout body = b[0];
        final SharedPreferences sp = prefs();

        LinearLayout card = section(body, "Netlik");
        listPref(card, "Odak vurgusu", "Net olan kenarları renkle gösterir; elle odakta işe yarar.",
                "preference_focus_peaking", R.array.preference_focus_peaking_entries, R.array.preference_focus_peaking_values, "preference_focus_peaking_off");
        if( !"preference_focus_peaking_off".equals(sp.getString("preference_focus_peaking", "preference_focus_peaking_off")) )
            listPref(card, "Vurgu rengi", null, "preference_focus_peaking_color", R.array.preference_angle_highlight_color_entries, R.array.preference_angle_highlight_color_values, "#ffffff");
        listPref(card, "Odak yardımı", "Elle odaklarken önizlemeyi büyütür.",
                "preference_focus_assist", R.array.preference_focus_assist_entries, R.array.preference_focus_assist_values, "0");

        card = section(body, "Pozlama");
        listPref(card, "Zebra çizgileri", "Fazla parlak (patlamış) yerleri çizgilerle gösterir.",
                "preference_zebra_stripes", R.array.preference_zebra_stripes_entries, R.array.preference_zebra_stripes_values, "0");
        listPref(card, "Histogram", "Parlaklık dağılımını grafikle gösterir.",
                "preference_histogram", R.array.preference_histogram_entries, R.array.preference_histogram_values, "preference_histogram_off");

        card = section(body, "Kadraj");
        boolPref(card, "Eğim çizgileri", "Telefonun öne-arkaya eğimini gösterir.", "preference_show_pitch_lines", false);
        listPref(card, "Kırpma yardımcısı", "Sonradan kırpacağın oranı önizlemede çizer.",
                "preference_crop_guide", R.array.preference_crop_guide_entries, R.array.preference_crop_guide_values, "crop_guide_none");
        listPrefExcept(card, "Hayalet görüntü", "Son fotoğrafı önizlemenin üstüne yarı saydam koyar; aynı kadrajı yakalamak için.",
                "preference_ghost_image", R.array.preference_ghost_image_entries, R.array.preference_ghost_image_values, "preference_ghost_image_off", "preference_ghost_image_selected");
        boolPref(card, "Çekimde çerçeve", "Fotoğraf çekilirken ekran kenarı kısa süre yanıp söner.", "preference_take_photo_border", true);
        return page;
    }

    private View buildAdvDevicePage() {
        LinearLayout[] b = new LinearLayout[1];
        LinearLayout page = page("Ekran ve cihaz", b);
        LinearLayout body = b[0];

        LinearLayout card = section(body, "Ekran");
        boolPref(card, "Ekranı açık tut", "Kamera açıkken ekran kararmaz.", "preference_keep_display_on", true);
        boolPref(card, "En yüksek parlaklık", "Kamera açıkken ekran en parlak olur.", "preference_max_brightness", false);
        boolPref(card, "Kilit ekranında aç", "Telefon kilitliyken de kamera açılabilir.", "preference_show_when_locked", false);

        card = section(body, "Cihaz");
        boolPref(card, "Titreşimli geri bildirim", "Düğmelere ve cetvele dokununca hafif titreşim.", "preference_allow_haptic_feedback", true);
        listPref(card, "Fotoğraf ve video yönü", "Telefonu nasıl tutarsan tut hep aynı yönde kaydeder.",
                "preference_lock_orientation", R.array.preference_lock_orientation_entries, R.array.preference_lock_orientation_values, "none");
        return page;
    }

    private View buildAdvFilesPage() {
        LinearLayout[] b = new LinearLayout[1];
        LinearLayout page = page("Kayıt", b);
        LinearLayout body = b[0];
        final SharedPreferences sp = prefs();

        LinearLayout card = section(body, "Klasör");
        String folder = sp.getString(PreferenceKeys.SaveLocationPreferenceKey, "OpenCamera");
        boolean saf = sp.getBoolean(PreferenceKeys.UsingSAFPreferenceKey, false);
        List<String> fl = new ArrayList<>();
        List<String> fv = new ArrayList<>();
        fl.add("DCIM/OpenCamera");
        fv.add("OpenCamera");
        fl.add("DCIM/Camera (telefonun kamera klasörü)");
        fv.add("Camera");
        if( !saf && !folder.equals("OpenCamera") && !folder.equals("Camera") ) {
            fl.add("DCIM/" + folder);
            fv.add(folder);
        }
        fl.add("Başka bir ad…");
        fv.add(FOLDER_CUSTOM);
        choiceRow(card, "Kayıt klasörü", "Fotoğraf ve videoların kaydedileceği yer.",
                fl.toArray(new String[0]), fv.toArray(new String[0]),
                () -> saf ? "" : sp.getString(PreferenceKeys.SaveLocationPreferenceKey, "OpenCamera"),
                v -> {
                    if( v.equals(FOLDER_CUSTOM) ) {
                        host.post(() -> pushBuilt(() -> buildTextPage("Klasör adı", "DCIM içinde bu adla bir klasör kullanılır.", PreferenceKeys.SaveLocationPreferenceKey, "OpenCamera")));
                        return;
                    }
                    putBoolean(PreferenceKeys.UsingSAFPreferenceKey, false);
                    putString(PreferenceKeys.SaveLocationPreferenceKey, v);
                });

        card = section(body, "Dosya adı");
        textPref(card, "Fotoğraf", "Dosya adının başı (ör. IMG_20260101_120000).", "preference_save_photo_prefix", "IMG_");
        textPref(card, "Video", "Dosya adının başı (ör. VID_20260101_120000).", "preference_save_video_prefix", "VID_");

        card = section(body, "Saat");
        String[] zuluValues = main.getResources().getStringArray(R.array.preference_save_zulu_time_values);
        if( zuluValues.length == 2 )
            choiceRow(card, "Dosya adındaki saat", null, new String[]{"Yerel saat", "UTC"}, zuluValues,
                    () -> sp.getString("preference_save_zulu_time", zuluValues[0]),
                    v -> putString("preference_save_zulu_time", v));
        boolPref(card, "Milisaniye ekle", "Aynı saniyede çekilen fotoğraflar karışmasın.", "preference_save_include_milliseconds", false);
        return page;
    }

    private View buildAdvPrivacyPage() {
        LinearLayout[] b = new LinearLayout[1];
        LinearLayout page = page("Konum ve gizlilik", b);
        LinearLayout body = b[0];

        LinearLayout card = section(body, "Konum");
        boolPref(card, "Pusula yönünü kaydet", "Fotoğrafa hangi yöne bakarak çekildiğini ekler.", "preference_gps_direction", false);
        boolPref(card, "Konum zorunlu", "Konum bulunamazsa fotoğraf çekilmez.", "preference_require_location", false);

        card = section(body, "Gizlilik");
        listPref(card, "Cihaz bilgisini sil", "Telefon modeli gibi bilgileri fotoğraftan çıkarır.",
                "preference_remove_device_exif", R.array.preference_remove_device_exif_entries, R.array.preference_remove_device_exif_values, "preference_remove_device_exif_off");

        card = section(body, "Sahiplik");
        textPref(card, "Sanatçı", "Fotoğrafın bilgisine yazılacak ad.", "preference_exif_artist", "");
        textPref(card, "Telif hakkı", "Fotoğrafın bilgisine yazılacak telif metni.", "preference_exif_copyright", "");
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

    private static final String FOLDER_CUSTOM = "kamera_folder_custom";

    private void confirmReset() {
        new android.app.AlertDialog.Builder(main)
                .setTitle("Ayarlar sıfırlansın mı?")
                .setMessage("Bütün ayarlar ilk kurulumdaki haline döner ve kamera yeniden başlar. Fotoğrafların silinmez.")
                .setPositiveButton("Sıfırla", (d, w) -> {
                    open = false;
                    main.kameraResetSettings();
                })
                .setNegativeButton("Vazgeç", null)
                .show();
    }

    // ---- Open Camera ayarları için kısayollar ----

    private void boolPref(LinearLayout card, String title, String subtitle, String key, boolean def) {
        switchRow(card, title, subtitle, () -> prefs().getBoolean(key, def), on -> putBoolean(key, on));
    }

    /** Anahtar açılıp kapanınca bağlı satırlar görünsün/gizlensin diye sayfa yeniden kurulur. */
    private void switchRowRebuild(LinearLayout card, String title, String subtitle, BoolGetter get, BoolSetter set) {
        switchRow(card, title, subtitle, get, on -> {
            set.set(on);
            rebuildTopSoon();
        });
    }

    private void listPref(LinearLayout card, String title, String subtitle, String key, int entriesRes, int valuesRes, String def) {
        listPrefExcept(card, title, subtitle, key, entriesRes, valuesRes, def, null);
    }

    private void listPrefExcept(LinearLayout card, String title, String subtitle, String key, int entriesRes, int valuesRes, String def, String exclude) {
        String[] labels = main.getResources().getStringArray(entriesRes);
        String[] values = main.getResources().getStringArray(valuesRes);
        if( labels.length != values.length || values.length == 0 )
            return;
        List<String> l = new ArrayList<>();
        List<String> v = new ArrayList<>();
        for(int i = 0; i < values.length; i++) {
            if( values[i].equals(exclude) )
                continue;
            l.add(labels[i]);
            v.add(values[i]);
        }
        choiceRow(card, title, subtitle, l.toArray(new String[0]), v.toArray(new String[0]),
                () -> prefs().getString(key, def), val -> putString(key, val));
    }

    private void textPref(LinearLayout card, String title, String subtitle, String key, String def) {
        String cur = prefs().getString(key, def);
        TextView value = valueWithChevron(cur.isEmpty() ? "Yok" : cur);
        value.setMaxWidth(dp(140));
        value.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout row = row(card, title, subtitle, value);
        row.setOnClickListener(v -> pushBuilt(() -> buildTextPage(title, subtitle, key, def)));
    }

    /** Yazı girme sayfası: tek alan, altında Kaydet. */
    private View buildTextPage(String title, String subtitle, String key, String def) {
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
        android.widget.EditText edit = new android.widget.EditText(main);
        edit.setText(prefs().getString(key, def));
        edit.setSelection(edit.getText().length());
        edit.setTextColor(cInk);
        edit.setHintTextColor(cInk2);
        edit.setHint("Yok");
        edit.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        edit.setSingleLine(true);
        edit.setBackground(null);
        edit.setPadding(dp(16), dp(16), dp(16), dp(16));
        card.addView(edit, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        TextView save = pill("Kaydet", true);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(44));
        lp.setMargins(dp(16), dp(16), dp(16), 0);
        body.addView(save, lp);
        save.setOnClickListener(v -> {
            String text = edit.getText().toString();
            if( key.equals(PreferenceKeys.SaveLocationPreferenceKey) ) {
                // sadece DCIM içinde bir klasör adı: eğik çizgi ve ".." olmasın
                text = text.replace("..", "").replace("/", "").replace("\\", "").trim();
                if( text.isEmpty() ) {
                    android.widget.Toast.makeText(main, "Bir klasör adı yaz.", android.widget.Toast.LENGTH_SHORT).show();
                    return;
                }
                putBoolean(PreferenceKeys.UsingSAFPreferenceKey, false);
            }
            putString(key, text);
            android.view.inputmethod.InputMethodManager imm = (android.view.inputmethod.InputMethodManager)main.getSystemService(android.content.Context.INPUT_METHOD_SERVICE);
            imm.hideSoftInputFromWindow(edit.getWindowToken(), 0);
            pop();
        });
        edit.post(() -> {
            edit.requestFocus();
            android.view.inputmethod.InputMethodManager imm = (android.view.inputmethod.InputMethodManager)main.getSystemService(android.content.Context.INPUT_METHOD_SERVICE);
            imm.showSoftInput(edit, 0);
        });
        return page;
    }

    /** Sadece bilgi: solda başlık, sağda değer (dokunulmaz). */
    private void infoRow(LinearLayout card, String title, String value) {
        TextView v = new TextView(main);
        v.setText(value);
        v.setTextColor(cInk2);
        v.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        v.setSingleLine(true);
        row(card, title, null, v);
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
