<p align="center">
  <img src="docs/logo.png" width="140" alt="FNDSH">
</p>

# FNDSH（手机上跑 dsh）

把 [DeepSeek Harness](https://github.com/deepseek-ai/deepseek-harness) 打包成 Android APK · 内置 bash、node、python、git 一整套工具

## 功能

- **本地运行**：dsh 的 node 进程就在手机里，数据不出设备
- **自带工具链**：`bash` `node` `npm` `pnpm` `python3` `git` `jq` `make` `file` `rg` 开箱可用
- **git 全流程**：本地命令走原生 git，`clone` / `pull` / `push` 走纯 JS 实现
- **会话列表**：直接读 dsh 的 `session/list` 接口，不靠页面抓取
- **局域网访问**：绑到指定网卡，电脑用带 token 的链接就能进，用完能一键关掉
- **悬浮条**：生成时在屏幕顶部滚当前输出，多个会话只跟最先说话的那个
- **备份**：一键打包工作区到 `下载/FNDSH/`，换机导回去即可
- **界面适配**：深色暖调、毛玻璃卡片、手机端布局

## 前置条件

1. Android 10 以上（`minSdk 30`），arm64 机器
2. 大约 800 MB 空闲空间（APK 448 MB + 解包后 320 MB）
3. 两个可选权限
   - 通知：前台服务保活，不给的话后台容易被系统清掉
   - 显示在其他应用上层：屏幕顶部那条悬浮条，不给就没有悬浮条

## 安装

1. 从 [Releases](https://github.com/Fangnai-byte/FNDSH/releases/latest) 下 `FNDSH-x.y.z-debug.apk`
2. 装上后第一次打开要等两三分钟，它在解包运行时，别切走
3. 自签包，安装时提示「未知来源」允许一次

## 快速开始（第一次用）

1. 打开 App，等启动页走完，进到工作台
2. 右下角圆形 logo → 菜单 →「设置」，填 DeepSeek API Key
3. 建一个会话，发一句 `跑一下 node -e "console.log(2+2)"`
4. 想自己验环境，菜单 →「终端」，敲：
   ```sh
   node -v            # v24.22.2
   python3 -V         # 3.14.10
   jq --version       # 1.8.2
   git --version      # 2.56.1
   ```
5. 卡住了看菜单 →「查看日志」，或者看下面的[出问题了](#出问题了)

## 有哪些命令

| 命令 | 来源 | 备注 |
|---|---|---|
| `bash` `sh` | bionic bash + toybox | 支持嵌套 `bash -c` |
| `node` `npm` `npx` `pnpm` | bionic node 24 | `npm run` 能用 |
| `python3` | bionic Python 3.14 | 带 sqlite3、ssl、json |
| `git` | bionic git 2.56 | 本地命令原生，远程走 JS |
| `rg` | bionic ripgrep | 搜代码 |
| `jq` `make` `file` | bionic | — |
| `ls` `cat` `grep` `sed` `awk` `tar` `curl` `chmod` … | 系统自带 toybox | — |

`git` 第一次提交不用配身份，默认写成 `dsh-agent <dsh@localhost>`

临时目录是 `$HOME/.fndsh/tmp`，根目录只读，系统里没有 `/tmp`

## 局域网

默认只绑本机，外面连不上 · 要给电脑用，点菜单「局域网地址」，选一个网卡地址，dsh 会重启一次

dsh 不接受 `0.0.0.0`，必须挑一个具体地址

重启完弹窗给的是带 token 的完整链接，粘到浏览器就能进 · 手输 `IP:3080` 会看到 `web authentication required`，那是少 token

token 每次重启都会变，换网络 IP 也会变 · 不想让人连了，点「关闭局域网」

## 数据在哪

都在 App 私有目录，卸载就清空

```
/data/data/com.fndsh.app/files/linux/ubuntu/root/   工作区和配置
/data/data/com.fndsh.app/files/linux/ubuntu/        运行时
```

## 出问题了

### 症状：浏览器打开显示 `web authentication required`

少 token · 别手输地址，用菜单「局域网地址」里那个带 `?token=...` 的完整链接

### 症状：局域网页面打不开

手机换了网络，IP 变了 · App 会检测到旧地址失效并回退到本机模式，重新点「局域网地址」选一次

### 症状：锁屏一会儿就掉线

厂商省电策略杀了后台 · 系统设置里把这个 App 设成「不限制电量」「允许后台活动」

### 症状：`python3: inaccessible or not found`

用的是 Ubuntu 那份 python（glibc），跑不了 · 用自带的 bionic 版本，直接敲 `python3` 就行

### 症状：`git clone` 报 `EROFS`

目标路径落在只读的根上 · 换到工作区或者 `$TMPDIR` 下面

### 症状：`Segmentation fault` / 退出码 159

跑的是 Ubuntu 自带的 glibc 程序，App 沙箱会直接杀掉 · 能用的命令见上面[有哪些命令](#有哪些命令)，没列的就是还没换

## 已知限制

- Ubuntu 自带的命令基本跑不了（glibc + SIGSYS），用的都是换过的 Android 原生版本
- 局域网模式下手机要留在后台活着
- 目标目录必须在可写区，系统里没有 `/tmp`

## 自己出包

需要 JDK 21、Android SDK（compileSdk 37）、NDK r27

```bash
export JAVA_HOME=/path/to/jdk-21
./gradlew :app:assembleDebug
```

运行时资产将近 400 MB，没放进仓库 · 只是想用的话直接下 Release 的 APK

仓库里没有 keystore · 出正式包时在 `gradle.properties` 里写 `fndsh.storeFile`、`storePassword`、`keyAlias`、`keyPassword`，不写就用 debug 签名

## 许可

App 代码 MIT，见 [LICENSE](LICENSE)

内置第三方组件见 [THIRD-PARTY-NOTICES.md](THIRD-PARTY-NOTICES.md)，其中有一份没改过的 Ubuntu 24.04 基础系统（GPL/LGPL 等），源码去 [Ubuntu 存档](https://archive.ubuntu.com/) 拿

没有打包 Mozilla 的 CA 证书库，运行时读设备自己的系统证书，合并去重后交给 node

## 致谢

- [DeepSeek Harness](https://github.com/deepseek-ai/deepseek-harness)：本体
- [Termux](https://termux.dev/)：bionic 版 node、python、git 这些工具链
- 里面打包的 npm 包作者，清单见 [THIRD-PARTY-NOTICES.md](THIRD-PARTY-NOTICES.md)
