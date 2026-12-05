<p align="center">
  <img src="docs/logo.png" width="140" alt="FNDSH">
</p>

<h1 align="center">FNDSH</h1>

在 Android 手机上本地跑 [DeepSeek Harness](https://github.com/deepseek-ai/deepseek-harness) 的外壳

dsh 的 node 进程就跑在手机里，不经过中转服务器，会话数据留在本机

## 安装

- Android 10 以上（`minSdk 30`），arm64
- 从 Releases 下 `FNDSH-x.y.z-debug.apk`
- 首次启动要解包运行时，两三分钟，这段时间别切走

## 装完能干什么

装上就是一个完整的本地开发环境，agent 可以在手机上：

- 跑 node 脚本、npm 装依赖、跑 `npm run`
- 跑 python 脚本（含 sqlite3、ssl）
- `git clone` / `commit` / `push`（远程走纯 JS 实现）
- 用 `jq` 处理 JSON、`make` 跑构建、`file` 看文件类型
- 用 `rg` 全文搜索、`curl` 请求接口

试一下（发给 agent，或者进终端自己跑）：

```sh
node -e "console.log(2+2)"
python3 -c "import sqlite3; print(sqlite3.sqlite_version)"
jq --version
git clone https://github.com/octocat/Hello-World demo
```

限制只有一条：Ubuntu 自带的那些 glibc 程序跑不了，已经逐个换成 Android 原生版本

### 权限

| 权限 | 用途 | 能不能拒 |
|---|---|---|
| 通知 | 前台服务保活 | 能，后台容易被系统清掉 |
| 显示在其他应用上层 | 系统悬浮条 | 能，只是悬浮条不显示 |

## 怎么用

进 App 就是 dsh 的工作台 · 右侧圆形 logo 是菜单入口，按住能拖，长按是返回

菜单：会话列表、终端、局域网地址、重启 dsh、查看日志、导出备份、导入备份、测试悬浮条、设置、开源许可

启动页右下角也有「设置」

### 工具链

App 内置了这些命令，agent 可以直接调用：

| 命令 | 来源 | 备注 |
|---|---|---|
| `bash` `sh` | bionic bash + toybox | 支持嵌套 `bash -c` |
| `node` `npm` `npx` `pnpm` | bionic node 24 | `npm run` 可用 |
| `python3` | bionic Python 3.14 | 含 sqlite3、ssl、json |
| `git` | bionic git 2.56 | 本地命令原生，clone/pull/push 走纯 JS |
| `rg` | bionic ripgrep | 搜索 |
| `jq` `make` `file` | bionic | - |
| `ls` `cat` `grep` `sed` `awk` `tar` `curl` `chmod` … | Android toybox | 系统自带 |

`git` 首次提交不用配身份，默认是 `dsh-agent <dsh@localhost>`

临时目录默认 `$HOME/.fndsh/tmp`，因为根文件系统只读，`/tmp` 不存在

### 局域网

**默认不开**，只绑本机回环 · 点菜单里的「局域网地址」才会绑到具体网卡，绑完会重启 dsh

dsh 不接受 `0.0.0.0`，所以必须显式选一个网卡地址

绑好之后弹窗给的是**带 token 的完整链接**，同网段的电脑粘进浏览器就能进 · 直接输 `IP:3080` 会看到 `web authentication required`，那是缺 token，不是坏了

token 每次重启 dsh 都会变，换网后 IP 也会变 · 不想让别人连了就点「关闭局域网」

### 悬浮条

生成中在屏幕顶部滚一行当前输出，生成完自动收起

同时跑多个会话时只显示先开始的那个，后来者不会抢

### 备份

「导出备份」把工作区打成 zip，放 `下载/FNDSH/` · 换机或重装后用「导入备份」恢复

备份不含 API Key，那把 key 在 dsh 自己的配置里，恢复完重新填一次

## 数据在哪

全在 App 私有目录，卸载就没了

```
/data/data/com.fndsh.app/files/linux/ubuntu/root/   ← 工作区和配置
/data/data/com.fndsh.app/files/linux/ubuntu/        ← 内置运行时
```

## 已知限制

- **rootfs 里的 glibc 程序跑不了** · App 沙箱会直接杀掉（SIGSYS），所以 Ubuntu 自带的命令得逐个换成 Android 原生版本，已经换完 bash/node/python/git/jq/make/file 这一批
- 目标目录必须在可写区（工作区或 `$TMPDIR`），`/tmp` 不存在
- 局域网模式下手机要留在后台活着，厂商省电策略该杀还是杀

## 构建

需要 JDK 21、Android SDK（compileSdk 37）、NDK r27

```bash
export JAVA_HOME=/path/to/jdk-21
./gradlew :app:assembleDebug
```

运行时资产体积过大，没有放进仓库 · 想自己出包，直接用 Release 里的 APK 更省事

签名：仓库里不含 keystore，构建时在 `gradle.properties` 里写 `fndsh.storeFile` / `storePassword` / `keyAlias` / `keyPassword`；不写就用 debug 签名

## 许可

App 代码是 MIT，见 [LICENSE](LICENSE)

内置第三方组件的许可见 [THIRD-PARTY-NOTICES.md](THIRD-PARTY-NOTICES.md)，其中包含一份未修改的 Ubuntu 24.04 基础系统（GPL/LGPL 等），源码可从 [Ubuntu 存档](https://archive.ubuntu.com/) 获得

本项目不打包 Mozilla CA 证书库，运行时读设备自带的系统证书，合并去重后交给 node

## 致谢

- [DeepSeek Harness](https://github.com/deepseek-ai/deepseek-harness)：本体
- [Termux](https://termux.dev/)：bionic 版 node、python、git 等工具链
- 内置 npm 包的各位作者，清单见 [THIRD-PARTY-NOTICES.md](THIRD-PARTY-NOTICES.md)
