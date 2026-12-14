package net.sourceforge.opencamera.kamera;

import android.content.SharedPreferences;
import android.hardware.camera2.CameraExtensionCharacteristics;
import android.os.Build;
import android.preference.PreferenceManager;

import net.sourceforge.opencamera.MainActivity;
import net.sourceforge.opencamera.MyApplicationInterface;
import net.sourceforge.opencamera.PreferenceKeys;
import net.sourceforge.opencamera.cameracontroller.CameraController;
import net.sourceforge.opencamera.preview.Preview;

import java.util.ArrayList;
import java.util.List;

/** Alttaki mod şeridi: hangi modların bu telefonda (ve bu kamerada) olduğu, şu anki mod ve geçiş.
 *  Her mod, telefonun gerçekten desteklediği yola bağlanır: ör. Gece, üreticinin gece modu varsa
 *  onu, yoksa Open Camera'nın çok kareli gürültü azaltmasını kullanır; ikisi de yoksa görünmez.
 */
final class Modes {
    enum Mode {
        NIGHT("GECE"), PORTRAIT("PORTRE"), PHOTO("FOTOĞRAF"), VIDEO("VİDEO"), PRO("PRO"), PANORAMA("PANORAMA");

        final String label;

        Mode(String label) {
            this.label = label;
        }
    }

    private static final String PREF_PRO = "kamera_pro";
    private static final String PREF_HDR = "kamera_hdr";
    private static final String PREF_NIGHT = "kamera_night";
    static final String PREF_SMART = "kamera_smart";     // Fotoğraf: çok kareli birleştirme (varsayılan açık)
    private static final String NR_NORMAL = "preference_nr_mode_normal";
    private static final String NR_LOW_LIGHT = "preference_nr_mode_low_light";

    private final MainActivity main;
    private final Options options;

    private final List<Mode> available = new ArrayList<>();
    private Object availableKey;

    Modes(MainActivity main, Options options) {
        this.main = main;
        this.options = options;
    }

    private SharedPreferences prefs() {
        return PreferenceManager.getDefaultSharedPreferences(main);
    }

    private boolean extension(int ext) {
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && main.supportsCameraExtension(ext);
    }

    /** Kamera her açıldığında (ya da değiştiğinde) yeniden hesaplanır. Kamera açık değilse eski liste korunur. */
    List<Mode> available() {
        Preview p = main.getPreview();
        CameraController cc = p == null ? null : p.getCameraController();
        if( cc == null )
            return available;
        if( cc == availableKey && !available.isEmpty() )
            return available;
        availableKey = cc;
        available.clear();
        if( nightPhotoMode() != null )
            available.add(Mode.NIGHT);
        if( extension(CameraExtensionCharacteristics.EXTENSION_BOKEH) )
            available.add(Mode.PORTRAIT);
        available.add(Mode.PHOTO);
        available.add(Mode.VIDEO);
        if( options.supportsManualExposure() )
            available.add(Mode.PRO);
        if( main.supportsPanorama() )
            available.add(Mode.PANORAMA);
        return available;
    }

    private String nightPhotoMode() {
        if( extension(CameraExtensionCharacteristics.EXTENSION_NIGHT) )
            return "preference_photo_mode_x_night";
        if( main.supportsNoiseReduction() )
            return "preference_photo_mode_noise_reduction";
        return null;
    }

    boolean isPro() {
        return prefs().getBoolean(PREF_PRO, false);
    }

    Mode current() {
        Preview p = main.getPreview();
        if( p.isVideo() )
            return Mode.VIDEO;
        switch( main.getApplicationInterface().getPhotoMode() ) {
            case NoiseReduction:
                // Fotoğraf da çok kareli çekimi kullanır; geceyi ayıran bizim kaydımız
                if( prefs().getBoolean(PREF_NIGHT, false) )
                    return Mode.NIGHT;
                return isPro() ? Mode.PRO : Mode.PHOTO;
            case X_Night:
                return Mode.NIGHT;
            case X_Bokeh:
                return Mode.PORTRAIT;
            case Panorama:
                return Mode.PANORAMA;
            default:
                return isPro() ? Mode.PRO : Mode.PHOTO;
        }
    }

    // ---- HDR: Fotoğraf modunda açılıp kapanan düğme ----

    boolean hdrAvailable() {
        return extension(CameraExtensionCharacteristics.EXTENSION_HDR) || main.supportsHDR();
    }

    boolean hdrOn() {
        MyApplicationInterface.PhotoMode pm = main.getApplicationInterface().getPhotoMode();
        return pm == MyApplicationInterface.PhotoMode.HDR || pm == MyApplicationInterface.PhotoMode.X_HDR;
    }

    void setHdr(boolean on) {
        if( busy() || current() != Mode.PHOTO )
            return;
        prefs().edit().putBoolean(PREF_HDR, on).apply();
        applyPhotoMode(photoModePref(Mode.PHOTO));
    }

    private String photoModePref(Mode m) {
        switch( m ) {
            case NIGHT:
                return nightPhotoMode();
            case PORTRAIT:
                return "preference_photo_mode_x_bokeh";
            case PANORAMA:
                return "preference_photo_mode_panorama";
            case PHOTO:
                if( prefs().getBoolean(PREF_HDR, false) && hdrAvailable() )
                    return extension(CameraExtensionCharacteristics.EXTENSION_HDR) ? "preference_photo_mode_x_hdr" : "preference_photo_mode_hdr";
                if( smartOn() && main.supportsNoiseReduction() )
                    return "preference_photo_mode_noise_reduction";
                return "preference_photo_mode_std";
            default:
                return "preference_photo_mode_std";
        }
    }

    boolean smartOn() {
        return prefs().getBoolean(PREF_SMART, true);
    }

    /** Fotoğraf modunda akıllı (çok kareli) çekim kullanılabiliyor mu (HDR kapalı, telefon destekliyor). */
    boolean smartAvailable() {
        return current() == Mode.PHOTO && !prefs().getBoolean(PREF_HDR, false) && main.supportsNoiseReduction();
    }

    /** Üst çubuktaki düğme: akıllı çekimi aç/kapat ve hemen uygula. */
    boolean setSmart(boolean on) {
        if( busy() || current() != Mode.PHOTO )
            return false;
        prefs().edit().putBoolean(PREF_SMART, on).apply();
        syncPhotoMode();
        return true;
    }

    /** Açılışta (kamera açılmadan önce) çağrılır: gece modu için uzun pozlamalı birleştirme. */
    void syncNrMode() {
        main.getApplicationInterface().setNRMode(prefs().getBoolean(PREF_NIGHT, false) ? NR_LOW_LIGHT : NR_NORMAL);
    }

    /** Fotoğraf modunda kayıtlı mod, akıllı çekim/HDR ayarına uymuyorsa düzelt (ör. ayarlardan değişti). */
    void syncPhotoMode() {
        if( busy() || current() != Mode.PHOTO )
            return;
        String want = photoModePref(Mode.PHOTO);
        String old = prefs().getString(PreferenceKeys.PhotoModePreferenceKey, "preference_photo_mode_std");
        if( !want.equals(old) )
            applyPhotoMode(want);
    }

    private boolean busy() {
        Preview p = main.getPreview();
        return p == null || p.isVideoRecording() || p.isTakingPhotoOrOnTimer();
    }

    void switchTo(Mode target) {
        if( busy() )
            return;
        Mode cur = current();
        if( cur == target )
            return;
        boolean leavingPro = cur == Mode.PRO;
        if( leavingPro )
            options.resetManual();
        prefs().edit().putBoolean(PREF_PRO, target == Mode.PRO).putBoolean(PREF_NIGHT, target == Mode.NIGHT).apply();
        MyApplicationInterface ai = main.getApplicationInterface();
        String nr = target == Mode.NIGHT ? NR_LOW_LIGHT : NR_NORMAL;
        boolean nrChanged = !nr.equals(ai.getNRMode());
        ai.setNRMode(nr);

        Preview p = main.getPreview();
        if( target == Mode.VIDEO ) {
            if( !p.isVideo() )
                main.clickedSwitchVideo(null); // kamerayı yeni ayarlarla yeniden açar
            return;
        }
        String pm = photoModePref(target);
        String old = prefs().getString(PreferenceKeys.PhotoModePreferenceKey, "preference_photo_mode_std");
        prefs().edit().putString(PreferenceKeys.PhotoModePreferenceKey, pm).apply();
        main.getApplicationInterface().getDrawPreview().updateSettings();
        if( p.isVideo() ) {
            main.clickedSwitchVideo(null);
        }
        else if( !pm.equals(old) || leavingPro || nrChanged ) {
            main.updateForSettings(true, "", false, true);
        }
    }

    private void applyPhotoMode(String pm) {
        prefs().edit().putString(PreferenceKeys.PhotoModePreferenceKey, pm).apply();
        main.getApplicationInterface().getDrawPreview().updateSettings();
        main.updateForSettings(true, "", false, true);
    }
}
