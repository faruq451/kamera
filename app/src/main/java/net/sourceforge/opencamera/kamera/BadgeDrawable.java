package net.sourceforge.opencamera.kamera;

import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;

/** Üst çubuk için yazılı simge: ince çerçeveli küçük kutu içinde "4:3", "3s", "48M" gibi.
 *  Boyu çizgi simgelerle aynı (24dp kutu, 18dp yüksek çerçeve), böylece hepsi eşit görünür. */
class BadgeDrawable extends Drawable {
    private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final String label;
    private final float density;
    private final int width;
    private final int height;

    BadgeDrawable(String label, int color, float density) {
        this.label = label;
        this.density = density;
        stroke.setStyle(Paint.Style.STROKE);
        stroke.setStrokeWidth(1.6f * density);
        stroke.setColor(color);
        text.setColor(color);
        text.setTextSize(10f * density);
        text.setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.BOLD));
        text.setTextAlign(Paint.Align.CENTER);
        float w = text.measureText(label) + 8f * density;
        width = (int)Math.ceil(Math.max(24f * density, w + 2f * density));
        height = (int)Math.ceil(24f * density);
    }

    @Override public int getIntrinsicWidth() { return width; }
    @Override public int getIntrinsicHeight() { return height; }

    @Override
    public void draw(Canvas canvas) {
        float cx = getBounds().exactCenterX();
        float cy = getBounds().exactCenterY();
        float half = (width - 2f * density) / 2f;
        float boxH = 18f * density;
        RectF r = new RectF(cx - half, cy - boxH / 2f, cx + half, cy + boxH / 2f);
        canvas.drawRoundRect(r, 4f * density, 4f * density, stroke);
        Paint.FontMetrics fm = text.getFontMetrics();
        canvas.drawText(label, cx, cy - (fm.ascent + fm.descent) / 2f, text);
    }

    @Override public void setAlpha(int alpha) { stroke.setAlpha(alpha); text.setAlpha(alpha); }
    @Override public void setColorFilter(ColorFilter cf) { stroke.setColorFilter(cf); text.setColorFilter(cf); }
    @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
}
