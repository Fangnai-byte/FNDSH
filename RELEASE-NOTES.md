# FNDSH 1.2.9

包小了一圈，功能没动

## 这一版改了什么

| 项 | 变化 |
|---|---|
| APK 体积 | 449 MB → 309 MB |
| 删掉 `dsh-runtime.bin.bak-021` | 早先的备份文件，134 MB，代码里没有任何地方引用 |
| 删掉 `glibc-python.bin` | 6.5 MB，python 换成 bionic 版之后用不上了 |

装完仍然占 1.91 GB，大头是解出来的 `node_modules`（872 MB）

## 命令（全新安装后逐个验证过）

| 命令 | 版本 |
|---|---|
| `node` | 24.22.2 |
| `python3` | 3.14.10（sqlite3 3.54.1、OpenSSL 3.6.5） |
| `git` | 2.56.1（本地原生，clone/pull/push 走 JS） |
| `jq` | 1.8.2 |
| `make` | 4.4.1 |
| `file` | 5.48（`t.txt: ASCII text`） |

`git` 首次提交默认身份 `dsh-agent <dsh@localhost>`，临时目录 `$HOME/.fndsh/tmp`

## 跑不了的

- Ubuntu 自带的 glibc 程序：沙箱直接杀，退出码 159
- 目标目录要在可写区，系统里没有 `/tmp`

## 安装

- Android 10 以上，arm64
- 第一次启动解包两三分钟，别切走
- 预留 2 GB 空间
- 校验值见 `.sha256`
