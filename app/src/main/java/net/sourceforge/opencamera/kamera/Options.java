package net.sourceforge.opencamera.kamera;

import android.content.SharedPreferences;
import android.media.CamcorderProfile;
import android.preference.PreferenceManager;

import net.sourceforge.opencamera.MainActivity;
import net.sourceforge.opencamera.MyApplicationInterface;
import net.sourceforge.opencamera.PreferenceKeys;
import net.sourceforge.opencamera.cameracontroller.CameraController;
import net.sourceforge.opencamera.preview.Preview;
import net.sourceforge.opencamera.preview.VideoProfile;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/** Ekrandaki ayarların seçenekleri, şu anki değerleri ve uygulanması.
 *  Open Camera'nın kendi tercihlerini ve Preview/CameraController çağrılarını kullanır; böylece
 *  her telefonda yalnızca o telefonun desteklediği seçenekler çıkar.
 */
final class Options {
    enum Kind { FLASH, TIMER, RATIO, MEGAPIXEL, VIDEO_RES, FPS, EV, ISO, SHUTTER, WB, FOCUS }

    /** Bir ayarın seçenekleri: görünen ad, saklanan değer ve seçili olan. */
    static final class Group {
        final Kind kind;
        final List<String> labels = new ArrayList<>();
        final List<String> values = new ArrayList<>();
        int selected = -1;
        int resetIndex = 0;     // cetveldeki sıfırla düğmesinin döndüğü değer

        Group(Kind kind) {
            this.kind = kind;
        }

        void add(String label, String value) {
            labels.add(label);
            values.add(value);
        }

        int size() {
            return values.size();
        }
    }

    static final String AUTO = "auto";

    private final MainActivity main;

    Options(MainActivity main) {
        this.main = main;
    }

    private Preview preview() {
        return main.getPreview();
    }

    private SharedPreferences prefs() {
        return PreferenceManager.getDefaultSharedPreferences(main);
    }

    // ---- flaş ----

    Group flash() {
        Preview p = preview();
        List<String> supported = p.supportsFlash() ? p.getSupportedFlashValues() : null;
        if( supported == null )
            return null;
        Group g = new Group(Kind.FLASH);
        String[] order = {"flash_off", "flash_auto", "flash_on", "flash_torch",
                "flash_frontscreen_auto", "flash_frontscreen_on", "flash_frontscreen_torch"};
        for(String v : order) {
            if( !supported.contains(v) )
                continue;
            if( p.isVideo() && !Preview.isFlashSupportedForVideo(v) )
                continue;
            g.add(flashLabel(v), v);
        }
        g.selected = g.values.indexOf(p.getCurrentFlashValue());
        return g.size() >= 2 ? g : null;
    }

    static String flashLabel(String v) {
        if( v == null )
            return "";
        switch( v ) {
            case "flash_auto":
            case "flash_frontscreen_auto":
                return "Oto";
            case "flash_on":
            case "flash_frontscreen_on":
            case "flash_red_eye":
                return "Açık";
            case "flash_torch":
            case "flash_frontscreen_torch":
                return "Sürekli";
            default:
                return "Kapalı";
        }
    }

    // ---- zamanlayıcı ----

    String timerValue() {
        return prefs().getString(PreferenceKeys.TimerPreferenceKey, "0");
    }

    Group timer() {
        Group g = new Group(Kind.TIMER);
        List<String> values = new ArrayList<>();
        Collections.addAll(values, "0", "3", "10");
        String cur = timerValue();
        if( !values.contains(cur) ) {
            // ayarlardan farklı bir süre seçilmişse onu da göster
            values.add(cur);
            Collections.sort(values, (a, b) -> Double.compare(parse(a), parse(b)));
        }
        for(String v : values)
            g.add(secondsLabel(v), v);
        g.selected = g.values.indexOf(cur);
        return g;
    }

    private static double parse(String v) {
        try {
            return Double.parseDouble(v);
        }
        catch(NumberFormatException e) {
            return 0;
        }
    }

    static String secondsLabel(String v) {
        double s = parse(v);
        if( s <= 0 )
            return "Kapalı";
        if( s < 60 )
            return trim(s) + " sn";
        return trim(s / 60) + " dk";
    }

    private static String trim(double d) {
        if( Math.abs(d - Math.round(d)) < 1e-6 )
            return String.valueOf(Math.round(d));
        return String.format(Locale.US, "%.1f", d).replace('.', ',');
    }

    // ---- fotoğraf: en-boy oranı ve çözünürlük ----

    static String aspectLabel(int w, int h) {
        if( w <= 0 || h <= 0 )
            return null;
        double r = Math.max(w, h) / (double)Math.min(w, h);
        if( Math.abs(r - 4.0 / 3.0) < 0.03 )
            return "4:3";
        if( Math.abs(r - 16.0 / 9.0) < 0.05 )
            return "16:9";
        if( Math.abs(r - 1.0) < 0.03 )
            return "1:1";
        return null; // diğer oranlar seçenek olarak sunulmaz
    }

    private static final String[] RATIOS = {"4:3", "16:9", "1:1"};

    private List<CameraController.Size> sizesFor(String ratio) {
        List<CameraController.Size> out = new ArrayList<>();
        List<CameraController.Size> sizes = preview().getSupportedPictureSizes(true);
        if( sizes == null )
            return out;
        for(CameraController.Size s : sizes) {
            if( ratio.equals(aspectLabel(s.width, s.height)) )
                out.add(s);
        }
        Collections.sort(out, (a, b) -> Long.compare(area(b), area(a)));
        return out;
    }

    private static long area(CameraController.Size s) {
        return (long)s.width * s.height;
    }

    /** Sensörün tam (yüksek) çözünürlüğü ile birleştirilmiş (standart) çözünürlüğü.
     *  [0] = en büyük, [1] = standart (yoksa null). Standart sadece 20 MP'den büyük sensörlerde anlamlı.
     */
    private CameraController.Size[] levels(String ratio) {
        List<CameraController.Size> list = sizesFor(ratio);
        if( list.isEmpty() )
            return null;
        CameraController.Size max = list.get(0);
        CameraController.Size std = null;
        if( area(max) >= 20_000_000L ) {
            for(CameraController.Size s : list) {
                if( area(s) <= area(max) * 0.4 && area(s) >= 8_000_000L ) {
                    std = s;
                    break;
                }
            }
        }
        return new CameraController.Size[]{max, std};
    }

    String currentRatio() {
        CameraController.Size cur = preview().getCurrentPictureSize();
        if( cur == null )
            return "";
        String r = aspectLabel(cur.width, cur.height);
        if( r != null )
            return r;
        double v = Math.max(cur.width, cur.height) / (double)Math.min(cur.width, cur.height);
        return String.format(Locale.US, "%.2f:1", v);
    }

    Group ratio() {
        Group g = new Group(Kind.RATIO);
        for(String r : RATIOS) {
            if( !sizesFor(r).isEmpty() )
                g.add(r, r);
        }
        g.selected = g.values.indexOf(currentRatio());
        return g.size() >= 2 ? g : null;
    }

    /** Sadece telefon yüksek çözünürlük (ör. 48/64 MP) sunuyorsa: standart ve yüksek. */
    Group megapixel() {
        String r = currentRatio();
        CameraController.Size[] lv = levels(r);
        if( lv == null || lv[1] == null )
            return null;
        Group g = new Group(Kind.MEGAPIXEL);
        g.add(mpLabel(lv[1]), "std");
        g.add(mpLabel(lv[0]), "max");
        CameraController.Size cur = preview().getCurrentPictureSize();
        if( cur != null ) {
            if( sameSize(cur, lv[1]) )
                g.selected = 0;
            else if( sameSize(cur, lv[0]) )
                g.selected = 1;
        }
        return g;
    }

    /** Yüksek çözünürlük düğmesi (iPhone "48MP", Xiaomi "50MP" gibi): null = telefon sunmuyor. */
    String highResLabel() {
        CameraController.Size[] lv = levels(currentRatio());
        if( lv == null || lv[1] == null )
            return null;
        return Math.round(area(lv[0]) / 1e6) + "MP";
    }

    boolean highResOn() {
        CameraController.Size[] lv = levels(currentRatio());
        return lv != null && sameSize(preview().getCurrentPictureSize(), lv[0]);
    }

    void toggleHighRes() {
        applyMegapixel(highResOn() ? "std" : "max");
    }

    private static boolean sameSize(CameraController.Size a, CameraController.Size b) {
        return a != null && b != null && a.width == b.width && a.height == b.height;
    }

    static String mpLabel(CameraController.Size s) {
        double mp = area(s) / 1e6;
        if( mp >= 10 )
            return Math.round(mp) + " MP";
        return String.format(Locale.US, "%.1f", mp).replace('.', ',') + " MP";
    }

    void applyRatio(String ratio) {
        CameraController.Size cur = preview().getCurrentPictureSize();
        CameraController.Size[] curLv = levels(currentRatio());
        boolean high = curLv == null || curLv[1] == null || sameSize(cur, curLv[0]);
        CameraController.Size[] lv = levels(ratio);
        if( lv == null )
            return;
        writePictureSize(high || lv[1] == null ? lv[0] : lv[1]);
    }

    void applyMegapixel(String level) {
        CameraController.Size[] lv = levels(currentRatio());
        if( lv == null )
            return;
        CameraController.Size s = "std".equals(level) && lv[1] != null ? lv[1] : lv[0];
        writePictureSize(s);
    }

    private void writePictureSize(CameraController.Size s) {
        if( s == null || sameSize(s, preview().getCurrentPictureSize()) )
            return;
        prefs().edit().putString(PreferenceKeys.getResolutionPreferenceKey(preview().getCameraId(),
                main.getApplicationInterface().getCameraIdSPhysicalPref()), s.width + " " + s.height).apply();
        main.updateForSettings(true, "");
    }

    // ---- video çözünürlüğü ----

    /** Sadece standart 16:9 video boyutları: 3840x2160, 1920x1080, 1280x720. Diğerleri (4:3 2608x1960
     *  gibi) seçenek olarak sunulmaz; telefon listesinde çok var ama kimse bunları kullanmaz.
     */
    private static String videoBucket(int w, int h) {
        int lo = Math.min(w, h), hi = Math.max(w, h);
        if( hi == 3840 && lo == 2160 )
            return "4K";
        if( hi == 1920 && lo == 1080 )
            return "1080p";
        if( hi == 1280 && lo == 720 )
            return "720p";
        return null;
    }

    String currentVideoRes() {
        VideoProfile vp = preview().getVideoProfile();
        if( vp == null )
            return "";
        String b = videoBucket(vp.videoFrameWidth, vp.videoFrameHeight);
        return b != null ? b : vp.videoFrameWidth + "×" + vp.videoFrameHeight;
    }

    Group videoRes() {
        Preview p = preview();
        List<String> qualities = p.getSupportedVideoQuality(main.getApplicationInterface().getVideoFPSPref());
        if( qualities == null || qualities.isEmpty() )
            qualities = p.getVideoQualityHander().getSupportedVideoQuality();
        if( qualities == null )
            return null;
        Group g = new Group(Kind.VIDEO_RES);
        for(String bucket : new String[]{"4K", "1080p", "720p"}) {
            // liste yüksekten düşüğe sıralı: her sınıfın ilki en iyisi
            for(String q : qualities) {
                CamcorderProfile cp = p.getCamcorderProfile(q);
                if( cp != null && bucket.equals(videoBucket(cp.videoFrameWidth, cp.videoFrameHeight)) ) {
                    g.add(bucket, q);
                    break;
                }
            }
        }
        g.selected = g.labels.indexOf(currentVideoRes());
        return g.size() >= 2 ? g : null;
    }

    String currentFps() {
        String v = main.getApplicationInterface().getVideoFPSPref();
        return "default".equals(v) ? "30" : v;
    }

    /** Kare hızı: 30 her zaman, 60 sadece telefon destekliyorsa (ağır çekim hızları değil). */
    Group fps() {
        Preview p = preview();
        if( !p.usingCamera2API() )
            return null;
        Group g = new Group(Kind.FPS);
        g.add("30", "default");
        // bazı telefonlar 60 kareyi sadece "yüksek hızlı" oturumda verir; Open Camera ikisini de kaydedebilir
        if( p.getVideoQualityHander().videoSupportsFrameRate(60) || p.fpsIsHighSpeed("60") )
            g.add("60", "60");
        g.selected = g.labels.indexOf(currentFps());
        return g.size() >= 2 ? g : null;
    }

    void applyFps(String value) {
        prefs().edit().putString(PreferenceKeys.getVideoFPSPreferenceKey(preview().getCameraId(),
                main.getApplicationInterface().getCameraIdSPhysicalPref()), value).apply();
        main.updateForSettings(true, "");
    }

    /** Eski bir sürümün 4:3 2608x1960'ı "1080p" sanıp seçmesini bir kez düzeltir. */
    void fixVideoResOnce() {
        SharedPreferences sp = prefs();
        if( sp.getBoolean("kamera_video_fix1", false) )
            return;
        sp.edit().putBoolean("kamera_video_fix1", true).apply();
        VideoProfile vp = preview().getVideoProfile();
        if( vp == null || videoBucket(vp.videoFrameWidth, vp.videoFrameHeight) != null )
            return;
        Group g = videoRes();
        if( g == null )
            return;
        int i = g.labels.indexOf("1080p");
        if( i >= 0 )
            applyVideoRes(g.values.get(i));
    }

    void applyVideoRes(String quality) {
        MyApplicationInterface ai = main.getApplicationInterface();
        prefs().edit().putString(PreferenceKeys.getVideoQualityPreferenceKey(preview().getCameraId(),
                ai.getCameraIdSPhysicalPref(), ai.fpsIsHighSpeed()), quality).apply();
        main.updateForSettings(true, "");
    }

    // ---- Pro: pozlama, ISO, hız, beyaz dengesi, odak ----

    boolean isoAuto() {
        return CameraController.ISO_DEFAULT.equals(main.getApplicationInterface().getISOPref());
    }

    Group ev() {
        Preview p = preview();
        if( !p.supportsExposures() )
            return null;
        float step = p.getExposureStep();
        int min = p.getMinimumExposure();
        int max = p.getMaximumExposure();
        if( step <= 0 || max <= min )
            return null;
        Group g = new Group(Kind.EV);
        // 1/3 EV adımları, ±2 EV
        int kMin = Math.max(-6, (int)Math.ceil(min * step * 3 - 1e-4));
        int kMax = Math.min(6, (int)Math.floor(max * step * 3 + 1e-4));
        int last = Integer.MIN_VALUE;
        for(int k = kMin; k <= kMax; k++) {
            int idx = Math.max(min, Math.min(max, Math.round(k / 3f / step)));
            if( idx == last )
                continue;
            last = idx;
            g.add(formatEv(idx * step), String.valueOf(idx));
        }
        g.resetIndex = Math.max(0, g.values.indexOf("0"));
        int cur = p.getCurrentExposure();
        int best = Integer.MAX_VALUE;
        for(int i = 0; i < g.size(); i++) {
            int d = Math.abs(Integer.parseInt(g.values.get(i)) - cur);
            if( d < best ) {
                best = d;
                g.selected = i;
            }
        }
        return g;
    }

    String evLabel() {
        Preview p = preview();
        if( !p.supportsExposures() )
            return "";
        return formatEv(p.getCurrentExposure() * p.getExposureStep());
    }

    static String formatEv(float ev) {
        float r = Math.round(ev * 10f) / 10f;
        if( Math.abs(r) < 0.05f )
            return "0";
        String s = Math.abs(r - Math.round(r)) < 0.05f ? String.valueOf(Math.abs(Math.round(r)))
                : String.format(Locale.US, "%.1f", Math.abs(r)).replace('.', ',');
        return (r > 0 ? "+" : "−") + s;
    }

    void applyEv(String value) {
        CameraController cc = preview().getCameraController();
        int v = Integer.parseInt(value);
        if( cc != null && cc.setExposureCompensation(v) )
            main.getApplicationInterface().setExposureCompensationPref(v);
    }

    /** Dokun-odakla güneşi için: EV'yi doğrudan (adım cinsinden) ayarla. */
    void setEvSteps(int idx) {
        Preview p = preview();
        idx = Math.max(p.getMinimumExposure(), Math.min(p.getMaximumExposure(), idx));
        applyEv(String.valueOf(idx));
    }

    // ---- menü: HDR yanında ızgara ve deklanşör sesi ----

    boolean gridOn() {
        return !"preference_grid_none".equals(prefs().getString(PreferenceKeys.ShowGridPreferenceKey, "preference_grid_none"));
    }

    void toggleGrid() {
        prefs().edit().putString(PreferenceKeys.ShowGridPreferenceKey, gridOn() ? "preference_grid_none" : "preference_grid_3x3").apply();
        main.getApplicationInterface().getDrawPreview().updateSettings();
    }

    boolean soundOn() {
        return main.getApplicationInterface().getShutterSoundPref();
    }

    void toggleSound() {
        prefs().edit().putBoolean(PreferenceKeys.ShutterSoundPreferenceKey, !soundOn()).apply();
    }

    boolean supportsManualExposure() {
        Preview p = preview();
        return p.usingCamera2API() && p.supportsISORange();
    }

    Group iso() {
        Preview p = preview();
        if( !supportsManualExposure() )
            return null;
        Group g = new Group(Kind.ISO);
        g.add("Oto", AUTO);
        for(int iso : new int[]{50, 64, 80, 100, 125, 160, 200, 250, 320, 400, 500, 640, 800, 1000, 1250,
                1600, 2000, 2500, 3200, 4000, 5000, 6400, 8000, 10000, 12800}) {
            if( iso >= p.getMinimumISO() && iso <= p.getMaximumISO() )
                g.add(String.valueOf(iso), String.valueOf(iso));
        }
        if( isoAuto() ) {
            g.selected = 0;
        }
        else {
            int cur = p.parseManualISOValue(main.getApplicationInterface().getISOPref());
            int best = Integer.MAX_VALUE;
            for(int i = 1; i < g.size(); i++) {
                int d = Math.abs(Integer.parseInt(g.values.get(i)) - cur);
                if( d < best ) {
                    best = d;
                    g.selected = i;
                }
            }
        }
        return g.size() >= 2 ? g : null;
    }

    String isoLabel() {
        if( isoAuto() )
            return "Oto";
        int iso = preview().parseManualISOValue(main.getApplicationInterface().getISOPref());
        return iso > 0 ? String.valueOf(iso) : "Oto";
    }

    private static final String[] SHUTTER_LABELS = {
            "1/8000", "1/6400", "1/5000", "1/4000", "1/3200", "1/2500", "1/2000", "1/1600", "1/1250", "1/1000",
            "1/800", "1/640", "1/500", "1/400", "1/320", "1/250", "1/200", "1/160", "1/125", "1/100",
            "1/80", "1/60", "1/50", "1/40", "1/30", "1/25", "1/20", "1/15", "1/13", "1/10",
            "1/8", "1/6", "1/5", "1/4", "0,3\"", "0,4\"", "0,5\"", "0,6\"", "0,8\"", "1\"",
            "1,3\"", "1,6\"", "2\"", "2,5\"", "3,2\"", "4\"", "5\"", "6\"", "8\""};

    private static long shutterNs(String label) {
        if( label.startsWith("1/") )
            return Math.round(1e9 / Double.parseDouble(label.substring(2)));
        return Math.round(Double.parseDouble(label.replace("\"", "").replace(',', '.')) * 1e9);
    }

    Group shutter() {
        Preview p = preview();
        if( !supportsManualExposure() || !p.supportsExposureTime() )
            return null;
        Group g = new Group(Kind.SHUTTER);
        g.add("Oto", AUTO);
        for(String l : SHUTTER_LABELS) {
            long t = shutterNs(l);
            if( t >= p.getMinimumExposureTime() && t <= p.getMaximumExposureTime() )
                g.add(l, String.valueOf(t));
        }
        if( isoAuto() ) {
            g.selected = 0;
        }
        else {
            long cur = main.getApplicationInterface().getExposureTimePref();
            double best = Double.MAX_VALUE;
            for(int i = 1; i < g.size(); i++) {
                double d = Math.abs(Math.log(Long.parseLong(g.values.get(i))) - Math.log(Math.max(1, cur)));
                if( d < best ) {
                    best = d;
                    g.selected = i;
                }
            }
        }
        return g.size() >= 2 ? g : null;
    }

    String shutterLabel() {
        if( isoAuto() )
            return "Oto";
        return formatShutter(main.getApplicationInterface().getExposureTimePref());
    }

    static String formatShutter(long ns) {
        for(String l : SHUTTER_LABELS) {
            long t = shutterNs(l);
            if( Math.abs(t - ns) <= t / 50 )
                return l;
        }
        if( ns >= 1_000_000_000L ) {
            return trim(ns / 1e9) + "\"";
        }
        long denom = Math.round(1e9 / ns);
        return "1/" + denom;
    }

    void applyIso(String value) {
        if( AUTO.equals(value) ) {
            setAutoExposure();
            return;
        }
        int iso = Integer.parseInt(value);
        CameraController cc = preview().getCameraController();
        SharedPreferences.Editor e = prefs().edit();
        e.putString(PreferenceKeys.ISOPreferenceKey, value);
        if( isoAuto() ) {
            // otomatikten elle: o anki enstantaneyi koru
            long t = cc != null && cc.captureResultHasExposureTime() ? cc.captureResultExposureTime() : 1_000_000_000L / 60;
            e.putLong(PreferenceKeys.ExposureTimePreferenceKey, clampTime(t));
            e.apply();
            main.updateForSettings(true, "");
        }
        else {
            e.apply();
            if( cc != null )
                cc.setISO(iso);
        }
    }

    void applyShutter(String value) {
        if( AUTO.equals(value) ) {
            setAutoExposure();
            return;
        }
        long t = clampTime(Long.parseLong(value));
        CameraController cc = preview().getCameraController();
        SharedPreferences.Editor e = prefs().edit();
        e.putLong(PreferenceKeys.ExposureTimePreferenceKey, t);
        if( isoAuto() ) {
            // otomatikten elle: o anki ISO'yu koru
            Preview p = preview();
            int iso = cc != null && cc.captureResultHasIso() ? cc.captureResultIso() : 400;
            iso = Math.max(p.getMinimumISO(), Math.min(p.getMaximumISO(), iso));
            e.putString(PreferenceKeys.ISOPreferenceKey, String.valueOf(iso));
            e.apply();
            main.updateForSettings(true, "");
        }
        else {
            e.apply();
            if( cc != null )
                cc.setExposureTime(t);
        }
    }

    private long clampTime(long t) {
        Preview p = preview();
        return Math.max(p.getMinimumExposureTime(), Math.min(p.getMaximumExposureTime(), t));
    }

    private void setAutoExposure() {
        if( isoAuto() )
            return;
        prefs().edit()
                .putString(PreferenceKeys.ISOPreferenceKey, CameraController.ISO_DEFAULT)
                .putLong(PreferenceKeys.ExposureTimePreferenceKey, CameraController.EXPOSURE_TIME_DEFAULT)
                .apply();
        main.updateForSettings(true, "");
    }

    Group whiteBalance() {
        Preview p = preview();
        if( main.getApplicationInterface().isCameraExtensionPref() )
            return null;
        List<String> supported = p.getSupportedWhiteBalances();
        if( supported == null )
            return null;
        Group g = new Group(Kind.WB);
        if( p.supportsWhiteBalanceTemperature() && supported.contains("manual") && supported.contains(CameraController.WHITE_BALANCE_DEFAULT) ) {
            // Xiaomi gibi: Oto + Kelvin cetveli
            g.add("Oto", CameraController.WHITE_BALANCE_DEFAULT);
            int lo = Math.max(2000, p.getMinimumWhiteBalanceTemperature());
            int hi = Math.min(8000, p.getMaximumWhiteBalanceTemperature());
            lo = (lo + 99) / 100 * 100;
            for(int k = lo; k <= hi; k += 100)
                g.add(k + "K", WB_K + k);
            String pref = main.getApplicationInterface().getWhiteBalancePref();
            g.selected = 0;
            if( "manual".equals(pref) ) {
                int cur = main.getApplicationInterface().getWhiteBalanceTemperaturePref();
                int best = Integer.MAX_VALUE;
                for(int i = 1; i < g.size(); i++) {
                    int d = Math.abs(Integer.parseInt(g.values.get(i).substring(WB_K.length())) - cur);
                    if( d < best ) {
                        best = d;
                        g.selected = i;
                    }
                }
            }
            return g.size() >= 2 ? g : null;
        }
        for(String v : new String[]{CameraController.WHITE_BALANCE_DEFAULT, "daylight", "cloudy-daylight", "shade", "incandescent", "fluorescent"}) {
            if( supported.contains(v) )
                g.add(wbLabel(v), v);
        }
        g.selected = g.values.indexOf(main.getApplicationInterface().getWhiteBalancePref());
        return g.size() >= 2 ? g : null;
    }

    private static final String WB_K = "k:";

    String wbLabel() {
        String pref = main.getApplicationInterface().getWhiteBalancePref();
        if( "manual".equals(pref) )
            return main.getApplicationInterface().getWhiteBalanceTemperaturePref() + "K";
        return wbLabel(pref);
    }

    static String wbLabel(String v) {
        if( v == null )
            return "";
        switch( v ) {
            case CameraController.WHITE_BALANCE_DEFAULT: return "Oto";
            case "daylight": return "Güneşli";
            case "cloudy-daylight": return "Bulutlu";
            case "shade": return "Gölge";
            case "incandescent": return "Ampul";
            case "fluorescent": return "Floresan";
            case "twilight": return "Akşam";
            case "warm-fluorescent": return "Sıcak";
            case "manual": return "Elle";
            default: return v;
        }
    }

    void applyWhiteBalance(String v) {
        CameraController cc = preview().getCameraController();
        if( v.startsWith(WB_K) ) {
            int k = Integer.parseInt(v.substring(WB_K.length()));
            MyApplicationInterface ai = main.getApplicationInterface();
            ai.setWhiteBalanceTemperaturePref(k);
            boolean wasManual = "manual".equals(ai.getWhiteBalancePref());
            ai.setWhiteBalancePref("manual");
            if( cc != null ) {
                cc.setWhiteBalanceTemperature(k);
                if( !wasManual )
                    cc.setWhiteBalance("manual");
            }
            return;
        }
        main.getApplicationInterface().setWhiteBalancePref(v);
        if( cc != null )
            cc.setWhiteBalance(v);
    }

    private static final String FOCUS_AUTO = "focus_mode_continuous_picture";
    private static final String FOCUS_MANUAL = "focus_mode_manual2";
    private static final String FOCUS_D = "d:";
    private static final float[] FOCUS_METRES = {10f, 5f, 3f, 2f, 1.5f, 1.2f, 1f, 0.8f, 0.7f, 0.6f, 0.5f,
            0.45f, 0.4f, 0.35f, 0.3f, 0.25f, 0.2f, 0.17f, 0.15f, 0.12f, 0.1f, 0.08f, 0.07f, 0.06f, 0.05f};

    private static String metresLabel(float m) {
        if( m >= 1f ) {
            String s = Math.abs(m - Math.round(m)) < 0.01f ? String.valueOf(Math.round(m)) : String.format(Locale.US, "%.1f", m).replace('.', ',');
            return s + " m";
        }
        if( m >= 10f )
            return Math.round(m) + " m";
        return Math.round(m * 100) + " cm";
    }

    Group focus() {
        Preview p = preview();
        List<String> supported = p.getSupportedFocusValues();
        if( supported == null )
            return null;
        Group g = new Group(Kind.FOCUS);
        float minFd = p.getMinimumFocusDistance();
        String autoValue = supported.contains(FOCUS_AUTO) ? FOCUS_AUTO : supported.contains("focus_mode_auto") ? "focus_mode_auto" : null;
        if( autoValue != null && supported.contains(FOCUS_MANUAL) && minFd > 0f ) {
            // Xiaomi gibi: Oto, sonra uzaktan (∞) yakına mesafe cetveli
            g.add("Oto", autoValue);
            g.add("\u221e", FOCUS_D + "0");
            for(float m : FOCUS_METRES) {
                float d = 1f / m;
                if( d <= minFd + 1e-3f )
                    g.add(metresLabel(m), FOCUS_D + d);
            }
            g.selected = 0;
            if( FOCUS_MANUAL.equals(p.getCurrentFocusValue()) ) {
                float cur = main.getApplicationInterface().getFocusDistancePref(false);
                float best = Float.MAX_VALUE;
                for(int i = 1; i < g.size(); i++) {
                    float d = Math.abs(Float.parseFloat(g.values.get(i).substring(FOCUS_D.length())) - cur);
                    if( d < best ) {
                        best = d;
                        g.selected = i;
                    }
                }
            }
            return g;
        }
        if( supported.contains(FOCUS_AUTO) )
            g.add("Oto", FOCUS_AUTO);
        else if( supported.contains("focus_mode_auto") )
            g.add("Oto", "focus_mode_auto");
        if( supported.contains("focus_mode_macro") )
            g.add("Yakın", "focus_mode_macro");
        if( supported.contains("focus_mode_infinity") )
            g.add("Uzak", "focus_mode_infinity");
        g.selected = g.values.indexOf(p.getCurrentFocusValue());
        return g.size() >= 2 ? g : null;
    }

    String focusLabel() {
        String v = preview().getCurrentFocusValue();
        if( v == null )
            return "";
        switch( v ) {
            case "focus_mode_macro": return "Yakın";
            case "focus_mode_infinity": return "Uzak";
            case "focus_mode_manual2": {
                float d = main.getApplicationInterface().getFocusDistancePref(false);
                return d <= 0f ? "\u221e" : metresLabel(1f / d);
            }
            case "focus_mode_locked": return "Kilitli";
            default: return "Oto";
        }
    }

    void applyFocus(String v) {
        Preview p = preview();
        if( v.startsWith(FOCUS_D) ) {
            float d = Float.parseFloat(v.substring(FOCUS_D.length()));
            if( !FOCUS_MANUAL.equals(p.getCurrentFocusValue()) ) {
                main.getApplicationInterface().setFocusDistancePref(d, false);
                p.updateFocus(FOCUS_MANUAL, true, false);
            }
            p.setFocusDistance(d, false, false);
            return;
        }
        p.updateFocus(v, true, true);
    }

    /** Pro moddan çıkınca her şeyi otomatiğe döndür (kamerayı çağıran yeniden kurar). */
    void resetManual() {
        Preview p = preview();
        MyApplicationInterface ai = main.getApplicationInterface();
        SharedPreferences.Editor e = prefs().edit();
        e.putString(PreferenceKeys.ISOPreferenceKey, CameraController.ISO_DEFAULT);
        e.putLong(PreferenceKeys.ExposureTimePreferenceKey, CameraController.EXPOSURE_TIME_DEFAULT);
        e.putString(PreferenceKeys.WhiteBalancePreferenceKey, CameraController.WHITE_BALANCE_DEFAULT);
        e.apply();
        ai.setExposureCompensationPref(0);
        String f = p.getCurrentFocusValue();
        List<String> supported = p.getSupportedFocusValues();
        if( f != null && !f.equals(FOCUS_AUTO) && supported != null && supported.contains(FOCUS_AUTO) )
            p.updateFocus(FOCUS_AUTO, true, false);
    }

    // ---- genel ----

    Group group(Kind kind) {
        switch( kind ) {
            case FLASH: return flash();
            case TIMER: return timer();
            case RATIO: return ratio();
            case MEGAPIXEL: return megapixel();
            case VIDEO_RES: return videoRes();
            case FPS: return fps();
            case EV: return ev();
            case ISO: return iso();
            case SHUTTER: return shutter();
            case WB: return whiteBalance();
            case FOCUS: return focus();
        }
        return null;
    }

    void apply(Kind kind, String value) {
        switch( kind ) {
            case FLASH: preview().updateFlash(value); break;
            case TIMER: prefs().edit().putString(PreferenceKeys.TimerPreferenceKey, value).apply(); break;
            case RATIO: applyRatio(value); break;
            case MEGAPIXEL: applyMegapixel(value); break;
            case VIDEO_RES: applyVideoRes(value); break;
            case FPS: applyFps(value); break;
            case EV: applyEv(value); break;
            case ISO: applyIso(value); break;
            case SHUTTER: applyShutter(value); break;
            case WB: applyWhiteBalance(value); break;
            case FOCUS: applyFocus(value); break;
        }
    }

    /** Pro: ayar otomatikteyken kameranın o an kullandığı değer (yoksa null). */
    String liveLabel(Kind kind) {
        Preview p = preview();
        CameraController cc = p.getCameraController();
        if( cc == null )
            return null;
        switch( kind ) {
            case ISO:
                return isoAuto() && cc.captureResultHasIso() ? String.valueOf(cc.captureResultIso()) : null;
            case SHUTTER:
                return isoAuto() && cc.captureResultHasExposureTime() ? formatShutter(cc.captureResultExposureTime()) : null;
            case WB:
                if( CameraController.WHITE_BALANCE_DEFAULT.equals(main.getApplicationInterface().getWhiteBalancePref())
                        && cc.captureResultHasWhiteBalanceTemperature() )
                    return (Math.round(cc.captureResultWhiteBalanceTemperature() / 100f) * 100) + "K";
                return null;
            case FOCUS: {
                String f = p.getCurrentFocusValue();
                if( f == null || FOCUS_MANUAL.equals(f) || !cc.captureResultHasFocusDistance() )
                    return null;
                float d = cc.captureResultFocusDistance();
                return d <= 0.01f ? "\u221e" : metresLabel(1f / d);
            }
            default:
                return null;
        }
    }

    /** Hızlı ayar / Pro satırında görünen kısa değer. */
    String valueLabel(Kind kind) {
        switch( kind ) {
            case FLASH: return flashLabel(preview().getCurrentFlashValue());
            case TIMER: return secondsLabel(timerValue());
            case RATIO: return currentRatio();
            case VIDEO_RES: return currentVideoRes() + " \u00b7 " + currentFps();
            case EV: return isoAuto() ? evLabel() : "—";
            case ISO: return isoLabel();
            case SHUTTER: return shutterLabel();
            case WB: return wbLabel();
            case FOCUS: return focusLabel();
            default: return "";
        }
    }
}
