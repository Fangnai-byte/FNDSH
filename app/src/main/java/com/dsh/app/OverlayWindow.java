package com.dsh.app;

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
import android.view.View;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/**
 * 系统级悬浮条：dsh 生成中的内容实时显示在屏幕顶部，可展开看全文。
 *
 * 交互：
 *   点 ⤢      展开/收起（收起 3 行，展开最多 45% 屏高、可滚动)
 *   点 ✕      只收起
 *   点正文    打开 App（审批、回消息都回 App 做）
 *   20 秒无更新自动收起
 */
public final class OverlayWindow {
    private static final String TAG = "DSHApp";
    private static final long HIDE_AFTER_MS = 25_000;
    private static final int MAX_CHARS = 4000;

    private final Context context;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final WindowManager windowManager;
    private final FrameLayout container;
    private final TextView title;
    private final TextView body;
    private final ScrollView scroll;
    private final TextView expand;

    private boolean attached;
    private boolean expanded;
    private Runnable contentRefresh;
    private final Runnable hideTask = this::hide;

    OverlayWindow(Context context) {
        this.context = context.getApplicationContext();
        this.windowManager = (WindowManager) context.getSystemService(Context.WINDOW_SERVICE);

        container = new FrameLayout(this.context);
        GradientDrawable background = new GradientDrawable();
        background.setColor(Color.parseColor("#F5FBF5EF"));   // 暖白玻璃
        background.setCornerRadius(dp(16));
        background.setStroke(dp(1), Color.parseColor("#40D9A24B"));   // 暖金描边
        container.setBackground(background);
        container.setPadding(dp(12), dp(8), dp(8), dp(10));

        LinearLayout column = new LinearLayout(this.context);
        column.setOrientation(LinearLayout.VERTICAL);

        LinearLayout header = new LinearLayout(this.context);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);

        title = new TextView(this.context);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f);
        title.setTextColor(Color.parseColor("#8A6A4F"));
        title.setText("dsh · 生成中");
        title.setSingleLine(true);

        expand = new TextView(this.context);
        expand.setText("⤢");
        expand.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        expand.setTextColor(Color.parseColor("#A08872"));
        expand.setPadding(dp(10), 0, dp(8), dp(4));
        expand.setOnClickListener(v -> setExpanded(!expanded));

        TextView close = new TextView(this.context);
        close.setText("✕");
        close.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        close.setTextColor(Color.parseColor("#A08872"));
        close.setPadding(dp(8), 0, dp(4), dp(4));
        close.setOnClickListener(v -> hide());

        header.addView(title, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        header.addView(expand, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        header.addView(close, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        body = new TextView(this.context);
        body.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        body.setTextColor(Color.parseColor("#3F2C22"));
        body.setPadding(dp(2), dp(2), dp(6), dp(2));
        body.setMaxLines(3);

        scroll = new ScrollView(this.context);
        scroll.addView(body);
        scroll.setVerticalScrollBarEnabled(false);   // 浅底上看不出深色滚动条，干脆不画
        scroll.setOverScrollMode(View.OVER_SCROLL_IF_CONTENT_SCROLLS);

        column.addView(header);
        column.addView(scroll, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        container.addView(column);

        // 点正文：把 App 拉到前台（审批、回消息都在那边做）
        body.setOnClickListener(v -> {
            openApp();
            hide();
        });
    }

    static boolean canDraw(Context context) {
        return Settings.canDrawOverlays(context);
    }

    boolean show(String session, String text) {
        if (!canDraw(context)) return false;
        final String fresh = text == null ? "" : text;
        if (fresh.trim().isEmpty()) return false;
        contentRefresh = () -> {
            title.setText(session == null || session.isEmpty() ? "dsh · 生成中" : "dsh · " + shorten(session));
            String shown = fresh;
            if (shown.length() > MAX_CHARS) shown = "…" + shown.substring(shown.length() - MAX_CHARS);
            body.setText(shown);
            attach();
            applyExpanded();
            main.removeCallbacks(hideTask);
            main.postDelayed(hideTask, HIDE_AFTER_MS);
        };
        main.post(contentRefresh);
        return true;
    }

    void hide() {
        main.post(() -> {
            if (!attached) return;
            try {
                windowManager.removeView(container);
            } catch (Exception e) {
                Log.w(TAG, "移除悬浮条失败: " + e);
            }
            attached = false;
        });
    }

    private void setExpanded(boolean value) {
        expanded = value;
        expand.setText(value ? "⤡" : "⤢");
        applyExpanded();
        main.removeCallbacks(hideTask);
        main.postDelayed(hideTask, HIDE_AFTER_MS);
    }

    private void applyExpanded() {
        if (expanded) {
            int maxHeight = (int) (context.getResources().getDisplayMetrics().heightPixels * 0.45f);
            body.setMaxLines(40);
            LinearLayout.LayoutParams params = (LinearLayout.LayoutParams) scroll.getLayoutParams();
            params.height = maxHeight;
            scroll.setLayoutParams(params);
            scroll.post(() -> scroll.fullScroll(View.FOCUS_DOWN));
        } else {
            body.setMaxLines(3);
            LinearLayout.LayoutParams params = (LinearLayout.LayoutParams) scroll.getLayoutParams();
            params.height = LinearLayout.LayoutParams.WRAP_CONTENT;
            scroll.setLayoutParams(params);
        }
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
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
                android.graphics.PixelFormat.TRANSLUCENT);
        params.gravity = Gravity.TOP;
        params.y = dp(56);
        try {
            windowManager.addView(container, params);
            attached = true;
        } catch (Exception e) {
            Log.w(TAG, "加悬浮条失败（权限被撤了？）: " + e);
        }
    }

    private static String shorten(String session) {
        if (session.length() <= 8) return session;
        return session.substring(0, 8) + "…";
    }

    private int dp(int value) {
        return Math.round(context.getResources().getDisplayMetrics().density * value);
    }
}
