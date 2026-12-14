package net.sourceforge.opencamera.kamera;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.View;
import android.view.animation.PathInterpolator;

import net.sourceforge.opencamera.R;

/** Açma/kapama düğmesi: kapalı surface-3, açık accent; beyaz yuvarlak. Gölge yok. */
public class KSwitch extends View {
    private final Paint track = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint thumb = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();
    private final int colorOff;
    private final int colorOn;
    private final float density;
    private boolean checked;
    private float pos; // 0 = kapalı, 1 = açık
    private ValueAnimator anim;

    public KSwitch(Context context) {
        super(context);
        density = context.getResources().getDisplayMetrics().density;
        colorOff = context.getResources().getColor(R.color.k_surface_3, null);
        colorOn = context.getResources().getColor(R.color.k_accent, null);
        thumb.setColor(context.getResources().getColor(R.color.k_ink, null));
    }

    public boolean isChecked() {
        return checked;
    }

    public void setChecked(boolean checked, boolean animate) {
        this.checked = checked;
        if( anim != null )
            anim.cancel();
        float target = checked ? 1f : 0f;
        if( !animate ) {
            pos = target;
            invalidate();
            return;
        }
        anim = ValueAnimator.ofFloat(pos, target);
        anim.setDuration(120);
        anim.setInterpolator(new PathInterpolator(0.2f, 0f, 0f, 1f));
        anim.addUpdateListener(a -> {
            pos = (float)a.getAnimatedValue();
            invalidate();
        });
        anim.start();
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        setMeasuredDimension((int)(48 * density + 0.5f), (int)(28 * density + 0.5f));
    }

    @Override
    protected void onDraw(Canvas canvas) {
        float w = getWidth(), h = getHeight();
        rect.set(0, 0, w, h);
        track.setColor(blend(colorOff, colorOn, pos));
        canvas.drawRoundRect(rect, h / 2f, h / 2f, track);
        float pad = 3 * density;
        float r = h / 2f - pad;
        float cx = pad + r + (w - 2 * (pad + r)) * pos;
        canvas.drawCircle(cx, h / 2f, r, thumb);
    }

    private static int blend(int a, int b, float t) {
        int ar = (a >> 16) & 0xff, ag = (a >> 8) & 0xff, ab = a & 0xff;
        int br = (b >> 16) & 0xff, bg = (b >> 8) & 0xff, bb = b & 0xff;
        int r = (int)(ar + (br - ar) * t), g = (int)(ag + (bg - ag) * t), bl = (int)(ab + (bb - ab) * t);
        return 0xff000000 | (r << 16) | (g << 8) | bl;
    }
}
