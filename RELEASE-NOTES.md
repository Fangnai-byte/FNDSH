# FNDSH 1.2.8

装好后在手机本地跑 dsh，命令工具也一起带上了

## 这一版加了什么

| 命令 | 版本 | 验证过 |
|---|---|---|
| `bash` `sh` | bionic bash + toybox | `bash -c` 可嵌套 |
| `node` | 24.22.2 | `node -e "console.log(2+2)"` → 4 |
| `npm` `npx` `pnpm` | npm 11.17 / pnpm 10.34 | `npm install` 和 `npm run` 都能跑 |
| `python3` | 3.14.10 | sqlite3 3.54.1、OpenSSL 3.6.5、json 正常 |
| `git` | 2.56.1 | 本地命令原生；`clone` / `pull` / `push` 走 JS |
| `jq` | 1.8.2 | `{"a":1} \| jq -c '.a'` → 1 |
| `make` | 4.4.1 | `make --version` 正常 |
| `file` | 5.48 | 认得出 ASCII text |

`git` 首次提交不用配身份，默认写成 `dsh-agent <dsh@localhost>`

临时目录是 `$HOME/.fndsh/tmp`（根目录只读，系统里没有 `/tmp`）

## 界面

- 文件页签内容区、开始面板容器都改成实心深色，背景不再透出壁纸
- 状态行、关于、备份目录、通知、UA 统一成 FNDSH
- 启动失败的提示从「日志已展开」改成「请查看日志」
- 会话列表改读 dsh 的 `session/list` 接口
- 局域网可开可关，关掉会重启回 127.0.0.1

## 跑不了的

- Ubuntu 自带的命令（glibc 程序）：App 沙箱直接杀，退出码 159 · 能用的命令见 README 里的表
- 目标目录要在可写区，`/tmp` 不存在
- 局域网模式下手机得留在后台，厂商省电策略会杀

## 安装

- Android 10 以上，arm64
- 第一次启动解包两三分钟，别切走
- 包名 `com.fndsh.app`，和早期 `com.dsh.app` 的数据不互通
- 校验值见 `.sha256`
