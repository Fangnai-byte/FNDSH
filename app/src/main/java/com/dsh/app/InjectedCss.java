package com.dsh.app;

/**
 * 注入到 dsh 页面的样式与脚本（与 PC 端 deepspace-theme 的 v11 保持一致）。
 *
 * - 粉白配色：把主题 token 以内联 !important 写到 html/body，压过 presenter 的内联值
 * - 每条消息一层玻璃：定位 `[class*="_column"] > [class*="_flowItem"]`，
 *   新节点插入的同一批 mutation 里立刻挂类（防抖会闪「先原版再变玻璃」），
 *   只给 offsetHeight >= MIN_H 的块加（状态行/细条跳过）
 * - 不用 backdrop-filter（每条消息一层 blur 会拖慢流式输出的重绘）
 * - 抽屉玻璃、长按复制、上传探针保持原样
 */
final class InjectedCss {
    private InjectedCss() { }

    static final String CSS = """
            /* ---- 每条消息一层薄玻璃（不加 backdrop-filter） ---- */
            /* 用户消息：只去掉气泡底色（保留文字排版，不动深层代码块） */
            [class*="_userRow"],
            [class*="_userRow"] > *,
            [class*="_userRow"] > * > * {
              background-color: transparent !important;
              background-image: none !important;
              box-shadow: none !important;
              border-color: transparent !important;
              backdrop-filter: none !important;
              -webkit-backdrop-filter: none !important;
            }
            /* ---- 交付物/文件卡片：dsh 用 color-mix(白 50%) 当底色，
                    浅色主题下和暖色文字几乎同色，这里直接按类名压成深暖 ---- */
            [class*="_tile"],
            [class*="_cardIcon"]:not([class*="_markdown"] *),
            [class*="_fileIcon"]:not([class*="_markdown"] *),
            [class*="_fileCard"]:not([class*="_markdown"] *),
            [class*="_attachment"]:not([class*="_markdown"] *),
            [class*="_fileChip"]:not([class*="_markdown"] *),
            [class*="_deliverable"]:not([class*="_markdown"] *),
            [class*="_card"]:not([class*="_markdown"] *),
            [class*="_chip"]:not([class*="_markdown"] *),
            [class*="_file"]:not([class*="_markdown"] *) {
              background: var(--fndsh-card2, rgba(44, 30, 23, 0.94)) !important;
              background-image: none !important;
              border-color: transparent !important;
            }
            [class*="_tile"] { border-color: rgba(232, 201, 168, 0.18) !important;
              box-shadow: none !important;
            }
            [class*="_tile"] *,
            [class*="_cardIcon"] * {
              color: #E8DCD2 !important;
            }
            [class*="_tile"] svg { color: #E8DCD2 !important; }
            /* inlineReset：正文里的文件名/行内代码不要底色 */
            [class*="_markdown"] [class*="_file"],
            [class*="_markdown"] [class*="_card"],
            [class*="_markdown"] [class*="_chip"],
            [class*="_markdown"] code {
              background: transparent !important;
              background-image: none !important;
              border-color: transparent !important;
              box-shadow: none !important;
            }

            /* 正文颜色走 token（dsh 用 token 上色，单写 p 覆盖不掉） */
            :root, body {
              --dsw-alias-label-primary: #F3EAE3 !important;
              --dsw-alias-label-primary-dimmed: #E8DCD2 !important;
              --dsw-alias-label-secondary: #DFD2C7 !important;
              --dsw-alias-label-tertiary: #CDBCAE !important;
              --dsw-alias-label-caption: #B9A79A !important;
            }
            body [class*="_markdown"] p,
            body [class*="_markdown"] li,
            body [class*="_markdown"] { color: #F3EAE3 !important; }

            /* 主输出文字颜色：直接命中 dsh 自己的 markdown 容器，不依赖 .dshapp-msg 标记 */
            [class*="_markdown"], [class*="_markdown"] p, [class*="_markdown"] li,
            [class*="_markdown"] span, [class*="_markdown"] div,
            [class*="_markdown"] td, [class*="_markdown"] th,
            [class*="_markdown"] h1, [class*="_markdown"] h2, [class*="_markdown"] h3, [class*="_markdown"] h4,
            .dshapp-msg, .dshapp-msg p, .dshapp-msg li, .dshapp-msg span,
            .dshapp-msg div, .dshapp-msg td, .dshapp-msg th,
            .dshapp-msg h1, .dshapp-msg h2, .dshapp-msg h3, .dshapp-msg h4 {
              color: #F3EAE3 !important;
            }
            [class*="_markdown"] strong, [class*="_markdown"] b,
            .dshapp-msg strong, .dshapp-msg b { color: #FFE1E8 !important; }
            [class*="_markdown"] code, .dshapp-msg code { color: #F6C7A8 !important; }
            [class*="_markdown"] a, .dshapp-msg a { color: #F2A08C !important; }

            /* 用户消息：只去掉气泡底色 */
            [class*="_userRow"], [class*="_userRow"] > *, [class*="_userRow"] > * > * {
              background-color: transparent !important;
              background-image: none !important;
              box-shadow: none !important;
              border-color: transparent !important;
            }

            .dshapp-msg {
              background-color: rgba(255, 245, 250, 0.26) !important;
              -webkit-backdrop-filter: none !important;
              backdrop-filter: none !important;
              border-radius: 16px !important;
              padding: 14px 22px !important;
              margin: 10px 10px !important;
              box-shadow: inset 0 0 0 1px rgba(232, 138, 168, 0.26) !important;
            }

            /* ---- 抽屉 / 侧栏 ---- */
            .dshapp-glass {
              /* 默认给足不透明度：WebView 不支持 backdrop-filter 时也不会透到看不清 */
              background-color: var(--fndsh-card, rgba(18, 14, 24, 0.94)) !important;
              border-right: 1px solid rgba(232, 138, 168, 0.14) !important;
              box-shadow: 0 0 40px rgba(0, 0, 0, 0.35) !important;
            }
            @supports ((-webkit-backdrop-filter: blur(2px)) or (backdrop-filter: blur(2px))) {
              .dshapp-glass {
                background-color: var(--fndsh-card2, rgba(48, 32, 24, 0.62)) !important;
                -webkit-backdrop-filter: blur(22px) saturate(160%) !important;
                backdrop-filter: blur(22px) saturate(160%) !important;
              }
            }
            /* 毛玻璃：
               - 左侧栏（_sidebarCol）是窄列 → 直接半透明 + 模糊
               - 右侧面板（_panel / _overlayLayer）在手机上其实是整屏容器 →
                 给它「模糊 + 压暗」的玻璃底，卡片浮在上面（这就是手机端的侧栏观感） */
            .dshapp-glass, [class*="_sidebarCol"] {
              background-color: var(--fndsh-card2, rgba(44, 29, 22, 0.90)) !important;
              border-right: 1px solid rgba(232, 138, 168, 0.10) !important;
              box-shadow: 0 0 40px rgba(0, 0, 0, 0.35) !important;
            }
            @supports (backdrop-filter: blur(2px)) {
              .dshapp-glass, [class*="_sidebarCol"] {
                background-color: var(--fndsh-card2, rgba(48, 32, 24, 0.58)) !important;
                backdrop-filter: blur(22px) saturate(160%) !important;
              }
            }
            /* 注意：不能给 [class*="_panel"] 加背景/模糊 —— 主内容区也命中这个后缀，
               会把整个聊天页压黑。右侧面板只做很轻的一层压暗（保留壁纸可见）。 */
            /* 右侧弹层背后的一层毛玻璃（由 JS 精确打标，绝不命主页） */
            .dshapp-dim { background-color: var(--fndsh-veil, rgba(24, 16, 12, 0.42)) !important; }
            /* 右侧面板（工作区文件/新建终端/更多工具）：容器 _guide 背景是全透明，
               这里铺一层毛玻璃，卡片本身保持清晰。实际框号为 geFEbW_guide。 */
            [class*="_guide"] {
              background-color: var(--fndsh-veil, rgba(36, 24, 19, 0.42)) !important;
              backdrop-filter: blur(20px) saturate(150%) !important;
              -webkit-backdrop-filter: blur(20px) saturate(150%) !important;
            }
            [data-mobile-nav="backdrop"] {
              background-color: rgba(3, 6, 16, 0.42) !important;
              -webkit-backdrop-filter: blur(3px) !important;
              backdrop-filter: blur(3px) !important;
            }

            /* 文件页签的内容区：它用 --dsw-alias-bg-base（主题里是透明），
               这里只给内容层补上与卡片相同的底色，不动 _page 和页签条 */


            /* 文件页签内容区 + 开始面板容器：统一深色，页签条与卡片保持原样 */
            [class*="k-1LKG_root"],
            [class*="P3OORG_tabBody"],
            [class*="geFEbW_guide"],
            [class*="geFEbW_panel"] {
              background: var(--fndsh-panel, rgba(28, 20, 15, 0.94)) !important;
            }

            /* ---- 允许长按选中/复制正文（整棵子树都放开） ---- */
            html, body, .dshapp-msg, .dshapp-msg *,
            [class*="_markdown"], [class*="_markdown"] *,
            [class*="_message"], [class*="_message"] *,
            [class*="prose"], [class*="prose"] *,
            pre, code, li, p, h1, h2, h3, h4, td, th,
            [data-dsh-selectable], .dsh-selectable {
              -webkit-user-select: text !important;
              user-select: text !important;
              -webkit-touch-callout: default !important;
            }
            /* 代码块保持可选择，但用 text 而不是 all，否则只能整块选 */
            code, pre {
              -webkit-user-select: text !important;
              user-select: text !important;
            }
            """;

    /** 各注入块的开关（调试用）：files/<name> 存在则跳过该块。 */
    static boolean on(java.io.File dir, String block) {
        return dir == null || !new java.io.File(dir, "no-" + block).exists();
    }

    /** 兼容旧调用：全部开启。 */
    static String js() {
        return js(null);
    }

    /** document-start 阶段执行：垫片 + 样式 + 消息玻璃 + 抽屉玻璃 + 上传诊断。 */
    static String js(java.io.File cfgDir) {
        String style = CSS.replace("\\", "\\\\").replace("`", "\\`").replace("${", "\\${");
        StringBuilder sb = new StringBuilder();
        if (on(cfgDir, "poly")) {
            sb.append(";(function(){").append(Polyfills.body(cfgDir)).append("})();");
        }

        // 1) 插入样式
        if (on(cfgDir, "css")) sb.append(";(function(){try{")
                .append("var id='dshapp-patch';")
                .append("var el=document.getElementById(id);")
                .append("if(!el){el=document.createElement('style');el.id=id;(document.head||document.documentElement).appendChild(el);}")
                .append("el.textContent=`").append(style).append("`;")
                .append("}catch(e){console.error('dshapp-patch',e);}})();");

        // 2) 每条消息玻璃：即时标记 + 高度过滤
        if (on(cfgDir, "mark")) sb.append(";(function(){")
                .append("if(window.__dshappMsg){return;}window.__dshappMsg=true;")
                .append("var HIT='_flowItem',skipped=0;")
                .append("function tag(el){")
                .append("if(!el||el.nodeType!==1||!el.className)return;")
                .append("if(String(el.className).indexOf(HIT)<0)return;")
                .append("if(el.classList.contains('dshapp-msg'))return;")
                // 只看结构，不看高度：一条消息 = 一个 _flowItem 块
                .append("if(el.parentElement&&el.parentElement.closest&&el.parentElement.closest('.dshapp-msg'))return;")   // 嵌套的跳过，避免叠多层
                .append("if(el.offsetHeight<2){skipped++;return;}")
                .append("if(!el.innerText||!el.innerText.trim()){skipped++;return;}")
                .append("if(el.offsetHeight>window.innerHeight*1.1){skipped++;return;}")
                .append("if(el.querySelector('[class*=\"_userRow\"]')){skipped++;return;}")   // 用户消息不要玻璃                                                            // 只排除真正隐藏的

                .append("el.classList.add('dshapp-msg');}")
                .append("function tagAdded(root){tag(root);")
                .append("if(!root.querySelectorAll)return;")
                .append("var kids=root.querySelectorAll('[class*=\"" + "' + HIT + '" + "\"]');")
                .append("for(var i=0;i<kids.length;i++)tag(kids[i]);}")
                .append("function boot(){")
                .append("var all=document.querySelectorAll('[class*=\"" + "' + HIT + '" + "\"]');")
                .append("for(var i=0;i<all.length;i++)tag(all[i]);")
                .append("new MutationObserver(function(recs){")
                .append("for(var r=0;r<recs.length;r++){var added=recs[r].addedNodes;")
                .append("for(var j=0;j<added.length;j++){if(added[j].nodeType===1)tagAdded(added[j]);}}}")
                .append(").observe(document.body,{childList:true,subtree:true});")
                .append("setInterval(function(){")
                .append("var rest=document.querySelectorAll('[class*=\"" + "' + HIT + '" + "\"]:not(.dshapp-msg)');")
                .append("for(var i=0;i<rest.length;i++)tag(rest[i]);},15000);")
                .append("console.log('[dshapp] messages='+document.querySelectorAll('.dshapp-msg').length+' skipped='+skipped);}")
                .append("if(document.readyState==='loading')document.addEventListener('DOMContentLoaded',boot);else{boot();}")
                .append("})();");

        // 3) 抽屉玻璃（只在初始化 / 点击 / resize 时扫描）
        if (on(cfgDir, "drawer")) sb.append(";(function(){")
                .append("if(window.__dshappGlass){return;}window.__dshappGlass=true;")
                                .append("function tagSidebar(){try{")
                .append("var els=document.querySelectorAll('[class*=\"sidebarCol\"]');")
                .append("for(var i=0;i<els.length;i++){var e=els[i];")
                .append("if(!e.classList.contains('dshapp-glass'))e.classList.add('dshapp-glass');}")
                .append("}catch(e){}}")
                .append("tagSidebar();setInterval(tagSidebar,1500);")
                .append("})();");

        // 3.5) 右侧面板毛玻璃：dsh 用内联样式覆盖了 CSS，必须用 JS 写内联 !important
        if (on(cfgDir, "guide")) sb.append(";(function(){")
                                                // 玻璃层：预先挂好、常驻 DOM，只切透明度（避免插入那一下闪）
                .append("function hostEl(){")
                .append("var cands=['_centerCol','_frame','_tabHostBody','_guide'];")
                .append("for(var i=0;i<cands.length;i++){")
                .append("var e=document.querySelector('[class*=\"'+cands[i]+'\"]');")
                .append("if(e)return e;}")
                .append("return null;}")
                .append("function ensureLayer(h){")
                .append("if(!h)return null;")
                .append("h.style.setProperty('isolation','isolate','important');")
                .append("var d=document.getElementById('dshapp-glass-layer');")
                .append("if(!d){d=document.createElement('div');d.id='dshapp-glass-layer';")
                .append("d.style.cssText='position:fixed;left:0;top:0;width:100vw;height:100vh;'")
                .append("+'background:rgba(36,24,19,0.28);backdrop-filter:blur(20px) saturate(150%);'")
                .append("+'-webkit-backdrop-filter:blur(20px) saturate(150%);z-index:-1;pointer-events:none;'")
                .append("+'opacity:0;transition:opacity 140ms ease;will-change:opacity;';}")
                .append("if(d.parentElement!==h)h.insertBefore(d,h.firstChild);")
                .append("return d;}")
                .append("function panelOpen(){")
                .append("try{return (document.body.innerText||'').indexOf('工作区文件')>=0;}catch(e){return false;}}")
                .append("var lastOn=null;")
                .append("function styleGuide(){try{")
                .append("var h=hostEl();if(!h)return;")
                .append("var d=ensureLayer(h);if(!d)return;")
                .append("var on=panelOpen();")
                // 首次直接到位（不做过渡），避免冷启动时玻璃淡入那一下"闪"
                .append("if(lastOn===null){lastOn=on;")
                .append("d.style.transition='none';d.style.opacity=on?'1':'0';")
                .append("var dd=d;setTimeout(function(){dd.style.transition='opacity 140ms ease';},60);return;}")
                .append("if(on!==lastOn){lastOn=on;d.style.opacity=on?'1':'0';}")
                .append("}catch(e){}}")
                .append("styleGuide();setInterval(styleGuide,400);")
                .append("})();");

        // 3.6) 复制垫片：只在 writeText 失败时降级，绝不覆写全局 execCommand（会卡死页面）
        if (on(cfgDir, "clipboard")) sb.append(";(function(){")
                .append("try{")
                .append("if(!navigator.clipboard||!navigator.clipboard.writeText){return;}")
                .append("if(window.__dshappClip){return;}window.__dshappClip=true;")
                .append("var orig=navigator.clipboard.writeText.bind(navigator.clipboard);")
                .append("function fb(t){try{")
                .append("var ta=document.createElement('textarea');ta.value=t;")
                .append("ta.style.cssText='position:fixed;left:-9999px;top:0;opacity:0;';")
                .append("document.body.appendChild(ta);ta.select();")
                .append("var ok=document.execCommand('copy');")
                .append("document.body.removeChild(ta);return ok;")
                .append("}catch(e){return false;}}")
                .append("navigator.clipboard.writeText=function(t){")
                .append("var p;try{p=orig(t);}catch(e){p=Promise.reject(e);}")
                .append("if(!p||typeof p.catch!=='function'){fb(t);return Promise.resolve();}")
                .append("return p.catch(function(e){fb(t);});};")
                .append("}catch(e){}")
                .append("})();");

        // 4) 上传诊断
        if (on(cfgDir, "net")) sb.append(";(function(){")
                .append("if(window.__dshappNet){return;}window.__dshappNet=true;")
                .append("var log=function(m){try{console.log('[upload] '+m);}catch(e){}};")
                .append("document.addEventListener('change',function(e){try{")
                .append("var t=e.target;if(!t||t.type!=='file'){return;}")
                .append("var n=t.files?t.files.length:0;var d='选中 '+n+' 个文件';")
                .append("if(n&&t.files[0]){d+=' 首个: '+(t.files[0].name||'?')+' '+(t.files[0].size||0)+' 字节 '+(t.files[0].type||'');}")
                .append("log(d);}catch(err){log('change 出错 '+err);}},true);")
                .append("var of=window.fetch;")
                .append("if(typeof of==='function'){window.fetch=function(input,init){")
                .append("var url=(typeof input==='string')?input:((input&&input.url)||'');")
                .append("var method=(init&&init.method)||(input&&input.method)||'GET';")
                .append("var isApi=url.indexOf('/api')===0||url.indexOf('/api')>0;")
                .append("if(isApi){log('REQ '+method+' '+url.slice(0,120));}")
                .append("var hit=/upload|file|attach/i.test(url);")
                .append("if(hit){log('fetch '+method+' '+url);}")
                .append("var p=of.apply(this,arguments);")
                .append("if(hit){p.then(function(r){log('fetch '+method+' '+url+' -> '+r.status);},")
                .append("function(e){log('fetch '+method+' '+url+' 失败: '+e);});}")
                .append("return p;};}")
                .append("if(window.XMLHttpRequest&&XMLHttpRequest.prototype){")
                .append("var oo=XMLHttpRequest.prototype.open;")
                .append("XMLHttpRequest.prototype.open=function(m,u){this.__u=u;this.__m=m;")
                .append("if(/upload|file|attach/i.test(String(u))){log('xhr '+m+' '+u);}return oo.apply(this,arguments);};")
                .append("var os=XMLHttpRequest.prototype.send;")
                .append("XMLHttpRequest.prototype.send=function(){var self=this;")
                .append("if(/upload|file|attach/i.test(String(self.__u||''))){")
                .append("self.addEventListener('load',function(){log('xhr -> '+self.status);});")
                .append("self.addEventListener('error',function(){log('xhr 网络错误');});")
                .append("self.addEventListener('timeout',function(){log('xhr 超时');});}")
                .append("return os.apply(this,arguments);};}")
                .append("})();");

        // 4.6) 文件浏览面板补底：P3OORG_* 这棵子树是透明背景，壁纸直接透上来
        sb.append(";(function(){")
                .append("if(true){return;}")
                .append("var fix=function(){try{")
                .append("var hosts=document.querySelectorAll('[class*=\"_tabHostBody\"],[class*=\"_tabCell\"]');")
                .append("for(var i=0;i<hosts.length;i++){var kids=hosts[i].children;")
                .append("for(var j=0;j<kids.length;j++){var e=kids[j];")
                .append("var r=e.getBoundingClientRect();if(r.width<200||r.height<150)continue;")
                .append("if(e.querySelector('[class*=\"_flowItem\"],[class*=\"_composer\"],[class*=\"_markdown\"]'))continue;")
                .append("var bg=getComputedStyle(e).backgroundColor;")
                .append("if(bg==='rgba(0, 0, 0, 0)'||bg==='transparent'){")
                .append("e.style.setProperty('background','rgba(30,21,16,0.92)','important');}}}")
                .append("}catch(e){}};")
                .append("fix();setInterval(fix,1500);")
                .append("var fix=function(){try{")
                .append("var all=document.querySelectorAll('[class*=\"P3OORG_\"]');")
                .append("for(var i=0;i<all.length;i++){var e=all[i];")
                .append("e.style.setProperty('background','rgba(26,18,14,0.94)','important');}")
                .append("}catch(e){}};")
                .append("fix();setInterval(fix,1500);")
                .append("})();\n");

        // 5) 打开 dsh 自己的暗色主题开关（body[data-ds-dark-theme]）
        //    卡片/tile 这类表面在浅色主题下是 color-mix(白 50%)，光改 token 改不掉；
        //    挂上这个属性后 dsh 全套暗色规则生效，才和我们的暖色文字对得上。
        if (on(cfgDir, "dark")) sb.append(";(function(){")
                .append("if(window.__dshappDark){return;}window.__dshappDark=true;")
                .append("var set=function(){try{")
                .append("var b=document.body;")
                .append("if(b&&!b.hasAttribute('data-ds-dark-theme')){b.setAttribute('data-ds-dark-theme','');}")
                .append("var h=document.documentElement;")
                .append("if(h&&!h.hasAttribute('data-ds-dark-theme')){h.setAttribute('data-ds-dark-theme','');}")
                .append("return !!(b&&b.hasAttribute('data-ds-dark-theme'));")
                .append("}catch(e){return false;}};")
                .append("if(!set()){var n=0;var t=setInterval(function(){")
                .append("if(set()||++n>200){clearInterval(t);}},50);}")
                .append("})();\n");

        return sb.toString();
    }
}
