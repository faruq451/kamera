package net.sourceforge.opencamera.kamera;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.util.AttributeSet;
import android.view.MotionEvent;
import android.view.View;
import android.view.animation.DecelerateInterpolator;

import net.sourceforge.opencamera.R;

/** Deklanşör: dış halka + iç şekil. Fotoğrafta beyaz daire, videoda kırmızı daire,
 *  kayıtta kırmızı yuvarlatılmış kare. Basınca iç şekil %90'a küçülür.
 */
public class ShutterView extends View {
    public enum State { PHOTO, VIDEO, RECORDING }

    private final Paint ring = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();
    private final float density;
    private final int colorInk;
    private final int colorRecord;

    private State state = State.PHOTO;
    private float press = 1f; // iç şeklin ölçeği
    private float morph = 0f; // 0 = daire, 1 = kayıt karesi
    private ValueAnimator morphAnim;

    public ShutterView(Context context) {
        this(context, null);
    }

    public ShutterView(Context context, AttributeSet attrs) {
        super(context, attrs);
        density = getResources().getDisplayMetrics().density;
        colorInk = getResources().getColor(R.color.k_ink, null);
        colorRecord = getResources().getColor(R.color.k_record, null);
        ring.setStyle(Paint.Style.STROKE);
        ring.setStrokeWidth(4 * density);
        ring.setColor(colorInk);
        fill.setStyle(Paint.Style.FILL);
        setClickable(true);
        setFocusable(true);
    }

    public void setState(State s) {
        if( s == state )
            return;
        state = s;
        float target = s == State.RECORDING ? 1f : 0f;
        if( morphAnim != null )
            morphAnim.cancel();
        morphAnim = ValueAnimator.ofFloat(morph, target);
        morphAnim.setDuration(120);
        morphAnim.setInterpolator(new DecelerateInterpolator());
        morphAnim.addUpdateListener(a -> {
            morph = (float)a.getAnimatedValue();
            invalidate();
        });
        morphAnim.start();
    }

    public State getState() {
        return state;
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        switch( event.getActionMasked() ) {
            case MotionEvent.ACTION_DOWN:
                animatePress(0.9f);
                break;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                animatePress(1f);
                break;
        }
        return super.onTouchEvent(event);
    }

    private void animatePress(float to) {
        ValueAnimator a = ValueAnimator.ofFloat(press, to);
        a.setDuration(120);
        a.setInterpolator(new DecelerateInterpolator());
        a.addUpdateListener(an -> {
            press = (float)an.getAnimatedValue();
            invalidate();
        });
        a.start();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        float w = getWidth(), h = getHeight();
        float cx = w / 2f, cy = h / 2f;
        float outer = Math.min(w, h) / 2f;
        canvas.drawCircle(cx, cy, outer - ring.getStrokeWidth() / 2f, ring);

        fill.setColor(state == State.PHOTO ? colorInk : colorRecord);
        // daire yarıçapı 29dp; kayıt karesi 28dp kenar, 8dp köşe
        float circleHalf = 29 * density;
        float squareHalf = 14 * density;
        float half = (circleHalf + (squareHalf - circleHalf) * morph) * press;
        float corner = half + (8 * density - half) * morph;
        rect.set(cx - half, cy - half, cx + half, cy + half);
        canvas.drawRoundRect(rect, corner, corner, fill);
    }
}
