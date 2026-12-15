package com.bangprint.t02;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Typeface;
import android.text.Layout;
import android.text.StaticLayout;
import android.text.TextPaint;
import android.text.TextUtils;

/** 把纯文本排版成 384 点宽的位图（白底黑字），再交给 {@link Raster} 二值化。 */
public final class TextRenderer {

    public static final int ALIGN_LEFT = 0;
    public static final int ALIGN_CENTER = 1;
    public static final int ALIGN_RIGHT = 2;

    private TextRenderer() {
    }

    public static Bitmap render(String text, float textSizePx, int align, float density) {
        return render(text, textSizePx, align, density, 1.12f);
    }

    public static Bitmap render(String text, float textSizePx, int align, float density,
                                float lineSpacing) {
        int width = Raster.WIDTH;
        int margin = Math.max(8, Math.round(10 * density));
        int contentW = width - margin * 2;

        TextPaint paint = new TextPaint(TextPaint.ANTI_ALIAS_FLAG);
        paint.setColor(Color.BLACK);
        paint.setTextSize(textSizePx);
        paint.setTypeface(Typeface.create("sans-serif", Typeface.NORMAL));
        paint.setSubpixelText(true);

        String body = TextUtils.isEmpty(text) ? " " : text;
        Layout.Alignment la = Layout.Alignment.ALIGN_NORMAL;
        if (align == ALIGN_CENTER) la = Layout.Alignment.ALIGN_CENTER;
        else if (align == ALIGN_RIGHT) la = Layout.Alignment.ALIGN_OPPOSITE;

        StaticLayout layout = StaticLayout.Builder
                .obtain(body, 0, body.length(), paint, contentW)
                .setAlignment(la)
                .setIncludePad(false)
                .setLineSpacing(0f, Math.max(0.8f, lineSpacing))
                .build();

        int h = Math.max(1, layout.getHeight() + margin * 2);
        // 超长文本按最大可打印行数截断，避免生成超大位图
        h = Math.min(h, Raster.MAX_ROWS);
        Bitmap bmp = Bitmap.createBitmap(width, h, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bmp);
        canvas.drawColor(Color.WHITE);
        canvas.save();
        canvas.translate(margin, margin);
        layout.draw(canvas);
        canvas.restore();
        return bmp;
    }
}
