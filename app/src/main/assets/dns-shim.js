// SHIM_V2
// 让 node 在没有 /etc/resolv.conf 的 Android 上也能解析域名（走 node 内置 c-ares）
const dns = require('node:dns');
const servers = (process.env.DSH_DNS_SERVERS || '223.5.5.5,119.29.29.29,1.1.1.1')
  .split(',').map((s) => s.trim()).filter(Boolean);
try { dns.setServers(servers); } catch (e) {}

const origLookup = dns.lookup.bind(dns);
function lookup(hostname, options, callback) {
  if (typeof options === 'function') { callback = options; options = {}; }
  const opts = options || {};
  const done = (address, family) => {
    if (opts.all) return callback(null, [{ address, family }]);
    return callback(null, address, family);
  };
  dns.resolve4(hostname, (e4, a4) => {
    if (!e4 && a4 && a4.length) return done(a4[0], 4);
    dns.resolve6(hostname, (e6, a6) => {
      if (!e6 && a6 && a6.length) return done(a6[0], 6);
      origLookup(hostname, opts, callback);
    });
  });
}
dns.lookup = lookup;
dns.promises.lookup = (h, o) => new Promise((res, rej) => {
  lookup(h, o || {}, (e, a, f) => (e ? rej(e) : res(o && o.all ? a : { address: a, family: f })));
});

// ── 硬链接受限的兜底（Android App 域拒绝 link()，EACCES）──
// dsh 的原子写用的是 link(tmp -> final) + unlink(tmp)，link 失败就等于"写不了文件"。
// 这里把 fs.link / fs.promises.link 降级成 rename（跨设备再退回 copyFile+unlink）。
try {
  const fs = require('node:fs');
  const fsp = require('node:fs/promises');

  function moveFallback(from, to) {
    try {
      fs.renameSync(from, to);
      return;
    } catch (e) {
      if (e && (e.code === 'EXDEV' || e.code === 'EPERM' || e.code === 'EACCES')) {
        fs.copyFileSync(from, to);
        try { fs.unlinkSync(from); } catch (_) {}
        return;
      }
      throw e;
    }
  }

  const origLinkSync = fs.linkSync ? fs.linkSync.bind(fs) : null;
  fs.linkSync = function (from, to) {
    try {
      if (origLinkSync) return origLinkSync(from, to);
    } catch (e) {
      if (e && (e.code === 'EPERM' || e.code === 'EACCES' || e.code === 'ENOSYS')) {
        return moveFallback(from, to);
      }
      throw e;
    }
  };

  const origLink = fs.link ? fs.link.bind(fs) : null;
  fs.link = function (from, to, cb) {
    if (typeof cb !== 'function') return origLink ? origLink(from, to, cb) : undefined;
    try {
      if (origLink) { origLink(from, to, cb); return; }
    } catch (e) {}
    try {
      moveFallback(from, to);
      process.nextTick(() => cb(null));
    } catch (e) {
      process.nextTick(() => cb(e));
    }
  };

  if (fsp && fsp.link) {
    const origPLink = fsp.link.bind(fsp);
    fsp.link = async function (from, to) {
      try {
        return await origPLink(from, to);
      } catch (e) {
        if (e && (e.code === 'EPERM' || e.code === 'EACCES' || e.code === 'ENOSYS')) {
          moveFallback(from, to);
          return;
        }
        throw e;
      }
    };
  }
  if (process.env.DSHAPP_DEBUG) console.log('[dshapp] fs.link 已降级为 rename');
} catch (e) {}

// spawn 诊断已移除（会污染子进程 stderr）

