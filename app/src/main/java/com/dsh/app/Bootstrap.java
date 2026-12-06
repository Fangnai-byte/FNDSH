package com.dsh.app;

import android.content.Context;
import android.util.Log;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.util.zip.GZIPInputStream;
import java.nio.charset.StandardCharsets;

/**
 * 首次启动把随包的 rootfs 与 dsh 运行时解到应用私有目录。
 * 只做「解压 + 标记」，不做 fork 那套几十步的安装流水线。
 */
public final class Bootstrap {
    private static final String TAG = "DSHApp";

    /** 随包安装的界面插件（顺序即 bundles 里的顺序）。 */
    private static final String[] PLUGINS = {
            "dsh-web-mobile",        // 手机端适配：底部导航、抽屉
            "dsh-balance-panel",     // 余额胶囊 + 悬浮余额面板（host 自己查各 provider）
            "dsh-deepspace-theme",   // 深空玻璃拟态主题（社区）
            "dsh-status-overlay",    // 生成中的内容推到 127.0.0.1:3090 → App 系统悬浮条
            "dshapp-palette",        // 配色：通过主题服务 overrideTokens 叠一层（必须排在主题之后）
    };

    public interface Status { void onStage(String text); }

    private Bootstrap() { }

    public static File rootfs(Context ctx) {
        return new File(ctx.getFilesDir(), "linux/ubuntu");
    }

    private static File marker(Context ctx, String name) {
        return new File(ctx.getFilesDir(), "linux/" + name);
    }

    public static boolean isReady(Context ctx) {
        return marker(ctx, ".rootfs-ok").isFile() && marker(ctx, ".runtime-ok-v3").isFile();
    }

    public static void ensure(Context ctx, Status status) throws IOException {
        File root = rootfs(ctx);
        File linux = root.getParentFile();
        if (!linux.isDirectory() && !linux.mkdirs()) throw new IOException("无法创建 linux 目录");

        // 全都解过了就直接返回，省掉每次冷启动的逐项 exists 检查
        boolean runtimeReady = marker(ctx, ".rootfs-ok").isFile()
                && marker(ctx, ".runtime-ok-v3").isFile()
                && marker(ctx, ".py314-v3").isFile()
                && new File(root, "usr/local/lib/node_modules").isDirectory();
        if (runtimeReady) {
            // 解包可跳过，幂等补丁不能跳：APK 升级后 nativeLibraryDir 会变，
            // cordis.patch.yml 里的 shellPath 还指着旧路径，终端页会静默失效。
            Log.i(TAG, "运行时已就绪，跳过解包，补丁照跑");
            try {
                applyPatches(ctx, root, status);
            } catch (Exception e) {
                Log.w(TAG, "补丁应用失败: " + e);
            }
            return;
        }

        if (!marker(ctx, ".rootfs-ok").isFile()) {
            status.onStage("首次启动：解压 Ubuntu 基础环境（约 600 MB，需要一两分钟）");
            long started = System.currentTimeMillis();
            extract(ctx, "offline-rootfs.bin", root, status);
            write(marker(ctx, ".rootfs-ok"), "v1");
            Log.i(TAG, "rootfs 解压完成，用时 " + (System.currentTimeMillis() - started) + "ms");
        }

        // bare-musl：musl 版的 libgcc_s.so.1（Alpine libgcc）
        if (new File(ctx.getFilesDir(), "bare-musl").exists()) {
            File muslLib = new File(ctx.getFilesDir(), "linux/musl-lib");
            File libgcc = new File(muslLib, "libgcc_s.so.1");
            if (!muslLib.isDirectory() && !muslLib.mkdirs()) throw new IOException("无法创建 musl-lib");
            if (!libgcc.isFile()) {
                try (java.io.InputStream in = ctx.getAssets().open("musl-libgcc.so");
                     java.io.FileOutputStream out = new java.io.FileOutputStream(libgcc)) {
                    byte[] buf = new byte[64 * 1024];
                    int n;
                    while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                } catch (Exception e) {
                    status.onStage("musl libgcc 解包失败：" + e.getMessage());
                }
            }
        }
        // bare 模式下，工作区必须是**真实路径**（没有 proot，/root 不存在）
        if (new File(ctx.getFilesDir(), "bare-musl").exists()) {
            File patch = new File(root, "root/.dsh/profiles/web/cordis.patch.yml");
            String realRoot = new File(root, "root").getAbsolutePath();
            String want = "- id: workspace-controller\n  config:\n    documentsDirectory: " + realRoot + "\n";
            String cur = patch.isFile()
                    ? new String(java.nio.file.Files.readAllBytes(patch.toPath()), StandardCharsets.UTF_8) : "";
            boolean ok = cur.contains("documentsDirectory: " + realRoot);
            if (!ok) {
                String body = cur.replaceAll("(?m)^- id: workspace-controller\n(?:  .*\n)*", "");
                body = body + (body.endsWith("\n") || body.isEmpty() ? "" : "\n") + want;
                try (java.io.FileOutputStream out = new java.io.FileOutputStream(patch)) {
                    out.write(body.getBytes(StandardCharsets.UTF_8));
                }
                status.onStage("工作区已指向真实路径");
            }
            new File(root, "root/projects").mkdirs();
            // 工作区存的是**路径字符串**，bare 模式下必须都是真实路径，否则客户端会请求 /root/...
            File wsJson = new File(root, "root/.dsh/storages/workspace.json");
            if (wsJson.isFile()) {
                String ws = new String(java.nio.file.Files.readAllBytes(wsJson.toPath()), StandardCharsets.UTF_8);
                if (ws.contains("\"/root/")) {
                    ws = ws.replace("\"/root/", "\"" + realRoot + "/");
                    try (java.io.FileOutputStream out = new java.io.FileOutputStream(wsJson)) {
                        out.write(ws.getBytes(StandardCharsets.UTF_8));
                    }
                    status.onStage("工作区记录已改写为真实路径");
                }
            }
            new File(root, "root/dsh").mkdirs();
            new File(root, "root/deepseek-harness/default-workspace").mkdirs();
        }
        // bare 模式：bionic node 没有系统 CA 库，用我们打包的 Mozilla 证书
        if (new File(ctx.getFilesDir(), "bare-musl").exists()) {
            File ca = new File(ctx.getFilesDir(), "ca-bundle.pem");
            // 默认不再内置 CA（系统库够用，也避免 MPL 2.0 的分发义务）；存在才解
            if (!ca.isFile() && assetExists(ctx, "ca-bundle.pem")) {
                try (java.io.InputStream in = ctx.getAssets().open("ca-bundle.pem");
                     java.io.FileOutputStream out = new java.io.FileOutputStream(ca)) {
                    byte[] buf = new byte[64 * 1024];
                    int n;
                    while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                } catch (Exception e) {
                    status.onStage("CA 证书解包失败：" + e.getMessage());
                }
            }
        }
        // bare-musl：android 版 native addon（我们用 NDK 为 aarch64-linux-android 编的）
        // 现在的 bare 模式是默认路径（不再需要 bare-musl 标记）：
        // 只要 nativeLibraryDir 里有 libnode.so 且没被 bare-off 关掉，就必须装 android addon
        boolean bareInUse = new File(ctx.getApplicationInfo().nativeLibraryDir, "libnode.so").isFile()
                && !new File(ctx.getFilesDir(), "bare-off").exists();
        if (bareInUse && !new File(ctx.getFilesDir(), ".android-addons-ok").isFile()) {
            File nodeModules = new File(root,
                    "usr/local/lib/node_modules/@deepseek-ai/dsh/node_modules");
            try (java.io.InputStream raw = ctx.getAssets().open("android-addons.tgz");
                 java.util.zip.GZIPInputStream gz = new java.util.zip.GZIPInputStream(raw, 1 << 16)) {
                java.io.File tmpDir = new File(ctx.getFilesDir(), "linux/android-addons-tmp");
                if (!tmpDir.isDirectory() && !tmpDir.mkdirs()) throw new IOException("无法创建临时目录");
                int files = TarGz.extract(gz, tmpDir, (path, count) -> { });
                Log.i(TAG, "android-addons 解出 " + files + " 个文件");
                // nodes/* -> node_modules/*；patch/flock.js -> @deepseek-ai/node-addon-system/lib/flock.js
                copyTree(new File(tmpDir, "nodes"), nodeModules);
                java.io.File patched = new java.io.File(tmpDir, "patch/flock.js");
                if (patched.isFile()) {
                    copyFile(patched, new File(nodeModules, "@deepseek-ai/node-addon-system/lib/flock.js"));
                }
                deleteTree(tmpDir);
                new java.io.FileOutputStream(new File(ctx.getFilesDir(), ".android-addons-ok")).close();
                status.onStage("android native addon 已就位");
            } catch (Exception e) {
                status.onStage("android addon 解包失败：" + e.getMessage());
            }
        }
        // bare 模式：汇总**设备自己**的系统 CA（不随包分发，零版权问题）。
        // 覆盖不同 Android 版本的存放位置：Android 14+ 在 conscrypt APEX，OEM 可能在 product/vendor。
        if (new File(ctx.getApplicationInfo().nativeLibraryDir, "libnode.so").isFile()) {
            File ca = new File(ctx.getFilesDir(), "ca-bundle.pem");
            if (!ca.isFile()) {
                String[] dirs = {
                        "/system/etc/security/cacerts",
                        "/apex/com.android.conscrypt/cacerts",
                        "/product/etc/security/cacerts",
                        "/vendor/etc/security/cacerts",
                        "/system/etc/cacerts",
                };
                int n = 0;
                java.util.Set<String> seen = new java.util.HashSet<>();
                try (java.io.FileOutputStream out = new java.io.FileOutputStream(ca)) {
                    for (String d : dirs) {
                        File[] files = new File(d).listFiles();
                        if (files == null) continue;
                        for (File f : files) {
                            try {
                                byte[] pem = java.nio.file.Files.readAllBytes(f.toPath());
                                if (pem.length < 64) continue;
                                String fp = Integer.toHexString(java.util.Arrays.hashCode(pem));
                                if (!seen.add(fp)) continue;           // 同一张证书去重
                                out.write(pem);
                                if (pem[pem.length - 1] != '\n') out.write('\n');
                                n++;
                            } catch (Exception ignored) {
                            }
                        }
                    }
                } catch (Exception e) {
                    status.onStage("系统 CA 汇总失败：" + e.getMessage());
                }
                if (n == 0) {
                    ca.delete();
                    status.onStage("没找到系统 CA，交给 node 内置根证书");
                } else {
                    status.onStage("已汇总系统 CA " + n + " 张（设备本地，去重后）");
                }
            }
        }
        // bare-musl 模式需要 bionic node 的依赖库（libcrypto/libssl/libicu…）
        File nodeLibs = new File(ctx.getFilesDir(), "linux/node-bionic/lib");
        if (new File(ctx.getFilesDir(), "bare-musl").exists() && !new File(nodeLibs, "libcrypto.so.3").isFile()) {
            if (!nodeLibs.isDirectory() && !nodeLibs.mkdirs()) throw new IOException("无法创建 node-bionic/lib");
            try (java.io.InputStream raw = ctx.getAssets().open("node-bionic-libs.tgz");
                 java.util.zip.GZIPInputStream gz = new java.util.zip.GZIPInputStream(raw, 1 << 16)) {
                int files = TarGz.extract(gz, nodeLibs, (path, count) -> { });
                Log.i(TAG, "node-bionic-libs 解出 " + files + " 个文件");
            } catch (Exception e) {
                status.onStage("node 依赖解包失败：" + e.getMessage());
            }
            status.onStage("bionic node 依赖已就绪");
        }
        if (!marker(ctx, ".runtime-ok-v3").isFile()) {
            status.onStage("解压 dsh 运行时与依赖");
            extract(ctx, "dsh-runtime.bin", root, status);
            extractOptional(ctx, "pnpm-runtime.bin", root, status);
            extractOptional(ctx, "python-support.bin", root, status);
            extractOptional(ctx, "ubuntu-tools.bin", root, status);
            write(marker(ctx, ".runtime-ok-v3"), "v1");
        }

        applyPatches(ctx, root, status);
    }

    /**
     * 幂等补丁链：每次启动都跑，很便宜（都是字符串比对），但不跑会让功能静默失效。
     * 快路径（运行时已解包）也必须调用这里。
     */
    /**
     * dsh 要求 .credentials.yaml 顶层带 version: 1。老文件是扁平格式，
     * 会让 credentials 插件加载失败，连带十几个插件等不到 connection 服务。
     * 这里在每次启动时补上，缺什么补什么。
     */
    /**
     * 凭证文件修复。
     * dsh 的 .credentials.yaml 分两段，键格式不同：
     *   refs:    键是普通变量名 DEEPSEEK_API_KEY
     *   records: 键必须是 <scope>/<id>
     * 之前 App 重建文件时把 records 的条目写成了变量名，dsh 每次启动都 parseRecords 报错，
     * 连带 credentials 插件和后面十几个插件全起不来。这里把非法条目清掉。
     */
    /**
     * 凭证文件归一。
     * 之前的版本反复重建这个文件，留下了重复的顶层键（version / refs 各两份），
     * dsh 报 DUPLICATE_KEY 后 credentials 插件直接不加载。
     * 这里按段落重排：version 固定在最前，refs / records 各保留一份，子键去重（后者胜出）。
     */
    /**
     * 凭证文件检查。
     * 这个文件 dsh 有自己的一套写入（带锁、带 0600 权限、records 是嵌套映射）。
     * App 之前反复重建，把它拍平成 `key: value`，dsh 报 "must be a mapping" 后
     * credentials 插件不再加载——连带十几个插件起不来。
     * 现在只做一件事：发现被拍平的 records（值不是映射）就整个删掉，让 dsh 重建。
     * 之后 App 不再写这个文件。
     */
    /**
     * 凭证文件检查：只修“被拍平”的 records，修不了就删掉让 dsh 重建。
     * records 的条目必须是嵌套映射，App 早前把它写成 `key: value` 标量，
     * dsh 报 "must be a mapping" 后 credentials 插件不再加载，连带十几个插件起不来。
     * 从现在起 App 不再写这个文件。
     */
    /** 凭证文件只做检查：records 被拍平成标量就删掉，让 dsh 重建。App 不再写它。 */
    /** 凭证文件只做体检：发现被拍平的 records（含 "/" 的键带标量值）就删掉，让 dsh 重建。 */
    /**
     * 凭证文件体检。records 的每个条目必须是映射（key 下面还有缩进更深的子行）。
     * 只要出现「带 / 的键，但后面没有更深缩进的子行」，就说明文件被拍平过，
     * 直接删掉让 dsh 重建。App 不再写这个文件。
     */
    private static void ensureCredentialsLayout(File root) {
        try {
            java.io.File yml = new java.io.File(root, "root/.dsh/.credentials.yaml");
            if (!yml.isFile()) return;
            java.util.List<String> lines = java.nio.file.Files.readAllLines(yml.toPath(),
                    java.nio.charset.StandardCharsets.UTF_8);
            // 首行必须是 version: 1，缺了 dsh 直接拒绝加载
            boolean hasVer = false;
            for (String ln : lines) {
                if (ln.trim().startsWith("version:")) { hasVer = true; break; }
            }
            if (!hasVer) {
                lines.add(0, "version: 1");
                java.nio.file.Files.write(yml.toPath(),
                        String.join("\n", lines).getBytes(java.nio.charset.StandardCharsets.UTF_8));
                Log.i(TAG, "credentials 补了 version: 1");
            }
            boolean broken = false;
            for (int i = 0; i < lines.size(); i++) {
                String raw = lines.get(i);
                String t = raw.trim();
                if (t.isEmpty() || t.startsWith("#")) continue;
                int ind = 0;
                while (ind < raw.length() && raw.charAt(ind) == ' ') ind++;
                int c = t.indexOf(':');
                if (c <= 0) continue;
                String key = t.substring(0, c).trim();
                if (!key.contains("/")) continue;
                String val = t.substring(c + 1).trim();
                if (!val.isEmpty()) { broken = true; break; }          // 标量值
                // 空值：必须紧跟一行更深缩进的子行，否则也是坏了
                boolean child = false;
                for (int j = i + 1; j < lines.size(); j++) {
                    String nx = lines.get(j);
                    if (nx.trim().isEmpty()) continue;
                    int ni = 0;
                    while (ni < nx.length() && nx.charAt(ni) == ' ') ni++;
                    child = ni > ind;
                    break;
                }
                if (!child) { broken = true; break; }
            }
            if (broken && yml.delete()) Log.w(TAG, "credentials 被拍平，已删除待 dsh 重建");
        } catch (Exception ex) {
            Log.w(TAG, "credentials 检查失败 " + ex);
        }
    }

    private static void applyPatches(Context ctx, File root, Status status) throws IOException {
        ensureCredentialsLayout(root);
        stripBalancePatch(root);
        ensureBalanceTitle(root);
        ensurePnpmShim(root);
        File l2s = new File(root, ".l2s");
        if (!l2s.isDirectory() && !l2s.mkdirs()) throw new IOException("无法创建 .l2s");
        ensureDnsShim(ctx, root);
        ensureRgPatch(ctx, root);
        ensureOverlayTokenPatch(ctx, root);
        File dshHome = new File(root, "root/.dsh");
        if (!dshHome.isDirectory() && !dshHome.mkdirs()) throw new IOException("无法创建 .dsh");
        File workspace = new File(root, "root/workspace");
        if (!workspace.isDirectory() && !workspace.mkdirs()) throw new IOException("无法创建 workspace");
        seedProfilePatch(root);
        ensureShellPathPatch(root, ctx.getApplicationInfo().nativeLibraryDir);   // 必须在 seed 之后
        ensureBashPathPatch(root);
        installPlugins(ctx, root, status);
        ensureFlockPatch(ctx, root);   // 插件装完可能把补丁覆盖回去
    }

    /**
     * pnpm-runtime.bin 只提供 usr/local/lib/deepseekharness-pnpm/bin/pnpm.cjs，
     * 容器里没有 /usr/local/bin/pnpm，agent 跑 pnpm 会报 command not found。
     * 这里补一个两行的 shim 指向 node + pnpm.cjs。
     */
    /**
     * bare 模式下 node 用 --require 加载 dns 垫片；这个文件必须由 App 自己写出来，
     * 否则全新安装会 "Cannot find module .../dns-shim.js" 直接退出。
     */
    /**
     * @deepseek-ai/node-addon-system 的 flock 只认 linux/darwin，android 会直接抛
     * "flock is not supported on android-arm64"。这里用补丁版替换掉。
     *
     * 必须**每次启动**都检查：installPlugins / pnpm 重装依赖时会把原版盖回来。
     */
    static void ensureFlockPatch(Context ctx, File root) {
        File dst = new File(root,
                "usr/local/lib/node_modules/@deepseek-ai/dsh/node_modules"
                        + "/@deepseek-ai/node-addon-system/lib/flock.js");
        if (!dst.isFile()) return;
        try {
            String cur = new String(java.nio.file.Files.readAllBytes(dst.toPath()),
                    java.nio.charset.StandardCharsets.UTF_8);
            if (cur.contains("platform !== 'android'")) return;   // 已经是补丁版
            try (java.io.InputStream in = ctx.getAssets().open("flock-patched.js");
                 java.io.FileOutputStream out = new java.io.FileOutputStream(dst)) {
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            }
            Log.i(TAG, "flock.js 已换成 android 补丁版");
        } catch (Exception e) {
            Log.w(TAG, "flock 补丁写入失败: " + e);
        }
    }

    /**
     * dsh 用 @vscode/ripgrep 的 rgPath 启动 rg，而那个二进制是 glibc 的，App 域跑不了。
     * 让它优先用环境变量 DSHAPP_RG（由 Dsh.applyEnv 指向 nativeLibraryDir/librg.so）。
     * 注意：**不能**用符号链接代替——App 域 exec 的是链接所在路径（app_data_file），照样 EACCES。
     */
    /**
     * dsh-status-overlay 读的是容器路径 /root/.dsh/.bridge_token。
     * bare 模式没有 chroot，宿主上根本不存在 /root → 它读不到 token 就静默返回，
     * 悬浮条一次都不会出现。这里让它支持 DSHAPP_BRIDGE_TOKEN 环境变量。
     */
    /** 把 assets/dns-shim.js 铺到 <root>/root/dns-shim.js（老版本没有 fs.link 兜底时重写）。 */
    static void ensureDnsShim(Context ctx, File root) {
        File dst = new File(root, "root/dns-shim.js");
        try {
            if (dst.isFile() && dst.length() > 100) {
                String cur = new String(java.nio.file.Files.readAllBytes(dst.toPath()),
                        java.nio.charset.StandardCharsets.UTF_8);
                if (cur.contains("SHIM_V2")) return;   // 已经是新版
            }
            File parent = dst.getParentFile();
            if (parent != null && !parent.isDirectory()) parent.mkdirs();
            try (java.io.InputStream in = ctx.getAssets().open("dns-shim.js");
                 java.io.FileOutputStream out = new java.io.FileOutputStream(dst)) {
                byte[] buf = new byte[1 << 15];
                int n;
                while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            }
        } catch (Exception e) {
            Log.w(TAG, "dns-shim 写入失败: " + e);
        }
    }

    /** 给容器内的 pnpm / pnpx 建包装脚本（dsh 装插件时会用到）。 */
    private static void ensurePnpmShim(File root) throws IOException {
        File cjs = new File(root, "usr/local/lib/deepseekharness-pnpm/bin/pnpm.cjs");
        if (!cjs.isFile()) return;
        String nl = String.valueOf((char) 10);
        String body = String.join(nl,
                "#!/bin/sh",
                "exec /usr/local/bin/node /usr/local/lib/deepseekharness-pnpm/bin/pnpm.cjs \"$@\"",
                "");
        for (String name : new String[]{"pnpm", "pnpx"}) {
            File f = new File(root, "usr/local/bin/" + name);
            File parent = f.getParentFile();
            if (parent != null && !parent.isDirectory()) parent.mkdirs();
            write(f, body);
            f.setExecutable(true, false);
        }
    }

    static void ensureOverlayTokenPatch(Context ctx, File root) {
        File f = new File(root,
                "root/.dsh/profiles/web/node_modules/dsh-status-overlay/lib/index.js");
        if (!f.isFile()) return;
        try {
            String cur = new String(java.nio.file.Files.readAllBytes(f.toPath()),
                    java.nio.charset.StandardCharsets.UTF_8);
            if (cur.contains("DSHAPP_BRIDGE_TOKEN")) return;
            String patched = cur.replace(
                    "const TOKEN_PATH = '/root/.dsh/.bridge_token'",
                    "const TOKEN_PATH = process.env.DSHAPP_BRIDGE_TOKEN || '/root/.dsh/.bridge_token'");
            if (patched.equals(cur)) return;
            java.nio.file.Files.write(f.toPath(), patched.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            Log.i(TAG, "status-overlay token 路径已支持环境变量");
        } catch (Exception e) {
            Log.w(TAG, "status-overlay 补丁失败: " + e);
        }
    }

    /**
     * @vscode/ripgrep 的 index.js 在 Android 上会先 `require.resolve("@vscode/ripgrep-linux-arm64/bin/rg")`，
     * 这个模块级的解析一旦抛错，**整个 import 就失败**，后面任何 env 覆盖都轮不到执行。
     * 所以直接把它换成一个只读环境变量的版本（这个包只存在于 App 内部，不存在兼容问题）。
     */
    /**
     * dsh 的 bash 工具默认 spawn 名为 `bash` 的程序（走 PATH），而 PATH 里只有
     * /data 下的脚本 —— App 域不允许 exec /data 里的文件，只会得到 EACCES。
     * 唯一能执行的位置是 nativeLibraryDir，所以把 terminal-bash 的 shellPath
     * 显式指到 <nativeDir>/libbash.so。
     */
    /**
     * bash 工具（不是持久终端）在 dsh-bash-local / dsh-bash-sandbox 里写死了 `"bash"`，
     * 最终走 execvp 按 PATH 解析到 /usr/bin/bash（/data 里的脚本），App 域 exec 不了 → EACCES。
     * 这里把那两个字面量换成 `process.env.DSHAPP_BASH || "bash"`，
     * 由 Dsh.applyEnv 把 DSHAPP_BASH 指到 nativeLibraryDir/libbash.so。
     */
    static void ensureBashPathPatch(File root) {
        String base = "usr/local/lib/node_modules/@deepseek-ai/dsh/node_modules/@deepseek-ai/";
        String[][] jobs = {
                {base + "dsh-bash-local/lib/index.js", "\"bash\",\n\t\t\t\"-c\""},
                {base + "dsh-bash-sandbox/lib/index.js", "\"bash\",\n\t\t\t\"-c\""},
        };
        for (String[] job : jobs) {
            File f = new File(root, job[0]);
            if (!f.isFile()) continue;
            try {
                String cur = new String(java.nio.file.Files.readAllBytes(f.toPath()),
                        java.nio.charset.StandardCharsets.UTF_8);
                // 已经打过 bash 路径补丁的，也要补上 source 注入（不能直接 continue）
                String patched = cur.replace("\t\t\t\"bash\",",
                        "\t\t\t(process.env.DSHAPP_BASH || \"bash\"),");
                // BASH_ENV 这个 bionic bash 不认，改成显式 source 初始化脚本
                patched = patched.replace("\"-c\",\n\t\t\tcommand",
                        "\"-c\",\n\t\t\t(process.env.DSHAPP_INIT ? \"source \" + process.env.DSHAPP_INIT + \"; \" : \"\") + command");
                patched = patched.replace("\"-c\",\n\t\t\tspec.command",
                        "\"-c\",\n\t\t\t(process.env.DSHAPP_INIT ? \"source \" + process.env.DSHAPP_INIT + \"; \" : \"\") + spec.command");
                if (patched.equals(cur)) continue;
                java.nio.file.Files.write(f.toPath(), patched.getBytes(java.nio.charset.StandardCharsets.UTF_8));
                Log.i("FNDSH", "bash 路径已改成 DSHAPP_BASH: " + job[0]);
            } catch (Exception e) {
                Log.w("FNDSH", "bash 补丁失败 " + job[0] + ": " + e);
            }
        }
    }

    static void ensureShellPathPatch(File root, String nativeDir) {
        File bash = new File(nativeDir, "libbash.so");
        if (!bash.isFile()) return;
        File patch = new File(root, "root/.dsh/profiles/web/cordis.patch.yml");
        try {
            String cur = patch.isFile()
                    ? new String(java.nio.file.Files.readAllBytes(patch.toPath()),
                            java.nio.charset.StandardCharsets.UTF_8)
                    : "";
            String want = bash.getAbsolutePath();
            if (cur.contains(want) && cur.contains("terminal-bash")) return;
            String nl = String.valueOf((char) 10);
            StringBuilder sb = new StringBuilder(cur);
            if (sb.length() > 0 && sb.charAt(sb.length() - 1) != (char) 10) sb.append(nl);
            sb.append("# Android：bash 只能从 nativeLibraryDir 执行，PATH 里的脚本会 EACCES").append(nl);
            sb.append("- id: terminal-bash").append(nl);
            sb.append("  config:").append(nl);
            sb.append("    shellPath: ").append(want).append(nl);
            java.nio.file.Files.write(patch.toPath(), sb.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
            Log.i("FNDSH", "terminal-bash shellPath -> " + want);
        } catch (Exception e) {
            Log.w("FNDSH", "shellPath 补丁失败: " + e);
        }
    }

    static void ensureRgPatch(Context ctx, File root) {
        File f = new File(root,
                "usr/local/lib/node_modules/@deepseek-ai/dsh/node_modules"
                        + "/@vscode/ripgrep/lib/index.js");
        if (!f.isFile()) return;
        try {
            String cur = new String(java.nio.file.Files.readAllBytes(f.toPath()),
                    java.nio.charset.StandardCharsets.UTF_8);
            if (cur.startsWith("// DSHApp")) return;   // 已经是替换版
            String nl = String.valueOf((char) 10);
            String body = String.join(nl,
                    "// DSHApp: Android 上平台包解析必然失败，直接用 App 提供的 bionic ripgrep",
                    "export const rgPath = process.env.DSHAPP_RG;",
                    "if (!rgPath) throw new Error('[dshapp] DSHAPP_RG is not set');",
                    "");
            java.nio.file.Files.write(f.toPath(), body.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            Log.i(TAG, "@vscode/ripgrep 已替换为 DSHAPP_RG 版本");
        } catch (Exception e) {
            Log.w(TAG, "rg 模块替换失败: " + e);
        }
    }

    /**
     * 把随包的界面插件解到 profile 的 node_modules，并写进 package.json 的
     * dependencies（link:）与 dsh.profile.bundles —— dsh 就是靠这两处发现插件的。
     * 只做一次（marker），用户之后在插件页增删不会再被覆盖。
     */
    static void installPlugins(Context ctx, File root, Status status) throws IOException {
        File profile = new File(root, "root/.dsh/profiles/web");
        File modules = new File(profile, "node_modules");
        if (!modules.isDirectory() && !modules.mkdirs()) throw new IOException("无法创建 profile node_modules");
        File marker = new File(profile, ".dshapp-plugins-v24");
        if (marker.isFile()) return;

        status.onStage("安装界面插件：移动端适配 / 余额面板 / 深空主题");
        try (InputStream raw = ctx.getAssets().open("plugins.bin");
             GZIPInputStream gz = new GZIPInputStream(raw, 1 << 16)) {
            int n = TarGz.extract(gz, modules, null);
            Log.i(TAG, "插件解出 " + n + " 个文件");
        }
        write(new File(profile, "package.json"), profileManifest());
        write(marker, "v1");
        status.onStage("界面插件已就位");
    }

    /** 带插件的 profile 清单：bundles 决定加载顺序，dependencies 用 link: 指向本地目录。 */
    private static String profileManifest() {
        StringBuilder deps = new StringBuilder();
        StringBuilder bundles = new StringBuilder();
        for (int i = 0; i < PLUGINS.length; i++) {
            String name = PLUGINS[i];
            if (i > 0) deps.append(",");
            deps.append("\n    \"").append(name)
                .append("\": \"link:/root/.dsh/profiles/web/node_modules/").append(name).append("\"");
        }
        for (String name : PLUGINS) {
            bundles.append(",\n        \"").append(name).append("\"");
        }
        return "{\n"
                + "  \"name\": \"dsh-profile-web\",\n"
                + "  \"private\": true,\n"
                + "  \"dependencies\": {" + deps + "\n  },\n"
                + "  \"dsh\": {\n"
                + "    \"profile\": {\n"
                + "      \"bundles\": [\n"
                + "        \"@deepseek-ai/dsh-base\",\n"
                + "        \"@deepseek-ai/dsh-web-app\"" + bundles + "\n"
                + "      ],\n"
                + "      \"patchReload\": \"startup\"\n"
                + "    }\n"
                + "  }\n"
                + "}\n";
    }

    /**
     * 预置 web profile：
     * 1) patchReload 钉成 startup —— dsh 模板默认 live，live 要 cordis-plugin-hmr，
     *    而它强制需要 node --expose-internals，本启动器不带该标志，会直接崩；
     * 2) workspace-controller 给一个容器内的「文档」目录，否则默认工作区建不出来；
     * 3) permission.defaultPreset = danger-full-access —— 内核 4.19 且没有 bubblewrap，
     *    workspace-write 沙箱后端永远不可用，不钉这个每个新会话都拒绝执行命令。
     * 已存在的内容按段落补缺，覆盖安装也能补齐。
     */
    /** 把 assets/magic.mgc 铺到 <root>/root/magic.mgc（file 命令需要）。 */
    static void ensureMagicDb(Context ctx, File root) {
        File dst = new File(root, "root/magic.mgc");
        if (dst.isFile() && dst.length() > 100000) return;
        try (java.io.InputStream in = ctx.getAssets().open("magic.mgc");
             java.io.FileOutputStream out = new java.io.FileOutputStream(dst)) {
            byte[] buf = new byte[1 << 15];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
        } catch (Exception e) {
            Log.w(TAG, "magic.mgc 写入失败 " + e);
        }
    }

    /** 解出 python 标准库到 <root>/root/py314（资产 py314.tar.gz）。 */
    /** 让配色插件读运行时 palette：在 overrideTokens 对象末尾塞一层 spread。 */
    /**
     * 把主题里所有 url(...) 形式的壁纸引用整段换回原始路径。
     * 之前试过加 ?v= 时间戳，破坏过这段 CSS，这里做的是修复：找到 url( 到配对的 )，
     * 整段替换成 url('/deepspace-bg/wallpaper-v2.jpg')。
     */
    static void ensureWallpaperBust(File root) {
        File f = new File(root,
                "root/.dsh/profiles/web/node_modules/dsh-deepspace-theme/bundle/client.js");
        if (!f.isFile()) return;
        try {
            String cur = new String(java.nio.file.Files.readAllBytes(f.toPath()),
                    java.nio.charset.StandardCharsets.UTF_8);
            String fixed = fixWallpaperUrls(cur);
            if (!fixed.equals(cur)) {
                java.nio.file.Files.write(f.toPath(), fixed.getBytes(java.nio.charset.StandardCharsets.UTF_8));
                Log.i(TAG, "壁纸 url(...) 已修复");
            }
        } catch (Exception e) {
            Log.w(TAG, "壁纸 URL 修复失败 " + e);
        }
    }

    private static String fixWallpaperUrls(String src) {
        String out = src;
        // 1) 去掉我们曾经插进去的注释
        out = out.replace("  /* FNDSH_WALL_BUST */", "");
        out = out.replace(" /* FNDSH_WALL_BUST */", "");
        // 2) 任何含 wallpaper-v2.jpg 的 url 片段，先统一成干净写法
        java.util.regex.Pattern p = java.util.regex.Pattern.compile(
                "url[^\\r\\n]{0,120}?wallpaper-v2\\.jpg[^\\r\\n]{0,120}?\\)\\s*\\)?");
        out = p.matcher(out).replaceAll(
                java.util.regex.Matcher.quoteReplacement("url('/deepspace-bg/wallpaper-v2.jpg')"));
        // 3) 收掉多余右括号（在 !important 前连着的 ))
        out = out.replace("wallpaper-v2.jpg') )", "wallpaper-v2.jpg')");
        return out;
    }

    static void ensurePaletteDynamic(File root) {
        File f = new File(root,
                "root/.dsh/profiles/web/node_modules/dshapp-palette/bundle/client.js");
        if (!f.isFile()) return;
        try {
            String cur = new String(java.nio.file.Files.readAllBytes(f.toPath()),
                    java.nio.charset.StandardCharsets.UTF_8);
            if (cur.contains("FNDSH_DYNAMIC_PALETTE")) return;
            int brand = cur.indexOf("--dsw-alias-brand-text");
            if (brand < 0) { Log.w(TAG, "配色插件结构变了，跳过动态补丁"); return; }
            int close = cur.indexOf("});", brand);
            if (close < 0) return;
            String inject = (char) 10 + "        // FNDSH_DYNAMIC_PALETTE：运行时取色覆盖" + (char) 10
                    + "        ...((typeof window!=='undefined' && window.__fndshPalette && window.__fndshPalette.tokens) || {}),"
                    + (char) 10;
            java.nio.file.Files.write(f.toPath(),
                    (cur.substring(0, close) + inject + cur.substring(close))
                            .getBytes(java.nio.charset.StandardCharsets.UTF_8));
            Log.i(TAG, "配色插件已接动态调色板");
        } catch (Exception e) {
            Log.w(TAG, "配色插件补丁失败 " + e);
        }
    }

    /** 资产名在不同构建产物里可能是 .tar 也可能是 .tar.gz，两个都试。 */
    private static java.io.InputStream openAsset(Context ctx, String... names) throws java.io.IOException {
        java.io.IOException last = null;
        for (String n : names) {
            try {
                return ctx.getAssets().open(n);
            } catch (java.io.IOException e) {
                last = e;
            }
        }
        throw last == null ? new java.io.IOException("asset missing") : last;
    }

    static void ensurePythonStdlib(Context ctx, File root) {
        File marker = new File(ctx.getFilesDir(), ".py314-v3");
        File dst = new File(root, "root/py314");
        if (marker.isFile() && dst.isDirectory()) return;
        // 注意：AGP 会把 assets 里的 xxx.tar.gz 解压并改名成 xxx.tar，open() 拿到的已经是 tar
        try (java.io.InputStream raw = openAsset(ctx, "py314.tar", "py314.tar.gz")) {
            int n = TarGz.extract(raw, dst, null);
            Log.i(TAG, "python 标准库解出 " + n + " 个文件");
            write(marker, "v1");
        } catch (Exception e) {
            Log.w(TAG, "python 标准库解包失败 " + e);
        }
    }

    /**
     * 把以前追加到 host.js 的余额补丁切掉，恢复插件原样。
     * 之前的补丁让插件导入失败（重复声明 / Illegal return），先保住“能用”。
     *
     * 硅基流动 / 小米 MIMO 两条策略现在**已写进插件源码**（plugins.bin 里的
     * dsh-balance-panel/lib/host.js），这里只负责清理旧机器上的追加残留。
     * 按 `// FNDSH_BALANCE_EXTRA` 标记切，新源码里没有这个标记，不会误伤。
     */
    private static void stripBalancePatch(File root) {
        File f = new File(root,
                "root/.dsh/profiles/web/node_modules/dsh-balance-panel/lib/host.js");
        if (!f.isFile()) return;
        try {
            String cur = new String(java.nio.file.Files.readAllBytes(f.toPath()),
                    java.nio.charset.StandardCharsets.UTF_8);
            int cut = cur.indexOf("// FNDSH_BALANCE_EXTRA");
            if (cut < 0) return;
            String trimmed = cur.substring(0, cut);
            if (trimmed.endsWith("\n\n")) trimmed = trimmed.substring(0, trimmed.length() - 1);
            java.nio.file.Files.write(f.toPath(), trimmed.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            Log.i(TAG, "余额面板补丁已清除，恢复原版");
        } catch (Exception e) {
            Log.w(TAG, "清除余额补丁失败 " + e);
        }
    }

    /** 遗留：只清理旧版本里的「DeepSeek 余额监控」标题，当前插件包已是「余额监控」，恒为 no-op。 */
    private static void ensureBalanceTitle(File root) {
        File f = new File(root,
                "root/.dsh/profiles/web/node_modules/dsh-balance-panel/lib/client.js");
        if (!f.isFile()) return;
        try {
            String cur = new String(java.nio.file.Files.readAllBytes(f.toPath()),
                    java.nio.charset.StandardCharsets.UTF_8);
            if (!cur.contains("DeepSeek 余额监控")) return;
            String patched = cur.replace("DeepSeek 余额监控", "余额监控");
            java.nio.file.Files.write(f.toPath(), patched.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            Log.i(TAG, "余额面板标题已改为「余额监控」");
        } catch (Exception e) {
            Log.w(TAG, "余额标题补丁失败 " + e);
        }
    }

    private static void seedProfilePatch(File root) throws IOException {
        File profile = new File(root, "root/.dsh/profiles/web");
        if (!profile.isDirectory() && !profile.mkdirs()) return;

        File manifest = new File(profile, "package.json");
        if (!manifest.isFile()) {
            write(manifest, """
                    {
                      "name": "dsh-profile-web",
                      "private": true,
                      "dependencies": {
                        "dsh-web-mobile": "link:/root/.dsh/profiles/web/node_modules/dsh-web-mobile",
                        "dsh-balance-panel": "link:/root/.dsh/profiles/web/node_modules/dsh-balance-panel",
                        "dsh-deepspace-theme": "link:/root/.dsh/profiles/web/node_modules/dsh-deepspace-theme",
                        "dsh-status-overlay": "link:/root/.dsh/profiles/web/node_modules/dsh-status-overlay",
                        "dshapp-palette": "link:/root/.dsh/profiles/web/node_modules/dshapp-palette"
                      },
                      "dsh": {
                        "profile": {
                          "bundles": ["@deepseek-ai/dsh-base", "@deepseek-ai/dsh-web-app",
                                      "dsh-web-mobile", "dsh-balance-panel", "dsh-deepspace-theme",
                                      "dsh-status-overlay", "dshapp-palette"],
                          "patchReload": "startup"
                        }
                      }
                    }
                    """);
        }

        File patch = new File(profile, "cordis.patch.yml");
        String nl = String.valueOf((char) 10);

        // 文件已存在：只补缺，绝不重写 —— 用户在 dsh 里加的模型提供商就写在这里，
        // 整份覆盖会让他每次进 App 都发现「添加的提供商没了」。
        if (patch.isFile()) {
            String cur = new String(java.nio.file.Files.readAllBytes(patch.toPath()),
                    java.nio.charset.StandardCharsets.UTF_8);
            StringBuilder add = new StringBuilder();
            if (!cur.contains("id: workspace-controller")) {
                add.append("# 容器内没有 xdg-user-dir，默认工作区需要显式给一个「文档」目录").append(nl);
                add.append("- id: workspace-controller").append(nl);
                add.append("  config:").append(nl);
                add.append("    documentsDirectory: /root").append(nl);
            }
            if (!cur.contains("id: permission")) {
                add.append("# 内核 4.19 且没有 bubblewrap，workspace-write 后端永远不可用").append(nl);
                add.append("- id: permission").append(nl);
                add.append("  config:").append(nl);
                add.append("    defaultPreset: danger-full-access").append(nl);
            }
            if (add.length() > 0) {
                StringBuilder sb = new StringBuilder(cur);
                if (sb.length() > 0 && sb.charAt(sb.length() - 1) != (char) 10) sb.append(nl);
                sb.append(add);
                java.nio.file.Files.write(patch.toPath(),
                        sb.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
                Log.i(TAG, "profile patch 补了缺失段（未覆盖用户配置）");
            }
            return;
        }

        // 文件不存在：按"确定性重建"来写，把每个插件自带的 cordis.patch.yml 拼进去
        StringBuilder text = new StringBuilder();
        text.append("# 容器内没有 xdg-user-dir，默认工作区需要显式给一个「文档」目录").append(nl);
        text.append("- id: workspace-controller").append(nl);
        text.append("  config:").append(nl);
        text.append("    documentsDirectory: /root").append(nl);
        text.append("# 内核 4.19 且没有 bubblewrap，workspace-write 后端永远不可用").append(nl);
        text.append("- id: permission").append(nl);
        text.append("  config:").append(nl);
        text.append("    defaultPreset: danger-full-access").append(nl);

        String[] plugins = {"dsh-web-mobile", "dsh-balance-panel", "dsh-deepspace-theme",
                "dsh-status-overlay", "dshapp-palette"};
        for (String pkg : plugins) {
            File own = new File(profile, "node_modules/" + pkg + "/cordis.patch.yml");
            if (!own.isFile()) continue;
            String body;
            try {
                body = new String(java.nio.file.Files.readAllBytes(own.toPath()),
                        java.nio.charset.StandardCharsets.UTF_8);
            } catch (IOException e) {
                continue;
            }
            int idx = body.indexOf("- insert:");
            if (idx < 0) idx = body.indexOf("- id:");
            if (idx < 0) continue;
            text.append("# ---- ").append(pkg).append(" ----").append(nl);
            text.append(body.substring(idx).trim()).append(nl);
        }
        write(patch, text.toString());
    }

    private static void extract(Context ctx, String asset, File root, Status status) throws IOException {
        status.onStage("解压 " + asset);
        try (InputStream raw = ctx.getAssets().open(asset);
             GZIPInputStream gz = new GZIPInputStream(raw, 1 << 16)) {
            int files = TarGz.extract(gz, root, (path, count) -> {
                if (count > 0 && count % 2000 == 0) status.onStage("解压 " + asset + "：" + count + " 个文件");
            });
            Log.i(TAG, asset + " 解出 " + files + " 个文件");
        }
    }

    private static void extractOptional(Context ctx, String asset, File root, Status status) {
        try {
            if (assetExists(ctx, asset)) extract(ctx, asset, root, status);
        } catch (IOException e) {
            Log.w(TAG, "可选资产解压失败（忽略）: " + asset + " " + e.getMessage());
        }
    }

    private static boolean assetExists(Context ctx, String name) {
        try (InputStream in = ctx.getAssets().open(name)) {
            return in != null;
        } catch (IOException e) {
            return false;
        }
    }

    private static void write(File file, String text) throws IOException {
        try (java.io.FileOutputStream out = new java.io.FileOutputStream(file)) {
            out.write(text.getBytes("UTF-8"));
        }
    }

    private static void copyFile(File src, File dst) throws IOException {
        File parent = dst.getParentFile();
        if (parent != null && !parent.isDirectory() && !parent.mkdirs()) throw new IOException("无法创建 " + parent);
        try (java.io.InputStream in = new java.io.FileInputStream(src);
             java.io.OutputStream out = new java.io.FileOutputStream(dst)) {
            byte[] buf = new byte[64 * 1024];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
        }
    }

    private static void copyTree(File src, File dst) throws IOException {
        if (src.isFile()) { copyFile(src, dst); return; }
        File[] kids = src.listFiles();
        if (kids == null) return;
        if (!dst.isDirectory() && !dst.mkdirs()) throw new IOException("无法创建 " + dst);
        for (File k : kids) copyTree(k, new File(dst, k.getName()));
    }

    private static void deleteTree(File f) {
        File[] kids = f.listFiles();
        if (kids != null) for (File k : kids) deleteTree(k);
        f.delete();
    }
}
