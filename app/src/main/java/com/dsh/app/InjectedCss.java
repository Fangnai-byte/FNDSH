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
                .append("if(!el){el=document.createElement('style');el.id=id;}")
                .append("function ins(n){var h=document.head||document.documentElement;")
                .append("if(!h){if(n<200)setTimeout(function(){ins(n+1);},50);return;}")
                .append("if(el.parentNode!==h)h.appendChild(el);}")
                .append("ins(0);")
                .append("el.textContent=`").append(style).append("`;")
                .append("}catch(e){console.error('dshapp-patch',e);}})();");
        // 6) 题干被行内 display:none 藏起来（实测 computed display=none、boxes=0）：
        //    只有行内 important 能压过行内样式
        if (on(cfgDir, "css")) sb.append(";(function(){try{")
                .append("if(window.__fndshTitle)return;window.__fndshTitle=true;")
                .append("function fix(){")
                .append("var n=document.querySelectorAll('[data-question-key] h2[class*=\"_title\"]');")
                .append("for(var i=0;i<n.length;i++){var el=n[i];")
                .append("if(getComputedStyle(el).display==='none'){")
                .append("el.style.setProperty('display','block','important');")
                .append("el.style.setProperty('overflow','visible','important');")
                .append("}")
                .append("var LH=parseFloat(getComputedStyle(el).lineHeight)||17;")
                .append("if(el.getAttribute('data-fndsh-open')!=='1'&&el.scrollHeight>LH*6+4){el.setAttribute('data-fndsh-clamped','1');el.style.setProperty('max-height',(LH*6+4)+'px','important');el.style.setProperty('overflow','hidden','important');")
                .append("var card=el.closest('[data-question-key]');")
                .append("if(card&&!card.querySelector('[data-fndsh-more]')){")
                .append("var b=document.createElement('div');b.setAttribute('data-fndsh-more','1');b.textContent='展开';")
                .append("b.style.cssText='cursor:pointer;font-size:12px;opacity:.8;margin:2px 0 4px;user-select:none;';")
                .append("b.onclick=function(){if(el.getAttribute('data-fndsh-open')==='1'){el.setAttribute('data-fndsh-open','0');el.style.setProperty('max-height',(LH*6+4)+'px','important');el.style.setProperty('overflow','hidden','important');b.textContent='展开';}")
                .append("else{el.setAttribute('data-fndsh-open','1');el.style.setProperty('max-height','none','important');el.style.setProperty('overflow','visible','important');b.textContent='收起';}};")
                .append("var host=el.closest('header')||el.parentNode;if(!host||!host.parentNode)continue;")
                .append("host.parentNode.insertBefore(b,host.nextSibling);}}else if(el.getAttribute('data-fndsh-clamped')){")
                .append("if(el.getAttribute('data-fndsh-open')!=='1'){el.style.setProperty('max-height',(LH*6+4)+'px','important');el.style.setProperty('overflow','hidden','important');}}")
                .append("var eb=el.parentElement&&el.parentElement.querySelector('[class*=\"_eyebrow\"]');")
                .append("if(eb){eb.style.setProperty('flex','0 0 auto','important');")
                .append("eb.style.setProperty('white-space','nowrap','important');")
                .append("eb.style.setProperty('width','auto','important');}")
                .append("var hb=el.parentElement;")
                .append("if(hb){hb.style.setProperty('flex','1 1 auto','important');hb.style.setProperty('min-width','0','important');}")
                .append("if(!el.getAttribute('data-fndsh-fixed')){el.setAttribute('data-fndsh-fixed','1');if(!window.__fndshLogN)window.__fndshLogN=0;if(window.__fndshLogN<3){window.__fndshLogN++;console.log('[FNDSH_TITLE_UNHIDE] fixed',el.textContent.length);}}}")
                .append("}")
                .append("fix();setInterval(function(){if(!document.hidden)fix();},3000);")
                .append("}catch(e){}})();");
        // 5) 问卷题干被压成 0 高（实测 Mbwy4a_title t=50 h=0）：强制给它高度
        if (on(cfgDir, "css")) sb.append(";(function(){try{")
                .append("var id='dshapp-qtitle-css';var el=document.getElementById(id);")
                .append("if(!el){el=document.createElement('style');el.id=id;(document.head||document.documentElement).appendChild(el);}")
                .append("el.textContent='[data-question-key] [class*=\"_title\"]{display:block!important;height:auto!important;min-height:1.4em!important;max-height:none!important;overflow:visible!important;flex:0 0 auto!important;}'")
                .append("+'[data-question-key] [class*=\"_title\"] *{height:auto!important;max-height:none!important;overflow:visible!important;}';")
                .append("}catch(e){}})();");
        // 4) 问卷卡片在窄屏下内容被压扁/裁掉：放宽高度、允许换行（PC 宽屏正常，手机不正常）
        if (on(cfgDir, "css")) sb.append(";(function(){try{")
                .append("var id='dshapp-qcard-css';var el=document.getElementById(id);")
                .append("if(!el){el=document.createElement('style');el.id=id;(document.head||document.documentElement).appendChild(el);}")
                .append("el.textContent='.dshapp-qcard{height:auto!important;max-height:70vh!important;overflow:auto!important;}'")
                .append("+'.dshapp-qcard *{white-space:normal!important;word-break:break-word!important;}'")
                .append("+'.dshapp-qcard [class*=\"question\"],.dshapp-qcard [class*=\"Question\"]{height:auto!important;max-height:none!important;overflow:visible!important;display:block!important;}'")
                .append("+'.dshapp-qcard p,.dshapp-qcard div{height:auto!important;max-height:none!important;}'")
                .append("+'[data-question-key] h2[class*=\"_title\"]{display:block!important;height:auto!important;min-height:1.4em!important;max-height:none!important;overflow:visible!important;width:100%!important;min-width:0!important;flex:1 1 auto!important;writing-mode:horizontal-tb!important;word-break:break-word!important;white-space:pre-wrap!important;position:static!important;}';")
                .append("}catch(e){}})();");
        // 3) 问卷/表单卡片：玻璃层不套它，文字单独给一个可读色，
        //    否则会被统一的文字色刷成和卡片底色一样
        if (on(cfgDir, "css")) sb.append(";(function(){try{")
                .append("var id='dshapp-card-css';var el=document.getElementById(id);")
                .append("if(!el){el=document.createElement('style');el.id=id;(document.head||document.documentElement).appendChild(el);}")
                .append("el.textContent='.dshapp-card,.dshapp-card *{color:var(--fndsh-bodytext,#EDE6E0)!important;}'")
                .append("+'.dshapp-card textarea,.dshapp-card input{color:var(--fndsh-bodytext,#EDE6E0)!important;caret-color:#F7C9D8!important;}'")
                .append("+'.dshapp-card ::placeholder{color:var(--fndsh-placeholder,#8A7B70)!important;}';")
                .append("}catch(e){}})();");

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
                .append("if(el.offsetHeight>window.innerHeight*8){skipped++;return;}")   // 只有极端长的块才跳过
                .append("if(el.querySelector('[class*=\"_userRow\"]')){skipped++;return;}")   // 用户消息不要玻璃
                // 带输入控件的块（提问卡片、表单）不是消息气泡：套上玻璃会把文字压在同色底上
                .append("if(el.querySelector('textarea,input,select')){el.classList.add('dshapp-card');el.classList.add('dshapp-qcard');skipped++;return;}")   // 用户消息不要玻璃                                                            // 只排除真正隐藏的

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
                .append("for(var i=0;i<rest.length;i++)tag(rest[i]);},1200);")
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
                .append("tagSidebar();setInterval(function(){if(!document.hidden)tagSidebar();},2000);")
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
                .append("try{return !!document.querySelector('[class*=\"orkspaceFiles\"],[class*=\"workspace-file\"]');}catch(e){return false;}}")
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
                .append("styleGuide();setInterval(function(){if(!document.hidden)styleGuide();},1500);")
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
