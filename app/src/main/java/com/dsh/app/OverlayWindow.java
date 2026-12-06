package com.dsh.app;

import android.animation.ObjectAnimator;
import android.animation.ValueAnimator;
import android.content.Context;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.util.Log;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.view.animation.DecelerateInterpolator;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * 灵动岛式悬浮条：屏幕顶部居中的黑色胶囊。
 *
 * 收起时是一颗小胶囊（6dp 呼吸灯 + dsh）
 * 有内容时横向展开，显示一行最新输出，4 秒没更新就缩回去
 * 点胶囊把 App 拉到前台，长按立刻收起
 * 25 秒没任何更新自动移除
 */
public final class OverlayWindow {
    private static final String TAG = "DSHApp";
    private static final long HIDE_AFTER_MS = 25_000;
    private static final long COLLAPSE_AFTER_MS = 4_000;
    private static final int MAX_CHARS = 160;

    private final Context context;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final WindowManager windowManager;

    private final LinearLayout pill;
    private final View dot;
    private final TextView label;
    private final FrameLayout host;

    private boolean attached;
    private boolean running;
    private boolean detaching;          // 正在淡出，等 remove 完成再重新挂
    private String pendingText;         // 淡出期间收到的最新内容          // 正在生成（还没 done）
    private Runnable onStop;          // 点胶囊时回调，交给 MainActivity 发取消请求
    private boolean expanded;
    private ObjectAnimator breathe;
    private ValueAnimator shrink;

    private final Runnable hideTask = this::hide;
    private final Runnable collapseTask = this::collapse;

    OverlayWindow(Context context) {
        this.context = context.getApplicationContext();
        this.windowManager = (WindowManager) context.getSystemService(Context.WINDOW_SERVICE);

        host = new FrameLayout(this.context);

        pill = new LinearLayout(this.context);
        pill.setOrientation(LinearLayout.HORIZONTAL);
        pill.setGravity(Gravity.CENTER_VERTICAL);
        pill.setPadding(dp(14), dp(7), dp(16), dp(7));

        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Color.parseColor("#F20B0908"));          // 近黑，留一点透明度
        bg.setCornerRadius(dp(20));
        bg.setStroke(dp(1), Color.parseColor("#332F2724"));
        pill.setBackground(bg);

        dot = new View(this.context);
        GradientDrawable dotBg = new GradientDrawable();
        dotBg.setShape(GradientDrawable.OVAL);
        dotBg.setColor(Color.parseColor("#D9A24B"));
        dot.setBackground(dotBg);
        LinearLayout.LayoutParams dotLp = new LinearLayout.LayoutParams(dp(7), dp(7));
        dotLp.rightMargin = dp(8);

        label = new TextView(this.context);
        label.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        label.setTextColor(Color.parseColor("#F1E7DA"));
        label.setSingleLine(true);
        label.setMaxWidth((int) (context.getResources().getDisplayMetrics().widthPixels * 0.72f));
        label.setText("dsh");

        pill.addView(dot, dotLp);
        pill.addView(label, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        host.addView(pill);

        pill.setOnClickListener(v -> {
            if (running && onStop != null) {
                onStop.run();
                label.setText("已停止");
                running = false;
                main.removeCallbacks(hideTask);
                main.postDelayed(hideTask, 1_500);
                return;
            }
            openApp();
            hide();
        });
        pill.setOnLongClickListener(v -> {
            hide();
            return true;
        });
        // 拖一下不误触
        pill.setOnTouchListener((v, e) -> {
            if (e.getAction() == MotionEvent.ACTION_DOWN) v.setAlpha(0.85f);
            if (e.getAction() == MotionEvent.ACTION_UP || e.getAction() == MotionEvent.ACTION_CANCEL) v.setAlpha(1f);
            return false;
        });
    }

    static boolean canDraw(Context context) {
        return Settings.canDrawOverlays(context);
    }

    boolean show(String session, String text) {
        if (!canDraw(context)) return false;
        final String fresh = text == null ? "" : text.trim();
        if (fresh.isEmpty()) return false;
        main.post(() -> {
            if (detaching) { pendingText = fresh; return; }
            String line = fresh;
            if (line.length() > MAX_CHARS) line = "…" + line.substring(line.length() - MAX_CHARS);
            label.setText(line.replace('\n', ' '));
            running = true;
            attach();
            expand();
            main.removeCallbacks(collapseTask);
            main.removeCallbacks(hideTask);
            main.postDelayed(collapseTask, COLLAPSE_AFTER_MS);
            main.postDelayed(hideTask, HIDE_AFTER_MS);
        });
        return true;
    }

    /** 生成结束：留在顶部显示「完成 · 会话名」，点它或 30 秒后消失 */
    void showDone(String session) {
        main.post(() -> {
            if (!attached) return;
            String name = (session == null || session.trim().isEmpty()) ? "" : " · " + shorten(session.trim());
            running = false;
            label.setText("完成" + name);
            startBreathe(false);
            expanded = true;
            pill.getLayoutParams().width = LinearLayout.LayoutParams.WRAP_CONTENT;
            pill.requestLayout();
            main.removeCallbacks(collapseTask);
            main.removeCallbacks(hideTask);
            main.postDelayed(hideTask, 30_000);
        });
    }

    void setOnStop(Runnable r) { this.onStop = r; }

    /** 兼容旧调用 */
    void showDone() {
        showDone(null);
    }

    void hide() {
        main.post(() -> {
            main.removeCallbacks(collapseTask);
            main.removeCallbacks(hideTask);
            if (breathe != null) { breathe.cancel(); breathe = null; }
            if (shrink != null) { shrink.cancel(); shrink = null; }
            if (!attached) return;
            detaching = true;
            host.animate().alpha(0f).setDuration(160).withEndAction(() -> {
                try {
                    windowManager.removeView(host);
                } catch (Exception e) {
                    Log.w(TAG, "移除悬浮岛失败: " + e);
                }
                detaching = false;
                if (pendingText != null) {
                    String keep = pendingText;
                    pendingText = null;
                    show(null, keep);      // 淡出期间漏掉的那条补上
                }
            }).start();
            attached = false;
        });
    }

    private void expand() {
        if (expanded) return;
        expanded = true;
        pill.getLayoutParams().width = LinearLayout.LayoutParams.WRAP_CONTENT;
        host.requestLayout();
        pill.setVisibility(View.VISIBLE);
        startBreathe(true);
        // 展开时从左往右长出来
        pill.setScaleX(0.72f);
        pill.setPivotX(0f);
        pill.animate().scaleX(1f).setDuration(220)
                .setInterpolator(new DecelerateInterpolator()).start();
        pill.setAlpha(0f);
        pill.animate().alpha(1f).setDuration(160).start();
    }

    private void collapse() {
        if (!expanded) return;
        expanded = false;
        startBreathe(false);
        int target = dp(74);
        if (shrink != null) { shrink.cancel(); }
        ValueAnimator anim = ValueAnimator.ofInt(pill.getWidth() <= 0 ? dp(180) : pill.getWidth(), target);
        shrink = anim;
        anim.setDuration(180);
        anim.setInterpolator(new DecelerateInterpolator());
        anim.addUpdateListener(a -> {
            pill.getLayoutParams().width = (int) a.getAnimatedValue();
            pill.requestLayout();
        });
        anim.start();
        label.setText("dsh");
    }

    private void startBreathe(boolean running) {
        if (breathe != null) { breathe.cancel(); breathe = null; }
        if (!running) {
            dot.setAlpha(1f);
            return;
        }
        breathe = ObjectAnimator.ofFloat(dot, "alpha", 1f, 0.35f, 1f);
        breathe.setDuration(1_100);
        breathe.setRepeatCount(ObjectAnimator.INFINITE);
        breathe.start();
    }

    private void openApp() {
        try {
            Intent intent = new Intent(context, MainActivity.class);
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            context.startActivity(intent);
        } catch (Exception e) {
            Log.w(TAG, "打开 App 失败: " + e);
        }
    }

    private void attach() {
        if (attached || windowManager == null) return;
        WindowManager.LayoutParams params = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                        | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                android.graphics.PixelFormat.TRANSLUCENT);
        params.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
        params.y = dp(38);
        try {
            host.setAlpha(1f);
            windowManager.addView(host, params);
            attached = true;
        } catch (Exception e) {
            Log.w(TAG, "加悬浮岛失败（权限被撤了？）: " + e);
        }
    }

    private static String shorten(String session) {
        return session.length() <= 8 ? session : session.substring(0, 8) + "…";
    }

    private int dp(int value) {
        return Math.round(context.getResources().getDisplayMetrics().density * value);
    }
}
