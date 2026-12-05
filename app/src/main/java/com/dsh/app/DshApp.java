package com.dsh.app;

import android.app.Application;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;

/** 只干一件事：把未捕获异常写到 files/crash.log，下次启动时能显示出来。 */
public class DshApp extends Application {
    @Override
    public void onCreate() {
        super.onCreate();
        final Thread.UncaughtExceptionHandler previous = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler((thread, error) -> {
            save(error);
            if (previous != null) previous.uncaughtException(thread, error);
        });
    }

    private void save(Throwable error) {
        try {
            StringWriter writer = new StringWriter();
            error.printStackTrace(new PrintWriter(writer));
            File file = new File(getFilesDir(), "crash.log");
            try (FileOutputStream out = new FileOutputStream(file)) {
                out.write(("thread=" + Thread.currentThread().getName() + "\n"
                        + writer).getBytes(StandardCharsets.UTF_8));
            }
        } catch (IOException ignored) {
        }
    }
}
