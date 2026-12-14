package net.sourceforge.opencamera.kamera;

import android.content.Context;
import android.graphics.Rect;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraManager;
import android.hardware.camera2.CameraMetadata;
import android.util.Size;
import android.util.SizeF;

import net.sourceforge.opencamera.MyDebug;

/** Arka kameralar arasında ana kamerayı ve geniş açıyı bulur (zoom düğmelerindeki ".5"/".6" için).
 *  Open Camera kameraları getCameraIdList() sırasıyla numaralar; burada da aynı numaralar kullanılır.
 *  Derinlik ve makro gibi yardımcı kameralar (düşük çözünürlüklü ya da normal çekim yapamayan) elenir.
 */
final class Lenses {
    private static final String TAG = "Lenses";

    /** Ana arka kamera (Open Camera'nın "arka" dediği ilk kamera); yoksa -1. */
    final int main;
    /** Geniş açı kamerası; yoksa -1. */
    final int ultraWide;
    /** Geniş açının ana kameraya göre zoom karşılığı (ör. 0.6). */
    final float ultraWideFactor;

    private Lenses(int main, int ultraWide, float ultraWideFactor) {
        this.main = main;
        this.ultraWide = ultraWide;
        this.ultraWideFactor = ultraWideFactor;
    }

    boolean hasUltraWide() {
        return main >= 0 && ultraWide >= 0;
    }

    static Lenses detect(Context context) {
        int mainId = -1;
        double mainHalfTan = 0;
        int uwId = -1;
        double uwHalfTan = 0;
        try {
            CameraManager manager = (CameraManager)context.getSystemService(Context.CAMERA_SERVICE);
            String[] ids = manager.getCameraIdList();
            for(int i = 0; i < ids.length; i++) {
                CameraCharacteristics c = manager.getCameraCharacteristics(ids[i]);
                Integer facing = c.get(CameraCharacteristics.LENS_FACING);
                if( facing == null || facing != CameraMetadata.LENS_FACING_BACK )
                    continue;
                if( mainId < 0 ) {
                    // Open Camera'nın arka kamera olarak açtığı ilk kamera: ana kamera
                    mainId = i;
                    mainHalfTan = halfTan(c);
                    continue;
                }
                if( !isRegularCamera(c) )
                    continue;
                double t = halfTan(c);
                if( t > uwHalfTan ) {
                    uwHalfTan = t;
                    uwId = i;
                }
            }
        }
        catch(Throwable e) {
            // bazı telefonların kamera sürücüleri her türlü istisnayı fırlatabiliyor
            MyDebug.logStackTrace(TAG, "lens detection failed", e);
            return new Lenses(-1, -1, 1f);
        }
        // en az %30 daha geniş görüş açısı yoksa geniş açı sayma
        if( mainId < 0 || uwId < 0 || mainHalfTan <= 0 || uwHalfTan < mainHalfTan * 1.3 )
            return new Lenses(mainId, -1, 1f);
        float factor = (float)(mainHalfTan / uwHalfTan);
        return new Lenses(mainId, uwId, factor);
    }

    /** Normal fotoğraf çekebilen ve en az 5 MP olan kamera (derinlik/makro yardımcıları elenir). */
    private static boolean isRegularCamera(CameraCharacteristics c) {
        int[] caps = c.get(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES);
        boolean backwardCompatible = false;
        if( caps != null ) {
            for(int cap : caps) {
                if( cap == CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_BACKWARD_COMPATIBLE )
                    backwardCompatible = true;
            }
        }
        if( !backwardCompatible )
            return false;
        Size pixels = c.get(CameraCharacteristics.SENSOR_INFO_PIXEL_ARRAY_SIZE);
        return pixels != null && (long)pixels.getWidth() * pixels.getHeight() >= 5_000_000L;
    }

    /** Yatay görüş açısının yarısının tanjantı (zoom oranı bunların oranıdır). */
    private static double halfTan(CameraCharacteristics c) {
        Rect active = c.get(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE);
        SizeF physical = c.get(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE);
        Size pixels = c.get(CameraCharacteristics.SENSOR_INFO_PIXEL_ARRAY_SIZE);
        float[] focal = c.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS);
        if( active == null || physical == null || pixels == null || focal == null || focal.length == 0 || focal[0] <= 0 )
            return 0;
        double width = physical.getWidth() * (active.width() / (double)pixels.getWidth());
        return width / (2.0 * focal[0]);
    }
}
