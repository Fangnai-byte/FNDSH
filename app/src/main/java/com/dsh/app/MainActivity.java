package com.dsh.app;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.Intent;
import android.graphics.Color;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.util.TypedValue;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.ConsoleMessage;
import android.webkit.WebChromeClient;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

/**
 * 最小启动器：解包 → 起 proot/dsh → 抓鉴权链接 → 内置 WebView 进 dsh。
 * 顶部永远留一条状态栏，点一下展开/收起完整日志（含 WebView 控制台错误）。
 */
public class MainActivity extends Activity {
    private static final String TAG = "FNDSH";

    private final Handler main = new Handler(Looper.getMainLooper());
    private final Dsh dsh = new Dsh();
    private final StringBuilder log = new StringBuilder();
    private WebView web;
    private TextView bar;
    private TextView logView;
    private ScrollView logBox;
    private View splashView;
    private TextView splashStage;
    private ProgressBar splashBar;
    private View splashSpark;
    private android.animation.ValueAnimator splashAnim;
    private volatile boolean splashDismissed;
    private TextView menuBtn;
    private FrameLayout overlayHost;
    private FrameLayout rootView;
    private View logPanel;
    private View noticesPanel;
    private View homePanel;
    private LinearLayout homeList;
    private File logFile;
    private File appLogFile;
    private boolean expanded = true;
    private boolean authSeen;
    private boolean patchedReload;
    private boolean appForeground;
    private volatile String lanUrl;
    /** dsh 打印的带 token 鉴权地址，用来给电脑/平板复制。 */
    private volatile String authUrl = "";
    private String bindHost = "127.0.0.1";

    /** dsh 当前的地址。绑定局域网后 127.0.0.1 不再可用，所有 URL 都要跟着走。 */
    private String baseUrl() {
        return "http://" + bindHost + ":" + Dsh.PORT;
    }

    private boolean isAppUrl(String url) {
        if (url == null) return false;
        return url.startsWith(baseUrl() + "/")
                || url.startsWith("http://127.0.0.1:" + Dsh.PORT + "/")
                || url.startsWith("http://localhost:" + Dsh.PORT + "/");
    }
    private volatile boolean resumeCheckPending;
    private volatile long bootStartedAt;
    private static volatile boolean watchdogStarted;
    private static volatile Thread watchdogThread;
    /** 悬浮条当前归属的会话：多个会话同时生成时只让一个占用，避免来回抢。 */
    private volatile String overlayOwner = "";
    private volatile long overlayOwnerAt;
    private static final long OVERLAY_OWNER_TTL = 6_000L;
    private volatile long lastWatchdogRestart;
    private volatile long restartWindowStart;
    private static final Object RESTART_GATE = new Object();   // 静态状态必须配静态锁
    private static volatile boolean restarting;
    private static volatile boolean restartQueued;
    /** 同一进程内只允许真正启动一次；再次启动只能经 requestRestart。 */
    private static volatile boolean bootedOnce;   // 进程级：Activity 重建也不会重置
    private static volatile int bootCount;
    private static long nextRestartAt;
    private static int restartFailCount;
    public static final String EXTRA_RESTART = "restart";
    private OverlayWindow overlayWindow;
    private BridgeServer bridge;
    private String bridgeToken;
    private static final int REQUEST_FILE = 0x5347;
    private static final int REQUEST_RESTORE = 0x5348;
    private android.webkit.ValueCallback<android.net.Uri[]> fileCallback;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        logFile = new File(getFilesDir(), "dsh-web.log");     // dsh 的 stdout（只读）
        appLogFile = new File(getFilesDir(), "app.log");      // App 自己的诊断日志（只写）

        android.webkit.WebView.setWebContentsDebuggingEnabled(BuildConfig.DEBUG);
        bindHost = getPreferences(MODE_PRIVATE).getString("bindHost", "127.0.0.1");

        FrameLayout root = new FrameLayout(this);
        rootView = root;

        web = new WebView(this);
        web.setBackgroundColor(Color.parseColor("#140F0C"));   // 跟启动页同一个暖色，淡出时不跳色
        root.addView(web, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));

        LinearLayout overlay = new LinearLayout(this);
        overlay.setOrientation(LinearLayout.VERTICAL);

        bar = new TextView(this);
        bar.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        bar.setTextColor(Color.WHITE);
        bar.setPadding(24, 20, 24, 20);
        bar.setBackgroundColor(Color.parseColor("#114d45"));
        bar.setText("启动中…");
        bar.setOnClickListener(v -> setExpanded(!expanded));
        bar.setOnLongClickListener(v -> {
            showMenu();
            return true;
        });

        logView = new TextView(this);
        logView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f);
        logView.setTextColor(Color.parseColor("#d7efe9"));
        logView.setPadding(24, 16, 24, 32);

        logBox = new ScrollView(this);
        logBox.addView(logView);
        logBox.setBackgroundColor(Color.parseColor("#0b3b35"));

        overlay.addView(bar, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        overlay.addView(logBox, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        overlay.setVisibility(View.GONE);
        root.addView(overlay, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));

        // 覆盖层：日志 / 开源许可等子页面（不破坏主 WebView，返回即可回来）
        overlayHost = new FrameLayout(this);
        overlayHost.setBackgroundColor(Color.parseColor("#CC0D0908"));
        overlayHost.setVisibility(View.GONE);
        overlayHost.setOnClickListener(v -> closeOverlay());
        root.addView(overlayHost, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        // 右侧悬浮菜单按钮（状态条隐藏后，菜单必须有可见入口）
        menuBtn = new TextView(this);
        try {
            android.graphics.drawable.Drawable logo = getResources().getDrawable(R.drawable.splash_logo, null);
            int s = dp(40);
            android.graphics.Bitmap bmp = android.graphics.Bitmap.createBitmap(s, s, android.graphics.Bitmap.Config.ARGB_8888);
            android.graphics.Canvas cv = new android.graphics.Canvas(bmp);
            android.graphics.Paint pt = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
            pt.setFilterBitmap(true);
            logo.setBounds(0, 0, s, s);
            android.graphics.Path clip = new android.graphics.Path();
            clip.addCircle(s / 2f, s / 2f, s / 2f, android.graphics.Path.Direction.CW);
            cv.clipPath(clip);
            logo.draw(cv);
            menuBtn.setBackground(new android.graphics.drawable.BitmapDrawable(getResources(), bmp));
        } catch (Exception e) {
            menuBtn.setText("⋯");
            menuBtn.setTextColor(Color.parseColor("#EDEDF2"));
            menuBtn.setGravity(android.view.Gravity.CENTER);
        }
        android.graphics.drawable.GradientDrawable bg = new android.graphics.drawable.GradientDrawable();
        bg.setShape(android.graphics.drawable.GradientDrawable.OVAL);
        bg.setColor(Color.parseColor("#CC1C1C22"));
        bg.setStroke(1, Color.parseColor("#33FFFFFF"));
        menuBtn.setAlpha(0.72f);
        menuBtn.setOnClickListener(v -> showMenu());
        menuBtn.setOnLongClickListener(v -> { onBackPressed(); return true; });

        final int btnSize = dp(40);
        FrameLayout.LayoutParams lpMenu = new FrameLayout.LayoutParams(btnSize, btnSize);
        lpMenu.gravity = android.view.Gravity.TOP | android.view.Gravity.START;
        // 位置记忆：默认贴右边缘、竖向居中
        int savedX = getPreferences(MODE_PRIVATE).getInt("btnX", -1);
        int savedY = getPreferences(MODE_PRIVATE).getInt("btnY", -1);
        lpMenu.leftMargin = savedX >= 0 ? savedX : -1;
        lpMenu.topMargin = savedY;
        menuBtn.setVisibility(View.GONE);
        root.addView(menuBtn, lpMenu);

        // 图标可拖动：拖动只移动位置，轻点仍然开菜单
        menuBtn.setOnTouchListener(new View.OnTouchListener() {
            float downX, downY;
            int startLeft, startTop;
            boolean moved;

            @Override
            public boolean onTouch(View v, android.view.MotionEvent e) {
                FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) v.getLayoutParams();
                switch (e.getActionMasked()) {
                    case android.view.MotionEvent.ACTION_DOWN:
                        downX = e.getRawX();
                        downY = e.getRawY();
                        startLeft = lp.leftMargin;
                        startTop = lp.topMargin;
                        moved = false;
                        v.setAlpha(1f);
                        return true;
                    case android.view.MotionEvent.ACTION_MOVE: {
                        float dx = (e.getRawX() - downX) * 0.9f;   // 轻微阻尼，跟手但不窜
                        float dy = (e.getRawY() - downY) * 0.9f;
                        if (!moved && Math.abs(dx) + Math.abs(dy) > dp(8)) moved = true;
                        if (!moved) return true;
                        int w = root.getWidth(), h = root.getHeight();
                        int nx = Math.max(0, Math.min((int) (startLeft + dx), Math.max(0, w - btnSize)));
                        int ny = Math.max(0, Math.min((int) (startTop + dy), Math.max(0, h - btnSize)));
                        lp.leftMargin = nx;
                        lp.topMargin = ny;
                        v.setLayoutParams(lp);
                        return true;
                    }
                    case android.view.MotionEvent.ACTION_UP:
                        v.setAlpha(0.72f);
                        if (moved) {
                            // 贴边：用动画慢慢滑过去，不是瞬间跳
                            FrameLayout.LayoutParams p2 = (FrameLayout.LayoutParams) v.getLayoutParams();
                            final int w2 = root.getWidth();
                            final int h2 = root.getHeight();
                            final int fromX = p2.leftMargin;
                            final int fromY = p2.topMargin;
                            final int toX = (fromX + btnSize / 2 < w2 / 2)
                                    ? dp(14) : Math.max(0, w2 - btnSize - dp(20));
                            final int toY = Math.max(dp(14), Math.min(fromY, h2 - btnSize - dp(14)));
                            android.animation.ValueAnimator anim =
                                    android.animation.ValueAnimator.ofFloat(0f, 1f);
                            anim.setDuration(320);
                            anim.setInterpolator(new android.view.animation.DecelerateInterpolator());
                            anim.addUpdateListener(a -> {
                                float t = (float) a.getAnimatedValue();
                                FrameLayout.LayoutParams pp =
                                        (FrameLayout.LayoutParams) v.getLayoutParams();
                                pp.leftMargin = fromX + Math.round((toX - fromX) * t);
                                pp.topMargin = fromY + Math.round((toY - fromY) * t);
                                v.setLayoutParams(pp);
                            });
                            anim.addListener(new android.animation.AnimatorListenerAdapter() {
                                @Override
                                public void onAnimationEnd(android.animation.Animator a) {
                                    getPreferences(MODE_PRIVATE).edit()
                                            .putInt("btnX", toX)
                                            .putInt("btnY", toY)
                                            .apply();
                                }
                            });
                            anim.start();
                        } else {
                            v.performClick();
                        }
                        return true;
                    default:
                        return false;
                }
            }
        });

        // 首次进入：贴右边缘、竖向居中
        root.post(() -> {
            FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) menuBtn.getLayoutParams();
            if (lp.leftMargin < 0) {
                lp.leftMargin = Math.max(0, root.getWidth() - btnSize - dp(20));
                lp.topMargin = lp.topMargin > 0 ? lp.topMargin : (root.getHeight() - btnSize) / 2;
                menuBtn.setLayoutParams(lp);
            }
        });

        splashView = buildSplash();
        root.addView(splashView, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        overlayHost.bringToFront();   // 覆盖层永远在启动页之上

        // 让内容画到状态栏下面：否则状态栏那块永远是主题的黑底，换壁纸也不变
        getWindow().setStatusBarColor(android.graphics.Color.TRANSPARENT);
        getWindow().setNavigationBarColor(android.graphics.Color.TRANSPARENT);
        if (android.os.Build.VERSION.SDK_INT >= 30) {
            android.view.WindowInsetsController c = getWindow().getInsetsController();
            if (c != null) {
                c.setSystemBarsAppearance(android.view.WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS,
                        android.view.WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS);
            }
            getWindow().setDecorFitsSystemWindows(false);
        } else {
            getWindow().getDecorView().setSystemUiVisibility(
                    android.view.View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                            | android.view.View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN);
        }
        // edge-to-edge 后键盘不会自动顶起布局，自己按 ime 高度补底部内边距
        if (android.os.Build.VERSION.SDK_INT >= 30) {
            root.setOnApplyWindowInsetsListener((v, insets) -> {
                android.graphics.Insets bars = insets.getInsets(
                        android.view.WindowInsets.Type.systemBars()
                                | android.view.WindowInsets.Type.ime());
                v.setPadding(0, 0, 0, bars.bottom);
                return insets;
            });
        }
        setContentView(root);
        getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        // 这里原来每次启动都 clearCache(true)：换壁纸确实需要清，但每次启动清会把
        // WebView 的缓存存储一起清掉，前端存在里面的东西（比如模型提供商设置）会跟着没。
        // 现在只在换壁纸时清，启动不动。
        configureWeb();
        setExpanded(false);   // 默认只留一条状态栏，需要时点开看日志

        applyPaletteFromDebugImage();
        BridgeServer.wallpaperDir = getFilesDir();
        // Android 13 起通知要运行时申请，不申请的话系统里会显示「未请求任何权限」
        if (android.os.Build.VERSION.SDK_INT >= 33
                && checkSelfPermission("android.permission.POST_NOTIFICATIONS")
                != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, 0x61);
        }
        overlayWindow = new OverlayWindow(this);
        overlayWindow.setOnStop(() -> cancelCurrentTurn());
        startBridge();
        requestOverlayPermissionOnce();
        showLastCrash();
        new Thread(this::boot, "dsh-boot").start();
    }

    /** 前台服务：退到桌面后别被系统回收。 */
    private void startKeepAlive() {
        // Android 13+ 要运行时授权，否则前台服务的通知被隐藏（用户以为没在跑）
        if (android.os.Build.VERSION.SDK_INT >= 33) {
            if (checkSelfPermission("android.permission.POST_NOTIFICATIONS")
                    != android.content.pm.PackageManager.PERMISSION_GRANTED) {
                try {
                    ui(() -> requestPermissions(
                            new String[]{"android.permission.POST_NOTIFICATIONS"}, 0x4453));
                } catch (Exception ignored) {
                }
            }
        }
        try {
            Intent intent = new Intent(this, KeepAliveService.class);
            if (android.os.Build.VERSION.SDK_INT >= 26) startForegroundService(intent);
            else startService(intent);
            appendLog("[service] 守护服务已启动");
        } catch (Exception e) {
            // Android 12+ 在后台启动前台服务会被拒（ForegroundServiceStartNotAllowedException）
            appendLog("[service] 守护服务起不来: " + e);
            main.postDelayed(this::startKeepAlive, 5000);
        }
    }

    /** 起 3090 桥：token 存 files/bridge.token，同时写进容器的 /root/.dsh/.bridge_token。 */
    private void startBridge() {
        bridgeToken = readOrCreateToken();
        writeTokenIntoContainer();
        bridge = new BridgeServer(new BridgeServer.Handler() {
            @Override
            public String onOverlay(String kind, String session, String text) {
                long now = System.currentTimeMillis();
                if ("clear".equals(kind)) {
                    if (session == null || session.isEmpty() || session.equals(overlayOwner)) {
                        if (overlayWindow != null) overlayWindow.hide();
                        overlayOwner = "";
                    }
                    return "OK";
                }
                // 归属仲裁：一个会话占着悬浮条时，别的会话的更新直接丢给 BUSY，
                // 否则两个会话会各写各的，屏幕上文字来回跳。
                if (session != null && !session.isEmpty()) {
                    boolean stale = now - overlayOwnerAt > OVERLAY_OWNER_TTL;
                    if (!session.equals(overlayOwner) && !stale) {
                        return "BUSY";
                    }
                    if (!session.equals(overlayOwner)) {
                        appendLog("[overlay] 会话切换 -> " + session);
                    }
                    overlayOwner = session;
                }
                overlayOwnerAt = now;
                if (overlayWindow == null || !OverlayWindow.canDraw(MainActivity.this)) {
                    appendLog("[overlay] 收到 " + kind + " 但无悬浮窗权限，回 NO_PERMISSION");
                    return "NO_PERMISSION";
                }
                if (appForeground) {
                    // 人就在 App 里看着，别再糊一条条到屏幕顶部挡视线
                    return "OK";
                }
                appendLog("[overlay] 收到 " + kind + " " + (text == null ? 0 : text.length()) + " 字");
                boolean shown;
                if ("done".equals(kind)) {
                    overlayWindow.showDone(session);
                    overlayOwner = "";
                    shown = true;
                } else {
                    shown = overlayWindow.show(session, overlayLabel(kind, text));
                }
                return shown ? "OK" : "NO_PERMISSION";
            }

            @Override
            public void onPluginStates(String loaded, String failed, String pending) {
                appendLog("[bridge] 插件状态 已加载=" + loaded.length() + " 失败=" + failed + " 等待=" + pending);
            }
        }, bridgeToken);
        bridge.start();
        appendLog("[bridge] 3090 已启动，悬浮条权限=" + OverlayWindow.canDraw(this));
        if (!OverlayWindow.canDraw(this)) {
            main.postDelayed(() -> ensureOverlayPermission(true), 1500);
        }
    }

    /** 长按状态栏出的菜单：常用维护动作都收在这里，不占界面。 */
    private void showMenu() {
        appendLog("[menu] open");
        final String[] items = {"会话列表", "终端", "局域网地址", "重启 dsh", "查看日志", "导出备份", "导入备份", "测试悬浮条", "设置", "开源许可"};
        final android.app.Dialog dialog = new android.app.Dialog(this);
        dialog.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE);
        if (dialog.getWindow() != null) {
            dialog.getWindow().setBackgroundDrawableResource(android.R.color.transparent);
            dialog.getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_DIM_BEHIND);
        }
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        android.graphics.drawable.GradientDrawable bg = new android.graphics.drawable.GradientDrawable();
        bg.setColor(Color.parseColor("#F71C1410"));
        bg.setCornerRadius(dp(20));
        bg.setStroke(dp(1), Color.parseColor("#33F7C9D8"));
        card.setBackground(bg);
        card.setPadding(dp(6), dp(6), dp(6), dp(10));
        // 标题（拖动把手）
        LinearLayout titleRow = new LinearLayout(this);
        titleRow.setOrientation(LinearLayout.HORIZONTAL);
        titleRow.setGravity(android.view.Gravity.CENTER_VERTICAL);
        titleRow.setPadding(dp(16), dp(14), dp(16), dp(10));
        TextView title = new TextView(this);
        title.setText("FNDSH");
        title.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 16);
        title.setTextColor(Color.parseColor("#F7C9D8"));
        title.setLetterSpacing(0.04f);
        titleRow.addView(title);
        TextView hint = new TextView(this);
        hint.setText("可拖动");
        hint.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 10);
        hint.setTextColor(Color.parseColor("#8A7B70"));
        LinearLayout.LayoutParams lpHint = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lpHint.leftMargin = dp(10);
        titleRow.addView(hint, lpHint);
        card.addView(titleRow, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        for (int i = 0; i < items.length; i++) {
            final int which = i;
            TextView it = new TextView(this);
            it.setText(items[i]);
            it.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 15);
            it.setTextColor(Color.parseColor("#EDE6E0"));
            it.setPadding(dp(22), dp(14), dp(22), dp(14));
            it.setOnClickListener(v -> {
                dialog.dismiss();
                switch (which) {
                    case 0: showHome(); break;
                    case 1: startActivity(new Intent(this, ShellActivity.class)); break;
                    case 2: showLanAddress(); break;
                    case 3: requestRestart("menu"); break;
                    case 4: showLogPanel(); break;
                    case 5: exportBackup(); break;
                    case 6: importBackup(); break;
                    case 7: testOverlay(); break;
                    case 8: showSettings(); break;
                    default: showNotices(); break;
                }
            });
            card.addView(it, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        }
        dialog.setContentView(card);
        dialog.show();
        if (dialog.getWindow() != null) {
            android.view.Window w = dialog.getWindow();
            w.setLayout(dp(250), android.view.WindowManager.LayoutParams.WRAP_CONTENT);
            w.setGravity(android.view.Gravity.CENTER);
        }
        dragByTitle(dialog, titleRow);
    }
    /** 按住标题栏拖动整个菜单。 */
    private void dragByTitle(final android.app.Dialog dialog, View handle) {
        handle.setOnTouchListener(new View.OnTouchListener() {
            float downX, downY;
            int startX, startY;
            @Override
            public boolean onTouch(View v, android.view.MotionEvent e) {
                android.view.Window w = dialog.getWindow();
                if (w == null) return false;
                android.view.WindowManager.LayoutParams lp =
                        (android.view.WindowManager.LayoutParams) w.getAttributes();
                switch (e.getActionMasked()) {
                    case android.view.MotionEvent.ACTION_DOWN:
                        downX = e.getRawX();
                        downY = e.getRawY();
                        startX = lp.x;
                        startY = lp.y;
                        return true;
                    case android.view.MotionEvent.ACTION_MOVE:
                        lp.x = startX + (int) (e.getRawX() - downX);
                        lp.y = startY + (int) (e.getRawY() - downY);
                        w.setAttributes(lp);
                        return true;
                    default:
                        return false;
                }
            }
        });
    }

    /** 版本号文本。 */
    private String versionText() {
        try {
            android.content.pm.PackageInfo pi = getPackageManager().getPackageInfo(getPackageName(), 0);
            return "v" + pi.versionName;
        } catch (Exception e) {
            return "FNDSH";
        }
    }

    /** 悬浮窗权限是否已给；没给时可引导去系统设置。 */
    private boolean ensureOverlayPermission(boolean jump) {
        boolean ok = android.provider.Settings.canDrawOverlays(this);
        if (!ok && jump) {
            new android.app.AlertDialog.Builder(this, R.style.DshDialog)
                    .setTitle("需要「显示在其他应用上层」")
                    .setMessage("悬浮条要盖在 dsh 界面上，需要这个权限。点「去开启」，打开 FNDSH 的开关即可。")
                    .setPositiveButton("去开启", (d, w) -> openOverlaySettings())
                    .setNegativeButton("稍后", null)
                    .show();
        }
        return ok;
    }

    private void openOverlaySettings() {
        try {
            startActivity(new Intent(
                    android.provider.Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    android.net.Uri.parse("package:" + getPackageName())));
        } catch (Exception e) {
            toast("请手动到 设置→应用→FNDSH→显示在其他应用上层 打开");
        }
    }

    /** 设置面板。 */
    /** 转义成 JS 字符串字面量（用 JSON 的规则，够用）。 */
    private static String jsStr(String v) {
        StringBuilder b = new StringBuilder("\"");
        for (char c : v.toCharArray()) {
            if (c == '"' || c == '\\') b.append('\\').append(c);
            else if (c == 10) b.append("\\n");
            else if (c == 13) b.append("\\r");
            else if (c == '\u2028') b.append("\\u2028");
            else if (c == '\u2029') b.append("\\u2029");
            else b.append(c);
        }
        return b.append('"').toString();
    }

    /** 把当前 palette 变成一段注入脚本：先喂给配色插件，再用内联 !important 兜底。 */
    private String paletteJs() {
        Palette pal = Palette.load(getFilesDir());
        if (pal == null) return "";
        StringBuilder sb = new StringBuilder();
        sb.append(";(function(){try{");
        sb.append("var pair=function(v){return {light:v,dark:v};};");
        sb.append("var T={")
          .append("'--dsw-alias-bg-layer-1':pair('").append(pal.cssBg1()).append("'),")
          .append("'--dsw-alias-bg-layer-2':pair('").append(pal.cssBg2()).append("'),")
          .append("'--dsw-alias-bg-layer-3':pair('").append(pal.cssBg3()).append("'),")
          .append("'--dsw-alias-bg-l1':pair('").append(pal.cssBg1()).append("'),")
          .append("'--dsw-alias-bg-l2':pair('").append(pal.cssBg2()).append("'),")
          .append("'--dsw-alias-bg-l3':pair('").append(pal.cssBg3()).append("'),")
          .append("'--dsw-alias-bg-overlay':pair('").append(pal.cssBgBg()).append("'),")
          .append("'--changes-fill':pair('").append(pal.cssBg1()).append("'),")
          .append("'--changes-hover':pair('").append(pal.cssBg2()).append("'),")
          .append("'--dsw-menu-surface-fill':pair('").append(pal.cssBg2()).append("'),")
          .append("'--dsw-alias-brand-primary':pair('").append(pal.cssAccent()).append("'),")
          .append("'--dsw-alias-brand-text':pair('").append(pal.cssAccentSoft()).append("'),")
          .append("'--dsw-alias-text-1':pair('").append(pal.cssText()).append("'),")
          .append("'--dsw-static-neutral-00':pair('").append(pal.cssNeutral00()).append("'),")
          .append("'--dsw-static-neutral-50':pair('").append(pal.cssBg1()).append("'),")
          .append("'--dsw-static-neutral-100':pair('").append(pal.cssBg2()).append("'),")
          .append("};");
        sb.append("window.__fndshPalette={tokens:T};");
        sb.append("var V={")
          .append("'--fndsh-card':'").append(pal.cssCard()).append("',")
          .append("'--fndsh-card2':'").append(pal.cssCard2()).append("',")
          .append("'--fndsh-panel':'").append(pal.cssPanel()).append("',")
          .append("'--fndsh-veil':'").append(pal.cssVeil()).append("',")
          .append("'--fndsh-accent':'").append(pal.cssAccent()).append("'};");
        sb.append("window.__fndshVars=V;");
        sb.append("var flat={};for(var k in T){flat[k]=T[k].dark;}");
        sb.append("var ALL={};for(var k in flat)ALL[k]=flat[k];for(var k in V)ALL[k]=V[k];");
        // 侧栏/输入栏：直接写元素的内联背景（比样式表里的 !important 更硬）
        // 一份字面色的覆盖样式：不走 CSS 变量，避免被 dsh 重绘内联样式冲掉
        String css = ""
                + ".dshapp-msg{background-color:" + pal.cssCardSoft() + " !important;border-radius:14px !important;}"
                + "[class*=\"sidebarCol\"]{background-color:" + pal.cssCard2() + " !important;}"
                + "[class*=\"k-1LKG_root\"],[class*=\"P3OORG_tabBody\"]{background-color:" + pal.cssBg2() + " !important;}"
                + ".dshapp-msg p,.dshapp-msg li,.dshapp-msg span,.dshapp-msg td{color:" + pal.cssBodyText() + " !important;}"
                + ".dshapp-msg a{color:" + pal.cssAccent() + " !important;}"
                + ".dshapp-msg :not(a):not(a *){color:rgba(242,238,231,0.96) !important;}"
                + ".dshapp-msg pre,.dshapp-msg code{background-color:rgba(0,0,0,0.45) !important;}"
                + ".dshapp-msg svg{color:inherit !important;}";
        sb.append("var PCSS=").append(jsStr(css)).append(";");
        sb.append("var pst=document.getElementById('fndsh-pal');")
          .append("if(!pst){pst=document.createElement('style');pst.id='fndsh-pal';}")
          .append("function insPal(n){var h=document.head||document.documentElement;")
          .append("if(!h){if(n<200)setTimeout(function(){insPal(n+1);},50);return;}")
          .append("if(pst.parentNode!==h)h.appendChild(pst);}")
          .append("insPal(0);");
        sb.append("pst.textContent=PCSS;");
        sb.append("function hoistPal(){try{var h=document.head||document.documentElement;if(h&&h.lastElementChild!==pst)h.appendChild(pst);}catch(e){}}");
        sb.append("hoistPal();setTimeout(hoistPal,900);setInterval(hoistPal,2500);");
        sb.append("var SIDE='").append(pal.cssCard2()).append("',SIDE2='").append(pal.cssCard()).append("';");
        sb.append("function paintSide(){try{var a=document.querySelectorAll('[class*=\"sidebarCol\"]');")
          .append("for(var i=0;i<a.length;i++){a[i].style.setProperty('background-color',i%2?SIDE2:SIDE,'important');}")
          .append("}catch(e){}}");
        sb.append("function paint(){var els=[document.documentElement,document.body];")
          .append("for(var e=0;e<els.length;e++){var el=els[e];if(!el||!el.style)continue;")
          .append("for(var k in ALL){el.style.setProperty(k,ALL[k],'important');}}")
          .append("}");
        // 把还剩的暖色表面（侧栏、输入栏等）按取色结果重刷：只动背景色，不动图片和文字
        sb.append("var BG1='").append(pal.cssBg1()).append("',BG2='").append(pal.cssBg2()).append("';");
        sb.append("function warmTo(){try{var n=0;var all=document.querySelectorAll('div,section,aside,nav,header,footer');")
          .append("for(var i=0;i<all.length&&i<2500;i++){var e=all[i];var cs=getComputedStyle(e);")
          .append("var bg=cs.backgroundColor;if(!bg||bg.indexOf('rgb')<0)continue;")
          .append("var m=bg.match(/[\\d.]+/g);if(!m||m.length<3)continue;")
          .append("var r=+m[0],g=+m[1],b=+m[2],a=m.length>3?+m[3]:1;if(a<0.25)continue;")
          .append("if(cs.backgroundImage&&cs.backgroundImage!=='none')continue;")
          .append("if(!(r>b+6&&r>g+3))continue;")               // 暖色：红明显高于蓝
          .append("var max=Math.max(r,g,b);if(max<24||max>150)continue;")   // 太黑太亮都不算暖表面
          .append("e.style.setProperty('background-color',BG1,'important');n++;}")
          .append("return n;}catch(e){return 0;}}");
        sb.append("warmTo();setTimeout(warmTo,1200);setTimeout(warmTo,2600);setInterval(warmTo,4000);");
        sb.append("paint();paintSide();setTimeout(paint,800);setTimeout(paintSide,800);setTimeout(paint,2200);setTimeout(paintSide,2200);setInterval(paint,3000);setInterval(paintSide,3000);");
        sb.append("}catch(e){console.error('dshapp-pal',e);}})();");
        return sb.toString();
    }

    private static final int REQ_PICK_IMAGE = 0x51;

    /** 把选中的图缩到最长边 1600，存成壁纸。 */
    /**
     * 点灵动岛时取消当前这一轮生成。
     * 走 WebView 内部发请求：dsh 的 API 认同源 cookie，Java 侧裸 POST 只会 401。
     */
    private void cancelCurrentTurn() {
        final String shortId = overlayOwner == null ? "" : overlayOwner;
        if (shortId.isEmpty()) { appendLog("[cancel] 无归属会话，跳过"); return; }
        final WebView w = web;
        if (w == null) return;
        new Thread(() -> {
            String js;
            try (java.io.InputStream in = getAssets().open("cancel-turn.js")) {
                java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
                js = bos.toString("UTF-8");
            } catch (Exception e) {
                appendLog("[cancel] 读取脚本失败 " + e);
                return;
            }
            final String script = "window.__fndshCancelId=" + jsStr(shortId) + ";" + js;
            runOnUiThread(() -> {
                if (w.getParent() == null) return;
                w.evaluateJavascript(script, null);
            });
            appendLog("[cancel] 开始取消 shortId=" + shortId);
        }).start();
    }

    /** 查 GitHub Releases 最新版，比版本号。 */
    /** 语义比较版本号：1.10.0 要大于 1.9.0，别用字符串比。 */
    private static int compareVersion(String a, String b) {
        String[] x = a.split("\\.", -1);
        String[] y = b.split("\\.", -1);
        int n = Math.max(x.length, y.length);
        for (int i = 0; i < n; i++) {
            int p = i < x.length ? parseIntSafe(x[i]) : 0;
            int q = i < y.length ? parseIntSafe(y[i]) : 0;
            if (p != q) return p > q ? 1 : -1;
        }
        return 0;
    }

    private static int parseIntSafe(String v) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < v.length(); i++) {
            char c = v.charAt(i);
            if (c >= '0' && c <= '9') b.append(c); else break;
        }
        try {
            return b.length() == 0 ? 0 : Integer.parseInt(b.toString());
        } catch (Exception e) {
            return 0;
        }
    }

    private void checkUpdate() {
        toast("正在检查…");
        new Thread(() -> {
            try {
                java.net.HttpURLConnection c = (java.net.HttpURLConnection)
                        new java.net.URL("https://api.github.com/repos/Fangnai-byte/FNDSH/releases/latest").openConnection();
                c.setRequestProperty("User-Agent", "fndsh");
                c.setRequestProperty("Accept", "application/vnd.github+json");
                c.setConnectTimeout(6000);
                c.setReadTimeout(6000);
                java.io.InputStream in = c.getInputStream();
                java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
                in.close();
                String json = bos.toString("UTF-8");
                String tag = "";
                java.util.regex.Matcher m = java.util.regex.Pattern
                        .compile("\"tag_name\"\\s*:\\s*\"([^\"]+)\"").matcher(json);
                if (m.find()) tag = m.group(1);
                String html = "";
                java.util.regex.Matcher m2 = java.util.regex.Pattern
                        .compile("\"html_url\"\\s*:\\s*\"([^\"]+)\"").matcher(json);
                if (m2.find()) html = m2.group(1);
                final String fTag = tag.replaceFirst("^v", "");
                final String fHtml = html;
                runOnUiThread(() -> {
                    String cur = versionText();
                    if (fTag.isEmpty()) { toast("查不到最新版本"); return; }
                    if (compareVersion(fTag, cur.replaceFirst("^v", "")) <= 0) { toast("已经是最新版本 " + cur); return; }
                    new android.app.AlertDialog.Builder(this)
                            .setTitle("有新版本")
                            .setMessage("当前 " + cur + "，最新 " + fTag)
                            .setPositiveButton("去下载", (d, w) -> {
                                try {
                                    startActivity(new android.content.Intent(android.content.Intent.ACTION_VIEW,
                                            android.net.Uri.parse(fHtml.isEmpty()
                                                    ? "https://github.com/Fangnai-byte/FNDSH/releases" : fHtml)));
                                } catch (Exception e) {
                                    toast("打不开浏览器");
                                }
                            })
                            .setNegativeButton("稍后", null)
                            .show();
                });
            } catch (Exception e) {
                runOnUiThread(() -> toast("检查失败：" + e.getMessage()));
            }
        }).start();
    }

    /** 生成完成推一条系统通知，点开回到 App。 */
    private void notifyDone(String session) {
        try {
            android.app.NotificationManager nm = getSystemService(android.app.NotificationManager.class);
            if (nm == null) return;
            String ch = "fndsh-done";
            if (android.os.Build.VERSION.SDK_INT >= 26 && nm.getNotificationChannel(ch) == null) {
                android.app.NotificationChannel c = new android.app.NotificationChannel(
                        ch, "生成完成", android.app.NotificationManager.IMPORTANCE_DEFAULT);
                nm.createNotificationChannel(c);
            }
            if (android.os.Build.VERSION.SDK_INT >= 33
                    && checkSelfPermission("android.permission.POST_NOTIFICATIONS")
                    != android.content.pm.PackageManager.PERMISSION_GRANTED) {
                return;
            }
            android.content.Intent it = new android.content.Intent(this, MainActivity.class);
            it.addFlags(android.content.Intent.FLAG_ACTIVITY_SINGLE_TOP | android.content.Intent.FLAG_ACTIVITY_NEW_TASK);
            android.app.PendingIntent pi = android.app.PendingIntent.getActivity(
                    this, 0, it, android.app.PendingIntent.FLAG_UPDATE_CURRENT | android.app.PendingIntent.FLAG_IMMUTABLE);
            String title = (session == null || session.isEmpty()) ? "回复好了" : "回复好了 · " + session;
            android.app.Notification n = new android.app.Notification.Builder(this, ch)
                    .setSmallIcon(android.R.drawable.stat_notify_chat)
                    .setContentTitle(title)
                    .setContentText("点开看内容")
                    .setAutoCancel(true)
                    .setContentIntent(pi)
                    .build();
            nm.notify(1001, n);
        } catch (Exception e) {
            appendLog("[notify] 发通知失败 " + e);
        }
    }

    /** 把当前壁纸存一份到 files/wallpapers/，只留最近 5 张。 */
    private void archiveCurrentWallpaper(java.io.File themed) {
        if (themed == null || !themed.isFile()) return;
        try {
            java.io.File dir = new java.io.File(getFilesDir(), "wallpapers");
            if (!dir.isDirectory() && !dir.mkdirs()) return;
            long ts = System.currentTimeMillis();
            java.io.File dst = new java.io.File(dir, "wallpaper-" + ts + "-" + (ts % 997) + ".jpg");
            try (java.io.FileInputStream in = new java.io.FileInputStream(themed);
                 java.io.FileOutputStream out = new java.io.FileOutputStream(dst)) {
                byte[] buf = new byte[1 << 15];
                int n;
                while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            }
            java.io.File[] all = dir.listFiles();
            if (all != null && all.length > 5) {
                java.util.Arrays.sort(all, (a, b) -> Long.compare(a.lastModified(), b.lastModified()));
                for (int i = 0; i < all.length - 5; i++) all[i].delete();
            }
        } catch (Exception e) {
            appendLog("[palette] 壁纸存档失败 " + e);
        }
    }

    /** 换回上一张壁纸（历史里最新的一份）。 */
    private void restorePreviousWallpaper() {
        java.io.File dir = new java.io.File(getFilesDir(), "wallpapers");
        java.io.File[] all = dir.listFiles();
        if (all == null || all.length == 0) { toast("还没有历史壁纸"); return; }
        java.util.Arrays.sort(all, (a, b) -> Long.compare(b.lastModified(), a.lastModified()));
        java.io.File themed = themeWallpaperFile();
        if (themed == null) { toast("找不到主题壁纸文件"); return; }
        try (java.io.FileInputStream in = new java.io.FileInputStream(all[0]);
             java.io.FileOutputStream out = new java.io.FileOutputStream(themed)) {
            byte[] buf = new byte[1 << 15];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
        } catch (Exception e) {
            toast("恢复失败：" + e);
            return;
        }
        all[0].delete();
        toast("已换回上一张壁纸");
        if (web != null) { web.clearCache(true); web.reload(); }
    }

    /** 主题壁纸的真实路径（rootfs 里插件自带的 assets）。 */
    private java.io.File themeWallpaperFile() {
        java.io.File f = new java.io.File(getFilesDir(),
                "linux/ubuntu/root/.dsh/profiles/web/node_modules/dsh-deepspace-theme/assets/wallpaper-v2.jpg");
        return f.getParentFile() != null && f.getParentFile().isDirectory() ? f : null;
    }

    private static byte[] jpegBytes(android.graphics.Bitmap bmp) {
        java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
        bmp.compress(android.graphics.Bitmap.CompressFormat.JPEG, 88, bos);
        return bos.toByteArray();
    }

    private void saveWallpaper(android.graphics.Bitmap src) {
        try {
            int w = src.getWidth(), h = src.getHeight();
            float scale = Math.min(1f, 1600f / Math.max(w, h));
            android.graphics.Bitmap out = scale < 1f
                    ? android.graphics.Bitmap.createScaledBitmap(src, Math.round(w * scale), Math.round(h * scale), true)
                    : src;
            byte[] jpeg = jpegBytes(out);
            try (java.io.FileOutputStream fo = new java.io.FileOutputStream(
                    new java.io.File(getFilesDir(), "wallpaper.jpg"))) {
                fo.write(jpeg);
            }
            // 直接替换主题自己的壁纸文件，页面按原路径加载，不用额外 CSS
            java.io.File themed = themeWallpaperFile();
            archiveCurrentWallpaper(themed);
            if (themed != null) {
                java.io.File backup = new java.io.File(getFilesDir(), "wallpaper-orig.jpg");
                if (!backup.isFile() && themed.isFile()) {
                    try (java.io.FileInputStream in = new java.io.FileInputStream(themed);
                         java.io.FileOutputStream outB = new java.io.FileOutputStream(backup)) {
                        byte[] buf = new byte[1 << 15];
                        int n;
                        while ((n = in.read(buf)) > 0) outB.write(buf, 0, n);
                    }
                }
                try (java.io.FileOutputStream fo = new java.io.FileOutputStream(themed)) {
                    fo.write(jpeg);
                }
                appendLog("[palette] 壁纸已替换 " + themed.getAbsolutePath());
            }
        } catch (Exception e) {
            appendLog("[palette] 壁纸保存失败 " + e);
        }
    }

    /** 调试用：files/palette-test.jpg 存在时直接取色（方便 adb 验证，不影响正常流程）。 */
    private void applyPaletteFromDebugImage() {
        java.io.File src = new java.io.File(getFilesDir(), "palette-test.jpg");
        if (!src.isFile()) return;
        try {
            android.graphics.Bitmap bmp = android.graphics.BitmapFactory.decodeFile(src.getAbsolutePath());
            if (bmp == null) return;
            Palette pal = Palette.fromBitmap(bmp);
            pal.save(getFilesDir());
            saveWallpaper(bmp);
            appendLog("[palette] 调试取色 bg1=" + String.format(java.util.Locale.US, "%08x", pal.bg1)
                    + " accent=" + String.format(java.util.Locale.US, "%08x", pal.accent));
            src.renameTo(new java.io.File(getFilesDir(), "palette-test.done.jpg"));
        } catch (Exception e) {
            appendLog("[palette] 调试取色失败 " + e);
        }
    }

    private void pickImageForPalette() {
        try {
            Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            intent.addCategory(Intent.CATEGORY_OPENABLE);
            intent.setType("image/*");
            startActivityForResult(intent, REQ_PICK_IMAGE);
        } catch (Exception e) {
            toast("打不开相册：" + e);
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        // 网页里的 <input type=file>：走完必须回填 fileCallback，否则 WebView 永远等
        if (requestCode == REQUEST_FILE) {
            final android.webkit.ValueCallback<android.net.Uri[]> cb = fileCallback;
            fileCallback = null;
            if (cb == null) return;
            android.net.Uri[] uris = null;
            if (resultCode == RESULT_OK && data != null) {
                if (data.getClipData() != null) {
                    int n = data.getClipData().getItemCount();
                    uris = new android.net.Uri[n];
                    for (int i = 0; i < n; i++) uris[i] = data.getClipData().getItemAt(i).getUri();
                } else if (data.getData() != null) {
                    uris = new android.net.Uri[]{data.getData()};
                }
            }
            cb.onReceiveValue(uris);
            return;
        }
        // 导入备份
        if (requestCode == REQUEST_RESTORE) {
            if (resultCode == RESULT_OK && data != null && data.getData() != null) {
                restoreFrom(data.getData());
            } else {
                appendLog("[backup] 取消选择");
            }
            return;
        }
        if (requestCode != REQ_PICK_IMAGE) return;
        if (resultCode != RESULT_OK || data == null) {
            toast("没有选择图片");
            return;
        }
        // 修 5：解码放后台，云端 URI 走网络会卡主线程
        final android.net.Uri picked = data.getData();
        new Thread(() -> {
            android.graphics.Bitmap bmp = null;
            try {
                bmp = decodeScaled(picked, 2400);
            } catch (Exception e) {
                appendLog("[picked] 解码失败 " + e);
            }
            final android.graphics.Bitmap fb = bmp;
            runOnUiThread(() -> {
                if (fb == null) { toast("读不出这张图"); return; }
                confirmWallpaper(fb);
            });
        }, "pick-decode").start();
    }

    /** 选完图先给一个可裁切的选框，确认了才换壁纸。 */
    /** 按最长边采样解码，超大图先缩下来。 */
    /** 按 EXIF 把方向摆正，否则竖拍照片在预览里是横的。 */
    private android.graphics.Bitmap applyExifRotation(android.net.Uri uri, android.graphics.Bitmap bmp) {
        if (bmp == null) return null;
        try (java.io.InputStream in = getContentResolver().openInputStream(uri)) {
            android.media.ExifInterface exif = new android.media.ExifInterface(in);
            int o = exif.getAttributeInt(android.media.ExifInterface.TAG_ORIENTATION, 1);
            android.graphics.Matrix m = new android.graphics.Matrix();
            switch (o) {
                case 6: m.postRotate(90); break;
                case 3: m.postRotate(180); break;
                case 8: m.postRotate(270); break;
                case 2: m.postScale(-1, 1); break;
                case 5: m.postRotate(90); m.postScale(-1, 1); break;
                case 7: m.postRotate(270); m.postScale(-1, 1); break;
                case 4: m.postScale(1, -1); break;
                default: return bmp;
            }
            android.graphics.Bitmap rotated = android.graphics.Bitmap.createBitmap(
                    bmp, 0, 0, bmp.getWidth(), bmp.getHeight(), m, true);
            if (rotated != bmp) bmp.recycle();
            return rotated;
        } catch (Exception e) {
            return bmp;
        }
    }

    private android.graphics.Bitmap decodeScaled(android.net.Uri uri, int maxSide) {
        try {
            android.graphics.BitmapFactory.Options o = new android.graphics.BitmapFactory.Options();
            o.inJustDecodeBounds = true;
            try (java.io.InputStream in = getContentResolver().openInputStream(uri)) {
                android.graphics.BitmapFactory.decodeStream(in, null, o);
            }
            int sample = 1;
            while (Math.max(o.outWidth, o.outHeight) / sample > maxSide) sample *= 2;
            android.graphics.BitmapFactory.Options o2 = new android.graphics.BitmapFactory.Options();
            o2.inSampleSize = sample;
            android.graphics.Bitmap bmp;
            try (java.io.InputStream in = getContentResolver().openInputStream(uri)) {
                bmp = android.graphics.BitmapFactory.decodeStream(in, null, o2);
            }
            return applyExifRotation(uri, bmp);
        } catch (Exception e) {
            appendLog("[palette] 解码失败 " + e);
            return null;
        }
    }

    private void confirmWallpaper(android.graphics.Bitmap bmp) {
        android.util.DisplayMetrics dm = getResources().getDisplayMetrics();
        float aspect = dm.widthPixels / (float) dm.heightPixels;   // 跟着设备屏幕比例
        CropView cropView = new CropView(this, bmp, aspect);
        // 预览框本身也按屏幕比例，平板和手机都合适
        int screenW = dm.widthPixels, screenH = dm.heightPixels;
        int w = (int) (screenW * 0.86f);
        int h = (int) (w / aspect);
        int cap = (int) (screenH * 0.62f);
        if (h > cap) { h = cap; w = (int) (h * aspect); }
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(w, h);
        lp.gravity = android.view.Gravity.CENTER_HORIZONTAL;
        lp.setMargins(0, dp(10), 0, 0);

        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.addView(cropView, lp);

        TextView tip = new TextView(this);
        tip.setText("方框比例跟屏幕一致，拖动挪位置，四角等比缩放");
        tip.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 12);
        tip.setTextColor(Color.parseColor("#B5A79D"));
        tip.setPadding(dp(4), dp(8), dp(4), dp(2));
        box.addView(tip);

        new android.app.AlertDialog.Builder(this)
                .setTitle("选好要保留的部分")
                .setView(box)
                .setPositiveButton("就用这块", (d, wv) -> {
                    // 裁切要 allocate 一张新位图，挪到后台做，避免点下去卡一帧
                    new Thread(() -> {
                        android.graphics.Bitmap out = null;
                        try {
                            out = cropView.crop();
                        } catch (Exception e) {
                            appendLog("[palette] 裁切失败 " + e);
                        }
                        if (out != null) applyWallpaper(out);
                    }).start();
                })
                .setNegativeButton("重选", (d, wv) -> pickImageForPalette())
                .show();
    }

    private void applyWallpaper(android.graphics.Bitmap bmp) {
        new Thread(() -> {
            try {
                Palette pal = Palette.fromBitmap(bmp);
                pal.save(getFilesDir());
                saveWallpaper(bmp);
                appendLog("[palette] 取色完成 bg1=" + String.format(java.util.Locale.US, "%08x", pal.bg1)
                        + " accent=" + String.format(java.util.Locale.US, "%08x", pal.accent));
                runOnUiThread(() -> {
                    toast("壁纸和配色已更新，正在刷新");
                    if (web != null) {
                        web.clearCache(true);
                        web.reload();
                    }
                    closeOverlay();
                });
            } catch (Exception e) {
                appendLog("[palette] 失败 " + e);
                runOnUiThread(() -> toast("取色失败：" + e));
            }
        }).start();
    }

    /** 权限中心：把三项容易被系统挡住的能力集中到这里，每项一个跳转。 */
    /** 编辑 files/env.local：每行 KEY=VALUE，重启 dsh 后注入进程环境。 */
    /** 问卷题干诊断：沿祖先链输出高度/display/注入样式/命中规则。 */
    private void dumpQuestion() {
        if (web == null) { toast("页面还没起来"); return; }
        appendLog("[qcard] 扫描题干祖先链");
        String js = "(function(){try{"
                + "var card=document.querySelector('[data-question-key]');"
                + "var el=card&&card.querySelector('[class*=\"_title\"]');"
                + "if(!el)return 'NO_TITLE';"
                + "var rows=[];var n=el;"
                + "for(var i=0;n&&i<6;i++,n=n.parentElement){var cs=getComputedStyle(n);var r=n.getBoundingClientRect();"
                + "rows.push({i:i,tag:n.tagName,c:String(n.className).slice(0,32),h:Math.round(r.height),"
                + "d:cs.display,ht:cs.height,mh:cs.minHeight,xh:cs.maxHeight,lh:cs.lineHeight,fs:cs.fontSize,"
                + "ov:cs.overflow,fx:cs.flex,pos:cs.position,cont:cs.contain,boxes:n.getClientRects().length});}"
                + "var inj=!!document.getElementById('dshapp-qtitle-css');"
                + "var rules=[];"
                + "try{var sh=document.styleSheets;for(var s2=0;s2<sh.length;s2++){var rs=null;"
                + "try{rs=sh[s2].cssRules;}catch(e){continue;}if(!rs)continue;"
                + "for(var k=0;k<rs.length;k++){var t=rs[k].cssText||'';if(t.indexOf('_title')>=0)rules.push(t.slice(0,120));}}}catch(e){}"
                + "return JSON.stringify({inj:inj,rules:rules.slice(0,6),chain:rows});"
                + "}catch(e){return 'ERR:'+e.message;}})()";
        web.evaluateJavascript(js, v -> {
            String t = v == null ? "null" : v;
            if (t.length() > 2500) t = t.substring(0, 2500) + "…";
            appendLog("[qcard] " + t.replace("\\n", " "));
        });
        toast("已扫描，看运行日志");
    }

    /** 抓一次 /dsh-balance-panel 的响应，打到日志里，用来判断面板到底返回了什么。 */
    /** 同步抓一次 /dsh-balance-panel 的响应（诊断用，阻塞可接受）。 */
    private void dumpBalance() {
        if (web == null) { toast("页面还没起来"); return; }
        appendLog("[balance] 开始抓取面板数据");
        String js = "(function(){try{"
                + "var x=new XMLHttpRequest();"
                + "x.open('GET','/dsh-balance-panel',false);"
                + "x.send(null);"
                + "return 'HTTP '+x.status+' '+x.responseText.slice(0,1500);"
                + "}catch(e){return 'ERR:'+e.message;}})()";
        web.evaluateJavascript(js, v -> {
            String t = v == null ? "(null)" : v;
            if (t.length() > 1600) t = t.substring(0, 1600) + "…";
            appendLog("[balance] " + t.replace("\\n", " "));
        });
        toast("已抓取，看运行日志");
    }

    /** 模型提供商：列出 cordis.patch.yml 里 llm-pi-ai 的 providers，可增可删。 */    /** 模型提供商：列出 cordis.patch.yml 里 llm-pi-ai 的 providers，可增可删。 */
    private TextView label(String text) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 12f);
        tv.setTextColor(Color.parseColor("#B5A79D"));
        tv.setPadding(0, dp(8), 0, dp(2));
        return tv;
    }

    /** 官方 DeepSeek 插件用的凭证条目名，配置里没写就是 DEEPSEEK_API_KEY。 */
    /**
     * 官方 DeepSeek 的凭证条目名。只看它自己那段配置（id: llm-deepseek-api-key），
     * 不能全文抓第一个 apiKeyEnv —— 第三方 provider 的也会被抓到。
     */
    private String readOfficialApiKeyRef(java.io.File root) {
        try {
            java.io.File f = ModelProviders.patchFile(root);
            if (f.isFile()) {
                java.util.List<String> lines = java.nio.file.Files.readAllLines(f.toPath(),
                        java.nio.charset.StandardCharsets.UTF_8);
                boolean inDeepseek = false;
                for (String raw : lines) {
                    String t = raw.trim();
                    if (t.startsWith("- id:")) {
                        inDeepseek = t.contains("deepseek") && !t.contains("pi-ai");
                        continue;
                    }
                    if (inDeepseek && t.startsWith("apiKeyEnv:")) {
                        String v = t.substring(10).trim();
                        if (!v.isEmpty()) return v;
                    }
                }
            }
        } catch (Exception ignored) { }
        return "DEEPSEEK_API_KEY";
    }

    private void showProviders() {
        java.io.File root = Bootstrap.rootfs(getApplicationContext());
        java.util.List<ModelProviders.Provider> list = ModelProviders.list(root);

        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(6), dp(6), dp(6), dp(18));

        // 官方 DeepSeek：配置在 dsh-llm-deepseek-api-key 插件里，不在 llm-pi-ai 的 providers，
        // 所以不出现在上面的列表里。它不可删（删了模型就没了），但密钥可以改。
        final String officialRef = readOfficialApiKeyRef(root);
        box.addView(settingsRow("官方 DeepSeek",
                "凭证条目 " + officialRef + " · 点这里改密钥",
                "#B5A79D",
                v -> {
                    final android.widget.EditText et = new android.widget.EditText(this);
                    et.setHint("sk-...");
                    new android.app.AlertDialog.Builder(this)
                            .setTitle("DeepSeek 密钥")
                            .setMessage("写入 .credentials.yaml 的 " + officialRef + " 条目")
                            .setView(et)
                            .setPositiveButton("保存并重启", (d, w) -> {
                                String key = et.getText().toString().trim();
                                if (key.isEmpty()) { toast("密钥为空"); return; }
                                writeSecret(officialRef, key);
                                toast("已保存，重启 dsh");
                                requestRestart("deepseek-key");
                            })
                            .setNegativeButton("取消", null)
                            .show();
                }));

        if (list.isEmpty()) {
            TextView empty = new TextView(this);
            empty.setText("还没有配置提供商 · 点下面「新增」或进 dsh 网页里加");
            empty.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 12.5f);
            empty.setTextColor(Color.parseColor("#8A7B70"));
            empty.setPadding(dp(14), dp(16), dp(14), dp(16));
            box.addView(empty);
        }
        for (final ModelProviders.Provider pv : list) {
            box.addView(settingsRow(pv.displayName == null || pv.displayName.isEmpty() ? pv.key : pv.displayName,
                    (pv.baseURL == null ? "" : pv.baseURL)
                            + (pv.modelIds.isEmpty() ? "" : "  ·  " + pv.modelIds.get(0)),
                    "#B5A79D",
                    v -> new android.app.AlertDialog.Builder(this)
                            .setTitle(pv.key)
                            .setMessage("地址：" + pv.baseURL + "\n协议：" + pv.api
                                    + "\n密钥变量：" + pv.apiKeyEnv
                                    + "\n模型：" + (pv.modelIds.isEmpty() ? "—" : String.join(", ", pv.modelIds)))
                            .setPositiveButton("删除", (d, w) -> {
                                if (ModelProviders.remove(root, pv.key)) {
                                    toast("已删除，重启后生效");
                                    requestRestart("provider-del");
                                } else {
                                    toast("删除失败");
                                }
                            })
                            .setNegativeButton("关闭", null)
                            .show()));
        }

        box.addView(settingsRow("新增提供商", "填地址、密钥、模型名", "#8FCB9B",
                v -> addProviderDialog(root)));

        ScrollView sv = new ScrollView(this);
        sv.addView(box);
        openOverlay(panelShell("模型提供商", sv));
    }

    private void addProviderDialog(java.io.File root) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(18), dp(12), dp(18), dp(4));

        final android.widget.EditText etKey = new android.widget.EditText(this);
        etKey.setHint("key 比如 mysf");
        final android.widget.EditText etName = new android.widget.EditText(this);
        etName.setHint("显示名 比如 DeepSeek-V4");
        final android.widget.EditText etUrl = new android.widget.EditText(this);
        etUrl.setHint("https://api.example.com/v1");
        final android.widget.EditText etModel = new android.widget.EditText(this);
        etModel.setHint("模型 id（可手填，也可点下面按钮多选）");
        final java.util.List<String> chosenModels = new java.util.ArrayList<>();
        final android.widget.EditText etSecret = new android.widget.EditText(this);
        etSecret.setHint("密钥（可空，之后再填）");

        box.addView(label("标识")); box.addView(etKey);
        box.addView(label("显示名")); box.addView(etName);
        box.addView(label("接口地址")); box.addView(etUrl);
        final String[] apis = {"openai-completions", "openai-responses",
                "anthropic-messages", "google-generative-ai", "google-vertex"};
        final android.widget.Spinner spApi = new android.widget.Spinner(this);
        android.widget.ArrayAdapter<String> ad = new android.widget.ArrayAdapter<>(this,
                android.R.layout.simple_spinner_dropdown_item, apis);
        spApi.setAdapter(ad);
        box.addView(label("协议")); box.addView(spApi);
        box.addView(label("模型 id")); box.addView(etModel);
        android.widget.Button btnModels = new android.widget.Button(this);
        btnModels.setText("获取模型列表");
        btnModels.setAllCaps(false);
        box.addView(btnModels);
        box.addView(label("密钥")); box.addView(etSecret);

        btnModels.setOnClickListener(v -> {
            String url = etUrl.getText().toString().trim();
            String key = etKey.getText().toString().trim().isEmpty()
                    ? etSecret.getText().toString().trim()
                    : etSecret.getText().toString().trim();
            if (url.isEmpty()) { toast("先填接口地址"); return; }
            toast("正在拉取模型列表…");
            new Thread(() -> {
                java.util.List<String> ids = fetchModelIds(url, key);
                runOnUiThread(() -> {
                    if (ids.isEmpty()) { toast("没取到模型，检查地址和密钥"); return; }
                    final String[] arr = ids.toArray(new String[0]);
                    final boolean[] checked = new boolean[arr.length];
                    // 回填已选中的
                    for (int i = 0; i < arr.length; i++) {
                        checked[i] = chosenModels.contains(arr[i]);
                    }
                    new android.app.AlertDialog.Builder(this)
                            .setTitle("选择模型（可多选 · 共 " + arr.length + "）")
                            .setMultiChoiceItems(arr, checked, (d, which, isChecked) -> checked[which] = isChecked)
                            .setPositiveButton("确定", (d, w) -> {
                                chosenModels.clear();
                                for (int i = 0; i < arr.length; i++) {
                                    if (checked[i]) chosenModels.add(arr[i]);
                                }
                                if (chosenModels.isEmpty()) {
                                    toast("没有选中模型");
                                } else if (chosenModels.size() == 1) {
                                    etModel.setText(chosenModels.get(0));
                                } else {
                                    etModel.setText("已选 " + chosenModels.size() + " 个模型");
                                }
                            })
                            .setNeutralButton("全选", (d, w) -> {
                                chosenModels.clear();
                                for (String id : arr) chosenModels.add(id);
                                etModel.setText("已选 " + chosenModels.size() + " 个模型");
                            })
                            .setNegativeButton("取消", null)
                            .show();
                });
            }, "fetch-models").start();
        });

        new android.app.AlertDialog.Builder(this)
                .setTitle("新增提供商")
                .setView(new ScrollView(this) {{ addView(box); }})
                .setPositiveButton("保存并重启", (d, w) -> {
                    ModelProviders.Provider pv = new ModelProviders.Provider();
                    pv.key = etKey.getText().toString().trim();
                    pv.displayName = etName.getText().toString().trim();
                    pv.baseURL = etUrl.getText().toString().trim();
                    if (!chosenModels.isEmpty()) {
                        pv.modelIds.addAll(chosenModels);
                    } else {
                        String m = etModel.getText().toString().trim();
                        if (!m.isEmpty()) pv.modelIds.add(m);
                    }
                    pv.api = (String) spApi.getSelectedItem();
                    pv.apiKeyEnv = pv.key.isEmpty() ? "" :
                            pv.key.toUpperCase(java.util.Locale.US).replaceAll("[^A-Z0-9]", "_") + "_API_KEY";
                    if (pv.key.isEmpty() || pv.baseURL.isEmpty()) {
                        toast("标识和地址必填");
                        return;
                    }
                    String secret = etSecret.getText().toString().trim();
                    if (!secret.isEmpty()) writeSecret(pv.apiKeyEnv, secret);
                    if (ModelProviders.upsert(root, pv)) {
                        toast("已保存，重启 dsh");
                        requestRestart("provider-add");
                    } else {
                        toast("写入失败");
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    /** GET {base}/models，取出 data[].id。只用于让用户挑模型名。 */
    private java.util.List<String> fetchModelIds(String baseURL, String key) {
        java.util.List<String> out = new java.util.ArrayList<>();
        try {
            String u = baseURL.replaceAll("/+$", "");
            if (!u.endsWith("/models")) u = u + "/models";
            java.net.HttpURLConnection c = (java.net.HttpURLConnection)
                    new java.net.URL(u).openConnection();
            c.setRequestMethod("GET");
            c.setConnectTimeout(8000);
            c.setReadTimeout(15000);
            if (!key.isEmpty()) c.setRequestProperty("Authorization", "Bearer " + key);
            c.setRequestProperty("Accept", "application/json");
            java.io.InputStream in = c.getInputStream();
            java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
            in.close();
            org.json.JSONObject j = new org.json.JSONObject(bos.toString("UTF-8"));
            org.json.JSONArray data = j.optJSONArray("data");
            if (data == null) data = j.optJSONArray("models");
            if (data != null) {
                for (int i = 0; i < data.length(); i++) {
                    Object o = data.opt(i);
                    if (o instanceof org.json.JSONObject) {
                        String id = ((org.json.JSONObject) o).optString("id", "");
                        if (id.isEmpty()) id = ((org.json.JSONObject) o).optString("name", "");
                        if (!id.isEmpty()) out.add(id);
                    } else if (o != null) {
                        out.add(String.valueOf(o));
                    }
                }
            }
        } catch (Exception e) {
            appendLog("[models] 拉取失败 " + e);
        }
        return out;
    }

    /** 把密钥写进 .credentials.yaml 的 refs（合并，不覆盖别的条目）。 */
    /**
     * 写密钥：读出现有 refs，改一条，整体重建。
     * 之前用"字符串里有没有 refs:"判断，容易写出两个 refs 块，dsh 解析直接失败。
     */
    /**
     * 改一个凭证：只动 refs 段里对应的那一行，其余内容（尤其 records 段）原样保留。
     * records 的键必须是 "<scope>/<id>"，把它和 refs 混在一起会让 dsh 解析失败。
     */
    /**
     * 不再写 .credentials.yaml。
     * 那个文件由 dsh 自己维护（带锁、0600、records 是嵌套映射），
     * App 直接改会把它写坏，导致 credentials 插件不加载、十几个插件起不来。
     * 密钥请在 dsh 界面里填。
     */
    /**
     * 改写 .credentials.yaml 的一个 refs 条目。
     * 写之前先停 dsh —— 它自己也在写这个文件，并发会写出半截 records。
     */
    /**
     * 把密钥写进 refs 段。
     * 只做单行编辑：找到 `refs:` 那一行，段内同名键就替换，没有就追加在段末；
     * 其它内容（尤其 records 段的嵌套映射）一个字节都不动。
     * 写完把文件权限收回 0600 —— dsh 会拒绝 group/other 可读的凭证文件。
     */
    private void writeSecret(String envName, String secret) {
        try {
            // dsh 自己也在写这个文件，先停一下再改，避免半截状态
            try {
                if (dsh != null && dsh.isRunning()) dsh.stopAndWait(8000);
            } catch (Exception ignored) { }
            java.io.File root = Bootstrap.rootfs(getApplicationContext());
            java.io.File dir = new java.io.File(root, "root/.dsh");
            if (!dir.isDirectory() && !dir.mkdirs()) return;
            java.io.File yml = new java.io.File(dir, ".credentials.yaml");

            java.util.List<String> lines = new java.util.ArrayList<>();
            if (yml.isFile()) {
                lines.addAll(java.nio.file.Files.readAllLines(yml.toPath(),
                        java.nio.charset.StandardCharsets.UTF_8));
            }
            boolean hasVersion = false;
            int refsAt = -1;
            for (int i = 0; i < lines.size(); i++) {
                String t = lines.get(i).trim();
                if (t.startsWith("version:")) hasVersion = true;
                if (t.equals("refs:")) refsAt = i;
            }
            if (!hasVersion) lines.add(0, "version: 1");
            if (refsAt < 0) {
                lines.add("refs:");
                refsAt = lines.size() - 1;
            }
            // refs 段的范围：refsAt+1 起，到下一个不缩进的非空行为止
            int end = refsAt + 1;
            int hit = -1;
            while (end < lines.size()) {
                String raw = lines.get(end);
                String t = raw.trim();
                if (!t.isEmpty() && !raw.startsWith(" ")) break;
                if (t.startsWith(envName + ":")) hit = end;
                end++;
            }
            String line = "  " + envName + ": " + secret;
            if (hit >= 0) lines.set(hit, line);
            else lines.add(refsAt + 1, line);

            java.nio.file.Files.write(yml.toPath(),
                    String.join("\n", lines).getBytes(java.nio.charset.StandardCharsets.UTF_8));
            try {
                java.util.Set<java.nio.file.attribute.PosixFilePermission> perms =
                        java.util.EnumSet.of(java.nio.file.attribute.PosixFilePermission.OWNER_READ,
                                java.nio.file.attribute.PosixFilePermission.OWNER_WRITE);
                java.nio.file.Files.setPosixFilePermissions(yml.toPath(), perms);
            } catch (Exception ignored) { }
            appendLog("[cred] " + envName + " 已" + (hit >= 0 ? "更新" : "写入"));
        } catch (Exception e) {
            appendLog("[cred] 写密钥失败 " + e);
        }
    }

    private void editEnvLocal() {
        java.io.File f = new java.io.File(getFilesDir(), "env.local");
        String cur = "";
        try {
            if (f.isFile()) {
                cur = new String(java.nio.file.Files.readAllBytes(f.toPath()),
                        java.nio.charset.StandardCharsets.UTF_8);
            }
        } catch (Exception ignored) { }
        final android.widget.EditText et = new android.widget.EditText(this);
        et.setText(cur);
        et.setHint("DEEPSEEK_API_KEY=sk-xxx");
        et.setMinLines(5);
        new android.app.AlertDialog.Builder(this)
                .setTitle("环境变量")
                .setView(et)
                .setPositiveButton("保存并重启 dsh", (d, w) -> {
                    try {
                        String text = et.getText().toString();
                        java.nio.file.Files.write(f.toPath(),
                                text.getBytes(java.nio.charset.StandardCharsets.UTF_8));
                        // dsh 认的是 ~/.dsh/.credentials.yaml，环境变量只能到进程级，未必被用到
                        syncCredential(text);
                        toast("已保存，正在重启 dsh");
                        requestRestart("env");
                    } catch (Exception e) {
                        toast("保存失败：" + e);
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    /** 权限中心：三项各一行，点哪行走哪条的跳转。 */
    /** 把 env.local 里的 DEEPSEEK_API_KEY 同步进 dsh 的凭证文件。 */
    private void syncCredential(String envText) {
        try {
            String key = null;
            for (String raw : envText.split("\n")) {
                String line = raw.trim();
                if (line.startsWith("#")) continue;
                int eq = line.indexOf('=');
                if (eq <= 0) continue;
                if ("DEEPSEEK_API_KEY".equals(line.substring(0, eq).trim())) {
                    key = line.substring(eq + 1).trim();
                }
            }
            if (key == null || key.isEmpty()) {
                appendLog("[cred] env.local 里没有 DEEPSEEK_API_KEY");
                return;
            }
            java.io.File root = Bootstrap.rootfs(getApplicationContext());
            java.io.File dir = new java.io.File(root, "root/.dsh");
            if (!dir.isDirectory() && !dir.mkdirs()) return;
            java.io.File yml = new java.io.File(dir, ".credentials.yaml");
            // 合并而不是覆盖：dsh 自己也可能往 refs 里写别的条目
            java.util.List<String> keep = new java.util.ArrayList<>();
            boolean hasVersion = false, hasKeyLine = false;
            if (yml.isFile()) {
                for (String raw : java.nio.file.Files.readAllLines(yml.toPath(),
                        java.nio.charset.StandardCharsets.UTF_8)) {
                    String line = raw;
                    if (line.trim().startsWith("version:")) { hasVersion = true; keep.add(line); continue; }
                    if (line.contains("DEEPSEEK_API_KEY:")) { keep.add("  DEEPSEEK_API_KEY: " + key); hasKeyLine = true; continue; }
                    if (line.contains("${key}")) continue;
                    keep.add(line);
                }
            }
            StringBuilder body = new StringBuilder();
            if (!hasVersion) body.append("version: 1\n");
            if (keep.isEmpty()) body.append("refs:\n");
            for (String line : keep) body.append(line).append('\n');
            if (!hasKeyLine) {
                if (!body.toString().contains("refs:")) body.append("refs:\n");
                body.append("  DEEPSEEK_API_KEY: ").append(key).append('\n');
            }
            java.nio.file.Files.write(yml.toPath(), body.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
            appendLog("[cred] 凭证已写入 " + yml.getAbsolutePath());
        } catch (Exception e) {
            appendLog("[cred] 写凭证失败 " + e);
        }
    }

    private void showPermissionCenter() {
        boolean overlay = ensureOverlayPermission(false);
        boolean notify = android.os.Build.VERSION.SDK_INT < 33
                || checkSelfPermission("android.permission.POST_NOTIFICATIONS")
                == android.content.pm.PackageManager.PERMISSION_GRANTED;
        boolean battery = true;
        try {
            android.os.PowerManager pm = getSystemService(android.os.PowerManager.class);
            battery = pm != null && pm.isIgnoringBatteryOptimizations(getPackageName());
        } catch (Exception ignored) { }

        LinearLayout list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        list.setPadding(dp(6), dp(6), dp(6), dp(20));

        list.addView(settingsRow("悬浮窗",
                overlay ? "已允许 · 顶部那颗灵动岛要用" : "未允许 · 点这里去开",
                overlay ? "#8FCB9B" : "#F2A08C",
                v -> {
                    try {
                        openOverlaySettings();
                    } catch (Exception e) {
                        appendLog("[perm] 悬浮窗设置打不开 " + e);
                        openAppDetails();
                    }
                }));

        list.addView(settingsRow("通知",
                notify ? "已允许" : "未允许 · 点这里去开",
                notify ? "#8FCB9B" : "#F2A08C",
                v -> openNotificationSettings()));

        list.addView(settingsRow("后台保活",
                battery ? "已加入电池优化白名单" : "未加入 · 锁屏后容易被杀",
                battery ? "#8FCB9B" : "#F2A08C",
                v -> openBatterySettings()));

        list.addView(settingsRow("回到 dsh 界面", "关掉这个面板", "#B5A79D",
                v -> closeOverlay()));

        ScrollView sv = new ScrollView(this);
        sv.addView(list);
        openOverlay(panelShell("权限", sv));
    }

    private void openNotificationSettings() {
        try {
            if (android.os.Build.VERSION.SDK_INT >= 33
                    && checkSelfPermission("android.permission.POST_NOTIFICATIONS")
                    != android.content.pm.PackageManager.PERMISSION_GRANTED) {
                requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, 0x62);
                return;
            }
            android.content.Intent i = new android.content.Intent(
                    android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS);
            i.putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, getPackageName());
            i.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(i);
            appendLog("[perm] 已跳通知设置");
        } catch (Exception e) {
            appendLog("[perm] 通知设置打不开 " + e);
            openAppDetails();
        }
    }

    /**
     * 后台保活：优先弹「是否忽略电池优化」的应用级授权框（不跳厂商设置页，避免白屏），
     * 弹不出来再退到应用详情页。
     */
    private void openBatterySettings() {
        String pkg = getPackageName();
        try {
            android.content.Intent i = new android.content.Intent(
                    android.provider.Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS);
            i.setData(android.net.Uri.parse("package:" + pkg));
            i.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(i);
            appendLog("[perm] 已请求忽略电池优化");
            return;
        } catch (Exception e) {
            appendLog("[perm] 授权框打不开 " + e);
        }
        try {
            android.content.Intent i = new android.content.Intent(
                    android.provider.Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS);
            i.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(i);
            appendLog("[perm] 已跳电池优化列表");
            return;
        } catch (Exception e) {
            appendLog("[perm] 电池列表打不开 " + e);
        }
        openAppDetails();
    }

    private void openAppDetails() {
        try {
            android.content.Intent i = new android.content.Intent(
                    android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS);
            i.setData(android.net.Uri.parse("package:" + getPackageName()));
            i.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(i);
        } catch (Exception e) {
            toast("打不开应用详情页");
        }
    }

    private void showSettings() {
        LinearLayout list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        list.setPadding(dp(6), dp(6), dp(6), dp(20));

        boolean ok = ensureOverlayPermission(false);
        list.addView(settingsRow("悬浮条",
                ok ? "已授权「显示在其他应用上层」" : "未授权，点这里去开启",
                ok ? "#8FCB9B" : "#F2A08C",
                v -> { if (!ensureOverlayPermission(true)) openOverlaySettings(); }));

        list.addView(settingsRow("测试悬浮条", "发一条测试消息，看是否显示", "#B5A79D",
                v -> testOverlay()));
        Palette cur = Palette.load(getFilesDir());
        list.addView(settingsRow("更换壁纸",
                cur == null ? "选一张照片当背景，配色也跟着变" : "已换过，再选一张可替换",
                cur == null ? "#B5A79D" : "#8FCB9B",
                v -> pickImageForPalette()));
        list.addView(settingsRow("换回上一张壁纸", "历史里最多留 5 张", "#B5A79D",
                v -> restorePreviousWallpaper()));
        list.addView(settingsRow("局域网地址", "让电脑或平板访问这台手机上的 dsh", "#B5A79D",
                v -> showLanAddress()));
        list.addView(settingsRow("回到 dsh 界面", "关掉这个面板", "#B5A79D",
                v -> closeOverlay()));
        list.addView(settingsRow("提问诊断", "跑一次问句元素样式检查，结果进日志", "#B5A79D",
                v -> dumpQuestion()));
        list.addView(settingsRow("余额诊断", "抓一次面板返回的原始数据到日志", "#B5A79D",
                v -> dumpBalance()));
        list.addView(settingsRow("模型提供商", "增删 dsh 的模型接口，不用进网页", "#B5A79D",
                v -> showProviders()));
        list.addView(settingsRow("自定义环境变量", "写在 files/env.local，每行 KEY=VALUE", "#B5A79D",
                v -> editEnvLocal()));
        list.addView(settingsRow("权限", "悬浮窗 / 通知 / 后台保活", "#B5A79D",
                v -> showPermissionCenter()));
        list.addView(settingsRow("运行日志", "看 dsh 的输出和 App 自己的诊断日志", "#B5A79D",
                v -> showLogPanel()));
        list.addView(settingsRow("开源许可", "第三方组件与许可证", "#B5A79D",
                v -> showNotices()));
        list.addView(settingsRow("检查更新", "去 GitHub 看有没有新版本", "#B5A79D",
                v -> checkUpdate()));
        list.addView(settingsRow("关于 FNDSH", "版本 " + versionText() + " · 本地运行 dsh", "#B5A79D",
                v -> toast("FNDSH " + versionText() + "\n本地运行 DeepSeek Harness\n所有数据都存在这台手机上")));

        ScrollView sv = new ScrollView(this);
        sv.addView(list);
        openOverlay(panelShell("设置", sv));
    }

    /** 设置里的单行。 */
    private View settingsRow(String title, String sub, String subColor, View.OnClickListener onClick) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.VERTICAL);
        row.setPadding(dp(16), dp(14), dp(16), dp(14));
        android.graphics.drawable.GradientDrawable bg = new android.graphics.drawable.GradientDrawable();
        bg.setColor(Color.parseColor("#1C1410"));
        bg.setCornerRadius(dp(12));
        bg.setStroke(dp(1), Color.parseColor("#26F7C9D8"));
        row.setBackground(bg);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(8);
        row.setLayoutParams(lp);

        TextView t = new TextView(this);
        t.setText(title);
        t.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 14);
        t.setTextColor(Color.parseColor("#EDE6E0"));
        row.addView(t);

        TextView s2 = new TextView(this);
        s2.setText(sub);
        s2.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 11.5f);
        s2.setTextColor(Color.parseColor(subColor));
        LinearLayout.LayoutParams lp2 = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp2.topMargin = dp(4);
        row.addView(s2, lp2);

        row.setOnClickListener(onClick);
        return row;
    }

    /** 打开一个覆盖层面板（带返回按钮）。 */
    private int overlayTopInset() {
        int id = getResources().getIdentifier("status_bar_height", "dimen", "android");
        return id > 0 ? getResources().getDimensionPixelSize(id) : dp(28);
    }

    private void openOverlay(View panel) {
        if (overlayHost == null) return;
        // edge-to-edge 后头部会被状态栏遮住，返回键点不到：给面板加顶部内边距
        if (panel != null) {
            panel.setPadding(panel.getPaddingLeft(), overlayTopInset(),
                    panel.getPaddingRight(), panel.getPaddingBottom());
        }
        // 只把面板提到最上层；不要动启动页——启动页一旦被收掉，
        // 返回时 dsh 还没就绪就是一片黑屏
        overlayHost.bringToFront();
        overlayHost.removeAllViews();
        overlayHost.addView(panel, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        overlayHost.setVisibility(View.VISIBLE);
        if (menuBtn != null) menuBtn.setVisibility(View.GONE);
    }
    private void closeOverlay() {
        if (overlayHost == null) return;
        overlayHost.removeAllViews();
        overlayHost.setVisibility(View.GONE);
        // 启动页还在时不要露出悬浮球（它属于"工作台"状态）
        if (menuBtn != null) {
            menuBtn.setVisibility(splashDismissed ? View.VISIBLE : View.GONE);
        }
    }
    /** 面板外壳：顶部一条（返回 + 标题），下面是内容。 */
    /** 面板渐变：有取色用取色，没有就用原来的暖色。 */
    private int[] panelGradient() {
        Palette pal = Palette.load(getFilesDir());
        if (pal == null) {
            return new int[]{Color.parseColor("#231710"), Color.parseColor("#150E0A"), Color.parseColor("#0E0906")};
        }
        return new int[]{lighten(pal.bg2, 1.25f), pal.bg1, lighten(pal.bg1, 0.75f)};
    }

    private int panelTopColor() {
        Palette pal = Palette.load(getFilesDir());
        return pal == null ? Color.parseColor("#24190F") : lighten(pal.bg2, 1.3f);
    }

    private static int lighten(int c, float f) {
        return Color.rgb(Math.min(255, Math.round(Color.red(c) * f)),
                Math.min(255, Math.round(Color.green(c) * f)),
                Math.min(255, Math.round(Color.blue(c) * f)));
    }

    private LinearLayout panelShell(String title, View content) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        android.graphics.drawable.GradientDrawable g = new android.graphics.drawable.GradientDrawable(
                android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM,
                panelGradient());
        box.setBackground(g);
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(android.view.Gravity.CENTER_VERTICAL);
        bar.setBackgroundColor(panelTopColor());
        bar.setPadding(dp(10), dp(10), dp(14), dp(10));
        TextView back = new TextView(this);
        back.setText("\u2039 返回");
        back.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 15);
        back.setTextColor(Color.parseColor("#F2A08C"));
        back.setPadding(dp(8), dp(6), dp(12), dp(6));
        back.setOnClickListener(v -> closeOverlay());
        bar.addView(back);
        TextView t = new TextView(this);
        t.setText(title);
        t.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 14);
        t.setTextColor(Color.parseColor("#E8E0DA"));
        bar.addView(t);
        box.addView(bar, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        box.addView(content, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        box.setOnClickListener(v -> { });
        return box;
    }
    /** 原生首页：会话列表 + 新建会话。会话从页面 DOM 抓，点击时点回同一个节点。 */
    private void showHome() {
        appendLog("[home] open");
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackgroundColor(Color.parseColor("#140F0C"));

        homeList = new LinearLayout(this);
        homeList.setOrientation(LinearLayout.VERTICAL);
        homeList.setPadding(dp(6), dp(6), dp(6), dp(18));
        ScrollView sv = new ScrollView(this);
        sv.addView(homeList);

        LinearLayout shell = panelShell("会话列表", sv);

        // 顶部一排操作
        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.setPadding(dp(10), dp(10), dp(10), dp(4));

        TextView add = new TextView(this);
        add.setText("＋ 新建会话");
        add.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 13);
        add.setTextColor(Color.parseColor("#F2A6BE"));
        add.setPadding(dp(10), dp(8), dp(18), dp(8));
        add.setOnClickListener(v -> {
            jsClick("[aria-label=\"新建会话\"]");
            closeOverlay();
        });
        actions.addView(add);

        TextView refresh = new TextView(this);
        refresh.setText("刷新");
        refresh.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 13);
        refresh.setTextColor(Color.parseColor("#B5A79D"));
        refresh.setPadding(dp(10), dp(8), dp(10), dp(8));
        refresh.setOnClickListener(v -> loadSessions());
        actions.addView(refresh);

        shell.addView(actions, 1, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        homePanel = shell;
        appendLog("[home] shell built");
        openOverlay(homePanel);
        appendLog("[home] overlay shown");
        loadSessions();
    }

    /** 让页面执行一段选择器点击（找不到就什么也不做）。 */
    private void jsClick(String selector) {
        if (web == null) return;
        web.evaluateJavascript(
                "(function(){var e=document.querySelector('" + selector + "');if(e){e.click();return 'ok';}return 'no';})()",
                null);
    }

    /** 从页面 DOM 里抓会话条目，渲染成原生列表。 */
    /**
     * 会话列表：不再抓 DOM（dsh 的侧栏没展开时页面上根本没有会话节点），
     * 直接调 dsh 自己的 RPC：POST /api/session/list
     * 信封是 {type:"client-request", rpcId, method, payload:{args:{_request:{}}}}，
     * 返回里 projections.values.title 就是会话标题。
     */
    private void loadSessions() {
        if (web == null || homeList == null) return;
        // 走异步 fetch，结果回调到 fndsh.onSessions，别再阻塞 WebView 主线程
        final String js = "(function(){try{"
                + "var body=JSON.stringify({type:'client-request',rpcId:'app',"
                + "method:'session/list',payload:{args:{_request:{}}}});"
                + "fetch('/api/session/list',{method:'POST',credentials:'include',"
                + "headers:{'Content-Type':'application/json'},body:body})"
                + ".then(function(r){return r.json();})"
                + ".then(function(j){"
                + "var v=j&&j.result&&j.result.value;"
                + "var items=(v&&v.items)||[];"
                + "var arr=items.map(function(it){"
                + "var pv=it.projections&&it.projections.values||{};"
                + "var t=(pv.title||'').trim()||'(未命名会话)';"
                + "return {t:t,u:it.updatedAt||0};});"
                + "arr.sort(function(a,b){return b.u-a.u;});"
                + "var titles=arr.slice(0,50).map(function(o){return o.t;});"
                + "if(window.fndsh&&window.fndsh.onSessions){window.fndsh.onSessions(JSON.stringify(titles));}"
                + "}).catch(function(e){"
                + "if(window.fndsh&&window.fndsh.onSessions){window.fndsh.onSessions('[]');}"
                + "});"
                + "}catch(e){}})();";
        web.evaluateJavascript(js, null);
    }

    /** 页面回调：把异步取到的会话标题交给原生渲染。 */
    private void onSessionsFromPage(String rawJson) {
        try {
            org.json.JSONArray arr = new org.json.JSONArray(rawJson);
            ui(() -> renderSessions(arr));
        } catch (Exception e) {
            appendLog("[sessions] 解析失败 " + e);
            ui(() -> renderSessions(new org.json.JSONArray()));
        }
    }

    /** 页面能调到的唯一方法。 */
    private class SessionBridge {
        @android.webkit.JavascriptInterface
        public void onSessions(String json) {
            onSessionsFromPage(json);
        }
    }

    private void renderSessions(org.json.JSONArray arr) {
        if (homeList == null) return;
        homeList.removeAllViews();
        if (arr.length() == 0) {
            TextView empty = new TextView(this);
            empty.setText("还没有抓到会话。可以先点上面的「＋ 新建会话」。");
            empty.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 12.5f);
            empty.setTextColor(Color.parseColor("#8A7B70"));
            empty.setPadding(dp(14), dp(18), dp(14), dp(18));
            homeList.addView(empty);
            return;
        }
        for (int i = 0; i < arr.length(); i++) {
            final int idx = i;
            final String title;
            try {
                title = arr.getString(i);
            } catch (Exception e) {
                continue;
            }
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.VERTICAL);
            row.setPadding(dp(14), dp(12), dp(14), dp(12));
            android.graphics.drawable.GradientDrawable rbg = new android.graphics.drawable.GradientDrawable();
            rbg.setColor(Color.parseColor("#1C1410"));
            rbg.setCornerRadius(dp(12));
            rbg.setStroke(dp(1), Color.parseColor("#26F7C9D8"));
            row.setBackground(rbg);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.bottomMargin = dp(8);
            row.setLayoutParams(lp);

            TextView tv = new TextView(this);
            tv.setText(title);
            tv.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 13.5f);
            tv.setTextColor(Color.parseColor("#EDE6E0"));
            tv.setMaxLines(2);
            row.addView(tv);

            row.setOnClickListener(v -> {
                // 按标题文本定位，不再用位置下标：DOM 顺序和会话列表的顺序不一定一致
                // （选择器会命中工具行，长度过滤和去重也会挪位），用下标会点开别的会话。
                if (web == null) return;
                final String want = jsStr(title.trim());
                web.evaluateJavascript("(function(){try{"
                        + "var want=" + want + ";"
                        + "var all=document.querySelectorAll('[class*=\"_session\"],[class*=\"_row\"]');"
                        + "var norm=function(e){return (e.innerText||'').replace(/\\s+/g,' ').trim();};"
                        + "var exact=null,prefix=null;"
                        + "for(var i=0;i<all.length;i++){var e=all[i];var t=norm(e);"
                        + "if(!t||t.length>60)continue;"
                        + "if(e.querySelector('[class*=\"_session\"],[class*=\"_row\"]'))continue;"
                        + "if(t===want){exact=e;break;}"
                        + "if(!prefix&&want&&t.indexOf(want)===0)prefix=e;}"
                        + "var hit=exact||prefix;"
                        + "if(hit){hit.click();return 'ok';}return 'no:'+want;"
                        + "}catch(e){return 'err:'+e.message;}})()",
                        value -> appendLog("[sessions] 点击结果 " + value));
                closeOverlay();
            });
            homeList.addView(row);
        }
    }

    /** 查看 app.log（尾部 400 行）。 */
    private void showLogPanel() {
        if (logPanel == null) {
            TextView tv = new TextView(this);
            tv.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 10.5f);
            tv.setTextColor(Color.parseColor("#D8CFC8"));
            tv.setPadding(dp(14), dp(12), dp(14), dp(30));
            tv.setTextIsSelectable(true);
            ScrollView sv = new ScrollView(this);
            sv.setBackgroundColor(Color.parseColor("#140F0C"));
            sv.addView(tv);
            logPanel = panelShell("运行日志", sv);
            logPanel.setTag(tv);
        }
        TextView tv = (TextView) logPanel.getTag();
        tv.setText(tailFile(appLogFile, 400));
        openOverlay(logPanel);
        final ScrollView sv = (ScrollView) ((LinearLayout) logPanel).getChildAt(1);
        sv.post(() -> sv.fullScroll(View.FOCUS_DOWN));
    }
    /** 读文件尾部若干行。 */
    /**
     * 读日志尾部。原来 Files.readAllLines 把整个文件读成 List（最大 4MB）再取尾，
     * 在 UI 线程上点一次卡一次。改成从文件末尾回读固定字节，再按行切。
     */
    private String tailFile(java.io.File f, int maxLines) {
        if (f == null || !f.isFile()) return "（还没有日志）";
        final int window = 256 * 1024;   // 最多回读 256KB，够 400 行
        try (java.io.RandomAccessFile raf = new java.io.RandomAccessFile(f, "r")) {
            long len = raf.length();
            long from = Math.max(0, len - window);
            raf.seek(from);
            byte[] buf = new byte[(int) (len - from)];
            raf.readFully(buf);
            String text = new String(buf, java.nio.charset.StandardCharsets.UTF_8);
            String[] lines = text.split("\n");
            if (lines.length == 0) return "（日志为空）";
            // 从文件中间开始时，第一行是半截，跳过它；然后再取尾部 maxLines 行
            int skip = (from > 0 && lines.length > 1) ? 1 : 0;
            int startAt = Math.max(skip, lines.length - maxLines);
            StringBuilder sb = new StringBuilder();
            for (int i = startAt; i < lines.length; i++) sb.append(lines[i]).append('\n');
            return sb.length() == 0 ? "（日志为空）" : sb.toString();
        } catch (Exception e) {
            return "读取日志失败：" + e;
        }
    }
    /** 开源许可：Markdown 渲染 + 返回按钮（不再替换主 WebView）。 */
    private void showNoticesRendered() {
        try (java.io.InputStream in = getAssets().open("THIRD-PARTY-NOTICES.md")) {
            java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
            String html = Markdown.page(bos.toString("UTF-8"));
            android.webkit.WebView w = new android.webkit.WebView(this);
            w.setBackgroundColor(Color.parseColor("#140F0C"));
            w.getSettings().setJavaScriptEnabled(false);
            w.loadDataWithBaseURL(null, html, "text/html", "UTF-8", null);
            if (noticesPanel == null) noticesPanel = panelShell("开源许可", w);
            openOverlay(noticesPanel);
        } catch (Exception e) {
            toast("读取开源许可失败：" + e.getMessage());
        }
    }
    private void toast(String text) {
        android.widget.Toast.makeText(this, text, android.widget.Toast.LENGTH_LONG).show();
    }


    /** 开源许可：把随包分发的 THIRD-PARTY-NOTICES.md 显示出来（MIT 合规要求）。 */
    private void showNotices() {
        showNoticesRendered();
    }

    /** dsh 拒绝 0.0.0.0，局域网要绑定具体网卡地址；这里做成显式开关。 */
    private void showLanAddress() {
        if ("127.0.0.1".equals(bindHost)) {
            final String ip = localIp();
            if (ip == null) {
                line("没拿到局域网 IP（可能没连 Wi-Fi）");
                return;
            }
            new android.app.AlertDialog.Builder(this)
                    .setTitle("开启局域网访问")
                    .setMessage("dsh 不允许绑定 0.0.0.0（安全限制），要绑定到具体地址：\n\n" + ip + ":" + Dsh.PORT + "\n\n开启后会重启 dsh；手机换网络后地址会变，需要重开一次。")
                    .setPositiveButton("绑定并重启", (d, w) -> {
                        bindHost = ip;
                        getPreferences(MODE_PRIVATE).edit().putString("bindHost", ip).apply();
                        requestRestart("menu");
                    })
                    .setNegativeButton("算了", null)
                    .show();
            return;
        }
        String lan = shareUrl();
        if (lan == null) {
            String ip = localIp();
            if (ip == null) {
                line("没拿到局域网地址（可能没连 Wi-Fi）");
                return;
            }
            lan = "http://" + ip + ":" + Dsh.PORT + "/";
        }
        final String shown = lan;
        boolean hasToken = shown.contains("token=");
        new android.app.AlertDialog.Builder(this)
                .setTitle("局域网访问")
                .setMessage(shown + (hasToken
                        ? "\n\n同网段的电脑/平板用浏览器打开这个地址即可（已带 token，直接能进）。"
                        : "\n\n⚠ 这条没有 token，浏览器会报 authentication required。\n点「重启 dsh」重新生成带 token 的链接。"))
                .setPositiveButton("复制", (d, w) -> {
                    android.content.ClipboardManager clipboard =
                            (android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
                    clipboard.setPrimaryClip(android.content.ClipData.newPlainText("dsh", shown));
                    line("已复制局域网地址");
                })
                // 开了就要能关：回到只绑本机，重启 dsh
                .setNeutralButton("关闭局域网", (d, w) -> new android.app.AlertDialog.Builder(this)
                        .setTitle("关闭局域网访问")
                        .setMessage("改回只绑 127.0.0.1，局域网里的其它设备就连不上了 · 会重启 dsh")
                        .setPositiveButton("关闭并重启", (d2, w2) -> {
                            bindHost = "127.0.0.1";
                            getPreferences(MODE_PRIVATE).edit().putString("bindHost", bindHost).apply();
                            lanUrl = null;
                            authUrl = "";
                            appendLog("[lan] 关闭局域网，回到 127.0.0.1");
                            requestRestart("lan-off");
                        })
                        .setNegativeButton("算了", null)
                        .show())
                .setNegativeButton("关闭", null)
                .show();
    }

    /** 给外部设备复制的地址：取 dsh 打印的带 token 链接，把主机名换成当前绑定地址。 */
    private String shareUrl() {
        String u = authUrl;
        if (u == null || u.isEmpty()) return null;
        int scheme = u.indexOf("://");
        if (scheme < 0) return null;
        int slash = u.indexOf('/', scheme + 3);
        String tail = slash > 0 ? u.substring(slash) : "/";
        return "http://" + bindHost + ":" + Dsh.PORT + tail;
    }

    /** 偏好里存的绑定地址在当前网络下是否还存在；换网后旧 IP 会失效，启动前要校验。 */
    private boolean hostStillAvailable(String host) {
        if (host == null || host.isEmpty() || "127.0.0.1".equals(host)) return true;
        try {
            java.util.Enumeration<java.net.NetworkInterface> nics =
                    java.net.NetworkInterface.getNetworkInterfaces();
            while (nics.hasMoreElements()) {
                java.net.NetworkInterface nic = nics.nextElement();
                if (!nic.isUp() || nic.isLoopback()) continue;
                java.util.Enumeration<java.net.InetAddress> addrs = nic.getInetAddresses();
                while (addrs.hasMoreElements()) {
                    java.net.InetAddress a = addrs.nextElement();
                    if (a instanceof java.net.Inet4Address && host.equals(a.getHostAddress())) return true;
                }
            }
        } catch (Exception ignored) {
        }
        return false;
    }

    /** 本机 Wi-Fi/以太网 IPv4，取不到返回 null。 */
    private String localIp() {
        try {
            java.util.Enumeration<java.net.NetworkInterface> interfaces =
                    java.net.NetworkInterface.getNetworkInterfaces();
            while (interfaces.hasMoreElements()) {
                java.net.NetworkInterface nic = interfaces.nextElement();
                if (!nic.isUp() || nic.isLoopback()) continue;
                java.util.Enumeration<java.net.InetAddress> addresses = nic.getInetAddresses();
                while (addresses.hasMoreElements()) {
                    java.net.InetAddress address = addresses.nextElement();
                    if (address instanceof java.net.Inet4Address) {
                        String host = address.getHostAddress();
                        if (host != null && !host.startsWith("127.")) return host;
                    }
                }
            }
        } catch (Exception ignored) {
        }
        return null;
    }

    private void testOverlay() {
        boolean ok = overlayWindow != null
                && overlayWindow.show("测试", "悬浮条工作正常：这条能看见就说明窗口和权限都通了");
        line(ok ? "已弹出测试悬浮条" : "悬浮条弹不出来：没有「显示在其他应用上层」权限");
        appendLog("[overlay] 自检: " + (ok ? "已显示" : "没有权限"));
    }

    /** 导出：只打包 .dsh 与工作区，落到系统「下载/FNDSH」。 */
    private void exportBackup() {
        new Thread(() -> {
            String name = Backup.defaultName();
            ui(() -> toast("正在导出备份…"));
            try {
                android.content.ContentValues values = new android.content.ContentValues();
                values.put(android.provider.MediaStore.MediaColumns.DISPLAY_NAME, name);
                values.put(android.provider.MediaStore.MediaColumns.MIME_TYPE, "application/zip");
                values.put(android.provider.MediaStore.MediaColumns.RELATIVE_PATH,
                        android.os.Environment.DIRECTORY_DOWNLOADS + "/FNDSH");
                android.net.Uri target = getContentResolver()
                        .insert(android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI, values);
                if (target == null) throw new IOException("无法在「下载」里创建文件");
                long size;
                try (java.io.OutputStream out = getContentResolver().openOutputStream(target)) {
                    if (out == null) throw new IOException("打不开输出流");
                    // 不停 dsh：它写文件是原子写入（临时文件 + rename），
                    // 导出读到的一定是完整版本，没必要为此打断会话。
                    size = Backup.export(this, out, text -> ui(() -> line(text)));
                }
                appendLog("[backup] 导出完成 " + name + " " + (size / 1048576) + " MB");
                ui(() -> toast("备份已存到 下载/FNDSH/" + name));
            } catch (Exception e) {
                appendLog("[backup] 导出失败: " + e);
                ui(() -> {
                    toast("导出失败：" + e.getMessage());
                    setExpanded(true);
                });
            }
        }, "dsh-backup").start();
    }

    private void importBackup() {
        try {
            Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            intent.addCategory(Intent.CATEGORY_OPENABLE);
            intent.setType("*/*");
            startActivityForResult(intent, REQUEST_RESTORE);
        } catch (Exception e) {
            appendLog("[backup] 打不开文件选择器: " + e);
        }
    }

    /** 还原：解到容器里，然后重启 dsh 让它读新数据。 */
    private void restoreFrom(android.net.Uri uri) {
        new Thread(() -> {
            ui(() -> line("正在导入备份…"));
            try (java.io.InputStream in = getContentResolver().openInputStream(uri)) {
                if (in == null) throw new IOException("读不到备份文件");
                // 先停 dsh：它还在写 root/.dsh，边写边还原会把会话文件写坏
                ui(() -> line("先停 dsh，避免和还原并发写…"));
                try {
                    if (dsh != null && dsh.isRunning()) {
                        dsh.stopAndWait(15000);
                        appendLog("[backup] dsh 已停");
                    }
                } catch (Exception e) {
                    appendLog("[backup] 停 dsh 失败 " + e);
                }
                int count = Backup.restore(this, in, text -> ui(() -> line(text)));
                appendLog("[backup] 还原 " + count + " 个文件");
                ui(() -> line("已还原 " + count + " 个文件，正在重启 dsh…"));
                requestRestart("restore");
            } catch (Exception e) {
                appendLog("[backup] 导入失败: " + e);
                requestRestart("restore-fail");   // dsh 已停，失败也要拉起来
                ui(() -> {
                    line("导入失败：" + e.getMessage());
                    setExpanded(true);
                });
            }
        }, "dsh-restore").start();
    }

    /** 把插件推来的裸文本包一层人话，悬浮条上更好读。 */
    private static String overlayLabel(String kind, String text) {
        String body = text == null ? "" : text.trim();
        if (body.isEmpty()) return "";
        String head;
        switch (kind == null ? "" : kind) {
            case "line": head = "生成中"; break;
            case "tool": head = "执行命令"; break;
            case "done": head = "完成"; break;
            default: head = "状态"; break;
        }
        return head + " · " + body;
    }

    private String readOrCreateToken() {
        File file = new File(getFilesDir(), "bridge.token");
        if (file.isFile()) {
            String existing = BridgeServer.readToken(file);
            if (existing != null && existing.length() >= 16) return existing;
        }
        byte[] random = new byte[24];
        new java.security.SecureRandom().nextBytes(random);
        StringBuilder hex = new StringBuilder();
        for (byte b : random) hex.append(String.format(java.util.Locale.US, "%02x", b));
        String token = hex.toString();
        try (java.io.FileOutputStream out = new java.io.FileOutputStream(file)) {
            out.write(token.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        } catch (IOException e) {
            Log.w(TAG, "写 token 失败", e);
        }
        return token;
    }

    private void writeTokenIntoContainer() {
        File target = new File(Bootstrap.rootfs(this), "root/.dsh/.bridge_token");
        try {
            File parent = target.getParentFile();
            if (parent != null && !parent.isDirectory()) parent.mkdirs();
            try (java.io.FileOutputStream out = new java.io.FileOutputStream(target)) {
                out.write(bridgeToken.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            }
        } catch (IOException e) {
            appendLog("[bridge] 写 .bridge_token 失败: " + e);
        }
    }

    /** 悬浮窗权限只自动申请一次，避免每次启动都弹设置页。 */
    private void requestOverlayPermissionOnce() {
        if (OverlayWindow.canDraw(this)) return;
        File mark = new File(getFilesDir(), ".overlay-asked");
        if (mark.isFile()) {
            appendLog("[bridge] 还没有悬浮窗权限（设置 > 应用 > 特殊权限 > 显示在其他应用上层）");
            return;
        }
        try {
            Intent intent = new Intent(android.provider.Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    android.net.Uri.parse("package:" + getPackageName()));
            startActivity(intent);
            try (java.io.FileOutputStream out = new java.io.FileOutputStream(mark)) {
                out.write("v1".getBytes());
            }
        } catch (Exception e) {
            appendLog("[bridge] 打不开悬浮窗授权页: " + e);
        }
    }

    /** 上次崩溃的现场：直接展开在屏幕上，不用连 adb。 */
    private void showLastCrash() {
        File crash = new File(getFilesDir(), "crash.log");
        if (!crash.isFile()) return;
        try {
            byte[] data = java.nio.file.Files.readAllBytes(crash.toPath());
            String text = new String(data, StandardCharsets.UTF_8);
            File archived = new File(getFilesDir(), "crash.last.log");
            crash.renameTo(archived);
            appendLog("===== 上次崩溃 =====");
            for (String l : text.split("\n")) appendLog(l);
            appendLog("===== 上次崩溃结束 =====");
            line("上次启动崩过，请查看日志");
            setExpanded(true);
        } catch (IOException e) {
            Log.w(TAG, "读崩溃日志失败", e);
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private void configureWeb() {
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        // 只给页面一个回调口子：异步会话列表
        try {
            web.addJavascriptInterface(new SessionBridge(), "fndsh");
        } catch (Exception ignored) { }

        s.setDatabaseEnabled(true);
        s.setLoadWithOverviewMode(true);
        s.setUseWideViewPort(true);
        s.setSupportZoom(false);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setMixedContentMode(WebSettings.MIXED_CONTENT_ALWAYS_ALLOW);
        s.setAllowContentAccess(true);   // 选择器回的是 content:// ，不开这个上传会静默失败
        s.setAllowFileAccess(true);
        s.setAllowFileAccessFromFileURLs(false);
        s.setAllowUniversalAccessFromFileURLs(false);
        s.setUserAgentString(s.getUserAgentString() + " FNDSH/1.0");
        web.setLongClickable(true);
        web.setHapticFeedbackEnabled(false);
        web.setWebViewClient(new WebViewClient() {
            @Override
            public android.webkit.WebResourceResponse shouldInterceptRequest(
                    WebView view, android.webkit.WebResourceRequest request) {
                // 只改首页：把垫片插进 <head>，保证跑在 dsh 自己的脚本之前。
                if (!request.isForMainFrame()) return null;
                String url = request.getUrl().toString();
                appendLog("[intercept] 主框架请求 " + url.replaceAll("token=[^&]+", "token=***"));
                if (!isAppUrl(url)) {
                    appendLog("[intercept] 非本机 dsh，放行");
                    return null;
                }
                if (url.contains("/assets/") || url.contains("/plugins/")) return null;
                try {
                    java.net.HttpURLConnection c = (java.net.HttpURLConnection) new java.net.URL(url).openConnection();
                    c.setConnectTimeout(10_000);
                    c.setReadTimeout(20_000);
                    c.setInstanceFollowRedirects(false);
                    String cookie = android.webkit.CookieManager.getInstance().getCookie(url);
                    if (cookie != null) c.setRequestProperty("Cookie", cookie);
                    int code = c.getResponseCode();
                    if (code == 301 || code == 302 || code == 303 || code == 307 || code == 308) {
                        // 关键：自己跟完重定向，否则「注入垫片」那条分支永远走不到，
                        // 垫片只能靠 onPageStarted 的 evaluateJavascript 抢跑（时快时慢，会卡死）。
                        String location = c.getHeaderField("Location");
                        String setCookie = c.getHeaderField("Set-Cookie");
                        c.disconnect();
                        appendLog("[intercept] 跟随 " + code + " -> " + location);
                        if (location == null) return null;
                        java.net.URL next = new java.net.URL(new java.net.URL(url), location);
                        java.net.HttpURLConnection c2 = (java.net.HttpURLConnection) next.openConnection();
                        c2.setConnectTimeout(10_000);
                        c2.setReadTimeout(20_000);
                        c2.setInstanceFollowRedirects(false);
                        if (setCookie != null) {
                            int semi = setCookie.indexOf(';');
                            String kv = semi > 0 ? setCookie.substring(0, semi) : setCookie;
                            // 关键：把 fence 下发的 cookie 交给 WebView，
                            // 否则页面里的 /api 请求全 401（表现为 connection lost / 没有回复）
                            try {
                                android.webkit.CookieManager cm = android.webkit.CookieManager.getInstance();
                                cm.setCookie(next.toString(), kv);
                                cm.setCookie(baseUrl() + "/", kv);
                                cm.flush();
                                appendLog("[intercept] 已写入鉴权 cookie");
                            } catch (Exception ce) {
                                appendLog("[intercept] 写 cookie 失败: " + ce);
                            }
                            c2.setRequestProperty("Cookie", kv);
                        } else {
                            String cookie2 = android.webkit.CookieManager.getInstance().getCookie(next.toString());
                            if (cookie2 != null) c2.setRequestProperty("Cookie", cookie2);
                        }
                        int code2 = c2.getResponseCode();
                        String type2 = c2.getContentType();
                        if (code2 != 200 || type2 == null || !type2.contains("text/html")) {
                            appendLog("[intercept] 重定向后 HTTP " + code2 + " / " + type2 + "，放行");
                            c2.disconnect();
                            return null;
                        }
                        java.io.ByteArrayOutputStream buf2 = new java.io.ByteArrayOutputStream();
                        try (java.io.InputStream in2 = c2.getInputStream()) {
                            byte[] ch = new byte[16 * 1024];
                            int n2;
                            while ((n2 = in2.read(ch)) > 0) buf2.write(ch, 0, n2);
                        }
                        c2.disconnect();
                        String html2 = Polyfills.inject(new String(buf2.toByteArray(), java.nio.charset.StandardCharsets.UTF_8));
                        appendLog("[inject] 跟随重定向后注入垫片（" + html2.length() + " 字节）");
                        java.util.Map<String, String> h2 = new java.util.HashMap<>();
                        h2.put("Cache-Control", "no-store");
                        return new android.webkit.WebResourceResponse("text/html", "utf-8", 200, "OK",
                                h2, new java.io.ByteArrayInputStream(html2.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
                    }
                    if (code != 200) {
                        appendLog("[intercept] HTTP " + code + "，交给 WebView 自己走");
                        c.disconnect();
                        return null;
                    }
                    String type = c.getContentType();
                    if (type == null || !type.contains("text/html")) {
                        appendLog("[intercept] 不是 HTML（" + type + "），放行");
                        return null;
                    }
                    java.io.ByteArrayOutputStream buffer = new java.io.ByteArrayOutputStream();
                    try (java.io.InputStream in = c.getInputStream()) {
                        byte[] chunk = new byte[16 * 1024];
                        int n;
                        while ((n = in.read(chunk)) > 0) buffer.write(chunk, 0, n);
                    }
                    String html = Polyfills.inject(new String(buffer.toByteArray(), java.nio.charset.StandardCharsets.UTF_8));
                    appendLog("[inject] 已向首页注入兼容垫片（" + html.length() + " 字节）");
                    java.util.Map<String, String> headers = new java.util.HashMap<>();
                    headers.put("Cache-Control", "no-store");
                    return new android.webkit.WebResourceResponse("text/html", "utf-8", 200, "OK",
                            headers, new java.io.ByteArrayInputStream(html.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
                } catch (Exception e) {
                    appendLog("[inject] 首页注入失败，退回原始页面: " + e);
                    return null;
                }
            }

            @Override
            public void onPageStarted(WebView view, String url, android.graphics.Bitmap favicon) {
                // 调试开关：files/noinject 存在时跳过注入（排查「注入导致服务端卡死」用）
                boolean skipInject = new java.io.File(getFilesDir(), "noinject").exists();
                if (skipInject) {
                    appendLog("[inject] 已按 noinject 标记跳过注入");
                } else {
                    String js = InjectedCss.js(getFilesDir()) + paletteJs();
                    try (FileOutputStream fo = new FileOutputStream(new java.io.File(getFilesDir(), "inject.js"))) {
                        fo.write(js.getBytes(StandardCharsets.UTF_8));
                    } catch (Exception ignored) {
                    }
                    view.evaluateJavascript(js, null);
                }
                fileCallback = null;
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                // 兜底：onPageStarted 的注入常常落在旧文档上被丢弃，这里对已提交的文档再注一次。
                // 注入脚本内部有 id 守卫（if(!el) / parentNode），重复执行安全。
                try {
                    if (isAppUrl(url)) {
                        view.evaluateJavascript(InjectedCss.js(getFilesDir()), null);
                        view.evaluateJavascript(paletteJs(), null);
                        appendLog("[inject] onPageFinished 兜底注入");
                    }
                } catch (Exception e) {
                    appendLog("[inject] 兜底注入失败 " + e);
                }

                appendLog("[webview] 页面加载完成 " + url.replaceAll("token=[^&]+", "token=***"));
                checkBody(view, url, 0);
            }

            @Override
            public boolean onRenderProcessGone(WebView view, android.webkit.RenderProcessGoneDetail detail) {
                appendLog("[webview] 渲染进程没了 didCrash=" + detail.didCrash());
                line("界面崩了，正在自动恢复…");
                // 自己处理，别让系统连 App 一起收拾；然后重建 WebView（dsh 服务还在）
                try {
                    if (rootView != null) rootView.removeView(view);
                    view.destroy();
                } catch (Exception ignored) {
                }
                web = null;
                toast("界面进程崩溃，正在恢复…");
                main.postDelayed(() -> {
                    if (!isFinishing()) recreate();
                }, 800);
                return true;
            }
        });
        web.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onShowFileChooser(WebView view, android.webkit.ValueCallback<android.net.Uri[]> callback,
                                             android.webkit.WebChromeClient.FileChooserParams params) {
                // 没有这段，页面里的 <input type=file> 点了毫无反应。
                // 上一个回调若还没应答就覆盖，页面会一直卡在 pending（第二次点没反应）。
                appendLog("[upload] 页面请求选文件 mode=" + params.getMode()
                        + " accept=" + java.util.Arrays.toString(params.getAcceptTypes()));
                if (fileCallback != null) {
                    try {
                        fileCallback.onReceiveValue(null);
                    } catch (Exception ignored) {
                    }
                }
                fileCallback = callback;
                try {
                    startActivityForResult(params.createIntent(), REQUEST_FILE);
                    return true;
                } catch (Exception e) {
                    appendLog("[upload] 打不开选择器: " + e);
                    fileCallback = null;
                    return false;
                }
            }

            @Override
            public boolean onConsoleMessage(ConsoleMessage msg) {
                appendLog("[console] " + msg.messageLevel() + " " + msg.message()
                        + " @" + msg.sourceId() + ":" + msg.lineNumber());
                return true;
            }
        });
    }

    /**
     * SPA 有中间态（正文只有几十个字符），所以不能一加载完就判白屏。
     * 这里延时复查：8 秒后还基本为空才提示，而且只提示、不重建页面
     * （用 loadDataWithBaseURL 重建会让 origin 变成不透明的 data:，所有同源请求全废）。
     */
    private void checkBody(WebView view, String url, int attempt) {
        view.evaluateJavascript(
                "(document.body ? (document.body.innerText || '').length : -1)",
                value -> {
                    int n;
                    try {
                        n = Integer.parseInt(String.valueOf(value).replace("\"", "").trim());
                    } catch (Exception e) {
                        return;
                    }
                    if (n < 0) return;
                    if (n < 40 && attempt < 4) {
                        appendLog("[webview] 正文 " + n + " 字符，2 秒后复查（第 " + (attempt + 1) + " 次）");
                        main.postDelayed(() -> checkBody(view, url, attempt + 1), 2_000);
                        return;
                    }
                    if (n < 40) {
                        appendLog("[webview] 复查后正文仍只有 " + n + " 字符");
                        line("页面可能没渲染出来：WebView " + WebView.getCurrentWebViewPackage());
                        setExpanded(true);
                    } else {
                        appendLog("[webview] 正文 " + n + " 字符，页面正常");
                        line("已进入工作台");
                        setExpanded(false);
                        setSlim(true);
                        // 等页面真正画出第一帧再撤启动页，否则会看到一下空屏
                        main.postDelayed(this::dismissSplash, 320);
                    }
                });
    }

    /** 旧兜底（0.1.5 用过，实际会破坏同源，已停用，保留代码便于以后参考）。 */
    private void reloadPatched(String url) {
        if (patchedReload) return;
        patchedReload = true;
        new Thread(() -> {
            try {
                java.net.HttpURLConnection c = (java.net.HttpURLConnection) new java.net.URL(url).openConnection();
                c.setConnectTimeout(10_000);
                c.setReadTimeout(20_000);
                c.setInstanceFollowRedirects(true);
                String cookie = android.webkit.CookieManager.getInstance().getCookie(url);
                appendLog("[fallback] 自己取首页，cookie=" + (cookie == null ? "无" : "有"));
                if (cookie != null) c.setRequestProperty("Cookie", cookie);
                int code = c.getResponseCode();
                if (code != 200) {
                    appendLog("[fallback] 取首页失败 HTTP " + code);
                    return;
                }
                java.io.ByteArrayOutputStream buffer = new java.io.ByteArrayOutputStream();
                try (java.io.InputStream in = c.getInputStream()) {
                    byte[] chunk = new byte[16 * 1024];
                    int n;
                    while ((n = in.read(chunk)) > 0) buffer.write(chunk, 0, n);
                }
                String html = Polyfills.inject(new String(buffer.toByteArray(), java.nio.charset.StandardCharsets.UTF_8));
                appendLog("[fallback] 注入后 " + html.length() + " 字节，用 base URL 重新加载");
                ui(() -> web.loadDataWithBaseURL(baseUrl() + "/", html, "text/html", "utf-8", null));
            } catch (Exception e) {
                appendLog("[fallback] 失败: " + e);
            }
        }, "dsh-fallback").start();
    }

    private void setExpanded(boolean expand) {
        expanded = expand;
        logBox.setVisibility(expand ? View.VISIBLE : View.GONE);
        if (expand) logBox.post(() -> logBox.fullScroll(View.FOCUS_DOWN));
    }

    /** 首次启动入口。 */
    private void boot() {
        new Thread(this::bootInner, "dsh-boot").start();
    }

    /**
     * 唯一的重启入口：串行 + 指数退避 + 熔断。
     * 之前有 6 个入口各自 new Thread(boot)，并发时互杀 → 无限重启（实测 4278 次）。
     */
    private void requestRestart(String why) {
        boolean go = false;
        boolean circuit = false;
        long delay = 0;
        String note = null;
        synchronized (RESTART_GATE) {
            long now = System.currentTimeMillis();
            if (restarting || now < nextRestartAt) {
                if (restartQueued) {
                    note = "[restart] 已有一条排队，忽略 " + why;
                    delay = -1;
                } else {
                    restartQueued = true;
                    delay = restarting ? 3_000L : Math.max(1_000L, nextRestartAt - now);
                    note = "[restart] 排队 " + why + " " + delay + "ms 后再试";
                }
            } else {
                if (now - restartWindowStart > 600_000L) {
                    restartWindowStart = now;
                    restartFailCount = 0;
                }
                if (++restartFailCount > 6) {
                    nextRestartAt = now + 600_000L;
                    circuit = true;
                } else {
                    nextRestartAt = Math.max(now + 15_000L,
                            now + Math.min(5_000L << Math.min(restartFailCount - 1, 6), 300_000L));
                    restarting = true;
                    go = true;
                }
            }
        }
        // 锁外再动日志与 UI
        if (note != null) appendLog(note);
        if (delay == -1) return;
        if (delay > 0) {
            main.postDelayed(() -> {
                synchronized (RESTART_GATE) { restartQueued = false; }
                requestRestart(why);
            }, delay);
            return;
        }
        if (circuit) {
            appendLog("[restart] circuit-open 10min");
            ui(() -> line("连续重启失败，已暂停自动重启。请点菜单里的「重启 dsh」。"));
            return;
        }
        if (!go) return;
        appendLog("[restart] begin " + why + " #" + restartFailCount);
        new Thread(() -> {

            try {
                dsh.stopAndWait(8_000);
                rotateLogIfHuge();
                bootedOnce = false;          // 这一次是显式重启，允许再启动
                bootInner();
            } catch (Exception e) {
                appendLog("[restart] failed " + e);
            } finally {
                synchronized (RESTART_GATE) { restarting = false; }
            }
        }, "dsh-restart").start();
    }

    private void bootInner() {
        if (bootedOnce) {
            appendLog("[boot] already-booted skip");
            // Activity 重建（从后台回来）不会再 boot，这里补一次打开，否则会卡在启动页
            String u = authUrl;
            if (u == null || u.isEmpty()) {
                String tail = tailFile(new java.io.File(getFilesDir(), "dsh-web.log"), 200);
                java.util.regex.Matcher m = Dsh.AUTH.matcher(tail);
                if (m.find()) { u = m.group(); authUrl = u; appendLog("[boot] 从日志恢复鉴权链接"); }
            }
            if (u == null || u.isEmpty()) {
                appendLog("[boot] 没有鉴权链接，显式重启一次");
                requestRestart("reopen");
                startWatchdog();   // 重建后也要有监护
                return;
            }
            startWatchdog();       // 已经起来过：补起监护，否则重建后没人看
            final String uf = u;
            final WebView wv = web;
            if (uf != null && !uf.isEmpty() && wv != null) {
                ui(() -> {
                    final WebView w2 = web;
                    if (w2 == null || isDestroyed() || isFinishing()) return;
                    if (w2.getUrl() == null || w2.getUrl().startsWith("about:")) w2.loadUrl(uf);
                    dismissSplash();
                });
            }
            return;
        }
        bootedOnce = true;
        if (bootCount < 40 || bootCount % 50 == 0) {
            StringBuilder st = new StringBuilder();
            StackTraceElement[] frames = Thread.currentThread().getStackTrace();
            for (int i = 2; i < Math.min(frames.length, 6); i++) st.append(" <- ").append(frames[i].getMethodName());
            appendLog("[boot] start #" + (++bootCount) + " thread=" + Thread.currentThread().getName() + st);
        } else {
            bootCount++;
        }
        try {
            if (!hostStillAvailable(bindHost)) {
                appendLog("[lan] 旧绑定地址 " + bindHost + " 已不存在（换网了），回退 127.0.0.1");
                bindHost = "127.0.0.1";
                getPreferences(MODE_PRIVATE).edit().putString("bindHost", bindHost).apply();
            }
            bootStartedAt = System.currentTimeMillis();
            rotateLogIfHuge();
            line("准备环境…");
            Bootstrap.ensure(this, text -> ui(() -> {
                line(text);
                appendLog(text);
            }));
            line("FNDSH " + BuildConfig.VERSION_NAME + "：解包完成，启动 dsh web…");
            dsh.host = bindHost;
            appendLog("[lan] 绑定 " + bindHost);
            // 注意：这里**不要**再 dsh.stop()。并发 boot 会互杀，导致 onExit→重启的死循环
            // （实测出现过 4278 次重启）。停止与串行化统一由 requestRestart 负责。
            if (dsh.isRunning()) return;
            // 端口被残留进程占着会让新实例直接退出（实测 exit 159），先清掉并等它释放
            // 端口被占就往后找：3080..3099 里第一个空着的
            if (portInUse(Dsh.PORT)) {
                for (int p = 3081; p <= 3099; p++) {
                    if (p == 3090) continue;   // 3090 是 bridge 的端口，别抢
                    if (!portInUse(p)) { Dsh.PORT = p; appendLog("[boot] 3080 被占，改用 " + p); break; }
                }
            }
            if (portInUse(Dsh.PORT)) {
                appendLog("[boot] " + Dsh.PORT + " 被占用，清理残留进程");
                // 清两次、最多等 12 秒：第一次可能只是进程还在退出，第二次兜底
                for (int round = 0; round < 2 && portInUse(Dsh.PORT); round++) {
                    Dsh.killStrays(this);
                    for (int i = 0; i < 30 && portInUse(Dsh.PORT); i++) {
                        try { Thread.sleep(200); } catch (InterruptedException e) {
                            Thread.currentThread().interrupt();
                            break;
                        }
                    }
                }
                if (portInUse(Dsh.PORT)) {
                    // 还占着就别硬起：硬起会立刻退出，然后触发重启风暴
                    appendLog("[boot] " + Dsh.PORT + " 仍被占用，放弃本次启动（避免重启风暴）");
                    runOnUiThread(() -> line(Dsh.PORT + " 端口被别的进程占着，请强杀后台或重启手机后再打开"));
                    return;
                }
                appendLog("[boot] " + Dsh.PORT + " 已释放，继续启动");
            }
            startWatchdog();
            dsh.start(this, new Dsh.Listener() {
                @Override public void onLine(String text) {
                    appendLog(text);
                    int at = text.indexOf("(LAN: ");
                    if (at >= 0 && lanUrl == null) {
                        int end = text.indexOf(')', at);
                        if (end > at) {
                            lanUrl = text.substring(at + 6, end).trim();
                            appendLog("[lan] " + lanUrl);
                        }
                    }
                }

                @Override public void onAuth(String url) {
                    authSeen = true;
                    authUrl = url;
                    synchronized (RESTART_GATE) { restartFailCount = 0; }   // 只清计数，保留退避时间
                    startKeepAlive();
                    ui(() -> {
                        line("已拿到鉴权链接，正在打开工作台");
                        appendLog("打开: " + url.replaceAll("token=[^&]+", "token=***"));
                        setExpanded(false);
                        // dsh 打印鉴权链接时插件还没加载完；立刻 load 会让页面在服务端初始化
                        // 过程中发请求（实测会把事件循环卡在 ppoll 上）。给一段预热时间。
                        final WebView wv = web;
                        if (wv == null || isDestroyed() || isFinishing()) return;
                        wv.loadUrl(url);
                    });
                }

                @Override public void onExit(int code) {
                    ui(() -> {
                        line("dsh 退出了（code=" + code + "），正在重启…");
                        appendLog("[auto] dsh exit " + code);
                    });
                    requestRestart("exit " + code);
                }
            });
            main.postDelayed(() -> {
                if (!authSeen) {
                    line("30 秒内没抓到鉴权链接，请查看日志");
                    setExpanded(true);
                }
            }, 30_000);
        } catch (Exception e) {
            Log.e(TAG, "启动失败", e);
            ui(() -> {
                line("启动失败：" + e);
                appendLog(Log.getStackTraceString(e));
                setExpanded(true);
            });
        }
    }

    private void ui(Runnable r) {
        if (Looper.myLooper() == Looper.getMainLooper()) r.run();
        else main.post(r);
    }
    /** 写日志的队列，后台单线程消费，主线程不再开关文件流。 */
    private static final java.util.concurrent.BlockingQueue<String> LOG_QUEUE =
            new java.util.concurrent.ArrayBlockingQueue<>(4096);   // 有界：写盘卡住时丢最旧，不涨到 OOM
    private static Thread logWriter;

    private void appendLog(String text) {
        if (text == null) return;
        // 界面部分仍在主线程做
        if (Looper.myLooper() != Looper.getMainLooper()) {
            main.post(() -> appendLog(text));
            return;
        }
        String stamp = new java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.US)
                .format(new java.util.Date());
        String lined = stamp + " " + text;
        if (log.length() > 80_000) log.delete(0, log.length() - 60_000);
        log.append(lined).append('\n');
        logView.setText(log);
        if (expanded) logBox.post(() -> logBox.fullScroll(View.FOCUS_DOWN));
        // 落盘交给后台线程
        LOG_QUEUE.offer(lined);
        ensureLogWriter();
    }

    private static final String ROTATE_SENTINEL = "\u0000__ROTATE__";

    private void ensureLogWriter() {
        synchronized (MainActivity.class) {
            if (logWriter != null && logWriter.isAlive()) return;
            logWriter = new Thread(() -> {
                java.io.Writer w = null;
                try {
                    while (true) {
                        String line = LOG_QUEUE.poll(2, java.util.concurrent.TimeUnit.SECONDS);
                        if (w == null) w = openLogWriter();
                        if (w == null) {
                            Thread.sleep(1000);
                            continue;
                        }
                        if (line == null) {
                            w.flush();
                            continue;
                        }
                        if (ROTATE_SENTINEL.equals(line)) {
                            // 轮转交给写线程自己做：先关再改名，避免覆盖模式与追加句柄打架
                            try {
                                w.close();
                            } catch (Exception ignored) { }
                            w = null;
                            java.io.File f = appLogFile != null ? appLogFile : logFile;
                            try {
                                java.io.File old = new java.io.File(f.getAbsolutePath() + ".1");
                                if (old.exists()) old.delete();
                                f.renameTo(old);
                            } catch (Exception ignored) { }
                            continue;
                        }
                        try {
                            w.write(line);
                            w.write('\n');
                            int n = 1;
                            while (n < 50) {
                                String more = LOG_QUEUE.poll();
                                if (more == null || ROTATE_SENTINEL.equals(more)) {
                                    if (ROTATE_SENTINEL.equals(more)) LOG_QUEUE.offer(more);
                                    break;
                                }
                                w.write(more);
                                w.write('\n');
                                n++;
                            }
                            w.flush();
                        } catch (Exception e) {
                            // 单次写失败不退出线程：关掉重开，继续下一轮
                            try { w.close(); } catch (Exception ignored) { }
                            w = null;
                            Thread.sleep(500);
                        }
                    }
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                } catch (Exception ignored) {
                } finally {
                    try { if (w != null) w.close(); } catch (Exception ignored) { }
                    logWriter = null;   // 真退出了才允许重建
                }
            }, "log-writer");
            logWriter.setDaemon(true);
            logWriter.start();
        }
    }

    private java.io.Writer openLogWriter() {
        try {
            java.io.File f = appLogFile != null ? appLogFile : logFile;
            return new java.io.BufferedWriter(new java.io.OutputStreamWriter(
                    new java.io.FileOutputStream(f, true), java.nio.charset.StandardCharsets.UTF_8));
        } catch (Exception e) {
            return null;
        }
    }

    private void line(String text) {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            main.post(() -> line(text));
            return;
        }
        bar.setText(text + "（点这一条可展开/收起日志）");
        if (splashStage != null && !splashDismissed) splashStage.setText(text);
    }
    /** 进入工作台后隐藏状态条（日志从菜单进）。 */
    private void setSlim(boolean slim) {
        if (bar == null) return;
        bar.setVisibility(slim ? View.GONE : View.VISIBLE);
    }
    /** 端口是否被占用。 */
    private boolean portInUse(int port) {
        try (java.net.Socket s = new java.net.Socket()) {
            s.connect(new java.net.InetSocketAddress("127.0.0.1", port), 400);
            return true;
        } catch (Exception e) {
            return false;
        }
    }
    /** app.log 太大就截断。 */
    private void rotateLogIfHuge() {
        try {
            java.io.File f = appLogFile != null ? appLogFile : logFile;
            if (f != null && f.length() > 4L * 1024 * 1024) {
                LOG_QUEUE.offer(ROTATE_SENTINEL);   // 让写线程自己关→改名→重开
            }
        } catch (Exception ignored) {
        }
    }
    /** 看门狗：每 5 秒发一次真 HTTP 请求，连续 3 次失败就重启 dsh。 */
    private void startWatchdog() {
        if (watchdogStarted) return;   // 静态标记：Activity 重建后不会重复起
        watchdogStarted = true;
        Thread t = new Thread(() -> {
            int fails = 0;
            try {
            while (!Thread.currentThread().isInterrupted() && !isFinishing() && !isDestroyed()) {
                try {
                    Thread.sleep(5_000);
                } catch (InterruptedException e) {
                    return;
                }
                if (System.currentTimeMillis() - bootStartedAt < 90_000) continue;
                if (System.currentTimeMillis() - lastWatchdogRestart < 20_000) continue;
                if (httpAlive()) {
                    fails = 0;
                } else {
                    fails++;
                    appendLog("[watchdog] probe-fail " + fails + "/3");
                    if (fails >= 3) {
                        fails = 0;
                        lastWatchdogRestart = System.currentTimeMillis();
                        ui(() -> {
                            appendLog("[watchdog] 连续无响应，自动重启 dsh");
                            toast("dsh 没响应，正在自动重启…");
                            line("dsh 无响应，已自动重启（约需 2 分钟）…");
                            requestRestart("watchdog");
                        });
                    }
                }
            }
            } finally {
                watchdogStarted = false;   // 任何退出路径都复位
            }
        }, "dsh-watchdog");
        t.setDaemon(true);
        watchdogThread = t;
        t.start();
    }
    /** 发一个真实的 HTTP 请求判断服务是否活着（只看 connect 不够：backlog 满时握手也会成功）。 */
    private boolean httpAlive() {
        try (java.net.Socket s = new java.net.Socket()) {
            s.connect(new java.net.InetSocketAddress(bindHost, Dsh.PORT), 2000);
            s.setSoTimeout(3000);
            java.io.OutputStream out = s.getOutputStream();
            out.write(("GET / HTTP/1.1\r\nHost: " + bindHost + "\r\nConnection: close\r\n\r\n").getBytes(java.nio.charset.StandardCharsets.UTF_8));
            out.flush();
            java.io.InputStream in = s.getInputStream();
            return in.read() > 0;
        } catch (Exception e) {
            return false;
        }
    }
    private int dp(int v) {
        return Math.round(getResources().getDisplayMetrics().density * v);
    }
    /** 仿 DSH 的启动页：暗底、logo、粉色进度条、阶段文字。 */
    private View buildSplash() {
        // 外层 FrameLayout：中间内容居中，底部条贴屏幕底
        FrameLayout outer = new FrameLayout(this);
        android.graphics.drawable.GradientDrawable g = new android.graphics.drawable.GradientDrawable(
                android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{Color.parseColor("#231710"), Color.parseColor("#150E0A"), Color.parseColor("#0E0906")});
        outer.setBackground(g);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(android.view.Gravity.CENTER);
        android.widget.ImageView logo = new android.widget.ImageView(this);
        logo.setImageResource(R.drawable.splash_logo);
        LinearLayout.LayoutParams lpLogo = new LinearLayout.LayoutParams(dp(96), dp(96));
        lpLogo.bottomMargin = dp(22);
        box.addView(logo, lpLogo);
        TextView title = new TextView(this);
        title.setText("FNDSH");
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 22);
        title.setTextColor(Color.parseColor("#F3E9E2"));
        title.setLetterSpacing(0.08f);
        title.setGravity(android.view.Gravity.CENTER);
        box.addView(title);
        TextView sub = new TextView(this);
        sub.setText("DeepSeek Harness · 本地运行");
        sub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        sub.setTextColor(Color.parseColor("#B5A79D"));
        sub.setGravity(android.view.Gravity.CENTER);
        LinearLayout.LayoutParams lpSub = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lpSub.topMargin = dp(6);
        box.addView(sub, lpSub);
        // 细进度线：自己画一条平滑扫光（系统 indeterminate 会随布局刷新重启，看着像闪）
        FrameLayout lineBox = new FrameLayout(this);
        lineBox.setClipChildren(true);
        android.graphics.drawable.GradientDrawable track = new android.graphics.drawable.GradientDrawable();
        track.setColor(Color.parseColor("#2A1E18"));
        track.setCornerRadius(dp(2));
        lineBox.setBackground(track);

        splashSpark = new View(this);
        android.graphics.drawable.GradientDrawable spark = new android.graphics.drawable.GradientDrawable(
                android.graphics.drawable.GradientDrawable.Orientation.LEFT_RIGHT,
                new int[]{Color.parseColor("#00F2A6BE"), Color.parseColor("#F2A6BE"), Color.parseColor("#00F2A6BE")});
        spark.setCornerRadius(dp(2));
        splashSpark.setBackground(spark);
        final int sparkW = dp(70);
        lineBox.addView(splashSpark, new FrameLayout.LayoutParams(sparkW, dp(3)));

        LinearLayout.LayoutParams lpBar = new LinearLayout.LayoutParams(dp(150), dp(3));
        lpBar.topMargin = dp(28);
        box.addView(lineBox, lpBar);

        lineBox.post(() -> {
            int w = lineBox.getWidth();
            if (w <= 0) w = dp(150);
            splashSpark.setTranslationX(-sparkW);
            android.animation.ValueAnimator anim = android.animation.ValueAnimator.ofFloat(-sparkW, w);
            anim.setDuration(1500);
            anim.setInterpolator(new android.view.animation.LinearInterpolator());
            anim.setRepeatCount(android.animation.ValueAnimator.INFINITE);
            anim.addUpdateListener(a -> splashSpark.setTranslationX((float) a.getAnimatedValue()));
            anim.start();
            splashAnim = anim;
        });
        splashStage = new TextView(this);
        splashStage.setText("正在准备…");
        splashStage.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        splashStage.setTextColor(Color.parseColor("#A08D80"));
        splashStage.setGravity(android.view.Gravity.CENTER);
        splashStage.setPadding(dp(32), dp(14), dp(32), 0);
        splashStage.setMinHeight(dp(38));
        splashStage.setGravity(android.view.Gravity.TOP | android.view.Gravity.CENTER_HORIZONTAL);
        box.addView(splashStage);
        TextView hint = new TextView(this);
        hint.setText("全部在本机运行 · 数据不离开手机");
        hint.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 10.5f);
        hint.setTextColor(Color.parseColor("#6B5B51"));
        hint.setGravity(android.view.Gravity.CENTER);
        LinearLayout.LayoutParams lpHint = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lpHint.topMargin = dp(10);
        box.addView(hint, lpHint);

        FrameLayout.LayoutParams lpBox = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lpBox.gravity = android.view.Gravity.CENTER;
        outer.addView(box, lpBox);

        // 底部：左版本号，右「设置」
        LinearLayout bottom = new LinearLayout(this);
        bottom.setOrientation(LinearLayout.HORIZONTAL);
        bottom.setGravity(android.view.Gravity.CENTER_VERTICAL);
        bottom.setPadding(dp(20), 0, dp(20), dp(8));

        TextView verLabel = new TextView(this);
        verLabel.setText(versionText());
        verLabel.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 10);
        verLabel.setTextColor(Color.parseColor("#5A4B42"));
        bottom.addView(verLabel, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView settingsBtn = new TextView(this);
        settingsBtn.setText("设置");
        settingsBtn.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 12.5f);
        settingsBtn.setTextColor(Color.parseColor("#F2A6BE"));
        settingsBtn.setPadding(dp(14), dp(10), dp(6), dp(10));
        settingsBtn.setOnClickListener(v -> showSettings());
        bottom.addView(settingsBtn);

        FrameLayout.LayoutParams lpBottom = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lpBottom.gravity = android.view.Gravity.BOTTOM;
        lpBottom.bottomMargin = dp(18);
        outer.addView(bottom, lpBottom);
        return outer;
    }
    /** 页面出来以后淡出启动页，并把原来的状态条放回来。 */
    private void dismissSplash() {
        if (splashDismissed) return;
        splashDismissed = true;
        final View sv = splashView;
        if (splashAnim != null) {
            try { splashAnim.cancel(); } catch (Exception ignored) { }
            splashAnim = null;
        }
        ui(() -> {
            if (sv != null) {
                sv.animate().alpha(0f).setDuration(340).withEndAction(() -> sv.setVisibility(View.GONE)).start();
            }
            if (logBox != null) logBox.setVisibility(View.GONE);
            if (menuBtn != null) menuBtn.setVisibility(View.VISIBLE);
        });
    }
    @Override
    protected void onResume() {
        super.onResume();
        appForeground = true;
    }

    @Override
    protected void onDestroy() {
        try {
            if (overlayWindow != null) overlayWindow.hide();
        } catch (Exception ignored) { }
        try {
            if (bridge != null) bridge.stop();
        } catch (Exception ignored) { }
        try {
            if (rootView != null && web != null) rootView.removeView(web);
            if (web != null) { web.destroy(); web = null; }
        } catch (Exception ignored) { }
        super.onDestroy();
    }

    @Override
    protected void onNewIntent(android.content.Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        try {
            if (intent != null && intent.getBooleanExtra("restart_dsh", false)) {
                intent.removeExtra("restart_dsh");
                appendLog("[notify] 从通知栏触发重启");
                requestRestart("notify");
            }
        } catch (Exception e) {
            appendLog("[notify] onNewIntent 失败 " + e);
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        appForeground = false;   // 退到后台：允许系统悬浮条接管提示
    }

    /** 返回键：能回退就回退，否则退出（侧栏用它右上角那个按钮开关）。 */
    @Override
    public void onBackPressed() {
        if (overlayHost != null && overlayHost.getVisibility() == View.VISIBLE) {
            closeOverlay();
            return;
        }
        if (!splashDismissed) return;
        if (web != null && web.canGoBack()) { web.goBack(); return; }
        super.onBackPressed();
    }
}
