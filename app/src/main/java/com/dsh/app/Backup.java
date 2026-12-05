package com.dsh.app;

import android.content.Context;
import android.net.Uri;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

/**
 * 只备份「用户数据」，不备份运行时：
 *   - root/.dsh     会话记录、设置、凭证
 *   - root/dsh      工作区文件
 * node_modules 那类东西由 APK 里的运行时提供，没必要进备份（否则几百 MB）。
 */
final class Backup {
    private static final String TAG = "DSHApp";
    /** 相对 rootfs 的数据目录。 */
    private static final String[] DATA_DIRS = {"root/.dsh", "root/dsh"};
    private static final long MAX_ENTRY = 64L * 1024 * 1024;

    interface Progress {
        void onStage(String text);
    }

    private Backup() { }

    static String defaultName() {
        String stamp = new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(new Date());
        return "FNDSH-backup-" + stamp + ".zip";
    }

    /** 打包到指定输出流；返回写入的文件数与总字节。 */
    static long export(Context ctx, OutputStream raw, Progress progress) throws IOException {
        File rootfs = Bootstrap.rootfs(ctx);
        List<File> files = new ArrayList<>();
        long total = 0;
        for (String rel : DATA_DIRS) {
            File dir = new File(rootfs, rel);
            if (dir.isDirectory()) total += collect(dir, files);
        }
        if (progress != null) progress.onStage("打包 " + files.size() + " 个文件（" + (total / 1048576) + " MB）");
        try (ZipOutputStream zip = new ZipOutputStream(raw)) {
            byte[] buffer = new byte[64 * 1024];
            int done = 0;
            for (File file : files) {
                String entry = relative(rootfs, file);
                zip.putNextEntry(new ZipEntry(entry));
                try (InputStream in = new FileInputStream(file)) {
                    int n;
                    long left = MAX_ENTRY;
                    while ((n = in.read(buffer)) > 0 && left > 0) {
                        zip.write(buffer, 0, n);
                        left -= n;
                    }
                }
                zip.closeEntry();
                done++;
                if (progress != null && done % 300 == 0) progress.onStage("已打包 " + done + "/" + files.size());
            }
        }
        return total;
    }

    /** 从 zip 还原到 rootfs（覆盖同名文件）。返回解出的文件数。 */
    static int restore(Context ctx, InputStream raw, Progress progress) throws IOException {
        File rootfs = Bootstrap.rootfs(ctx);
        String rootPath = rootfs.getCanonicalPath();
        int count = 0;
        byte[] buffer = new byte[64 * 1024];
        try (ZipInputStream zip = new ZipInputStream(raw)) {
            ZipEntry entry;
            while ((entry = zip.getNextEntry()) != null) {
                String name = entry.getName();
                if (name == null || name.isEmpty()) continue;
                File target = new File(rootfs, name);
                String canonical = target.getCanonicalPath();
                if (!canonical.equals(rootPath) && !canonical.startsWith(rootPath + File.separator)) {
                    continue;   // 越界条目直接丢
                }
                if (entry.isDirectory()) {
                    if (!target.isDirectory()) target.mkdirs();
                    continue;
                }
                File parent = target.getParentFile();
                if (parent != null && !parent.isDirectory()) parent.mkdirs();
                try (OutputStream out = new FileOutputStream(target)) {
                    int n;
                    while ((n = zip.read(buffer)) > 0) out.write(buffer, 0, n);
                }
                count++;
                if (progress != null && count % 300 == 0) progress.onStage("已还原 " + count + " 个文件");
            }
        }
        return count;
    }

    private static long collect(File dir, List<File> out) {
        File[] kids = dir.listFiles();
        if (kids == null) return 0;
        long size = 0;
        for (File kid : kids) {
            // symlink 不跟随，避免指回容器根造成死循环
            if (isSymlink(kid)) continue;
            if (kid.isDirectory()) size += collect(kid, out);
            else if (kid.isFile() && kid.length() <= MAX_ENTRY) {
                out.add(kid);
                size += kid.length();
            }
        }
        return size;
    }

    private static boolean isSymlink(File file) {
        try {
            return (android.system.Os.lstat(file.getAbsolutePath()).st_mode & android.system.OsConstants.S_IFMT)
                    == android.system.OsConstants.S_IFLNK;
        } catch (Exception e) {
            return false;
        }
    }

    private static String relative(File root, File file) {
        String rootPath = root.getAbsolutePath();
        String path = file.getAbsolutePath();
        String rel = path.startsWith(rootPath) ? path.substring(rootPath.length()) : path;
        while (rel.startsWith("/") || rel.startsWith("\\")) rel = rel.substring(1);
        return rel.replace('\\', '/');
    }

    static String readText(InputStream in) throws IOException {
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        byte[] buffer = new byte[4096];
        int n;
        while ((n = in.read(buffer)) > 0) out.write(buffer, 0, n);
        return new String(out.toByteArray(), StandardCharsets.UTF_8);
    }
}
