<p align="center">





  <img src="docs/logo.png" width="140" alt="FNDSH">





</p>











# FNDSH











DeepSeek Harness 的 Android 版，装好后 node 进程跑在手机本地，不上传数据











## 功能











- **本地运行**：node 进程跑在手机上，会话记录存在 App 私有目录





- **常用命令已内置**：`bash` `node` `npm` `pnpm` `python3` `git` `jq` `make` `file` `rg`，装完直接能调





- **git 可用**：本地命令用原生 git，`clone` `pull` `push` 用 JS 实现（原生版要 exec 外部程序，沙箱不允许）





- **局域网访问**：绑到指定网卡后，电脑用带 token 的链接打开；不用了点「关闭局域网」





- **悬浮条**：生成时在屏幕顶部滚当前输出，多个会话只跟最先说话的那个





- **备份**：把工作区打成 zip 放在 `下载/FNDSH/`，换机后导入











## 前置条件











1. Android 10 以上（`minSdk 30`），arm64 机器





2. 预留 2 GB 空余 · 全新安装后实测约 1.7 GB，之后随缓存慢慢涨



   - APK 自身 302 MB



   - `node_modules`（dsh 本体和依赖）约 870 MB



   - 系统库和命令行工具约 90 MB



   - Ubuntu 基础系统解包后约 400 MB，剩下是工作区和缓存







3. 两个可选权限





   - 通知：前台服务保活，不给的话后台容易被系统清掉





   - 显示在其他应用上层：屏幕顶部那条悬浮条，不给就没有悬浮条











## 安装











1. 从 [Releases](https://github.com/Fangnai-byte/FNDSH/releases/latest) 下 `FNDSH-x.y.z-release.apk`

   当前版本 2.0.0 · 签名为 1.9.4 换过的那把 · 1.9.4 及之后的版本可直接覆盖升级

   1.9.4 之前（1.8.x、1.9.0～1.9.3）必须先卸载 · 卸载会清掉应用数据 · 升级前先在旧版里「导出备份」





2. 装上后第一次打开要等两三分钟，它在解包运行时，别切走





3. 自签包，安装时提示「未知来源」允许一次











## 快速开始（第一次用）











1. 打开 App，等启动页走完，进到工作台





2. 填 DeepSeek API Key，两个入口都行

   - 菜单 →「设置」→「环境变量」，写一行 `DEEPSEEK_API_KEY=sk-...`
   - 或者进 dsh 界面里的模型提供商设置

   环境变量那条会在保存时同步写进 `~/.dsh/.credentials.yaml`，dsh 认的是后者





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











## 换壁纸与配色



设置里点「更换壁纸」，选一张照片，出裁切框



框的比例跟设备屏幕走，拖动挪位置，抓右下角等比缩放，确认后直接替换主题的 `wallpaper-v2.jpg`



配色从这张照片里取，规则是找有颜色像素里出现最多的那个色相，跳过白色背景和阴影，所以红图不会取成紫



底色统一压深一档，正文保持浅色，照片再亮也看得清



覆盖的地方有侧栏、消息气泡、输入栏、文件页签、开始面板，还有 App 自己的设置面板



换之前会把当前那张存进 `files/wallpapers/`，最多留 5 张，设置里「换回上一张壁纸」能退回



## 灵动岛



生成中在屏幕顶部显示最新一行输出，4 秒没动静缩成呼吸圆点



生成完显示「完成 · 会话名」，停 30 秒或者点它进会话



生成中点击胶囊就是取消这一轮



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



需要 JDK 21、Android SDK（compileSdk 37）



```bash

export JAVA_HOME=/path/to/jdk-21

./gradlew :app:assembleRelease

```



运行时资产（`offline-rootfs.bin`、`dsh-runtime.bin`、`plugins.bin` 等，加起来约 400 MB）体积太大没进仓库，要自己出包得先从 [Releases](https://github.com/Fangnai-byte/FNDSH/releases) 下载一份 APK 解包取出，或者联系维护者



签名材料同样没进仓库 · 在 `gradle.properties` 里写 `fndshStoreFile`、`fndshStorePassword`、`fndshKeyAlias`、`fndshKeyPassword`（注意是驼峰无点）



不写这些也能编过，但产出的是**未签名包，装不上**，只能用来验证编译





## 许可











App 代码 MIT，见 [LICENSE](LICENSE)











内置第三方组件见 [THIRD-PARTY-NOTICES.md](THIRD-PARTY-NOTICES.md)，其中有一份没改过的 Ubuntu 24.04 基础系统（GPL/LGPL 等），源码去 [Ubuntu 存档](https://archive.ubuntu.com/) 拿











没有打包 Mozilla 的 CA 证书库，运行时读设备自己的系统证书，合并去重后交给 node











## 致谢











- [DeepSeek Harness](https://github.com/deepseek-ai/deepseek-harness)：本体





- [Termux](https://termux.dev/)：bionic 版 node、python、git 这些工具链





- 里面打包的 npm 包作者，清单见 [THIRD-PARTY-NOTICES.md](THIRD-PARTY-NOTICES.md)

## 2.0.0 的变化

三轮代码审查之后的收口版本 · 修的多是「编译能过、运行行为错、不报错」那类

- 主题注入改成 `onPageStarted` 抢跑 + `onPageFinished` 兜底 · 之前只在起点注入，样式会被丢弃，表现是刚启动没毛玻璃
- Java 串里的 `\s` 被 javac 当转义空格 · 注入的正则从 `/\s+/g` 退化成 `/ +/g`
- `py314` 改按魔数嗅探 gzip · 之前按文件名猜，解出垃圾文件还写完成标记
- 凭证文件补 `version: 1` · 缺了会让 `credentials` 插件加载失败，连带十一个插件等不到 `connection`
- 日志跨块解码 · 之前按 8KB 独立解，切在汉字中间就吐 U+FFFD
- 退避窗口内的重启请求改成排队 · 之前直接丢弃，dsh 退出后没人拉起
- 看门狗跨 Activity 存活 · 之前渲染进程崩一次就永久消失

签名在 1.9.4 换过 · 旧版本升上来要先卸载
