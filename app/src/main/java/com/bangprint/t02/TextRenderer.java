package com.bangprint.t02;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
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

    public static final int FLOW_HORIZONTAL = 0;
    public static final int FLOW_VERTICAL = 1;

    private TextRenderer() {
    }

    public static Bitmap render(String text, float textSizePx, int align, float density) {
        return render(text, textSizePx, align, density, 1.12f, FLOW_HORIZONTAL);
    }

    public static Bitmap render(String text, float textSizePx, int align, float density,
                                float lineSpacing) {
        return render(text, textSizePx, align, density, lineSpacing, FLOW_HORIZONTAL);
    }

    public static Bitmap render(String text, float textSizePx, int align, float density,
                                float lineSpacing, int flow) {
        if (flow == FLOW_VERTICAL) {
            return renderVertical(text, textSizePx, align, lineSpacing);
        }
        return renderHorizontal(text, textSizePx, align, density, lineSpacing);
    }

    private static Bitmap renderHorizontal(String text, float textSizePx, int align,
                                           float density, float lineSpacing) {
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

    /**
     * 竖排：先把每行文字按横排画好，行数超过纸宽时自动分列，最后整图顺时针旋转 90°。
     * 旋转后位图宽度正好是 384 点（纸宽），字符随图旋转，从上往下读。
     */
    private static Bitmap renderVertical(String text, float textSizePx, int align,
                                         float lineSpacing) {
        String body = TextUtils.isEmpty(text) ? " " : text;
        String[] lines = body.split("\n", -1);

        TextPaint paint = new TextPaint(TextPaint.ANTI_ALIAS_FLAG);
        paint.setColor(Color.BLACK);
        paint.setTextSize(textSizePx);
        paint.setTypeface(Typeface.create("sans-serif", Typeface.NORMAL));
        paint.setSubpixelText(true);

        Paint.FontMetricsInt fm = paint.getFontMetricsInt();
        float lineH = Math.max(1f, (fm.descent - fm.ascent) * Math.max(0.8f, lineSpacing));
        int margin = 10;
        int avail = Math.max(1, Raster.WIDTH - margin * 2);
        int maxRows = Math.max(1, (int) (avail / lineH));

        float maxW = 1f;
        for (String line : lines) {
            maxW = Math.max(maxW, paint.measureText(line));
        }
        int contentW = Math.max(1, Math.round(maxW));
        int colGap = Math.max(4, Math.round(textSizePx * 0.4f));
        int columns = Math.max(1, (lines.length + maxRows - 1) / maxRows);

        int preW = columns * contentW + Math.max(0, columns - 1) * colGap + margin * 2;
        int preH = Raster.WIDTH;
        Bitmap pre = Bitmap.createBitmap(preW, preH, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(pre);
        canvas.drawColor(Color.WHITE);

        for (int ci = 0; ci < columns; ci++) {
            float x0 = margin + ci * (contentW + colGap);
            float y = margin;
            int start = ci * maxRows;
            int end = Math.min(lines.length, start + maxRows);
            for (int i = start; i < end; i++) {
                String line = lines[i];
                if (!line.isEmpty()) {
                    float tw = paint.measureText(line);
                    float dx;
                    if (align == ALIGN_CENTER) dx = x0 + (contentW - tw) / 2f;
                    else if (align == ALIGN_RIGHT) dx = x0 + contentW - tw;
                    else dx = x0;
                    canvas.drawText(line, dx, y - fm.ascent, paint);
                }
                y += lineH;
            }
        }

        // 顺时针旋转 90°，输出宽度 = 384 点
        Bitmap out = Bitmap.createBitmap(preH, preW, Bitmap.Config.ARGB_8888);
        Canvas rc = new Canvas(out);
        rc.drawColor(Color.WHITE);
        android.graphics.Matrix m = new android.graphics.Matrix();
        m.postRotate(90f);
        m.postTranslate(preH, 0f);
        rc.drawBitmap(pre, m, null);
        pre.recycle();
        return out;
    }
}
