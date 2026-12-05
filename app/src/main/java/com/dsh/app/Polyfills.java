package com.dsh.app;

/**
 * 这台机器的系统 WebView 是 116，dsh 前端在启动阶段就用了新 API：
 * 不补的话整页白屏（实测 [console] Uncaught TypeError: Promise.withResolvers is not a function）。
 *
 * 每个垫片可以单独关掉（调试用）：files/no-poly-&lt;name&gt; 存在则跳过该段。
 */
final class Polyfills {
    private Polyfills() { }

    static final String WITH_RESOLVERS =
            "if(typeof Promise.withResolvers!=='function'){"
                    + "Promise.withResolvers=function(){"
                    + "var res,rej;var p=new Promise(function(a,b){res=a;rej=b;});"
                    + "return{promise:p,resolve:res,reject:rej};};}";

    static final String PROMISE_TRY =
            "if(typeof Promise.try!=='function'){"
                    + "Object.defineProperty(Promise,'try',{configurable:true,writable:true,value:function(fn){"
                    + "var args=[].slice.call(arguments,1);"
                    + "return new this(function(r,j){try{r(fn.apply(undefined,args));}catch(e){j(e);}});}});}";

    /** 兼容：Promise 段 = withResolvers + try。 */
    static final String PROMISE = WITH_RESOLVERS + PROMISE_TRY;

    static final String GROUP =
            "if(typeof Object.groupBy!=='function'){"
                    + "Object.defineProperty(Object,'groupBy',{configurable:true,writable:true,value:function(items,cb){"
                    + "var out=Object.create(null);var i=0;for(var it of items){var k=cb(it,i++);var key=typeof k==='symbol'?k:String(k);"
                    + "if(!Object.prototype.hasOwnProperty.call(out,key)){Object.defineProperty(out,key,{configurable:true,enumerable:true,writable:true,value:[]});}"
                    + "out[key].push(it);}return out;}});}"
                    + "if(typeof Map.groupBy!=='function'){"
                    + "Object.defineProperty(Map,'groupBy',{configurable:true,writable:true,value:function(items,cb){"
                    + "var out=new Map();var i=0;for(var it of items){var k=cb(it,i++);"
                    + "if(!out.has(k))out.set(k,[]);out.get(k).push(it);}return out;}});}";

    static final String FROMASYNC =
            "if(typeof Array.fromAsync!=='function'){"
                    + "Object.defineProperty(Array,'fromAsync',{configurable:true,writable:true,value:function(items,mapFn){"
                    + "return Promise.resolve(items).then(function(src){"
                    + "return Promise.all(Array.from(src).map(function(v,i){return mapFn?mapFn(v,i):v;}));});}});}";

    static final String SETS =
            "var sp=typeof Set!=='undefined'&&Set.prototype;"
                    + "if(sp&&typeof sp.union!=='function'){"
                    + "sp.union=function(o){var r=new Set(this);o.forEach(function(v){r.add(v);});return r;};"
                    + "sp.intersection=function(o){var r=new Set();var self=this;o.forEach(function(v){if(self.has(v))r.add(v);});return r;};"
                    + "sp.difference=function(o){var r=new Set(this);o.forEach(function(v){r.delete(v);});return r;};"
                    + "sp.symmetricDifference=function(o){var r=new Set(this);var self=this;o.forEach(function(v){"
                    + "if(self.has(v))r.delete(v);else r.add(v);});return r;};"
                    + "sp.isSubsetOf=function(o){for(var v of this){if(!o.has(v))return false;}return true;};"
                    + "sp.isSupersetOf=function(o){for(var v of o){if(!this.has(v))return false;}return true;};"
                    + "sp.isDisjointFrom=function(o){for(var v of o){if(o.has(v))return false;}return true;};}";

    static final String RESPONSE_BYTES =
            "if(typeof Response!=='undefined'&&typeof Response.prototype.bytes!=='function'){"
                    + "Object.defineProperty(Response.prototype,'bytes',{configurable:true,writable:true,value:function(){"
                    + "var self=this;return self.arrayBuffer().then(function(b){return new Uint8Array(b);});}});}";

    /** 全量垫片（不带 <script> 包裹）。 */
    static String body(java.io.File cfgDir) {
        StringBuilder sb = new StringBuilder();
        if (InjectedCss.on(cfgDir, "poly-withresolvers")) sb.append(WITH_RESOLVERS);
        if (InjectedCss.on(cfgDir, "poly-promisetry")) sb.append(PROMISE_TRY);
        if (InjectedCss.on(cfgDir, "poly-group")) sb.append(GROUP);
        if (InjectedCss.on(cfgDir, "poly-fromasync")) sb.append(FROMASYNC);
        if (InjectedCss.on(cfgDir, "poly-sets")) sb.append(SETS);
        if (InjectedCss.on(cfgDir, "poly-bytes")) sb.append(RESPONSE_BYTES);
        return sb.toString();
    }

    static final String SCRIPT = "<script>" + "(function(){" + body(null) + "})();" + "</script>";

    /** 把垫片插到 <head> 之后；没有 head 就插到最前面。 */
    static String inject(String html) {
        if (html == null || html.isEmpty()) return html;
        int head = indexOfIgnoreCase(html, "<head>");
        if (head >= 0) {
            int at = head + "<head>".length();
            return html.substring(0, at) + SCRIPT + html.substring(at);
        }
        return SCRIPT + html;
    }

    private static int indexOfIgnoreCase(String text, String needle) {
        return text.toLowerCase().indexOf(needle.toLowerCase());
    }
}
