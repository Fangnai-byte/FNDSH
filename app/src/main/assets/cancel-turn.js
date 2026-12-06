// 取消当前这一轮生成：先在会话列表里找出完整 id（字段名不固定，靠模糊匹配），再调 session/cancel
(function () {
  var shortId = window.__fndshCancelId || '';
  if (!shortId) { console.log('[cancel] 无归属会话，跳过'); return; }
  function env(method, args) {
    return JSON.stringify({
      type: 'client-request',
      rpcId: 'c' + Math.random().toString(36).slice(2),
      method: method,
      payload: { args: args }
    });
  }
  function post(url, body) {
    return fetch(url, {
      method: 'POST',
      credentials: 'include',
      headers: { 'Content-Type': 'application/json' },
      body: body
    });
  }

  // 在对象里找形如 session id 的字符串（包含 shortId 就算命中）
  function findId(obj, depth) {
    if (!obj || depth > 3) return null;
    if (typeof obj === 'string') return (obj === shortId || obj.indexOf(shortId) === 0) ? obj : null;
    if (typeof obj !== 'object') return null;
    for (var k in obj) {
      var v = obj[k];
      if (typeof v === 'string' && v.length >= 8 && (v === shortId || v.indexOf(shortId) === 0)) return v;
      var r = findId(v, depth + 1);
      if (r) return r;
    }
    return null;
  }

  post('/api/session/list', env('session/list', { _request: {} }))
    .then(function (r) { return r.json(); })
    .then(function (j) {
      var items = (j && j.result && j.result.value && j.result.value.items) || [];
      var hit = null;
      for (var i = 0; i < items.length && !hit; i++) hit = findId(items[i], 0);
      if (!hit && items.length === 1) hit = findId(items[0], 0);
      console.log('[cancel] 命中=' + (hit ? hit.slice(0, 8) : hit));
      if (!hit) return null;
      return post('/api/session/cancel', env('session/cancel', { request: { sessionId: hit } }));
    })
    .then(function (r) {
      if (!r) return null;
      return r.text().then(function (t) {
        console.log('[cancel] status=' + r.status + ' body=' + String(t).slice(0, 160));
      });
    })
    .catch(function (e) {
      console.log('[cancel] err=' + e);
    });
})();
