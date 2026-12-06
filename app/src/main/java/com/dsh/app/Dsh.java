package com.dsh.app;

import android.content.Context;
import android.util.Log;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 用 proot 起 dsh web。命令行直接照抄真机日志里 fork 实际用的那套参数，
 * 只去掉它自己的隔离/迁移绑定。
 */
public final class Dsh {
    /** dsh web 监听的端口。3080 被占时会往后找，全流程都用这个值。 */
    public static volatile int PORT = 3080;
    private static final String TAG = "DSHApp";
    // dsh 打印的是 `dsh web: http://127.0.0.1:<port>/?token=…`。放宽一点：
    // 允许 localhost、中间带路径、后面还有别的参数。
    static final Pattern AUTH = Pattern.compile(
            "https?://[^\\s/\"]+(?::\\d+)?\\S*?[?&]token=[A-Za-z0-9_\\-]+");

    public interface Listener {
        void onLine(String line);
        void onAuth(String url);
        void onExit(int code);
    }

    /** dsh 的绑定地址（默认 loopback；dsh 拒绝 0.0.0.0）。 */
    public String host = "127.0.0.1";

    private Process process;
    private Thread reader;
    /** 代际：每次 start/stop 都自增；旧的 tail 线程看到 gen 变了就退出且不再回调。 */
    private volatile long gen;

    public synchronized boolean isRunning() {
        return process != null && process.isAlive();
    }

    public synchronized void start(Context ctx, Listener listener) throws IOException {
        start(ctx, listener, host);
    }

    /**
     * @param host dsh 的绑定地址。注意 dsh **拒绝** 0.0.0.0（通配地址会暴露到网络），
     *             要局域网访问必须给一个具体的 IPv4。
     */
    public synchronized void start(Context ctx, Listener listener, String host) throws IOException {
        if (isRunning()) return;
        File root = Bootstrap.rootfs(ctx);
        String nativeDir = ctx.getApplicationInfo().nativeLibraryDir;
        File libDir = new File(ctx.getFilesDir(), "linux/proot-libs");
        File tmpDir = new File(ctx.getFilesDir(), "linux/tmp");
        if (!libDir.isDirectory() && !libDir.mkdirs()) throw new IOException("无法创建 proot-libs");
        if (!tmpDir.isDirectory() && !tmpDir.mkdirs()) throw new IOException("无法创建 tmp");
        // proot 的 DT_NEEDED 是 libtalloc.so.2 / libandroid-shmem.so，而 APK 里只能打 lib*.so，
        // 所以按 SONAME 再复制一份出来，靠 LD_LIBRARY_PATH 让它被找到（fork 用的是同一招）。
        copyNative(nativeDir, "libtalloc.so", new File(libDir, "libtalloc.so.2"));
        copyNative(nativeDir, "libandroidshmem.so", new File(libDir, "libandroid-shmem.so"));
        // DSHBox 那份 proot 还依赖 libtermux-exec.so / libtalloc.so.2
        copyNative(nativeDir, "libtermuxexec.so", new File(libDir, "libtermux-exec.so"));
        copyNative(nativeDir, "libtalloc2.so", new File(libDir, "libtalloc.so.2"));

        boolean bareMusl = bareMuslMode(ctx);
        boolean bare = bareMusl || bareMode(ctx);
        if (bare) { wrapElfBinaries(ctx, root, nativeDir); selfCheckExec(ctx, root, nativeDir); selfCheckSpawn(ctx, root, nativeDir); }   // W^X：把 ELF 换成脚本
 ensureBinshim(ctx, root, nativeDir);
        List<String> cmd;
        if (bareMusl) {
            // musl node：用 musl 自己的加载器启动（musl 不用 clone3，不会触发 Android seccomp 的 SIGSYS）
            java.io.File muslLib = new java.io.File(ctx.getFilesDir(), "linux/musl-lib");
            muslLib.mkdirs();
            cmd = new ArrayList<>();
            java.io.File muslLoader = new File(nativeDir, "libmusl.so");
            if (muslLoader.isFile()) {
                // musl 版：用 musl 自己的加载器启动
                cmd.add(muslLoader.getAbsolutePath());
                cmd.add("--library-path");
                cmd.add(muslLib.getAbsolutePath() + ":" + nativeDir);
            }
            // bionic 版（termux node）：直接执行，依赖库都在 nativeLibraryDir 里
            cmd.add(nativeDir + "/libnode.so");
            cmd.add("--use-openssl-ca");     // 让系统 CA（SSL_CERT_DIR）生效
            boolean diagAddon = new File(ctx.getFilesDir(), "diag-addon").exists();
            if (diagAddon) {
                // 诊断：直接 require 一次 android addon，把真实错误打出来
                cmd.add("-e");
                cmd.add("try{const a=require('" + root.getAbsolutePath()
                        + "/usr/local/lib/node_modules/@deepseek-ai/dsh/node_modules/node-addon-require-builtin-android-arm64');"
                        + "console.log('ADDON-OK', Object.keys(a));}catch(e){console.log('ADDON-ERR', e && e.message);"
                        + "try{console.log('ATTEMPTS', JSON.stringify(e && e.attempts, (k,v)=> (v instanceof Error? v.message : v)));}catch(x){}"
                        + "if(e&&e.cause)console.log('CAUSE', JSON.stringify(e.cause && e.cause.attempts, (k,v)=> (v instanceof Error? v.message : v)));}"
                        + "const t=(u,tag,opt)=>require('node:https').get(u,Object.assign({timeout:8000},opt||{}),r=>{console.log(tag,'status',r.statusCode);r.resume();}).on('error',e=>console.log(tag,'ERR',e.code||e.message));"
                        + "t('https://www.baidu.com','BAIDU');"
                        + "t('https://api.deepseek.com/models','DS-DEFAULT');"
                        + "process.env.SSL_CERT_DIR='/system/etc/security/cacerts';"
                        + "t('https://api.deepseek.com/models','DS-SYSCADIR');"
                        + "t('https://api.deepseek.com/models','DS-NOVERIFY',{rejectUnauthorized:false});"
+ "setTimeout(()=>console.log('DIAG-DONE'), 12000);");
            } else {
                cmd.add(root.getAbsolutePath() + "/usr/local/lib/node_modules/@deepseek-ai/dsh/lib/bin.js");
                cmd.add("web");
                cmd.add("--no-open");
                cmd.add("--host");
                cmd.add(host);
                cmd.add("--port");
                cmd.add(String.valueOf(PORT));
            }
        } else if (bare) {
            // 直接给 ProcessBuilder 完整参数（不经 sh，避免 PATH/shim 干扰）
            cmd = bareArgv(root, nativeDir, host);
        } else {
            cmd = buildArgv(ctx, root, nativeDir,
                "export DSH_HOME=/root/.dsh && export BROWSER=true && "
                        + "export DSH_PERMISSION_MODE=danger-full-access && export DSH_CONFIRM=0 && "
                        + "export HOME=/root && export PATH=/usr/local/bin:/usr/bin:/bin:/usr/sbin:/sbin && "
                        + "mkdir -p /root/projects && cd /root/projects && exec dsh web --no-open --host " + host + " --port " + PORT);
        }

        ProcessBuilder builder = new ProcessBuilder(cmd);
        if (bare) {
            File proj = new File(root, "root/projects");
            if (!proj.isDirectory()) proj.mkdirs();
            builder.directory(proj);
        }
        // 关键：让子进程的 stdin 指向 /dev/null。
        // 默认是「App 持有的管道」，dsh 里任何同步读 stdin 的路径（实测会让主线程
        // 卡在 ppoll 上，curl 全部超时）都会永远等不到数据。给 EOF 就能立刻返回。
        try {
            builder.redirectInput(ProcessBuilder.Redirect.from(new java.io.File("/dev/null")));
        } catch (Exception ignored) {
        }
        builder.redirectErrorStream(true);
        // 关键：输出直接进文件，不走管道。
        // 走管道时 App 只有一个读端（pump 线程），一旦它读得不及时，管道写满，
        // dsh 的主线程就会阻塞在 poll 上（实测：session/create 之后必卡）。
        java.io.File outFile = new java.io.File(ctx.getFilesDir(), "dsh-web.log");
        builder.redirectOutput(ProcessBuilder.Redirect.appendTo(outFile));
        applyEnv(builder, ctx, root, nativeDir, libDir, tmpDir);
        Log.i(TAG, "启动: " + cmd);
        process = builder.start();
        final long my = ++gen;
        reader = new Thread(() -> watch(outFile, listener, my), "dsh-watch");
        reader.setDaemon(true);
        reader.start();
    }

    /** bare-musl 模式：静态 musl node（libnode.so）直接跑，无 proot、无 glibc loader。 */
    public static boolean bareMuslMode(Context ctx) {
        // 默认就用 bare 模式（bionic node + android addon）：没有 proot 就不会有 accept 停滞。
        // 回退：touch files/bare-off（回到 proot）
        return new File(nativeDirOf(ctx), "libnode.so").isFile()
                && !new File(ctx.getFilesDir(), "bare-off").exists();
    }

    private static String nativeDirOf(Context ctx) {
        return ctx.getApplicationInfo().nativeLibraryDir;
    }

    /** bare 模式：不经过 proot，用 rootfs 里的动态加载器直接跑 node（绕开 ptrace 停滞）。 */
    public static boolean bareMode(Context ctx) {
        File marker = new File(ctx.getFilesDir(), "bare");
        File off = new File(ctx.getFilesDir(), "bare-off");
        return marker.exists() && !off.exists();
    }

    /** bare 模式下 <root>/root/binshim 里的 bash/sh/node 包装脚本（供 agent 的工具调用）。 */
    static void ensureBinshim(Context ctx, File root, String nativeDir) throws IOException {
        File dir = new File(root, "root/binshim");
        if (!dir.isDirectory() && !dir.mkdirs()) throw new IOException("cannot create binshim");
        // App 域不允许 exec /data 下的**脚本**，但允许 exec nativeLibraryDir 里的二进制。
        // 所以这里一律建软链，不写 "#!/system/bin/sh + exec libld.so" 那种脚本。
        String[][] links = {
                {"bash", nativeDir + "/libbash.so"},      // bionic bash，位于可执行目录
                {"node", nativeDir + "/libnode.so"},      // bionic node，同上
                {"sh", "/system/bin/sh"},                 // toybox sh
                {"jq", nativeDir + "/libcmd-jq.so"},
                {"make", nativeDir + "/libcmd-make.so"},
                {"file", nativeDir + "/libcmd-file.so"},
                {"python3", nativeDir + "/libpythonbin.so"},
                {"python", nativeDir + "/libpythonbin.so"},
                {"rg", nativeDir + "/librg.so"},          // bionic ripgrep
                {"git", nativeDir + "/libgit.so"},        // bionic git（仅本地操作，push/pull 需要 libexec 里的 helper）
        };
        for (String[] l : links) {
            File target = new File(l[1]);
            if (!target.isFile()) continue;
            File link = new File(dir, l[0]);
            try {
                if (link.exists() || java.nio.file.Files.isSymbolicLink(link.toPath())) link.delete();
                java.nio.file.Files.createSymbolicLink(link.toPath(), target.toPath());
            } catch (Exception ignored) {
            }
        }
        // dsh 是个 JS 文件，没法当可执行文件；留个提示文件，别让人误以为能直接跑
        File dshNote = new File(dir, "dsh");
        try {
            if (dshNote.exists() || java.nio.file.Files.isSymbolicLink(dshNote.toPath())) dshNote.delete();
        } catch (Exception ignored) {
        }
    }

    /** 若同名 .elf 备份存在，说明这个二进制已被包装成脚本，真身是 .elf。 */
    private static String pick(String path) {
        File elf = new File(path + ".elf");
        return elf.isFile() ? elf.getAbsolutePath() : path;
    }

    /**
     * Android 的 W^X：App 域不允许 execve 任何位于 /data 的 ELF（EACCES）。
     * 所以把 rootfs 里的可执行文件换成脚本：真身改名 xxx.elf，脚本负责用 ld.so 拉起。
     * 幂等：files/.elfwrap-v1 存在就跳过。
     */
    static void wrapElfBinaries(Context ctx, File root, String nativeDir) {
        File marker = new File(ctx.getFilesDir(), ".elfwrap-v2");
        if (marker.isFile()) return;
        String r = root.getAbsolutePath();
        String libs = r + "/lib/aarch64-linux-gnu:" + r + "/usr/lib/aarch64-linux-gnu:" + r + "/lib";
        String loader = nativeDir + "/libld.so";
        String[] dirs = {"bin", "sbin", "usr/bin", "usr/sbin", "usr/local/bin"};
        int wrapped = 0;
        for (String d : dirs) {
            File dir = new File(root, d);
            File[] list = dir.listFiles();
            if (list == null) continue;
            for (File f : list) {
                if (wrapOne(f, loader, libs)) wrapped++;
            }
        }
        wrapped += wrapElvesUnder(new File(root, "usr/local/lib/node_modules"), 0, loader, libs);
        restoreNativeModules(new File(root, "usr/local/lib/node_modules"), 0);
        try (java.io.FileOutputStream out = new java.io.FileOutputStream(marker)) {
            out.write(("wrapped=" + wrapped).getBytes(StandardCharsets.UTF_8));
        } catch (Exception ignored) {
        }
        Log.i("DSHApp", "elf 包装完成: " + wrapped + " 个");
    }

    /** 单个文件：是 ELF 就换成脚本。 */
    private static boolean wrapOne(File f, String loader, String libs) {
        try {
            if (f == null || !f.isFile() || f.length() < 100_000) return false;
            if (f.getName().endsWith(".elf")) return false;
            // 原生模块/动态库是 dlopen 加载的，包装成脚本会直接坏掉
            String nm = f.getName();
            if (nm.endsWith(".node") || nm.endsWith(".dylib") || nm.endsWith(".dll")
                    || nm.endsWith(".a") || nm.contains(".so")) return false;
            byte[] head = new byte[4];
            try (java.io.FileInputStream in = new java.io.FileInputStream(f)) {
                if (in.read(head) != 4) return false;
            }
            if (!(head[0] == 0x7f && head[1] == 'E' && head[2] == 'L' && head[3] == 'F')) return false;
            File real = new File(f.getAbsolutePath() + ".elf");
            if (real.isFile()) return false;
            if (!f.renameTo(real)) return false;
            String body = "#!/system/bin/sh\n"
                    + "exec " + loader + " --library-path " + libs
                    + " " + real.getAbsolutePath() + " \"$@\"\n";
            try (java.io.FileOutputStream out = new java.io.FileOutputStream(f)) {
                out.write(body.getBytes(StandardCharsets.UTF_8));
            }
            f.setExecutable(true, false);
            f.setReadable(true, false);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    /** 把误包装成脚本的原生模块（.node/.so）还原。 */
    private static int restoreNativeModules(File dir, int depth) {
        if (dir == null || depth > 6) return 0;
        File[] list = dir.listFiles();
        if (list == null) return 0;
        int n = 0;
        for (File f : list) {
            try {
                if (f.isDirectory()) {
                    n += restoreNativeModules(f, depth + 1);
                    continue;
                }
                String nm = f.getName();
                if (!nm.endsWith(".node.elf") && !nm.endsWith(".so.elf") && !nm.endsWith(".dylib.elf")) continue;
                File orig = new File(f.getAbsolutePath().substring(0, f.getAbsolutePath().length() - 4));
                if (orig.exists() && !orig.delete()) continue;
                if (f.renameTo(orig)) n++;
            } catch (Exception ignored) {
            }
        }
        return n;
    }

    /** 递归找 ELF 并包装（限深 5），用于 node_modules 里的 ripgrep/esbuild 等。 */
    private static int wrapElvesUnder(File dir, int depth, String loader, String libs) {
        if (dir == null || depth > 5) return 0;
        File[] list = dir.listFiles();
        if (list == null) return 0;
        int n = 0;
        for (File f : list) {
            if (f.isDirectory()) {
                n += wrapElvesUnder(f, depth + 1, loader, libs);
            } else if (wrapOne(f, loader, libs)) {
                n++;
            }
        }
        return n;
    }

    /** bare mode argv: bionic node + dsh bin.js. */
    /** 诊断：App 域里跑一次 libgit.so --version（files/dbg-git 存在时）。 */
    static void selfCheckGit(Context ctx, String nativeDir) {
        if (!new File(ctx.getFilesDir(), "dbg-git").isFile()) return;
        try {
            String tmp = new File(ctx.getFilesDir(), "tmp/gittest").getAbsolutePath();
            new File(tmp).mkdirs();
            String[][] runs = {
                    {"--version"},
                    {"init"},
                    {"status", "--short"},
            };
            for (String[] args : runs) {
                java.util.List<String> cmd = new java.util.ArrayList<>();
                cmd.add(nativeDir + "/libgit.so");
                for (String a : args) cmd.add(a);
                ProcessBuilder pb = new ProcessBuilder(cmd);
                pb.redirectErrorStream(true);
                pb.directory(new File(tmp));
                pb.environment().put("LD_LIBRARY_PATH", nativeDir);
                pb.environment().put("HOME", ctx.getFilesDir() + "/tmp");
                Process pr = pb.start();
                java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
                byte[] buf = new byte[4096];
                int n;
                while ((n = pr.getInputStream().read(buf)) > 0) bos.write(buf, 0, n);
                pr.waitFor();
                String out = bos.toString("UTF-8").trim();
                try (java.io.FileOutputStream fo = new java.io.FileOutputStream(
                        new File(ctx.getFilesDir(), "app.log"), true)) {
                    fo.write(("[git-test] " + String.join(" ", args) + " exit=" + pr.exitValue()
                            + " " + out.replace((char) 10, '|') + (char) 10)
                            .getBytes(StandardCharsets.UTF_8));
                }
            }
        } catch (Exception e) {
            Log.w("FNDSH", "git 自检失败 " + e);
        }
    }

    /** 把 assets/git-js.mjs 铺到 <root>/root/git-js.mjs（git 远程操作走纯 JS）。 */
    static void ensureGitJs(Context ctx, File root) {
        File dst = new File(root, "root/git-js.mjs");
        try {
            String cur = dst.isFile()
                    ? new String(java.nio.file.Files.readAllBytes(dst.toPath()),
                            java.nio.charset.StandardCharsets.UTF_8)
                    : "";
            if (cur.contains("GITJS_V3")) return;
            try (java.io.InputStream in = ctx.getAssets().open("git-js.mjs");
                 java.io.FileOutputStream out = new java.io.FileOutputStream(dst)) {
                byte[] buf = new byte[1 << 13];
                int n;
                while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            }
        } catch (Exception e) {
            Log.w("FNDSH", "git-js 写入失败 " + e);
        }
    }

    /** 生成 <root>/root/bash-init.sh：给 dsh 的 bash 工具提供 npm/pnpm/npx 函数。 */
    static void ensureBashEnv(File root, String nativeDir) {
        File out = new File(root, "root/bash-init.sh");
        String r = root.getAbsolutePath();
        String nl = String.valueOf((char) 10);
        String q = String.valueOf((char) 34);
        StringBuilder b = new StringBuilder();
        b.append("# 由 App 生成：非交互 bash 的 BASH_ENV").append(nl);
        b.append("if [ -n ").append(q).append("$DSHAPP_NODE").append(q).append(" ]; then").append(nl);
        b.append("  npm()  { ").append(q).append("$DSHAPP_NODE").append(q).append(" ")
                .append(q).append(r).append("/usr/local/lib/node_modules/npm/bin/npm-cli.js").append(q)
                .append(" ").append(q).append("$@").append(q).append("; }").append(nl);
        b.append("  npx()  { ").append(q).append("$DSHAPP_NODE").append(q).append(" ")
                .append(q).append(r).append("/usr/local/lib/node_modules/npm/bin/npx-cli.js").append(q)
                .append(" ").append(q).append("$@").append(q).append("; }").append(nl);
        b.append("  pnpm() { ").append(q).append("$DSHAPP_NODE").append(q).append(" ")
                .append(q).append(r).append("/usr/local/lib/deepseekharness-pnpm/bin/pnpm.cjs").append(q)
                .append(" ").append(q).append("$@").append(q).append("; }").append(nl);
        b.append("  git() {").append(nl);
        b.append("    case ").append(q).append("$1").append(q).append(" in").append(nl);
        b.append("      clone|pull|push|fetch)").append(nl);
        b.append("        if [ ! -d ").append(q).append("$HOME/.fndsh/node_modules/isomorphic-git").append(q)
                .append(" ] && [ ! -f ").append(q).append("$HOME/.fndsh/.gitjs-fail").append(q).append(" ]; then").append(nl);
        b.append("          echo ").append(q).append("[fndsh] 首次用 git 远程，正在装 isomorphic-git（约两分钟）…").append(q).append(" >&2").append(nl);
        b.append("          npm install --prefix ").append(q).append("$HOME/.fndsh").append(q)
                .append(" isomorphic-git --no-audit --no-fund >&2 || touch ").append(q)
                .append("$HOME/.fndsh/.gitjs-fail").append(q).append(nl);
        b.append("        fi").append(nl);
        b.append("        ").append(q).append("$DSHAPP_NODE").append(q).append(" ")
                .append(q).append(r).append("/root/git-js.mjs").append(q).append(" ").append(q).append("$@").append(q).append(" ;;").append(nl);
        b.append("      *) command git ").append(q).append("$@").append(q).append(" ;;").append(nl);
        b.append("    esac").append(nl);
        b.append("  }").append(nl);
        b.append("fi").append(nl);
        b.append("# 根文件系统只读，/tmp 不存在；统一给一个可写临时目录").append(nl);
        b.append("export TMPDIR=$HOME/.fndsh/tmp").append(nl);
        b.append("mkdir -p ").append(q).append("$TMPDIR").append(q).append(nl);
        b.append("export GIT_TEMPLATE_DIR=$HOME/.fndsh/git-templates").append(nl);
        b.append("if [ ! -d ").append(q).append("$GIT_TEMPLATE_DIR").append(q).append(" ]; then mkdir -p ").append(q).append("$GIT_TEMPLATE_DIR").append(q).append("; fi").append(nl);
        b.append("export GIT_CONFIG_GLOBAL=").append(q).append("$HOME/.fndsh/gitconfig").append(q).append(nl);
        b.append("if [ ! -f ").append(q).append("$GIT_CONFIG_GLOBAL").append(q).append(" ]; then").append(nl);
        b.append("  mkdir -p ").append(q).append("$HOME/.fndsh").append(q).append(nl);
        b.append("  printf ").append(q)
                .append("[init]\\n\\tdefaultBranch = main\\n[user]\\n\\tname = dsh-agent\\n\\temail = dsh@localhost\\n")
                .append(q).append(" > ").append(q).append("$GIT_CONFIG_GLOBAL").append(q).append(nl);
        b.append("fi").append(nl);
        try (java.io.FileOutputStream fo = new java.io.FileOutputStream(out)) {
            fo.write(b.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
        } catch (Exception e) {
            Log.w("FNDSH", "bash-init 写入失败 " + e);
        }
    }


    static List<String> bareArgv(File root, String nativeDir, String host) {
        String r = root.getAbsolutePath();
        List<String> cmd = new ArrayList<>();
        cmd.add(nativeDir + "/libnode.so");
        cmd.add(r + "/usr/local/lib/node_modules/@deepseek-ai/dsh/lib/bin.js");
        cmd.add("web");
        cmd.add("--no-open");
        cmd.add("--host");
        cmd.add(host);
        cmd.add("--port");
        cmd.add(String.valueOf(PORT));
        return cmd;
    }

    private static void appendSelfCheck(Context ctx, String line) {
        try (java.io.FileOutputStream out = new java.io.FileOutputStream(
                new File(ctx.getFilesDir(), "app.log"), true)) {
            out.write((line + "\n").getBytes(java.nio.charset.StandardCharsets.UTF_8));
        } catch (Exception ignored) {
        }
    }

    /** 自检：在 App 自己的进程域里跑一次 exec，把结果写进 app.log。 */
    static void selfCheckExec(Context ctx, File root, String nativeDir) {
        String r = root.getAbsolutePath();
        String[] cmds = {
                "bash -c 'echo SELF-BASH-OK'",
                r + "/bin/bash -c 'echo SELF-PATH-OK'",
                "ls /",
        };
        for (String c : cmds) {
            try {
                List<String> cmd = new ArrayList<>();
                cmd.add(nativeDir + "/libld.so");
                cmd.add("--library-path");
                cmd.add(r + "/lib/aarch64-linux-gnu:" + r + "/usr/lib/aarch64-linux-gnu:" + r + "/lib");
                cmd.add(r + "/bin/bash.elf");
                cmd.add("-c");
                cmd.add(c);
                ProcessBuilder pb = new ProcessBuilder(cmd);
                pb.redirectErrorStream(true);
                pb.directory(new File(r, "root"));
                pb.environment().put("PATH", r + "/root/binshim:" + r + "/usr/local/bin:" + r + "/usr/bin:/system/bin");
                pb.environment().put("HOME", r + "/root");
                Process p = pb.start();
                java.io.InputStream in = p.getInputStream();
                byte[] buf = new byte[4096];
                int n = in.read(buf);
                p.waitFor();
                String out = n > 0 ? new String(buf, 0, n, java.nio.charset.StandardCharsets.UTF_8).trim() : "";
                appendSelfCheck(ctx, "[selfcheck] " + c + " -> exit=" + p.exitValue() + " out=" + out);
            } catch (Exception e) {
                appendSelfCheck(ctx, "[selfcheck] " + c + " -> FAIL " + e);
            }
        }
    }

    /**
     * dsh 自带的 ripgrep 是 glibc 的，App 域跑不了（SIGSYS/EACCES）。
     * 每次启动都重建符号链接，指向当前 nativeLibraryDir 里的 bionic 版 librg.so
     * （App 升级后 nativeLibraryDir 会变，旧链接会失效）。
     */
    static void fixRipgrep(File root, String nativeDir) {
        File ourRg = new File(nativeDir, "librg.so");
        if (!ourRg.isFile()) return;
        File rg = new File(root,
                "usr/local/lib/node_modules/@deepseek-ai/dsh/node_modules"
                        + "/@vscode/ripgrep-linux-arm64/bin/rg");
        try {
            File dir = rg.getParentFile();
            if (dir != null && !dir.isDirectory()) dir.mkdirs();
            File bak = new File(rg.getAbsolutePath() + ".glibc");
            if (rg.exists() && !java.nio.file.Files.isSymbolicLink(rg.toPath()) && !bak.isFile()) {
                rg.renameTo(bak);
            }
            if (java.nio.file.Files.isSymbolicLink(rg.toPath()) || rg.exists()) rg.delete();
            java.nio.file.Files.createSymbolicLink(rg.toPath(), ourRg.toPath());
            Log.i("DSHApp", "rg -> " + ourRg.getAbsolutePath());
        } catch (Exception e) {
            Log.w("DSHApp", "rg 链接失败: " + e);
        }
    }

    /**
     * 诊断：在 App 自己的进程域里用 node 的 child_process.spawn 起 bash，
     * 把真实 errno 打进 app.log。只在 files/dbg-spawn 存在时执行。
     */
    static void selfCheckSpawn(Context ctx, File root, String nativeDir) {
        File flag = new File(ctx.getFilesDir(), "dbg-spawn");
        if (!flag.isFile()) return;
        String r = root.getAbsolutePath();
        String r2 = r;
        String nd = nativeDir;
        String nd2 = nativeDir;
        String nd3 = nativeDir;
        String code = "const{spawn}=require('node:child_process');"
                + "const env=Object.assign({},process.env,{PATH:'/system/bin:/system/xbin'});"
                + "const p=spawn('" + nd3 + "/libbash.so',['-c','ls -1 / | head -3; echo ---; which ls; grep -c . /proc/version; echo TOOLBOX-OK'],{env:env});"
                + "p.on('error',e=>console.log('ERR '+e.code));"
                + "p.stdout.on('data',d=>console.log('[out] '+String(d).trim().replace(/\\n/g,' | ')));"
                + "p.stderr.on('data',d=>console.log('[err] '+String(d).trim().slice(0,200)));"
                + "p.on('close',c=>console.log('[exit] '+c));";
        try {
            java.util.List<String> cmd = new java.util.ArrayList<>();
            cmd.add(nativeDir + "/libnode.so");
            cmd.add("-e");
            cmd.add(code);
            ProcessBuilder pb = new ProcessBuilder(cmd);
            pb.redirectErrorStream(true);
            pb.environment().put("PATH", r + "/root/binshim:" + r + "/usr/local/bin:/system/bin");
            pb.environment().put("HOME", r + "/root");
            pb.environment().put("LD_LIBRARY_PATH", nativeDir);
            pb.directory(new File(r, "root"));
            Process pr = pb.start();
            java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int n;
            while ((n = pr.getInputStream().read(buf)) > 0) bos.write(buf, 0, n);
            pr.waitFor();
            String out = bos.toString("UTF-8").trim();
            try (java.io.FileOutputStream fo = new java.io.FileOutputStream(
                    new File(ctx.getFilesDir(), "app.log"), true)) {
                fo.write(("[spawn-test] " + out.replace('\n', '|') + "\n").getBytes(StandardCharsets.UTF_8));
            }
        } catch (Exception e) {
            Log.w("FNDSH", "spawn 自检失败 " + e);
        }
    }

    /** proot 的命令行（dsh 与终端页共用）。 */
    static List<String> buildArgv(Context ctx, File root, String nativeDir, String guestCommand) {
        List<String> cmd = new ArrayList<>();
        // 优先用 files/linux/proot-alt 里的 proot（来自 DSHBox 的构建，实测能跑通 dsh）；
        // 不存在时回退到 APK 自带的 libproot.so。
        // 优先用 DSHBox 的 proot（libproot2.so，随 APK 打进 jniLibs，可执行）：
        // 它在本机能完整跑通 dsh；我们 fork 那份会让 ptrace 在多线程下死锁。
        // 默认用**我们自己的** proot（libproot.so）：实测它能跑通 dsh 的多轮对话。
        // DSHBox 的 libproot2.so 只在 files/useproot2 存在时启用（实验用）。
        // proot 选择优先级：
        //   files/useproot3 → libproot3.so（termux 5.1.107.102，最新）
        //   files/useproot2 → libproot2.so（DSHBox 那份）
        //   否则           → libproot.so（fork 自带，5.1.107.92）
        File p3 = new File(nativeDir, "libproot3.so");
        File p2 = new File(nativeDir, "libproot2.so");
        boolean use3 = p3.isFile() && new File(ctx.getFilesDir(), "useproot3").exists()
                && !new File(ctx.getFilesDir(), "useproot3-off").exists();
        boolean use2 = !use3 && p2.isFile() && new File(ctx.getFilesDir(), "useproot2").exists();
        String prootPath = use3 ? p3.getAbsolutePath()
                : (use2 ? p2.getAbsolutePath() : nativeDir + "/libproot.so");
        cmd.add(prootPath);
        // 关键修复：**不要**加 --link2symlink / -L，也不要绑 .l2s。
        // （硬链接需求改用补丁解决：dsh 会话日志的 link() 已替换成 rename()）
        // 实测（真机 4.19 内核）：link2symlink 的符号链接农场会让 proot 的 ptrace 在
        // 「多线程 + 阻塞 syscall」时死锁 —— 主线程卡在 ppoll(1 个 socket) 上，
        // 整个 dsh web 假死（session/create 之后必现）。去掉后连续 90s 稳定。
        // Android 宿主没有 /dev/shm，容器里也就没有；node 的 native 模块 / worker 可能要用它，
        // 挂一个 app 私有目录过去（DSHBox 也特别强调要让 /dev/shm 可用）。
        File shm = new File(ctx.getFilesDir(), "linux/tmp/shm");
        if (shm.isDirectory() || shm.mkdirs()) {
            cmd.add("-b");
            cmd.add(shm.getAbsolutePath() + ":/dev/shm");
        }
        cmd.add("--kill-on-exit");
        // 不要加 -0（fake root）：真机实测加上它以后，proot 要改写 uid/gid 相关系统调用，
        // 多线程下会和 ptrace 打架 → dsh 主线程卡死在 ppoll。DSHBox 同样不传 -0。
        cmd.add("--rootfs=" + root.getAbsolutePath());
        cmd.add("--cwd=/root");   // 进入容器后由 guestCommand 再 cd 到 /root/projects
        cmd.add("-b");
        cmd.add("/dev");
        cmd.add("-b");
        cmd.add("/proc");
        cmd.add("-b");
        cmd.add("/sys");
        cmd.add("-b");
        cmd.add("/system");
        cmd.add("-b");
        cmd.add("/apex");
        cmd.add("/bin/bash");
        cmd.add("-c");
        cmd.add(guestCommand);
        return cmd;
    }

    /** proot 的运行环境（LD_LIBRARY_PATH / PROOT_* / 容器内的 HOME、PATH）。 */
    static void applyEnv(ProcessBuilder builder, Context ctx, File root, String nativeDir,
                         File libDir, File tmpDir) throws IOException {
        java.util.Map<String, String> env = builder.environment();
        env.put("LD_LIBRARY_PATH", libDir.getAbsolutePath() + ":" + nativeDir);
        env.put("PROOT_TMP_DIR", tmpDir.getAbsolutePath());
        boolean use3 = new File(nativeDir, "libproot3.so").isFile()
                && new File(ctx.getFilesDir(), "useproot3").exists()
                && !new File(ctx.getFilesDir(), "useproot3-off").exists();
        boolean use2 = !use3 && new File(nativeDir, "libproot2.so").isFile()
                && new File(ctx.getFilesDir(), "useproot2").exists();
        env.put("PROOT_LOADER", nativeDir
                + (use3 ? "/libprootloader3.so" : (use2 ? "/libprootloader2.so" : "/libprootloader.so")));
        env.put("PROOT_L2S_DIR", new File(root, ".l2s").getAbsolutePath());
        if (bareMode(ctx) || bareMuslMode(ctx)) {
            Bootstrap.ensureMagicDb(ctx, root);
            Bootstrap.ensureWallpaperBust(root);
            Bootstrap.ensurePaletteDynamic(root);
            Bootstrap.ensurePythonStdlib(ctx, root);
            ensureBashEnv(root, ctx.getApplicationInfo().nativeLibraryDir);
            ensureGitJs(ctx, root);
            selfCheckGit(ctx, ctx.getApplicationInfo().nativeLibraryDir);
            String r = root.getAbsolutePath();
            env.put("HOME", r + "/root");
            env.put("DSH_HOME", r + "/root/.dsh");
            env.put("TMPDIR", r + "/tmp");
            // /system/bin 放最前：Android 自带的 toybox 提供 ls/cat/grep/sed/tar/find 等，
            // 这些在 App 域能执行；而 rootfs 里的 /usr/bin/* 是 glibc 程序，
            // 既 exec 不了（/data 下的脚本 EACCES），跑起来也会被 seccomp 杀（SIGSYS）。
            env.put("PATH", "/system/bin:/system/xbin:"
                    + r + "/root/binshim:" + r + "/usr/local/bin:" + r + "/usr/bin:"
                    + r + "/bin:" + r + "/usr/sbin:" + r + "/sbin");
            // bionic 工具（librg.so 等）的依赖库都在 nativeLibraryDir，必须给它搜索路径
            env.put("LD_LIBRARY_PATH", nativeDir);
            Bootstrap.ensureFlockPatch(ctx, root);   // 兜底：插件重装会盖回原版
            env.put("DSHAPP_BRIDGE_TOKEN", r + "/root/.dsh/.bridge_token");
            java.io.File bionicBash = new java.io.File(nativeDir, "libbash.so");
            if (bionicBash.isFile()) env.put("DSHAPP_BASH", bionicBash.getAbsolutePath());
            java.io.File bionicNode = new java.io.File(nativeDir, "libnode.so");
            if (bionicNode.isFile()) env.put("DSHAPP_NODE", bionicNode.getAbsolutePath());
            java.io.File bashInit = new java.io.File(r, "root/bash-init.sh");
            if (bashInit.isFile()) {
                env.put("BASH_ENV", bashInit.getAbsolutePath());
                env.put("DSHAPP_INIT", bashInit.getAbsolutePath());   // dsh 的 bash 工具会 source 它
            }
            // 用户自定义环境变量：files/env.local，每行 KEY=VALUE，重启后仍然生效
            try {
                java.io.File envLocal = new java.io.File(ctx.getFilesDir(), "env.local");
                if (envLocal.isFile()) {
                    java.util.List<String> lines = java.nio.file.Files.readAllLines(
                            envLocal.toPath(), java.nio.charset.StandardCharsets.UTF_8);
                    for (String raw : lines) {
                        String line = raw.trim();
                        if (line.isEmpty() || line.startsWith("#")) continue;
                        int eq = line.indexOf('=');
                        if (eq <= 0) continue;
                        String k = line.substring(0, eq).trim();
                        String v = line.substring(eq + 1).trim();
                        if (!k.isEmpty()) env.put(k, v);
                    }
                    Log.i("FNDSH", "已加载 env.local");
                }
            } catch (Exception e) {
                Log.w("FNDSH", "env.local 读取失败 " + e);
            }
            java.io.File magicDb = new java.io.File(r, "root/magic.mgc");
            if (magicDb.isFile()) env.put("MAGIC", magicDb.getAbsolutePath());
            java.io.File pyHome = new java.io.File(r, "root/py314");
            if (pyHome.isDirectory()) {
                env.put("PYTHONHOME", pyHome.getAbsolutePath());
                env.put("PYTHONPATH", pyHome.getAbsolutePath() + "/lib/python3.14:"
                        + pyHome.getAbsolutePath() + "/lib/python3.14/lib-dynload");
            }
            java.io.File bionicRg = new java.io.File(nativeDir, "librg.so");
            if (bionicRg.isFile()) env.put("DSHAPP_RG", bionicRg.getAbsolutePath());
            java.io.File dnsShim = new java.io.File(r, "root/dns-shim.js");
            if (dnsShim.isFile()) {
                env.put("NODE_OPTIONS", "--require=" + dnsShim.getAbsolutePath());
            }
            // 优先用系统的 CA 库（随系统更新，不会过期）；打包的 Mozilla 证书只作兜底
            java.io.File sysCa = new java.io.File("/system/etc/security/cacerts");
            if (sysCa.isDirectory()) {
                env.put("SSL_CERT_DIR", sysCa.getAbsolutePath());
            }
            java.io.File ca = new java.io.File(ctx.getFilesDir(), "ca-bundle.pem");
            if (ca.isFile()) env.put("NODE_EXTRA_CA_CERTS", ca.getAbsolutePath());
            java.io.File nodeLibs = new java.io.File(ctx.getFilesDir(), "linux/node-bionic/lib");
            env.put("LD_LIBRARY_PATH", nodeLibs.getAbsolutePath() + ":" + ctx.getApplicationInfo().nativeLibraryDir);
            env.put("DSH_PERMISSION_MODE", "danger-full-access");
            env.put("DSH_CONFIRM", "0");
            env.put("BROWSER", "true");
            env.put("TERM", "xterm-256color");
            return;      // bare 模式不需要 proot 的那些环境
        }
        env.put("HOME", "/root");
        env.put("TMPDIR", "/tmp");
        env.put("TERM", "xterm-256color");
        // 离线对照实验：把模型请求指向本地假服务（adb reverse 18090）。
        // 观察只有不依赖外网时，发消息还卡不卡。
        if (new java.io.File(ctx.getFilesDir(), "fake-llm").exists()) {
            env.put("DEEPSEEK_BASE_URL", "http://127.0.0.1:18090");
            env.put("DEEPSEEK_API_KEY", "sk-fake-local");
        }
        // 诊断：让 worker 线程也加载探针（见 /root/.dsh/preload-workers.cjs）
        if (!new java.io.File(ctx.getFilesDir(), "noprobe").exists()) {
            // 主线程也要加载探针（blockspy 负责包 fs/child_process 同步 API 并写日志），
            // preload-workers 负责让 worker 线程也继承 --require。
            env.put("NODE_OPTIONS",
                    "--require=/root/.dsh/blockspy.js --require=/root/.dsh/preload-workers.cjs");
        }
        env.put("PATH", "/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin");
    }

    /** 在容器里跑一条命令并等它结束，返回合并后的输出（终端页用）。 */
    static String runOnce(Context ctx, String command, int timeoutSeconds) throws IOException {
        File root = Bootstrap.rootfs(ctx);
        String nativeDir = ctx.getApplicationInfo().nativeLibraryDir;
        File libDir = new File(ctx.getFilesDir(), "linux/proot-libs");
        File tmpDir = new File(ctx.getFilesDir(), "linux/tmp");
        List<String> cmd = buildArgv(ctx, root, nativeDir,
                "export HOME=/root && export PATH=/usr/local/bin:/usr/bin:/bin:/usr/sbin:/sbin && "
                        + "cd /root && " + command);
        ProcessBuilder builder = new ProcessBuilder(cmd);
        builder.redirectErrorStream(true);
        applyEnv(builder, ctx, root, nativeDir, libDir, tmpDir);
        Process process = builder.start();

        // stdin 必须关掉：命令等输入时会一直卡在读上，超时就永远不生效
        try {
            process.getOutputStream().close();
        } catch (Exception ignored) { }

        final StringBuilder out = new StringBuilder();
        final boolean[] truncatedFlag = new boolean[1];
        final int[] keptBytes = new int[1];
        // 读放在独立线程里，主线程只负责等超时；否则命令无输出时 readLine() 先卡住
        Thread readerThread = new Thread(() -> {
            try (java.io.BufferedReader reader = new java.io.BufferedReader(
                    new java.io.InputStreamReader(process.getInputStream(),
                            java.nio.charset.StandardCharsets.UTF_8))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    // 超限只停累积，不能关流：关掉 stdout 子进程会收 SIGPIPE 而死
                    int bytes = line.getBytes(java.nio.charset.StandardCharsets.UTF_8).length + 1;
                    synchronized (out) {
                        if (keptBytes[0] + bytes > 200_000) {
                            truncatedFlag[0] = true;
                        } else {
                            out.append(line).append('\n');
                            keptBytes[0] += bytes;
                        }
                    }
                }
            } catch (Exception ignored) { }
        }, "runOnce-reader");
        readerThread.setDaemon(true);
        readerThread.start();

        boolean finished = false;
        try {
            finished = process.waitFor(timeoutSeconds, java.util.concurrent.TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        if (!finished) {
            process.destroyForcibly();
            synchronized (out) {
                out.append("\n[超时 ").append(timeoutSeconds).append("s，已终止]\n");
            }
        }
        // 收尾：等读线程把剩余输出吐出来，最多再等 1 秒
        try {
            readerThread.join(1000);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        synchronized (out) {
            if (truncatedFlag[0]) out.append("\n[输出过长，已截断]\n");
            return out.toString();
        }
    }

    private static void copyNative(String nativeDir, String name, File target) throws IOException {
        File source = new File(nativeDir, name);
        if (!source.isFile()) return;
        if (target.isFile() && target.length() == source.length()) return;
        try (java.io.InputStream in = new java.io.FileInputStream(source);
             java.io.FileOutputStream out = new java.io.FileOutputStream(target)) {
            byte[] buf = new byte[64 * 1024];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
        }
        target.setReadable(true, false);
        target.setExecutable(true, false);
    }

    // 跨块解码用：把上一块末尾不完整的字节留到下一块
    private final java.nio.ByteBuffer decodeBuf = java.nio.ByteBuffer.allocate(16384);
    private final java.nio.charset.CharsetDecoder decoder =
            StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(java.nio.charset.CodingErrorAction.REPLACE)
                    .onUnmappableCharacter(java.nio.charset.CodingErrorAction.REPLACE);

    /**
     * 按 UTF-8 解码一块字节。切在汉字中间时，不完整的尾部会留在 decodeBuf 里，
     * 下次拼上再解——直接 new String(chunk) 会在每块边界吐 U+FFFD。
     */
    private synchronized String decodeChunk(byte[] chunk, int n) {   // 两代 watch 可能同时在跑
        StringBuilder out = new StringBuilder();
        try {
            // 上一块若留下超过窗口的残留（并发/异常），先丢掉，绝不能让 put 溢出
            if (decodeBuf.remaining() < n) decodeBuf.clear();
            decodeBuf.put(chunk, 0, n);
            decodeBuf.flip();
            java.nio.CharBuffer cb = java.nio.CharBuffer.allocate(decodeBuf.remaining() + 16);
            java.nio.charset.CoderResult r = decoder.decode(decodeBuf, cb, false);
            while (r.isOverflow()) {
                cb.flip();
                out.append(cb);
                cb = java.nio.CharBuffer.allocate(decodeBuf.remaining() + 16);
                r = decoder.decode(decodeBuf, cb, false);
            }
            cb.flip();
            out.append(cb);
        } catch (Exception e) {
            decodeBuf.clear();
        } finally {
            decodeBuf.compact();      // 未解完的字节留到下一块
        }
        return out.toString();
    }

    /** 跟着日志文件读（输出已重定向到文件），从里面抓鉴权链接并驱动退出处理。 */
    private void watch(java.io.File outFile, Listener listener, long my) {
        Process proc;
        synchronized (this) {
            proc = process;
        }
        if (proc == null) return;
        boolean authSent = false;
        long pos = 0;
        StringBuilder carry = new StringBuilder();
        java.io.RandomAccessFile raf = null;
        try {
            if (outFile.isFile()) pos = outFile.length();
            byte[] chunk = new byte[64 * 1024];   // 一次多读点：原来 8KB×4 次/秒 上限才 32KB/s
            while (true) {
                boolean done = !proc.isAlive();
                long len = outFile.length();
                if (len > pos) {
                    if (raf == null) raf = new java.io.RandomAccessFile(outFile, "r");
                    raf.seek(pos);
                    int n;
                    // 一次把积压的都读完，不睡觉
                    while ((n = raf.read(chunk)) > 0) {
                        pos += n;
                        carry.append(decodeChunk(chunk, n));
                        int nl;
                        while ((nl = carry.indexOf("\n")) >= 0) {
                            String line = carry.substring(0, nl).replace("\r", "");
                            carry.delete(0, nl + 1);
                            // 旧代际的 watcher 收尾期间不要再往 UI 推
                            if (gen != my) break;
                            listener.onLine(line);
                            if (!authSent) {
                                Matcher matcher = AUTH.matcher(line);
                                if (matcher.find()) {
                                    authSent = true;
                                    listener.onAuth(matcher.group());
                                }
                            }
                        }
                        if (gen != my) break;
                    }
                    if (carry.length() > 64 * 1024) carry.setLength(0);
                } else if (len < pos) {
                    if (raf != null) { try { raf.close(); } catch (Exception ignored) { } raf = null; }
                    pos = 0;            // 文件被截断/重写
                }
                if (gen != my && done) break;
                if (done && len <= pos) break;
                try {
                    Thread.sleep(done ? 50 : 200);
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    break;
                }
            }
        } catch (Exception e) {
            if (gen == my) Log.w(TAG, "tail 日志结束: " + e.getMessage());
        } finally {
            if (raf != null) { try { raf.close(); } catch (Exception ignored) { } }
        }
        int code;
        try {
            code = proc.waitFor();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return;
        }
        if (gen != my) return;
        listener.onExit(code);
    }


    /** 扫 /proc，杀掉本 app uid 下命令行含 libproot / dsh 的残留进程。 */
    static void killStrays(Context ctx) {
        int uid = android.os.Process.myUid();
        File proc = new File("/proc");
        File[] pids = proc.listFiles();
        if (pids == null) return;
        for (File dir : pids) {
            String name = dir.getName();
            if (!name.matches("[0-9]+")) continue;
            int pid = Integer.parseInt(name);
            if (pid == android.os.Process.myPid()) continue;
            try {
                String cmd = new String(java.nio.file.Files.readAllBytes(
                        new File(dir, "cmdline").toPath()), StandardCharsets.UTF_8);
                boolean stray = cmd.contains("libproot")
                        || cmd.contains("dsh web")
                        || cmd.contains("@deepseek-ai/dsh")
                        || cmd.contains("bin.js web");
                if (!stray) continue;
                // 只动自己的进程
                String status = new String(java.nio.file.Files.readAllBytes(
                        new File(dir, "status").toPath()), StandardCharsets.UTF_8);
                if (!status.contains("Uid:	" + uid)) continue;
                android.os.Process.sendSignal(pid, 9);
                Log.w(TAG, "杀掉残留进程 " + pid + " (" + cmd.replace('\u0000', ' ').trim() + ")");
            } catch (Exception ignored) {
            }
        }
    }

    /** 停掉并等到端口真的释放（proot 被 SIGKILL 时 --kill-on-exit 跑不到，node 会残留）。 */
    public synchronized void stopAndWait(long ms) {
        stop();
        long end = System.currentTimeMillis() + Math.max(ms, 8000);
        while (System.currentTimeMillis() < end) {
            boolean busy;
            try (java.net.Socket s = new java.net.Socket()) {
                s.connect(new java.net.InetSocketAddress("127.0.0.1", PORT), 400);
                busy = true;
            } catch (Exception e) {
                busy = false;
            }
            if (!busy) return;
            killStrays(null);            // 端口还被占 → 清掉残留 proot/node
            try { Thread.sleep(250); } catch (InterruptedException e) { Thread.currentThread().interrupt(); return; }
        }
        Log.w(TAG, "stopAndWait: 端口 " + PORT + " 仍被占用");
    }

    public synchronized void stop() {
        gen++;                      // 让旧 tail 线程立即失效（不再 onExit）
        Process proc = process;
        process = null;
        if (proc == null) return;
        try {
            // proot 带 --kill-on-exit：杀掉启动器即可连带清理容器内进程
            proc.destroy();                     // SIGTERM：让 proot 跑 --kill-on-exit
            if (!proc.waitFor(3000, java.util.concurrent.TimeUnit.MILLISECONDS)) {
                Log.w(TAG, "SIGTERM 未生效，强杀（容器内进程可能残留）");
                proc.destroyForcibly();
                proc.waitFor(2, java.util.concurrent.TimeUnit.SECONDS);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            proc.destroyForcibly();
        }
    }
}
