# FNDSH

在 Android 手机上本地跑 [DeepSeek Harness](https://github.com/deepseek-ai/deepseek-harness) 的外壳

dsh 的 node 进程就在手机里，不经过中转服务器，会话数据留在本机 · 我这台机器跑了几个月，日常够用，坑也记在下面

## 它是怎么搭的

四层，从下往上

1. 内置运行时解包到 App 私有目录（bionic 版 node + dsh + 全部依赖）
2. 起 dsh 自己的 web 服务，默认绑 `127.0.0.1:3080`
3. WebView 显示界面，注入一点 CSS/JS 做手机端适配（毛玻璃、暖色、抽屉）
4. 原生外壳包在外面：启动页、悬浮菜单、系统悬浮条、终端、备份、日志

## 包名

`com.fndsh.app` · 和早期的 `com.dsh.app` 是两个应用，数据不互通，换包用「导出备份 / 导入备份」搬

## 安装

- Android 10 以上（`minSdk 30`），arm64
- 从 Releases 下 `FNDSH-x.y.z-debug.apk`
- 首次启动要解包运行时，两三分钟，这段时间别切走

### 权限

| 权限 | 用途 | 能不能拒 |
|---|---|---|
| 通知 | 前台服务保活 | 能，后台容易被系统清掉 |
| 显示在其他应用上层 | 系统悬浮条 | 能，只是悬浮条不显示 |

## 怎么用

进 App 就是 dsh 的工作台 · 右侧圆形 logo 是菜单入口，按住能拖，长按是返回

菜单：会话列表、终端、局域网地址、重启 dsh、查看日志、导出备份、导入备份、测试悬浮条、设置、开源许可

启动页右下角也有「设置」

### 局域网

**默认不开**，只绑本机回环 · 点菜单里的「局域网地址」才会绑到具体网卡，绑完会重启 dsh

dsh 不接受 `0.0.0.0`，所以必须显式选一个网卡地址

绑好之后弹窗里给的是**带 token 的完整链接**，同网段的电脑粘进浏览器就能进 · 直接输 `IP:3080` 会看到 `web authentication required`，那是缺 token，不是坏了

token 每次重启 dsh 都会变，换网后 IP 也会变，两样都得重新取

### 悬浮条

生成中在屏幕顶部滚一行当前输出，生成完自动收起

同时跑多个会话时只显示**先开始的那个**，后来者不会抢 · 占用的会话发完 `done`，或者 6 秒没更新，才让给下一个

### 备份

「导出备份」把工作区打成 zip，放 `下载/FNDSH/` · 换机或重装后用「导入备份」恢复

备份不含 API Key，那把 key 在 dsh 自己的配置里，恢复完重新填一次

## 数据在哪

全在 App 私有目录，卸载就没了

```
/data/data/com.fndsh.app/files/linux/ubuntu/root/   ← 工作区和配置
/data/data/com.fndsh.app/files/linux/ubuntu/        ← 内置运行时（node + dsh + 依赖）
```

## 已知的坑

最主要的一个：**不能执行 shell 命令** · dsh 的 `bash`、`glob`、`grep` 都要起外部进程，Android 的 App 沙箱不让这么启动 glibc 程序 · 读文件、写文件、聊天都正常

绕过方案试过一圈：把 ELF 包成脚本、换符号链接、走 proot，每次都在「App 域 exec 被拒」这里撞墙 · 现在的方向是把常用命令换成 bionic 版，ripgrep 已经编好打进 APK，bash 的依赖链还没收尾

另外两个小问题：局域网模式下手机得留在后台活着（有前台服务，厂商省电策略该杀还是杀）；主题是靠覆盖 dsh 的颜色令牌实现的，dsh 升版新增组件时要补一轮

## 构建

要 JDK 21、Android SDK（compileSdk 37）和 NDK r27

```bash
export JAVA_HOME=/path/to/jdk-21
./gradlew :app:assembleDebug
```

产物在 `app/build/outputs/apk/debug/app-debug.apk`，约 438 MB · 体积几乎全是内置运行时，代码本身很小

### 打包了什么

| 资产 | 内容 |
|---|---|
| `dsh-runtime.bin` | bionic node + dsh + 全部 npm 依赖（tar.gz） |
| `android-addons.tgz` | 用 NDK 编的 `aarch64-linux-android` 原生 addon |
| `plugins.bin` | 5 个界面插件 |
| `dns-shim.js` | DNS 垫片，外加把 `fs.link` 降级成 rename |
| `flock-patched.js` | 让 `@deepseek-ai/node-addon-system` 认 android |
| `jniLibs/librg.so` 等 | bionic 版 ripgrep 及其依赖 |
| `THIRD-PARTY-NOTICES.md` | 538 个第三方组件声明 |

## 许可

App 自己的代码是 MIT，见 `LICENSE`

第三方组件的许可列在 `THIRD-PARTY-NOTICES.md`，App 菜单的「开源许可」也能直接看 · 里面包含一份未修改的 Ubuntu 24.04 基础系统（GPL/LGPL 等），源码可以从 [Ubuntu 存档](https://archive.ubuntu.com/) 拿

这个项目不打包 Mozilla 的 CA 证书库 · 运行时读设备自己的系统证书（`/system/etc/security/cacerts`、`/apex/com.android.conscrypt/cacerts` 这些目录），合并去重后交给 node

## 致谢

- [DeepSeek Harness](https://github.com/deepseek-ai/deepseek-harness)：本体
- [Termux](https://termux.dev/)：bionic 版的 node 和工具链都来自这里
- 里面打包的各个 npm 包作者，清单见 `THIRD-PARTY-NOTICES.md`
