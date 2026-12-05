package com.dsh.app;

import android.app.Activity;
import android.graphics.Color;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/**
 * 终端页：在容器里跑一条命令，看输出。
 * 不是交互式 shell（那要 PTY），但足够查状态：ps / df / 目录 / 日志尾巴。
 */
public class ShellActivity extends Activity {
    private final Handler main = new Handler(Looper.getMainLooper());
    private TextView output;
    private EditText input;
    private final StringBuilder log = new StringBuilder();

    private static final String[][] QUICK = {
            {"状态", "uname -a; echo; ps -eo pid,rss,comm | head -20; echo; uptime"},
            {"磁盘", "df -h / /root 2>/dev/null; echo; du -sh /root/.dsh /root/dsh 2>/dev/null"},
            {"目录", "ls -la /root; echo; ls -la /root/dsh 2>/dev/null | head -30"},
            {"日志", "tail -n 80 /root/dsh-web.log 2>/dev/null || echo '(没有 /root/dsh-web.log)'"},
            {"网络", "cat /etc/resolv.conf 2>/dev/null; echo; (ss -ltnp 2>/dev/null || netstat -ltnp 2>/dev/null) | head"},
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.parseColor("#140c0a"));

        HorizontalScrollView quickBar = new HorizontalScrollView(this);
        LinearLayout quickRow = new LinearLayout(this);
        quickRow.setOrientation(LinearLayout.HORIZONTAL);
        quickRow.setPadding(dp(8), dp(8), dp(8), 0);
        for (String[] item : QUICK) {
            Button button = new Button(this);
            button.setText(item[0]);
            button.setAllCaps(false);
            button.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
            button.setOnClickListener(v -> run(item[1]));
            quickRow.addView(button);
        }
        quickBar.addView(quickRow);
        root.addView(quickBar, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        ScrollView scroll = new ScrollView(this);
        output = new TextView(this);
        output.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        output.setTextColor(Color.parseColor("#F3D3B4"));
        output.setPadding(dp(12), dp(8), dp(12), dp(8));
        output.setTextIsSelectable(true);
        output.setText("点上面的按钮，或在下面输入命令。\n\n");
        scroll.addView(output);
        root.addView(scroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        LinearLayout inputRow = new LinearLayout(this);
        inputRow.setOrientation(LinearLayout.HORIZONTAL);
        inputRow.setPadding(dp(8), dp(4), dp(8), dp(8));

        input = new EditText(this);
        input.setHint("命令，例如 ls -la /root");
        input.setSingleLine(true);
        input.setInputType(InputType.TYPE_CLASS_TEXT);
        input.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        input.setTextColor(Color.WHITE);
        input.setHintTextColor(Color.parseColor("#8A7A70"));

        Button send = new Button(this);
        send.setText("执行");
        send.setAllCaps(false);
        send.setOnClickListener(v -> {
            String command = input.getText().toString().trim();
            if (!command.isEmpty()) {
                input.setText("");
                run(command);
            }
        });

        inputRow.addView(input, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        inputRow.addView(send, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        root.addView(inputRow);

        setContentView(root);
        getWindow().setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
    }

    private void run(String command) {
        append("$ " + command + "\n");
        new Thread(() -> {
            try {
                String result = Dsh.runOnce(this, command, 30);
                main.post(() -> append(result + "\n"));
            } catch (Exception e) {
                main.post(() -> append("[失败] " + e + "\n\n"));
            }
        }, "dsh-shell").start();
    }

    private void append(String text) {
        if (log.length() > 120_000) log.delete(0, log.length() - 80_000);
        log.append(text);
        output.setText(log);
    }

    private int dp(int value) {
        return Math.round(getResources().getDisplayMetrics().density * value);
    }
}
