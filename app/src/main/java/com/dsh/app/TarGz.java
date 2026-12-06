package com.dsh.app;

import java.io.BufferedInputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;

/**
 * 极简 tar.gz 解包：只覆盖我们自己的 rootfs / runtime 归档用到的类型。
 * 支持 ustar、GNU 长文件名（L/K）、PAX 扩展头（x）、普通文件/目录/软链/硬链。
 */
public final class TarGz {
    public interface Progress { void onProgress(String path, int files); }

    private static final int BLOCK = 512;

    private TarGz() { }

    public static int extract(InputStream raw, File root, Progress progress) throws IOException {
        if (!root.isDirectory() && !root.mkdirs()) throw new IOException("无法创建解包目录");
        String rootPath = root.getCanonicalPath();
        // 归档可能是 gzip 也可能是裸 tar（AGP 打包/从 APK 取出两种情况都见过），
        // 按魔数判断，别靠文件名。前两字节 0x1f 0x8b 就是 gzip。
        java.io.PushbackInputStream pb = new java.io.PushbackInputStream(
                new BufferedInputStream(raw, 1 << 20), 2);
        byte[] magic2 = new byte[2];
        int got = 0;
        while (got < 2) {
            int r = pb.read(magic2, got, 2 - got);
            if (r <= 0) break;
            got += r;
        }
        if (got > 0) pb.unread(magic2, 0, got);
        boolean gz = got == 2 && (magic2[0] & 0xff) == 0x1f && (magic2[1] & 0xff) == 0x8b;
        InputStream in = gz ? new java.util.zip.GZIPInputStream(pb, 1 << 20) : pb;
        byte[] header = new byte[BLOCK];
        String longName = null;
        String longLink = null;
        Map<String, String> pax = new HashMap<>();
        int files = 0;
        while (true) {
            if (!readFully(in, header)) break;
            if (isZero(header)) break;
            String name = str(header, 0, 100);
            int mode = (int) octal(header, 100, 8);
            long size = octal(header, 124, 12);
            char type = (char) (header[156] & 0xff);
            String link = str(header, 157, 100);
            String magic = str(header, 257, 6);
            if (magic.startsWith("ustar")) {
                String prefix = str(header, 345, 155);
                if (!prefix.isEmpty()) name = prefix + "/" + name;
            }

            if (type == 'L') {                       // GNU 长文件名
                longName = readBody(in, size).trim();
                continue;
            }
            if (type == 'K') {                       // GNU 长链接名
                longLink = readBody(in, size).trim();
                continue;
            }
            if (type == 'x' || type == 'X') {        // PAX 扩展头（下一项）
                pax = parsePax(readBody(in, size));
                continue;
            }
            if (type == 'g') {                       // 全局 PAX：跳过
                readBody(in, size);
                continue;
            }

            if (longName != null) { name = longName; longName = null; }
            if (longLink != null) { link = longLink; longLink = null; }
            if (pax.containsKey("path")) name = pax.get("path");
            if (pax.containsKey("linkpath")) link = pax.get("linkpath");
            if (pax.containsKey("size")) size = Long.parseLong(pax.get("size"));
            pax.clear();

            while (name.startsWith("./")) name = name.substring(2);
            name = name.replaceAll("^/+", "");
            if (name.isEmpty() || name.equals(".")) { skip(in, size); continue; }

            File target = new File(root, name);
            String canonical = target.getCanonicalPath();
            if (!canonical.equals(rootPath) && !canonical.startsWith(rootPath + File.separator)) {
                throw new IOException("归档路径越界: " + name);
            }

            switch (type) {
                case '5': {
                    if (!target.isDirectory() && !target.mkdirs() && !target.isDirectory())
                        throw new IOException("建目录失败: " + name);
                    chmod(target, mode);
                    break;
                }
                case '2': {
                    // 软链目标也要落在 rootfs 内：绝对路径直接拒绝，相对路径解析后校验
                    String resolved = new File(link).isAbsolute()
                            ? link
                            : new File(target.getParentFile(), link).getCanonicalPath();
                    if (!resolved.equals(rootPath) && !resolved.startsWith(rootPath + File.separator)) {
                        files++;
                        break;   // 指向外部的软链一律不建
                    }
                    mkdirs(target.getParentFile());
                    if (target.exists() || isSymlink(target)) target.delete();
                    try {
                        Posix.symlink(link, canonical);
                    } catch (Exception e) {
                        // 少数 ROM 禁止符号链接：退化成复制目标（若存在）
                        File src = new File(root, link);
                        if (src.isFile()) copy(src, target);
                    }
                    break;
                }
                case '1': {
                    // 硬链目标同样要落在 rootfs 内
                    String hresolved = new File(link).isAbsolute()
                            ? link
                            : new File(target.getParentFile(), link).getCanonicalPath();
                    if (!hresolved.equals(rootPath) && !hresolved.startsWith(rootPath + File.separator)) {
                        files++;
                        break;
                    }

                    mkdirs(target.getParentFile());
                    File src = new File(root, link);
                    if (target.exists()) target.delete();
                    try {
                        Posix.link(src.getCanonicalPath(), canonical);
                    } catch (Exception e) {
                        if (src.isFile()) copy(src, target);
                    }
                    break;
                }
                case '0':
                case '\0':
                case '7': {
                    mkdirs(target.getParentFile());
                    writeFile(in, target, size);
                    if ((mode & 0111) != 0) target.setExecutable(true, false);
                    chmod(target, mode);
                    files++;
                    break;
                }
                default: {
                    skip(in, size);
                    break;
                }
            }
            if (progress != null && files % 200 == 0) progress.onProgress(name, files);
        }
        in.close();
        if (files == 0) {
            throw new IOException("归档里没有可用条目（格式不对？gz=" + gz + "）");
        }
        return files;
    }

    private static void chmod(File f, int mode) {
        int bits = mode & 07777;
        if (bits == 0) return;
        try {
            Posix.chmod(f.getAbsolutePath(), bits);
        } catch (Exception ignored) {
            // 权限设置失败不致命：guest 侧以 root 运行，多数场景仍可写
            if (f.isDirectory()) f.setReadable(true, false);
        }
    }

    private static boolean isSymlink(File f) {
        return Posix.isSymlink(f.getAbsolutePath());
    }

    private static void writeFile(InputStream in, File target, long size) throws IOException {
        if (target.exists() || isSymlink(target)) target.delete();
        try (FileOutputStream out = new FileOutputStream(target)) {
            long left = size;
            byte[] buf = new byte[64 * 1024];
            while (left > 0) {
                int n = in.read(buf, 0, (int) Math.min(buf.length, left));
                if (n < 0) throw new IOException("归档截断: " + target.getName());
                out.write(buf, 0, n);
                left -= n;
            }
        }
        skipPadding(in, size);
    }

    private static void copy(File src, File dst) throws IOException {
        try (InputStream in = new java.io.FileInputStream(src);
             FileOutputStream out = new FileOutputStream(dst)) {
            byte[] buf = new byte[64 * 1024];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
        }
    }

    private static void mkdirs(File dir) throws IOException {
        if (dir == null) return;
        if (!dir.isDirectory() && !dir.mkdirs() && !dir.isDirectory())
            throw new IOException("建目录失败: " + dir);
    }

    private static Map<String, String> parsePax(String body) {
        Map<String, String> map = new HashMap<>();
        int pos = 0;
        while (pos < body.length()) {
            int space = body.indexOf(' ', pos);
            if (space < 0) break;
            int len;
            try {
                len = Integer.parseInt(body.substring(pos, space).trim());
            } catch (NumberFormatException e) {
                break;
            }
            if (len <= 0 || pos + len > body.length()) break;
            String record = body.substring(space + 1, pos + len).trim();
            int eq = record.indexOf('=');
            if (eq > 0) map.put(record.substring(0, eq), record.substring(eq + 1));
            pos += len;
        }
        return map;
    }

    private static String readBody(InputStream in, long size) throws IOException {
        byte[] data = new byte[(int) size];
        if (!readFully(in, data)) throw new IOException("归档截断");
        skipPadding(in, size);
        return new String(data, StandardCharsets.UTF_8);
    }

    private static void skip(InputStream in, long size) throws IOException {
        long left = size;
        byte[] buf = new byte[4096];
        while (left > 0) {
            int n = in.read(buf, 0, (int) Math.min(buf.length, left));
            if (n < 0) return;
            left -= n;
        }
        skipPadding(in, size);
    }

    private static void skipPadding(InputStream in, long size) throws IOException {
        long pad = (BLOCK - (size % BLOCK)) % BLOCK;
        while (pad > 0) {
            long s = in.skip(pad);
            if (s <= 0) {
                if (in.read() < 0) return;
                s = 1;
            }
            pad -= s;
        }
    }

    private static boolean readFully(InputStream in, byte[] buf) throws IOException {
        int off = 0;
        while (off < buf.length) {
            int n = in.read(buf, off, buf.length - off);
            if (n < 0) return off > 0;
            off += n;
        }
        return true;
    }

    private static boolean isZero(byte[] b) {
        for (byte value : b) if (value != 0) return false;
        return true;
    }

    private static String str(byte[] b, int off, int len) {
        int end = off;
        while (end < off + len && b[end] != 0) end++;
        return new String(b, off, end - off, StandardCharsets.UTF_8);
    }

    private static long octal(byte[] b, int off, int len) {
        long value = 0;
        for (int i = off; i < off + len; i++) {
            byte c = b[i];
            if (c == 0 || c == ' ') continue;
            if (c < '0' || c > '7') break;
            value = value * 8 + (c - '0');
        }
        return value;
    }
}
