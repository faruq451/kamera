package net.sourceforge.opencamera.kamera;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.util.AttributeSet;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.VelocityTracker;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.animation.PathInterpolator;

import net.sourceforge.opencamera.R;

import java.util.ArrayList;
import java.util.List;

/** Pro ayarları için yatay cetvel: solda değer, ortada sabit çizgi, altında kayan çentikler,
 *  sağda sıfırlama. Değerler ayrık; parmak bırakılınca en yakın çentiğe oturur.
 */
public class RulerView extends View {
    public interface Listener {
        /** @param finished parmak kalktı ve değer oturdu */
        void onValue(int index, boolean finished);
        void onReset();
    }

    private final float dp;
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint tick = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint icon = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();
    private final Path arrow = new Path();
    private final int cBg, cInk, cInk3, cAccent;

    private final List<String> labels = new ArrayList<>();
    private int resetIndex = 0;
    private float pos = 0f;          // çentik cinsinden konum (ortadaki)
    private int index = 0;           // en son bildirilen çentik
    private Listener listener;

    private float downX, lastX, downPos;
    private boolean dragging, downOnReset;
    private VelocityTracker velocity;
    private ValueAnimator anim;
    private final int touchSlop;

    public RulerView(Context context) {
        this(context, null);
    }

    public RulerView(Context context, AttributeSet attrs) {
        super(context, attrs);
        dp = getResources().getDisplayMetrics().density;
        touchSlop = ViewConfiguration.get(context).getScaledTouchSlop();
        cBg = context.getColor(R.color.k_surface_2);
        cInk = context.getColor(R.color.k_ink);
        cInk3 = context.getColor(R.color.k_ink_3);
        cAccent = context.getColor(R.color.k_accent);
        text.setTextSize(18 * getResources().getDisplayMetrics().scaledDensity);
        text.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        text.setFontFeatureSettings("tnum");
        tick.setStrokeCap(Paint.Cap.ROUND);
        icon.setStyle(Paint.Style.STROKE);
        icon.setStrokeWidth(2 * dp);
        icon.setStrokeCap(Paint.Cap.ROUND);
        icon.setStrokeJoin(Paint.Join.ROUND);
    }

    /** Telefon yan çevrilince değer yazısı da dönsün (düzen dikey kalır). */
    private float textRotation;

    public void setTextRotation(float degrees) {
        if( textRotation != degrees ) {
            textRotation = degrees;
            invalidate();
        }
    }

    public void setListener(Listener listener) {
        this.listener = listener;
    }

    /** Yeni değer listesi; animasyonsuz seçili çentiğe gider. */
    public void setValues(List<String> labels, int selected, int resetIndex) {
        if( anim != null )
            anim.cancel();
        this.labels.clear();
        this.labels.addAll(labels);
        this.resetIndex = resetIndex;
        index = Math.max(0, Math.min(labels.size() - 1, selected));
        pos = index;
        invalidate();
    }

    /** Dışarıdan değer değişti (ör. sıfırlama); parmak üzerindeyken dokunma. */
    public void setSelected(int selected) {
        if( dragging || labels.isEmpty() )
            return;
        selected = Math.max(0, Math.min(labels.size() - 1, selected));
        if( selected == index && Math.abs(pos - index) < 1e-3 )
            return;
        index = selected;
        animateTo(selected, false);
    }

    private float spacing() {
        return 10 * dp;
    }

    private float valueWidth() {
        return 88 * dp;
    }

    private float resetWidth() {
        return 52 * dp;
    }

    private float tickLeft() {
        return valueWidth();
    }

    private float tickRight() {
        return getWidth() - resetWidth();
    }

    private float centerX() {
        return (tickLeft() + tickRight()) / 2f;
    }

    @Override
    protected void onDraw(Canvas canvas) {
        float w = getWidth(), h = getHeight();
        float r = h / 2f;
        fill.setColor(cBg);
        rect.set(0, 0, w, h);
        canvas.drawRoundRect(rect, r, r, fill);
        if( labels.isEmpty() )
            return;

        // değer
        text.setColor(cAccent);
        String label = labels.get(Math.max(0, Math.min(labels.size() - 1, Math.round(pos))));
        float tw = text.measureText(label);
        float maxW = valueWidth() - 24 * dp;
        float tx = 20 * dp + Math.max(0, (maxW - tw) / 2f);
        canvas.save();
        canvas.rotate(textRotation, tx + tw / 2f, h / 2f);
        canvas.drawText(label, tx, h / 2f - (text.descent() + text.ascent()) / 2f, text);
        canvas.restore();

        // çentikler
        float left = tickLeft(), right = tickRight(), cx = centerX();
        float half = (right - left) / 2f;
        float sp = spacing();
        canvas.save();
        canvas.clipRect(left, 0, right, h);
        int first = (int)Math.floor(pos - half / sp) - 1;
        int last = (int)Math.ceil(pos + half / sp) + 1;
        for(int i = Math.max(0, first); i <= Math.min(labels.size() - 1, last); i++) {
            float x = cx + (i - pos) * sp;
            float d = Math.abs(x - cx) / half;               // 0 ortada, 1 kenarda
            float alpha = Math.max(0f, 1f - d * d);
            boolean passed = i <= pos + 1e-3;
            float th = passed ? h * 0.40f : h * 0.24f;
            tick.setStrokeWidth((passed ? 2f : 1.5f) * dp);
            tick.setColor(passed ? cInk : cInk3);
            tick.setAlpha((int)(255 * alpha * (passed ? 0.9f : 1f)));
            canvas.drawLine(x, (h - th) / 2f, x, (h + th) / 2f, tick);
        }
        canvas.restore();

        // sabit orta çizgi
        tick.setColor(cAccent);
        tick.setAlpha(255);
        tick.setStrokeWidth(2 * dp);
        canvas.drawLine(cx, 0, cx, h, tick);

        // sıfırla: dairesel ok, ok ucu sol üstte sola bakar
        boolean atReset = Math.round(pos) == resetIndex;
        int c = atReset ? cInk3 : cInk;
        icon.setColor(c);
        float icx = w - resetWidth() / 2f - 4 * dp, icy = h / 2f, ir = 8 * dp;
        rect.set(icx - ir, icy - ir, icx + ir, icy + ir);
        canvas.drawArc(rect, -120, 290, false, icon);
        double a = Math.toRadians(-120);
        float px = (float)(icx + ir * Math.cos(a)), py = (float)(icy + ir * Math.sin(a));
        float dx = (float)Math.sin(a), dy = (float)-Math.cos(a);   // geri yön
        float nx = -dy, ny = dx;
        arrow.reset();
        arrow.moveTo(px + dx * 4 * dp, py + dy * 4 * dp);
        arrow.lineTo(px - dx * 1.5f * dp + nx * 4 * dp, py - dy * 1.5f * dp + ny * 4 * dp);
        arrow.lineTo(px - dx * 1.5f * dp - nx * 4 * dp, py - dy * 1.5f * dp - ny * 4 * dp);
        arrow.close();
        fill.setColor(c);
        canvas.drawPath(arrow, fill);
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        if( labels.isEmpty() )
            return false;
        switch( e.getActionMasked() ) {
            case MotionEvent.ACTION_DOWN:
                if( anim != null )
                    anim.cancel();
                getParent().requestDisallowInterceptTouchEvent(true);
                downX = lastX = e.getX();
                downPos = pos;
                dragging = false;
                downOnReset = e.getX() >= getWidth() - resetWidth() - 8 * dp;
                velocity = VelocityTracker.obtain();
                velocity.addMovement(e);
                return true;
            case MotionEvent.ACTION_MOVE:
                velocity.addMovement(e);
                if( !dragging && Math.abs(e.getX() - downX) > touchSlop ) {
                    dragging = true;
                    downX = e.getX();
                    downPos = pos;
                }
                if( dragging ) {
                    float np = downPos - (e.getX() - downX) / spacing();
                    setPos(np, false);
                }
                lastX = e.getX();
                return true;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                if( velocity != null ) {
                    velocity.addMovement(e);
                    velocity.computeCurrentVelocity(1000);
                }
                float vx = velocity != null ? velocity.getXVelocity() : 0f;
                if( velocity != null ) {
                    velocity.recycle();
                    velocity = null;
                }
                if( dragging ) {
                    dragging = false;
                    // hafif savurma: hızın kısa bir kısmı kadar ilerle
                    float extra = -vx * 0.12f / spacing();
                    extra = Math.max(-12f, Math.min(12f, extra));
                    int target = Math.round(Math.max(0, Math.min(labels.size() - 1, pos + extra)));
                    animateTo(target, true);
                }
                else if( e.getActionMasked() == MotionEvent.ACTION_UP ) {
                    if( downOnReset ) {
                        if( Math.round(pos) != resetIndex ) {
                            performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
                            if( listener != null )
                                listener.onReset();
                        }
                    }
                    else if( e.getX() > tickLeft() && e.getX() < tickRight() ) {
                        // çentiğe dokun: oraya git
                        int target = Math.round(pos + (e.getX() - centerX()) / spacing());
                        target = Math.max(0, Math.min(labels.size() - 1, target));
                        animateTo(target, true);
                    }
                }
                return true;
        }
        return super.onTouchEvent(e);
    }

    private void setPos(float np, boolean finished) {
        np = Math.max(0, Math.min(labels.size() - 1, np));
        pos = np;
        int i = Math.round(np);
        if( i != index ) {
            index = i;
            performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
            if( listener != null )
                listener.onValue(i, false);
        }
        invalidate();
    }

    private void animateTo(int target, boolean notifyFinished) {
        if( anim != null )
            anim.cancel();
        float from = pos;
        anim = ValueAnimator.ofFloat(from, target);
        anim.setDuration(Math.min(320, 120 + (long)(Math.abs(target - from) * 12)));
        anim.setInterpolator(new PathInterpolator(0.2f, 0f, 0f, 1f));
        anim.addUpdateListener(a -> {
            if( notifyFinished )
                setPos((float)a.getAnimatedValue(), false);
            else {
                pos = (float)a.getAnimatedValue();
                invalidate();
            }
        });
        anim.addListener(new android.animation.AnimatorListenerAdapter() {
            boolean cancelled;
            @Override
            public void onAnimationCancel(android.animation.Animator animation) {
                cancelled = true;
            }
            @Override
            public void onAnimationEnd(android.animation.Animator animation) {
                if( cancelled )
                    return;
                pos = target;
                index = target;
                invalidate();
                if( notifyFinished && listener != null )
                    listener.onValue(target, true);
            }
        });
        anim.start();
    }
}
