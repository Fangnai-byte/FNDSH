package com.dsh.app;

/** 极小的 POSIX 钩子：Android 上用 android.system.Os，PC 端测试时可替换。 */
public final class Posix {
    public static void symlink(String target, String link) throws Exception {
        android.system.Os.symlink(target, link);
    }

    public static void link(String existing, String link) throws Exception {
        android.system.Os.link(existing, link);
    }

    public static void chmod(String path, int mode) throws Exception {
        android.system.Os.chmod(path, mode);
    }

    public static boolean isSymlink(String path) {
        try {
            return (android.system.Os.lstat(path).st_mode & android.system.OsConstants.S_IFMT)
                    == android.system.OsConstants.S_IFLNK;
        } catch (Exception e) {
            return false;
        }
    }
}
