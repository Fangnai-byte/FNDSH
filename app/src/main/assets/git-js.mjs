// GITJS_V3
// GITJS_V2
// FNDSH: 用 isomorphic-git 补上 git 的远程操作（clone/pull/push/fetch）
// 原生 git 的 https 传输要 exec libexec/git-core/git-remote-https，而 App 域不允许 exec /data，
// 所以远程这几条走纯 JS 实现，本地命令仍然用原生 git。
import { createRequire } from 'node:module';
import path from 'node:path';
import os from 'node:os';

const require = createRequire(import.meta.url);
const fs = require('node:fs');
// 必须用 isomorphic-git 自带的 node 适配器，直接传 node:http 会把 https 打到 127.0.0.1:80

const HOME = process.env.HOME || os.homedir();
const MOD = path.join(HOME, '.fndsh', 'node_modules', 'isomorphic-git');
// isomorphic-git 自带的 node 适配器（直接传 node:http 会把 https 打到 127.0.0.1:80）
const http = require(path.join(MOD, 'http', 'node', 'index.cjs'));

function load() {
  try {
    return require(MOD);
  } catch (e) {
    console.error('isomorphic-git 未安装，请先运行：npm install --prefix "$HOME/.fndsh" isomorphic-git');
    process.exit(3);
  }
}

const git = load();
const token = process.env.GIT_TOKEN || process.env.GH_TOKEN || '';
const onAuth = () => (token ? { username: token, password: 'x-access-token' } : {});

async function main() {
  const argv = process.argv.slice(2);
  const cmd = argv[0];
  const dir = process.cwd();

  if (cmd === 'clone') {
    const url = argv[1];
    const target = argv[2] || path.basename(url).replace(/\.git$/, '');
    if (!url) throw new Error('用法: git clone <url> [目录]');
    await git.clone({ fs, http, dir: target, url, singleBranch: false, depth: 1, onAuth });
    console.log('cloned ' + url + ' -> ' + target);
    return;
  }
  if (cmd === 'fetch') {
    await git.fetch({ fs, http, dir, onAuth, singleBranch: false });
    console.log('fetched');
    return;
  }
  if (cmd === 'pull') {
    await git.pull({
      fs, http, dir, onAuth,
      author: { name: process.env.GIT_AUTHOR_NAME || 'fndsh', email: process.env.GIT_AUTHOR_EMAIL || 'fndsh@local' },
    });
    console.log('pulled');
    return;
  }
  if (cmd === 'push') {
    const ref = argv[1] || 'main';
    await git.push({ fs, http, dir, ref, onAuth });
    console.log('pushed ' + ref);
    return;
  }
  console.error('git-js 只处理 clone/fetch/pull/push，其它命令走原生 git');
  process.exit(4);
}

main().catch((e) => {
  console.error('git-js 失败: ' + (e && e.message ? e.message : e));
  process.exit(1);
});
