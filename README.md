<p align="center">
  <img src="docs/logo.png" width="140" alt="FNDSH">
</p>

<h1 align="center">FNDSH</h1>

在 Android 手机上跑 DeepSeek Harness（dsh）的外壳

dsh 的 node 进程就在手机里，不连外部服务器，会话记录留在本机

## 安装

装之前确认两件事：Android 10 以上（`minSdk 30`），处理器是 arm64

从 Releases 下 `FNDSH-x.y.z-debug.apk` 装上，第一次打开要等两三分钟解包运行时，别切走，切走会更慢

自签包，安装时可能提示「未知来源」，允许一次就行

### 权限

| 权限 | 干什么用 | 不给会怎样 |
|---|---|---|
| 通知 | 前台服务保活 | 后台容易被系统清掉 |
| 显示在其他应用上层 | 屏幕顶部那条生成进度 | 没有悬浮条，其它照常用 |

## 装完能干什么

手机上有一套能直接用的开发环境，让它干活不用先装东西

- 跑 node 脚本、`npm install`、`npm run`
- 跑 python 脚本，sqlite3、ssl、json 都在
- `git clone`、`commit`、`push`
- `jq` 处理 JSON、`make` 跑构建、`file` 看文件类型
- `rg` 搜代码、`curl` 请求接口

想亲手试，把下面几条发过去，或者进终端自己敲

```sh
node -e "console.log(2+2)"
python3 -c "import sqlite3; print(sqlite3.sqlite_version)"
jq --version
git clone https://github.com/octocat/Hello-World demo
```

## 怎么用

打开就是 dsh 的工作台 · 右侧那个圆形 logo 是菜单，按住能拖位置，长按当返回

菜单里有：会话列表、终端、局域网地址、重启 dsh、查看日志、导出备份、导入备份、测试悬浮条、设置、开源许可

启动页右下角也有「设置」

### 有哪些命令

| 命令 | 来源 | 备注 |
|---|---|---|
| `bash` `sh` | bionic bash + toybox | 支持嵌套 `bash -c` |
| `node` `npm` `npx` `pnpm` | bionic node 24 | `npm run` 能用 |
| `python3` | bionic Python 3.14 | 带 sqlite3、ssl、json |
| `git` | bionic git 2.56 | 本地命令是原生的，clone/pull/push 走 JS 实现 |
| `rg` | bionic ripgrep | 搜代码 |
| `jq` `make` `file` | bionic | — |
| `ls` `cat` `grep` `sed` `awk` `tar` `curl` `chmod` … | 系统自带 toybox | — |

`git` 第一次提交不用配身份，默认写成 `dsh-agent <dsh@localhost>`

临时文件放 `$HOME/.fndsh/tmp`，因为根目录是只读的，系统里没有 `/tmp`

### 局域网

默认只绑本机，外面连不上 · 想给电脑用，点菜单里的「局域网地址」，选一个网卡地址，dsh 会重启

dsh 不接受 `0.0.0.0`，所以得挑一个具体地址

重启完弹窗里给的是带 token 的完整链接，粘到电脑浏览器就能进 · 自己手输 `IP:3080` 会看到 `web authentication required`，那是少 token，不是坏了

token 每次重启都会变，换了网络 IP 也会变，重新打开那个弹窗复制一次就行 · 不想让人连了，点「关闭局域网」

### 悬浮条

生成的时候在屏幕顶部滚一行当前输出，生成完自己收起来

同时开几个会话，只跟最先开始说话的那个，后面的不抢

### 备份

「导出备份」把工作区打成一个 zip，放在 `下载/FNDSH/` · 换手机或者重装以后用「导入备份」恢复

zip 里不含 API Key，那把 key 在 dsh 自己的配置里，恢复完重新填一次

## 数据在哪

都在 App 私有目录，卸载就清空

```
/data/data/com.fndsh.app/files/linux/ubuntu/root/   工作区和配置
/data/data/com.fndsh.app/files/linux/ubuntu/        运行时
```

## 跑不了什么

Ubuntu 自带的那些命令基本跑不了 · 它们是 glibc 程序，App 沙箱会直接杀掉（SIGSYS）· 能用的看上面[有哪些命令](#有哪些命令)，没列进去的就是还没换

另外两点：目标目录得在可写的地方（工作区或者 `$TMPDIR`），系统里没有 `/tmp`；局域网模式下手机要留在后台活着，厂商省电策略该杀还是杀

## 自己出包

需要 JDK 21、Android SDK（compileSdk 37）、NDK r27

```bash
export JAVA_HOME=/path/to/jdk-21
./gradlew :app:assembleDebug
```

运行时资产太大（将近 400 MB），没放进仓库 · 只是想用的话直接下 Release 里的 APK

仓库里没有 keystore · 出正式包时在 `gradle.properties` 里写 `fndsh.storeFile`、`storePassword`、`keyAlias`、`keyPassword`，不写就用 debug 签名

## 许可

App 代码是 MIT，见 [LICENSE](LICENSE)

内置的第三方组件列在 [THIRD-PARTY-NOTICES.md](THIRD-PARTY-NOTICES.md)，其中有一份没改过的 Ubuntu 24.04 基础系统（GPL/LGPL 等），源码去 [Ubuntu 存档](https://archive.ubuntu.com/) 拿

没有打包 Mozilla 的 CA 证书库，运行时读设备自己的系统证书，合并去重后交给 node

## 致谢

- [DeepSeek Harness](https://github.com/deepseek-ai/deepseek-harness)：本体
- [Termux](https://termux.dev/)：bionic 版 node、python、git 这些工具链
- 里面打包的 npm 包作者，清单见 [THIRD-PARTY-NOTICES.md](THIRD-PARTY-NOTICES.md)
