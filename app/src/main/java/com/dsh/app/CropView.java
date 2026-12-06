package com.dsh.app;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.MotionEvent;
import android.view.View;

/**
 * 选图后的裁切框：图片按比例铺满，中间一个可拖动的矩形，四角能拉。
 * 只负责裁切矩形，不缩放图片本身。
 */
public final class CropView extends View {
    private final Bitmap bmp;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint dim = new Paint();
    private final RectF frame = new RectF();
    private final RectF image = new RectF();

    private int mode = 0;          // 0 没动 1 整体拖 2 右下角 3 左下 4 右上 5 左上
    private float downX, downY;
    private final RectF start = new RectF();

    private final float aspect;   // 目标比例（宽/高），跟着设备屏幕走

    CropView(Context context, Bitmap bmp, float aspect) {
        super(context);
        this.bmp = bmp;
        this.aspect = aspect;
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(dp(2f));
        paint.setColor(Color.parseColor("#F5EFE6"));
        dim.setColor(Color.parseColor("#99000000"));
        setLayerType(View.LAYER_TYPE_SOFTWARE, null);
    }

    @Override
    protected void onSizeChanged(int w, int h, int ow, int oh) {
        super.onSizeChanged(w, h, ow, oh);
        // 用 fit（不是 cover）：整张图完整显示，不会被裁掉一块
        float scale = Math.min(w / (float) bmp.getWidth(), h / (float) bmp.getHeight());
        float dw = bmp.getWidth() * scale, dh = bmp.getHeight() * scale;
        image.set((w - dw) / 2f, (h - dh) / 2f, (w + dw) / 2f, (h + dh) / 2f);
        if (frame.isEmpty()) {
            float fw = image.width(), fh = fw / aspect;
            if (fh > image.height()) { fh = image.height(); fw = fh * aspect; }
            float cx = image.centerX(), cy = image.centerY();
            frame.set(cx - fw / 2, cy - fh / 2, cx + fw / 2, cy + fh / 2);
        }
    }

    @Override
    protected void onDraw(Canvas c) {
        c.drawBitmap(bmp, null, image, null);
        // 框外压暗：整张图上盖一层半透明，再在框内重画一次原图
        c.drawRect(image, dim);
        c.save();
        c.clipRect(frame);
        c.drawBitmap(bmp, null, image, null);
        c.restore();
        c.drawRect(frame, paint);
        float s = dp(9f);
        for (float[] p : new float[][]{{frame.left, frame.top}, {frame.right, frame.top},
                {frame.left, frame.bottom}, {frame.right, frame.bottom}}) {
            c.drawRect(p[0] - s / 2, p[1] - s / 2, p[0] + s / 2, p[1] + s / 2, paint);
        }
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        float x = e.getX(), y = e.getY();
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                downX = x; downY = y; start.set(frame);
                mode = hitTest(x, y);
                return true;
            case MotionEvent.ACTION_MOVE:
                if (mode == 1) {
                    float dx = x - downX, dy = y - downY;
                    float nl = clamp(start.left + dx, image.left, image.right - start.width());
                    float nt = clamp(start.top + dy, image.top, image.bottom - start.height());
                    frame.offsetTo(nl, nt);
                } else if (mode >= 2) {
                    float anchorX = (mode == 2 || mode == 4) ? frame.left : frame.right;
                    float anchorY = (mode == 2 || mode == 3) ? frame.top : frame.bottom;
                    float maxW = (mode == 2 || mode == 4) ? (image.right - anchorX) : (anchorX - image.left);
                    float maxH = (mode == 2 || mode == 3) ? (image.bottom - anchorY) : (anchorY - image.top);
                    float wantW = Math.abs(x - anchorX);
                    float w2 = Math.max(dp(60f), wantW);
                    w2 = Math.min(w2, Math.min(maxW, maxH * aspect));
                    float h2 = w2 / aspect;
                    if (mode == 2) frame.set(anchorX, anchorY, anchorX + w2, anchorY + h2);
                    if (mode == 3) frame.set(anchorX - w2, anchorY, anchorX, anchorY + h2);
                    if (mode == 4) frame.set(anchorX, anchorY - h2, anchorX + w2, anchorY);
                    if (mode == 5) frame.set(anchorX - w2, anchorY - h2, anchorX, anchorY);
                }
                invalidate();
                return true;
            default:
                mode = 0;
                return true;
        }
    }

    private int hitTest(float x, float y) {
        float t = dp(28f);
        if (Math.hypot(x - frame.right, y - frame.bottom) < t) return 2;
        if (Math.hypot(x - frame.left, y - frame.bottom) < t) return 3;
        if (Math.hypot(x - frame.right, y - frame.top) < t) return 4;
        if (Math.hypot(x - frame.left, y - frame.top) < t) return 5;
        if (frame.contains(x, y)) return 1;
        return 0;
    }

    /** 把选框映射回原图坐标，裁出来。 */
    Bitmap crop() {
        if (image.width() <= 1f || image.height() <= 1f) return bmp;
        float sx = bmp.getWidth() / image.width();
        float sy = bmp.getHeight() / image.height();
        int l = (int) Math.max(0, (frame.left - image.left) * sx);
        int t = (int) Math.max(0, (frame.top - image.top) * sy);
        int r = (int) Math.min(bmp.getWidth(), (frame.right - image.left) * sx);
        int b = (int) Math.min(bmp.getHeight(), (frame.bottom - image.top) * sy);
        if (r - l < 8 || b - t < 8) return bmp;
        return Bitmap.createBitmap(bmp, l, t, r - l, b - t);
    }

    private static float clamp(float v, float lo, float hi) {
        return v < lo ? lo : (v > hi ? hi : v);
    }

    private float dp(float v) {
        return getResources().getDisplayMetrics().density * v;
    }
}
