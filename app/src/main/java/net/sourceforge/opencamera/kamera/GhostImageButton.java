package net.sourceforge.opencamera.kamera;

import android.content.Context;
import android.util.AttributeSet;
import android.view.View;
import android.widget.ImageButton;

/** Open Camera'nın, yerini Kamera arayüzündeki bir kontrolün aldığı düğmeleri.
 *  Open Camera kodu bunlara dokunmaya devam edebilir (görünür yap, ikon değiştir),
 *  ama düğme her zaman gizli kalır.
 */
public class GhostImageButton extends ImageButton {
    public GhostImageButton(Context context) {
        super(context);
        super.setVisibility(View.GONE);
    }

    public GhostImageButton(Context context, AttributeSet attrs) {
        super(context, attrs);
        super.setVisibility(View.GONE);
    }

    public GhostImageButton(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        super.setVisibility(View.GONE);
    }

    @Override
    public void setVisibility(int visibility) {
        super.setVisibility(View.GONE);
    }
}
