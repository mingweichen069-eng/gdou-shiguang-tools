/**
 * 广海拾光 · 平均学分绩点排名适配脚本（V53 新增）
 *
 * 目标页面：教务系统「平均学分绩点排名查询」（cjpmtj/）。
 * 实测地址：https://wfw.gdou.edu.cn/https://jw.gdou.edu.cn/cjpmtj/
 *          cjpmtj_cxPjxfjdpmcxIndex.html?gnmkdm=N309106&layout=default
 * 注意：该页在门户里是 iframe 嵌入的，「查看源代码」只能拿到外层框架页，
 *       所以不要指望从源码里读字段 —— 一律按文字/表头在页内定位。
 * 为什么单独做一个脚本：之前几版 GPA 都是 App 自己算，公式怎么调都和教务评优口径差一点
 * （2.54 / 2.39 / 2.25 三个数打架）。这里改成直接搬教务算好的结果，App 只负责展示。
 *
 * 工作方式（两趟）：
 *   1) 若当前不在排名页：在菜单里找「平均学分绩点排名」链接，或按 cjpmtj 目录探测；
 *      找到就 location.href 跳过去 —— 页面重新加载后，同步流程会再次注入本脚本。
 *   2) 已在排名页：把课程范围勾成「主修」、统计方式选「最大值」（教务默认值），
 *      点「查询」，等表格出行，按表头列名解析，最后通过 saveAcademicReport 存进缓存。
 *
 * 存进去的 key 是 rankBoard，按顶层 key 合并，不会覆盖成绩 / 考试 / 课程。
 */

(function () {
    "use strict";

    var bridge = window.shiguangBridge;
    var bridgeP = window.shiguangBridgePromise;
    if (!bridge) return;
    if (window.__sgRankRunning) return;
    window.__sgRankRunning = true;

    // 记录 window.open 调用（有些报表页把结果弹到新窗口，App 里就什么都看不到，
    // 诊断面板会把这行带出来，用来判断是不是这个原因）
    try {
        if (!window.__sgOpenHooked) {
            window.__sgOpenHooked = true;
            window.__sgOpenCalls = [];
            var __sgRawOpen = window.open;
            window.open = function (u) {
                try { window.__sgOpenCalls.push(String(u || "").slice(0, 120)); } catch (e) { }
                try { return __sgRawOpen.apply(window, arguments); } catch (e) { return null; }
            };
        }
    } catch (e) { }

    function toast(msg) {
        try { if (bridge && bridge.showToast) bridge.showToast(msg); } catch (e) { }
    }
    function sleep(ms) {
        return new Promise(function (r) { setTimeout(r, ms); });
    }
    function text(el) {
        if (!el) return "";
        // 离屏元素（从 ajax 响应里解析出来的 table）innerText 恒为空，必须走 textContent
        var raw = (el.isConnected === false)
            ? (el.textContent || "")
            : (el.innerText || el.textContent || "");
        return String(raw).replace(/\s+/g, " ").trim();
    }

    /**
     * 教务门户把排名页塞在 iframe 里（外层只是个壳），
     * 只在顶层文档里找 table / select / label 会全部落空。
     * 这里把同源 iframe 的 document 也收进来，统一查询。
     */
    function docs() {
        var out = [document];
        try {
            for (var pass = 0; pass < 2; pass++) {
                var cur = out.slice();
                for (var i = 0; i < cur.length; i++) {
                    var frames = cur[i].querySelectorAll("iframe, frame");
                    for (var j = 0; j < frames.length; j++) {
                        try {
                            var d = frames[j].contentDocument;
                            if (d && out.indexOf(d) < 0) out.push(d);
                        } catch (e) { }
                    }
                }
            }
        } catch (e) { }
        return out;
    }

    /** 跨文档查询（返回扁平数组） */
    function q(selector) {
        var res = [];
        var ds = docs();
        for (var i = 0; i < ds.length; i++) {
            try {
                var list = ds[i].querySelectorAll(selector);
                for (var j = 0; j < list.length; j++) res.push(list[j]);
            } catch (e) { }
        }
        return res;
    }

    /** 页面上所有表格的概况，解析失败时放进提示里，方便定位到底是哪张表 */
    function tableDigest() {
        var ts = q("table");
        var parts = [];
        for (var i = 0; i < ts.length && i < 3; i++) {
            var head = text(ts[i].tHead || ts[i].rows[0] || ts[i]).slice(0, 36);
            parts.push(ts[i].rows.length + "行/" + head);
        }
        return ts.length + "张表[" + parts.join(" | ") + "]";
    }

    /** 当前是否已经在排名页 */
    function isRankPage() {
        try {
            var body = "";
            var ds = docs();
            for (var k = 0; k < ds.length; k++) {
                try { body += " " + text(ds[k].body); } catch (e) { }
            }
            var head = (document.title || "") + " " + body.slice(0, 2500);
            if (/平均学分绩点排名/.test(head)) return true;
            // 表格表头里出现「平均学分绩点」也算
            return !!findRankTable();
        } catch (e) { return false; }
    }

    /** jwglxt 根路径（wfw 反代下形如 https://wfw.gdou.edu.cn/https://jw.gdou.edu.cn/jwglxt/） */
    function jwBase() {
        var m = location.href.match(/^(.*?\/jwglxt\/)/);
        if (m) return m[1];
        var m2 = location.href.match(/^(.*?\/https?:\/\/[^\/]+\/)/);
        return (m2 ? m2[1] : location.origin + "/") + "jwglxt/";
    }

    /** 从菜单 / 页面 / 目录里找出排名页地址 */
    async function locateRankUrl() {
        // a) 页面上现成的菜单项
        try {
            var anchors = q("a");
            for (var i = 0; i < anchors.length; i++) {
                var t = text(anchors[i]);
                if (/绩点排名|平均学分绩点/.test(t) && anchors[i].href) return anchors[i].href;
            }
        } catch (e) { }

        // b) 菜单接口里翻 cjpmtj 目录
        var endpoints = [
            jwBase() + "xtgl/index_initMenu.html?jsdm=xs&_t=" + Date.now(),
            jwBase() + "xtgl/index_cxAreaFive.html?gnmkdm=index&_t=" + Date.now()
        ];
        for (var k = 0; k < endpoints.length; k++) {
            try {
                var r = await fetch(endpoints[k], { credentials: "include" });
                if (!r.ok) continue;
                var html = await r.text();
                var hit = html.match(/[\w\/\.\-]*cjpmtj[\w\-\.]*\.html[^"'\s<>]*/);
                if (hit) {
                    return new URL(hit[0].charAt(0) === "/" ? hit[0] : "/" + hit[0], jwBase()).href;
                }
            } catch (e) { }
        }

        // c) 目录兜底：直接试探常见文件名，命中标题含「平均学分绩点排名」的就用
        var files = [
            // 实测地址（用户浏览器地址栏）：cjpmtj_cxPjxfjdpmcxIndex.html?gnmkdm=N309106&layout=default
            "cjpmtj_cxPjxfjdpmcxIndex.html?gnmkdm=N309106&layout=default",
            "cjpmtj_cxPjxfjdpmcxIndex.html",
            "cjpmtj_cxPjfjd.html"
        ];
        for (var f = 0; f < files.length; f++) {
            var url = jwBase() + "cjpmtj/" + files[f];
            try {
                var rr = await fetch(url, { credentials: "include" });
                if (!rr.ok) continue;
                var body = await rr.text();
                if (/平均学分绩点排名/.test(body)) return url;
            } catch (e) { }
        }
        return null;
    }

    /** 找到排名结果表：跨 iframe，取「表头含平均学分绩点 + 学号/姓名」里行数最多的一张 */
    function findRankTable() {
        var tables = q("table");
        var best = null, bestRows = -1;
        for (var i = 0; i < tables.length; i++) {
            var t = tables[i];
            var headText = text(t.tHead || t.rows[0] || t) + " " + text(t).slice(0, 300);
            if (!/平均学分绩点/.test(headText)) continue;
            if (!/学号|姓名/.test(headText)) continue;
            var n = t.rows ? t.rows.length : 0;
            if (n > bestRows) { best = t; bestRows = n; }
        }
        return best;
    }

    /** 表头列名 → 列下标 */
    function headerIndex(table) {
        var map = {};
        var headRow = null;
        if (table.tHead && table.tHead.rows.length) {
            headRow = table.tHead.rows[table.tHead.rows.length - 1];
        } else if (table.rows.length) {
            headRow = table.rows[0];
        }
        if (!headRow) return map;
        for (var i = 0; i < headRow.cells.length; i++) {
            var h = text(headRow.cells[i]);
            if (/学号/.test(h)) map.studentId = i;
            else if (/姓名/.test(h)) map.name = i;
            else if (/平均学分绩点|绩点/.test(h)) map.gpa = i;
            else if (/名次|排名/.test(h)) map.rank = i;
            else if (/学院|院系/.test(h)) map.college = i;
            else if (/专业/.test(h)) map.major = i;
            else if (/班级|班号/.test(h)) map.className = i;
            else if (/年级/.test(h)) map.grade = i;
        }
        return map;
    }

    /**
     * 解析结果行。
     *
     * 两套取值方式：
     *  1) 表头列名能对上就按列名取；
     *  2) 表头文字跟预期不一致（教务改版 / 表头在 thead 之外）时，按单元格内容猜：
     *     学号 = 6 位以上纯数字，绩点 = 带小数点的 0~5，名次 = 短整数。
     * 无论哪套，绩点必须是数字才算有效行 —— 表头行、占位行到这一步都会被挡掉。
     */
    function parseRows(table) {
        var idx = headerIndex(table);
        var headRow = null;
        if (table.tHead && table.tHead.rows.length) {
            headRow = table.tHead.rows[table.tHead.rows.length - 1];
        } else if (table.rows.length) {
            headRow = table.rows[0];
        }
        // 表头认出来了（至少 学号 + 绩点 两列）就严格按列名取值；
        // 只有表头完全认不出来时才退化成「按内容猜」。
        var strict = (idx.studentId !== undefined && idx.gpa !== undefined);
        var rows = [];
        var bodyRows = (table.tBodies && table.tBodies.length ? table.tBodies[0].rows : table.rows);
        for (var i = 0; i < bodyRows.length; i++) {
            var tr = bodyRows[i];
            if (tr === headRow) continue;
            var cells = tr.cells;
            if (!cells || cells.length < 2) continue;
            var vals = [];
            for (var c = 0; c < cells.length; c++) vals.push(text(cells[c]).replace(/\s+/g, ""));
            function byKey(key) {
                var ci = idx[key];
                return (ci === undefined || ci < 0 || ci >= vals.length) ? "" : vals[ci];
            }
            var sid = byKey("studentId"), gpa = byKey("gpa"), rank = byKey("rank");
            var name = byKey("name"), college = byKey("college"), grade = byKey("grade");
            var major = byKey("major"), className = byKey("className");

            if (!strict) {
                var g2 = "", s2 = "", r2 = "";
                for (var k = 0; k < vals.length; k++) {
                    var v = vals[k];
                    if (!s2 && /^\d{6,}$/.test(v)) s2 = v;
                    else if (!g2 && /^\d+\.\d+$/.test(v) && parseFloat(v) <= 5) g2 = v;
                    // 名次：纯数字且不是「2024」这种学年 / 年级
                    else if (!r2 && /^\d{1,4}$/.test(v) && !/^20\d\d$/.test(v)) r2 = v;
                }
                if (!gpa) gpa = g2;
                if (!sid) sid = s2;
                if (!rank) rank = r2;
            }

            if (!gpa || !/^\d+(\.\d+)?$/.test(gpa)) continue;
            if (/无数据|请选择|暂无|学号|姓名|绩点|名次/.test(vals.join(""))) continue;
            if (!sid) continue;
            // 名次必须是数字；不是数字（空 / 「--」/ 误取到的年级）一律留空，界面显示「—」
            if (rank && !/^\d{1,5}$/.test(rank)) rank = "";
            rows.push({
                studentId: sid,
                name: name,
                gpa: gpa,
                rank: rank,
                college: college,
                grade: grade,
                major: major,
                className: className
            });
        }
        return rows;
    }

    /** 标签归一：去掉所有空白（含全角空格 / nbsp），「查 询」「查询」都能对上 */
    function labelOf(n) {
        var l = (n.tagName === "INPUT" || n.tagName === "TEXTAREA") ? (n.value || "") : text(n);
        return String(l || "").replace(/[\s\u3000\u00a0]+/g, "");
    }

    /** 真实点击：原生 click，再补 pointer/mouse 序列（有些教务页面只绑 mousedown） */
    function fireClick(n) {
        var ok = false;
        try {
            ["pointerdown", "mousedown", "pointerup", "mouseup"].forEach(function (t) {
                try { n.dispatchEvent(new MouseEvent(t, { bubbles: true, cancelable: true })); } catch (e) { }
            });
            n.click();
            ok = true;
        } catch (e) { }
        if (!ok) {
            try { n.dispatchEvent(new MouseEvent("click", { bubbles: true, cancelable: true })); ok = true; } catch (e2) { }
        }
        return ok;
    }

    /** 点一个按文字找的元素（按钮 / 链接 / div 伪装按钮） */
    function clickByText(words, root) {
        var sel = "button, a, input[type=button], input[type=submit], span, div, li";
        var nodes = root ? root.querySelectorAll(sel) : q(sel);
        for (var i = 0; i < nodes.length; i++) {
            var n = nodes[i];
            var label = labelOf(n);
            if (!label || label.length > 12) continue;
            for (var w = 0; w < words.length; w++) {
                if (label.indexOf(words[w]) !== -1) {
                    if (fireClick(n)) return true;
                }
            }
        }
        return false;
    }

    /** 查询表单：优先「既有下拉框又有提交按钮」的那个 form */
    function queryForm() {
        var forms = q("form");
        var best = null, bestScore = -1;
        for (var i = 0; i < forms.length; i++) {
            var f = forms[i];
            var score = f.querySelectorAll("select").length * 3 +
                f.querySelectorAll("input[type=submit], button").length * 2 +
                (f.querySelector("table") ? 1 : 0);
            if (score > bestScore) { best = f; bestScore = score; }
        }
        return bestScore > 0 ? best : null;
    }

    /**
     * 兜底：直接提交查询表单。
     * 教务的「查询」有时不是按钮，而是表单自带的 submit；点了没反应时
     * 就按表单当前值（下拉框已经设成我们想要的条件）提交一次。
     */
    function submitQueryForm() {
        var f = queryForm();
        if (!f) return false;
        try {
            if (window.jQuery) { window.jQuery(f).trigger("submit"); return true; }
        } catch (e) { }
        try { f.submit(); return true; } catch (e2) { }
        return false;
    }

    /**
     * 点「查询」。
     * 教务页按钮写法很杂：<button>查询</button>、<input type=button value="查 询">、
     * <a href="javascript:query()">查 询</a>，还有只挂 onclick 的 <span> / <img>。
     * 按「标签完全一致 → 标签含查询 → onclick 里带 query/cx → id/class 像搜索按钮 → 提交表单」
     * 逐级尝试，返回命中的那一级（写进诊断信息里）。
     */
    function clickQuery() {
        var sel = "input[type=button], input[type=submit], input[type=image], button, a, .btn, span, div, li";
        var cands = q(sel);
        var i, n;

        // 1) 标签完全等于「查询 / 搜索 / 统计」，取子节点最少的（=最内层真按钮）
        var exact = ["查询", "搜索", "统计", "查询排名", "查 询"];
        var best = null, bestScore = 9999;
        for (i = 0; i < cands.length; i++) {
            n = cands[i];
            if (exact.indexOf(labelOf(n)) < 0) continue;
            var sc = n.querySelectorAll("*").length;
            if (sc < bestScore) { best = n; bestScore = sc; }
        }
        if (best && fireClick(best)) return "exact:" + labelOf(best);

        // 2) 标签里含「查询」（允许前后带图标文字），仍取最内层
        best = null; bestScore = 9999;
        for (i = 0; i < cands.length; i++) {
            n = cands[i];
            var lb = labelOf(n);
            if (!lb || lb.length > 8 || lb.indexOf("查询") < 0) continue;
            var sc2 = n.querySelectorAll("*").length;
            if (sc2 < bestScore) { best = n; bestScore = sc2; }
        }
        if (best && fireClick(best)) return "contains:" + labelOf(best);

        // 3) onclick / href 里出现 query、cx、search 之类（按钮文字可能是图标）
        var hooks = q("[onclick]");
        best = null; bestScore = 9999;
        for (i = 0; i < hooks.length; i++) {
            n = hooks[i];
            var code = (n.getAttribute("onclick") || "") + " " + (n.getAttribute("href") || "");
            if (!/query|cx|search|tj\b|find|submit/i.test(code)) continue;
            var sc3 = n.querySelectorAll("*").length;
            if (sc3 < bestScore) { best = n; bestScore = sc3; }
        }
        if (best && fireClick(best)) return "onclick:" + (best.getAttribute("onclick") || "").slice(0, 24);

        // 4) id / class 像搜索按钮的
        var guess = q("#search_go, #btnSearch, #btn_query, #queryBtn, [id*=search], [class*=search], [class*=query]");
        var gBest = null, gScore = 9999;
        for (i = 0; i < guess.length; i++) {
            n = guess[i];
            var tag = (n.tagName || "").toUpperCase();
            if (["INPUT", "BUTTON", "A"].indexOf(tag) < 0) continue;
            var sc4 = n.querySelectorAll("*").length;
            if (sc4 < gScore) { gBest = n; gScore = sc4; }
        }
        if (gBest && fireClick(gBest)) return "id/class:" + (gBest.id || gBest.className || "").slice(0, 24);

        // 5) 最后：直接提交查询表单
        if (submitQueryForm()) return "form-submit";
        return "";
    }

    /** 失败时收集一份紧凑诊断（表单 action + 参数名最关键），页面里弹可复制的浮层 */
    function collectDebug() {
        var out = [];
        out.push("URL " + location.href);
        out.push("TITLE " + (document.title || ""));
        try {
            var forms = q("form");
            out.push("FORMS " + forms.length);
            for (var i = 0; i < forms.length && i < 3; i++) {
                var f = forms[i];
                out.push("F" + i + " action=" + (f.getAttribute("action") || "") + " method=" + (f.getAttribute("method") || "get"));
                var parts = [];
                var els = f.querySelectorAll("input, select, textarea");
                for (var j = 0; j < els.length && j < 28; j++) {
                    var e = els[j];
                    var nm = e.name || e.id || "?";
                    if (e.tagName === "SELECT") {
                        var opt = e.options[e.selectedIndex];
                        parts.push("sel:" + nm + "=" + (opt ? text(opt) : "") + "/" + e.options.length);
                    } else if (e.type === "checkbox" || e.type === "radio") {
                        parts.push(e.type + ":" + nm + "=" + (e.value || "") + (e.checked ? "*" : ""));
                    } else {
                        parts.push(e.type + ":" + nm + "=" + String(e.value || "").slice(0, 16));
                    }
                }
                out.push("  " + parts.join(" | "));
            }
        } catch (e) { out.push("FORM_ERR " + e.message); }
        try {
            var btns = q("button, input[type=button], input[type=submit], input[type=image], [onclick]");
            var bl = [];
            for (var b = 0; b < btns.length && b < 10; b++) {
                bl.push(String(btns[b].outerHTML || "").replace(/\s+/g, " ").slice(0, 150));
            }
            out.push("BTNS " + btns.length + " :: " + bl.join("  ##  "));
        } catch (e) { }
        try {
            var fr = q("iframe, frame");
            var srcs = [];
            for (var k = 0; k < fr.length && k < 5; k++) srcs.push(String(fr[k].src || "").slice(0, 80));
            out.push("FRAMES " + fr.length + " :: " + srcs.join(" | "));
        } catch (e) { }
        try { out.push("OPEN " + JSON.stringify(window.__sgOpenCalls || [])); } catch (e) { }
        try {
            out.push("REPLAY " + (window.__sgReplayUrl || "-") + " len=" + (window.__sgReplayLen || 0) + " err=" + (window.__sgReplayErr || "-"));
        } catch (e) { }
        try {
            var nl = window.__sgNetLog || [];
            var lines = [];
            for (var q2 = nl.length - 1; q2 >= 0 && lines.length < 6; q2--) {
                var e2 = nl[q2];
                lines.push(e2.method + " " + e2.url + " [" + e2.status + " " + e2.len + "] " + e2.head);
            }
            out.push("NET " + nl.length + " (newest first):");
            for (var q3 = 0; q3 < lines.length; q3++) out.push("  " + lines[q3]);
        } catch (e) { }
        try {
            var pb = window.__sgProbe || [];
            out.push("PROBE " + pb.length + " hit=" + (window.__sgProbeHit || "-"));
            for (var q4 = 0; q4 < pb.length && q4 < 12; q4++) out.push("  " + pb[q4]);
        } catch (e) { }
        try {
            var er = window.__sgErrors || [];
            out.push("JSERR " + er.length + " :: " + er.slice(0, 3).join(" | "));
        } catch (e) { }
        out.push("TABLES " + tableDigest());
        return out.join("\n");
    }

    /** 在页面里弹一个可复制的诊断浮层（复制按钮是真点击，剪贴板才允许写入） */
    function showDebugOverlay(txt) {
        try {
            var old = document.getElementById("__sgDebugBox");
            if (old && old.parentNode) old.parentNode.removeChild(old);
            var box = document.createElement("div");
            box.id = "__sgDebugBox";
            box.setAttribute("style", "position:fixed;left:6px;right:6px;top:36px;bottom:36px;z-index:2147483647;background:#fff;border:1px solid #2f6b8f;border-radius:10px;padding:8px;box-shadow:0 8px 30px rgba(0,0,0,.4);font:11px/1.4 monospace;color:#111;display:flex;flex-direction:column;");
            var bar = document.createElement("div");
            bar.setAttribute("style", "display:flex;gap:6px;margin-bottom:6px;flex:0 0 auto;");
            var copyBtn = document.createElement("button");
            copyBtn.textContent = "复制诊断";
            copyBtn.setAttribute("style", "flex:1;padding:9px;font-size:13px;background:#2f6b8f;color:#fff;border:0;border-radius:6px;");
            var closeBtn = document.createElement("button");
            closeBtn.textContent = "关闭";
            closeBtn.setAttribute("style", "flex:1;padding:9px;font-size:13px;background:#eee;color:#333;border:0;border-radius:6px;");
            var ta = document.createElement("textarea");
            ta.value = txt;
            ta.setAttribute("style", "width:100%;flex:1 1 auto;font:11px/1.4 monospace;border:1px solid #ddd;border-radius:6px;padding:4px;");
            copyBtn.onclick = function () {
                try {
                    ta.focus();
                    ta.setSelectionRange(0, ta.value.length);
                    var ok = document.execCommand("copy");
                    copyBtn.textContent = ok ? "已复制，粘贴发给我" : "请长按全选复制";
                } catch (e) { copyBtn.textContent = "请长按全选复制"; }
            };
            closeBtn.onclick = function () { if (box.parentNode) box.parentNode.removeChild(box); };
            bar.appendChild(copyBtn);
            bar.appendChild(closeBtn);
            box.appendChild(bar);
            box.appendChild(ta);
            (document.body || document.documentElement).appendChild(box);
        } catch (e) { }
    }

    /** V54：成绩页「筛选」弹窗带进来的条件（没有就用教务默认：主修 / 全部 / 最大值） */
    /** 教务「课程范围」六个复选项；App 里只提供「主修 / 全部课程」两种口径 */
    var COURSE_ALL = ["主修", "辅修", "二专业", "二学位", "非学位", "二学位转一专"];

    function readFilter() {
        var f = window.__sgRankFilter || {};
        return {
            scope: f.scope || "年级专业",
            startTerm: f.startTerm || "全部",
            endTerm: f.endTerm || "全部",
            statMode: f.statMode || "最大值",
            // App 传过来的「全部课程」不是页面上的复选项，要展开成六个都勾
            courseScopes: (function () {
                var cs = (f.courseScopes && f.courseScopes.length) ? f.courseScopes.slice() : ["主修"];
                if (cs.indexOf("全部课程") >= 0 || cs.length >= COURSE_ALL.length) return COURSE_ALL.slice();
                return cs;
            })(),
            importTerms: (f.importTerms && f.importTerms.length) ? f.importTerms : []
        };
    }

    function norm(x) { return String(x || "").replace(/\s/g, ""); }

    /**
     * 学年学期归一：把各种写法压成「起始年-学期号」这一个 key，
     * 页面上的「2029-2030-1」「2029-2030学年第一学期」「2029-2030 第1学期」
     * 和 App 带进来的写法都会得到同一个 key（2029-1），用于精确比对。
     */
    function termKey(s) {
        var t = norm(s);
        var ym = t.match(/20\d{2}/);
        if (!ym) return "";
        var rest = t.replace(/20\d{2}[-－–—]?20\d{2}/, "");
        var no = "";
        if (/第一学期|第1学期|上学期/.test(t)) no = "1";
        else if (/第二学期|第2学期|下学期/.test(t)) no = "2";
        else if (/第三学期|第3学期|短学期/.test(t)) no = "3";
        else {
            var m = rest.match(/([123])(?!\d)/);
            if (m) no = m[1];
        }
        return ym[0] + "-" + no;
    }

    /** 在 label / 单元格里按文字找勾选框并设成想要的状态 */
    function setCheckByText(word, want) {
        var targets = q("label");
        var hit = false;
        for (var i = 0; i < targets.length; i++) {
            var t = norm(text(targets[i]));
            if (t !== norm(word)) continue;
            var box = targets[i].querySelector("input");
            if (box) {
                if (!!box.checked !== !!want) {
                    try { targets[i].click(); } catch (e) {
                        box.checked = !!want;
                        box.dispatchEvent(new Event("change", { bubbles: true }));
                    }
                }
                hit = true;
            }
        }
        return hit;
    }

    /** 选下拉框：按「起始学年学期 / 终止学年学期」找到 select，再按文字选 option */
    function setSelectByNearLabel(labelWord, optionText, fallbackIndex) {
        var selects = q("select");
        var target = null;
        for (var i = 0; i < selects.length; i++) {
            var box = selects[i].closest("td, th, div, li");
            var ctx = box ? norm(text(box)) : "";
            if (ctx.indexOf(norm(labelWord)) !== -1) { target = selects[i]; break; }
        }
        if (!target && fallbackIndex !== undefined && selects.length > fallbackIndex) {
            target = selects[fallbackIndex];
        }
        if (!target) return false;
        var wantNorm = norm(optionText);
        var wantKey = termKey(optionText);
        var pick = -1;
        // 第一趟：文字完全一致 / 学年学期 key 一致（最稳，不会被别的年份误命中）
        for (var j = 0; j < target.options.length; j++) {
            var o = norm(text(target.options[j]));
            if (!o) continue;
            if (o === wantNorm) { pick = j; break; }
            if (wantNorm === "全部") continue;
            if (wantKey && wantKey.indexOf("-") > 0 && termKey(o) === wantKey) { pick = j; break; }
        }
        // 第二趟：只有前一趟没命中才退回「互相包含」，避免选了 2029-2030-1 却落回 2028
        if (pick < 0 && wantNorm !== "全部") {
            for (var m2 = 0; m2 < target.options.length; m2++) {
                var o2 = norm(text(target.options[m2]));
                if (o2.length >= 4 && wantNorm.length >= 4 && (o2.indexOf(wantNorm) !== -1 || wantNorm.indexOf(o2) !== -1)) {
                    pick = m2;
                }
            }
        }
        if (pick < 0) {
            for (var k = 0; k < target.options.length; k++) {
                if (norm(text(target.options[k])) === "全部") { pick = k; break; }
            }
        }
        if (pick < 0) return false;
        if (target.selectedIndex !== pick) {
            target.selectedIndex = pick;
            target.dispatchEvent(new Event("change", { bubbles: true }));
            // 有些教务页面用 jQuery 绑 change，原生事件不一定能叫醒，补一发
            try { if (window.jQuery) window.jQuery(target).trigger("change"); } catch (e) {}
        }
        return true;
    }

    /** 有的页面学年学期默认停在「请选择」，直接点查询会被前端校验拦住 —— 兜到第一个有效值 */
    function ensureSelectValid() {
        try {
            var selects = q("select");
            for (var i = 0; i < selects.length; i++) {
                var s = selects[i];
                if (!s.options || !s.options.length) continue;
                var cur = s.options[s.selectedIndex];
                var ct = cur ? norm(text(cur)) : "";
                if (ct && !/^请选择$/.test(ct)) continue;
                for (var j = 1; j < s.options.length; j++) {
                    var t = norm(text(s.options[j]));
                    if (t && !/^请选择$/.test(t) && !/^-+$/.test(t)) {
                        s.selectedIndex = j;
                        s.dispatchEvent(new Event("change", { bubbles: true }));
                        try { if (window.jQuery) window.jQuery(s).trigger("change"); } catch (e) { }
                        break;
                    }
                }
            }
        } catch (e) { }
    }

    /** 把教务页调成弹窗里选好的条件 */
    function applyFilter(filterArg) {
        var f = filterArg || readFilter();
        var ok = { scope: false, terms: false, courses: false, mode: false };

        // 统计范围：年级专业 / 班级
        ok.scope = setRadioByValue(f.scope === "班级" ? "bj" : "njzy") ||
            setCheckByText(f.scope, true);

        // 学年学期
        setSelectByNearLabel("起始学年学期", f.startTerm, 0);
        setSelectByNearLabel("终止学年学期", f.endTerm, 1);

        // 课程范围：先全不勾，再勾需要的
        COURSE_ALL.forEach(function (name) {
            setCheckByText(name, f.courseScopes.indexOf(name) !== -1);
        });

        // 成绩统计方式
        var modeValue = { "正考": "zk", "最大值": "zdz", "首次通过": "sctg" }[f.statMode] || "zdz";
        if (!setRadioByValue(modeValue)) setCheckByText(f.statMode, true);
        return ok;
    }

    /** 页面当前真实条件（写进缓存，界面照着显示） */
    function pageConditions() {
        var out = { scope: "班级", statMode: "最大值", courseScope: "主修", termRange: "全部" };
        try {
            var labels = q("label");
            var picked = [];
            for (var i = 0; i < labels.length; i++) {
                var box = labels[i].querySelector("input");
                if (!box) continue;
                var t = norm(text(labels[i]));
                if (box.type === "radio" && box.checked) {
                    if (t === "年级专业" || t === "班级") out.scope = t;
                    if (t === "正考" || t === "最大值" || t === "首次通过") out.statMode = t;
                }
                if (box.type === "checkbox" && box.checked) picked.push(t);
            }
            var scopes = picked.filter(function (x) {
                return COURSE_ALL.indexOf(x) !== -1;
            });
            // 六项全勾 = App 里的「全部课程」这一种口径
            if (scopes.length) {
                out.courseScope = scopes.length >= COURSE_ALL.length ? "全部课程" : scopes.join("、");
            }
        } catch (e) { }
        try {
            var selects = q("select");
            if (selects.length) {
                var a = selects[0].options[selects[0].selectedIndex];
                var b = selects.length > 1 ? selects[1].options[selects[1].selectedIndex] : a;
                var ta = text(a), tb = text(b);
                out.termRange = ta === tb ? ta : (ta + " ~ " + tb);
            }
        } catch (e) { }
        return out;
    }

    /** 按 radio 的 value 精确勾选（年级专业=njzy / 班级=bj，正考=zk / 最大值=zdz / 首次通过=sctg） */
    function setRadioByValue(value) {
        var radios = q("input[type=radio]");
        for (var i = 0; i < radios.length; i++) {
            var r = radios[i];
            if (norm(r.value || "") !== norm(value)) continue;
            if (!r.checked) {
                r.checked = true;
                try { r.dispatchEvent(new Event("change", { bubbles: true })); } catch (e) { }
                try { if (window.jQuery) window.jQuery(r).trigger("change").trigger("click"); } catch (e) { }
            }
            return true;
        }
        return false;
    }

    /** 勾「主修」、选「最大值」：都是教务默认值，这里只是确保没被别人改过 */
    function ensureDefaults() {
        try {
            var labels = q("label");
            for (var i = 0; i < labels.length; i++) {
                var t = text(labels[i]);
                if (t === "主修" || t === "最大值") {
                    var box = labels[i].querySelector("input");
                    if (box) {
                        if (!box.checked) {
                            box.checked = true;
                            box.dispatchEvent(new Event("change", { bubbles: true }));
                            box.dispatchEvent(new Event("click", { bubbles: true }));
                        }
                    } else {
                        labels[i].click();
                    }
                }
            }
        } catch (e) { }
    }

    /** 起始 / 终止学期尽量回到「全部」（教务默认就是全部，能点就点一下） */
    function ensureTermAll() {
        try {
            var selects = q("select");
            for (var i = 0; i < selects.length; i++) {
                var s = selects[i];
                for (var j = 0; j < s.options.length; j++) {
                    if (text(s.options[j]) === "全部") {
                        if (s.selectedIndex !== j) {
                            s.selectedIndex = j;
                            s.dispatchEvent(new Event("change", { bubbles: true }));
                        }
                        break;
                    }
                }
            }
        } catch (e) { }
    }

    /** 当前查询条件（展示用，写进缓存让界面照着渲染） */
    function currentScope() {
        try {
            var labels = q("label");
            for (var i = 0; i < labels.length; i++) {
                var t = text(labels[i]);
                var box = labels[i].querySelector("input");
                if (box && box.type === "radio" && box.checked && (t === "班级" || t === "年级专业")) return t;
            }
        } catch (e) { }
        return "班级";
    }

    function stamp() {
        // 与空教室 / 成绩适配器保持同一时间格式（yyyy/M/d HH:mm:ss），
        // 同步中心的 formatSavedAt 按这个格式解析。
        var d = new Date();
        function p(v) { return (v < 10 ? "0" : "") + v; }
        return d.getFullYear() + "/" + (d.getMonth() + 1) + "/" + d.getDate() +
            " " + p(d.getHours()) + ":" + p(d.getMinutes()) + ":" + p(d.getSeconds());
    }

    /**
     * 抓包：教务的「查询」是 JS 自己拼地址发的 ajax，返回的往往是 JSON（grid 数据），
     * 用「响应里含平均学分绩点」来筛会一条都抓不到。这里改成全量记录：
     * 地址、方法、请求体、状态码、长度、前 120 字，后面按 HTML / JSON 两种方式解析。
     */
    function hookNet() {
        if (window.__sgNetHooked) return;
        window.__sgNetHooked = true;
        window.__sgNetLog = [];
        window.__sgErrors = [];
        try {
            window.addEventListener("error", function (e) {
                try { window.__sgErrors.push(String((e && (e.message || e.type)) || "error")); } catch (x) { }
            }, true);
        } catch (e) { }
        try {
            var rawOpen = XMLHttpRequest.prototype.open;
            var rawSend = XMLHttpRequest.prototype.send;
            XMLHttpRequest.prototype.open = function (m, u) {
                try { this.__sgUrl = String(u || ""); this.__sgMethod = String(m || ""); } catch (e) { }
                return rawOpen.apply(this, arguments);
            };
            XMLHttpRequest.prototype.send = function (body) {
                var xhr = this;
                try {
                    try { xhr.__sgBody = String(body || ""); } catch (e) { }
                    xhr.addEventListener("load", function () {
                        try {
                            var t = "";
                            try { t = xhr.responseText || ""; } catch (e) { }
                            if (!t && xhr.response && typeof xhr.response === "object") {
                                try { t = JSON.stringify(xhr.response); } catch (e) { }
                            }
                            if (!t || t.length > 1500000) return;
                            if ((window.__sgNetLog || []).length >= 24) return;
                            window.__sgNetLog.push({
                                url: String(xhr.__sgUrl || ""),
                                method: String(xhr.__sgMethod || ""),
                                body: String(xhr.__sgBody || "").slice(0, 300),
                                status: xhr.status,
                                len: t.length,
                                head: String(t).replace(/\s+/g, " ").slice(0, 120),
                                text: t
                            });
                        } catch (e) { }
                    });
                } catch (e) { }
                return rawSend.apply(this, arguments);
            };
        } catch (e) { }
        try {
            var rawFetch = window.fetch;
            if (rawFetch) {
                window.fetch = function () {
                    var args = arguments;
                    var pr = rawFetch.apply(window, args);
                    try {
                        pr.then(function (r) {
                            try {
                                var u = (args[0] && args[0].url) ? args[0].url : String(args[0] || "");
                                r.clone().text().then(function (t) {
                                    if (!t || t.length > 1500000) return;
                                    if ((window.__sgNetLog || []).length >= 24) return;
                                    window.__sgNetLog.push({
                                        url: u, method: "FETCH", body: "", status: r.status,
                                        len: t.length,
                                        head: String(t).replace(/\s+/g, " ").slice(0, 120),
                                        text: t
                                    });
                                }, function () { });
                            } catch (e) { }
                        }, function () { });
                    } catch (e) { }
                    return pr;
                };
            }
        } catch (e) { }
    }
    hookNet();

    /** 从一段 HTML 里解析排名行（离屏解析，不插进页面） */
    function rowsFromHtml(html, doc) {
        if (!html || !/平均学分绩点/.test(html)) return [];
        try {
            var d = (doc || document).createElement("div");
            d.innerHTML = html;
            var ts = d.querySelectorAll("table");
            for (var i = 0; i < ts.length; i++) {
                var head = text(ts[i].tHead || ts[i].rows[0] || ts[i]) + " " + text(ts[i]).slice(0, 300);
                if (!/平均学分绩点/.test(head)) continue;
                if (!/学号|姓名/.test(head)) continue;
                var rs = parseRows(ts[i]);
                if (rs.length) return rs;
            }
        } catch (e) { }
        return [];
    }

    /**
     * 从 JSON 响应里猜出排名行。
     * 正方 grid 一般返回 {items:[...]} 或 {rows:[...]}，字段名随版本变，
     * 所以按值猜：8~20 位纯数字=学号，0~5 的小数=绩点，1~4 位整数=名次，
     * 2~5 个汉字=姓名。猜不出来就跳过，不会把脏数据写进缓存。
     */
    /**
     * 从 JSON 响应里解析排名行。
     *
     * 正方 grid 的字段名各版本不一样（xh_id / pjxfjd / pm …），所以两步走：
     *  1) 先认字段名（学号、姓名、平均学分绩点、名次、学院、年级、专业、班级）；
     *  2) 缺的再按值猜，但「20xx」这种四位数一律当年级，绝不当名次
     *     —— 上一版名次显示不出来就是被年级 2024 顶掉了。
     */
    function rowsFromJson(txt) {
        var data;
        try { data = JSON.parse(txt); } catch (e) { return []; }
        var arrays = [];
        (function walk(v, depth) {
            if (!v || depth > 5) return;
            if (Object.prototype.toString.call(v) === "[object Array]") {
                arrays.push(v);
                if (v.length) walk(v[0], depth + 1);
                return;
            }
            if (typeof v === "object") {
                for (var k in v) {
                    if (Object.prototype.hasOwnProperty.call(v, k)) walk(v[k], depth + 1);
                }
            }
        })(data, 0);

        var KEY = {
            studentId: /^(xh_id|xh|xhxh|xh_mc)$/i,
            name: /^(xm|xm_mc|xming)$/i,
            gpa: /^(pjxfjd|pjxfj|xfjd|pjxfjd_mc)$/i,
            rank: /^(pm|pm_mc|mc|paiming)$/i,
            college: /^(yxmc|yx|yx_mc)$/i,
            grade: /^(nj|nj_mc)$/i,
            major: /^(zymc|zy|zy_mc)$/i,
            className: /^(bjmc|bj|bj_mc)$/i
        };

        for (var a = 0; a < arrays.length; a++) {
            var arr = arrays[a];
            if (!arr.length || !arr[0] || typeof arr[0] !== "object") continue;
            var out = [];
            for (var i = 0; i < arr.length; i++) {
                var o = arr[i];
                var rec = { studentId: "", name: "", gpa: "", rank: "", college: "", grade: "", major: "", className: "" };
                var leftovers = [];
                for (var k2 in o) {
                    if (!Object.prototype.hasOwnProperty.call(o, k2)) continue;
                    var val = o[k2];
                    if (val === null || val === undefined) continue;
                    var sv = String(val).trim();
                    if (!sv) continue;
                    var matched = false;
                    for (var f in KEY) {
                        if (KEY[f].test(k2) && !rec[f]) { rec[f] = sv; matched = true; break; }
                    }
                    if (!matched) leftovers.push(sv);
                }
                // 值兜底：只补空的字段
                for (var q = 0; q < leftovers.length; q++) {
                    var v2 = leftovers[q];
                    if (!rec.studentId && /^\d{8,20}$/.test(v2)) { rec.studentId = v2; continue; }
                    if (!rec.gpa && /^\d+\.\d+$/.test(v2) && parseFloat(v2) <= 5) { rec.gpa = v2; continue; }
                    // 20xx 四位数 = 年级，不是名次
                    if (!rec.grade && /^20\d\d$/.test(v2)) { rec.grade = v2; continue; }
                    if (!rec.rank && /^\d{1,4}$/.test(v2)) { rec.rank = v2; continue; }
                    if (!rec.name && /^[\u4e00-\u9fa5·]{2,5}$/.test(v2)) { rec.name = v2; continue; }
                    if (!rec.college && /学院|系|部/.test(v2)) { rec.college = v2; continue; }
                }
                if (!rec.rank || !/^\d{1,5}$/.test(rec.rank)) rec.rank = "";
                if (rec.studentId && rec.gpa) out.push(rec);
            }
            if (out.length) return out;
        }
        return [];
    }

    /** 已抓到的响应里找数据（HTML 优先，其次 JSON） */
    function parseFromCachedNet() {
        var log = window.__sgNetLog || [];
        for (var i = log.length - 1; i >= 0; i--) {
            var t = log[i].text || "";
            if (!t) continue;
            var rs = rowsFromHtml(t, document);
            if (!rs.length) rs = rowsFromJson(t);
            if (rs.length) return rs;
        }
        return [];
    }

    /** 把表单控件拍平成 [name, value]（下拉取选中项，勾选框只取选中的） */
    function formPairs(f) {
        var pairs = [];
        var els = f.querySelectorAll("input, select, textarea");
        for (var i = 0; i < els.length; i++) {
            var e = els[i], nm = e.name;
            if (!nm) continue;
            var tag = (e.tagName || "").toUpperCase();
            var type = (e.type || "").toLowerCase();
            if (type === "submit" || type === "button" || type === "reset" || type === "image" || type === "file") continue;
            if ((type === "checkbox" || type === "radio") && !e.checked) continue;
            if (tag === "SELECT") {
                for (var j = 0; j < e.options.length; j++) {
                    var o = e.options[j];
                    if (o.selected && !o.disabled) pairs.push([nm, o.value == null ? "" : o.value]);
                }
                continue;
            }
            pairs.push([nm, e.value == null ? "" : e.value]);
        }
        return pairs;
    }

    /**
     * 组装查询请求体。
     * 注意：sessionUserKey / gnmkdmKey / hidxxdm 在页面另一个 form 里，
     * 只取查询表单会漏掉，服务端会当成未登录（这就是回放只拿到框架页的原因）。
     */
    function buildQueryBody() {
        var f = queryForm();
        if (!f) return "";
        var pairs = formPairs(f);
        var have = {};
        for (var i = 0; i < pairs.length; i++) have[pairs[i][0]] = 1;
        var forms = q("form");
        for (var k = 0; k < forms.length; k++) {
            if (forms[k] === f) continue;
            var hs = forms[k].querySelectorAll("input[type=hidden]");
            for (var j = 0; j < hs.length; j++) {
                var nm = hs[j].name;
                if (!nm || have[nm]) continue;
                have[nm] = 1;
                pairs.push([nm, hs[j].value == null ? "" : hs[j].value]);
            }
        }
        var parts = [];
        for (var p = 0; p < pairs.length; p++) {
            parts.push(encodeURIComponent(pairs[p][0]) + "=" + encodeURIComponent(pairs[p][1]));
        }
        return parts.join("&");
    }

    /**
     * 直接调用页面自己绑在「查询」按钮上的函数。
     * 有些页面按钮是 <button id="btn_cx">，click 里调 queryData()，
     * 在 App 的 WebView 里点击偶发不触发，直接点到函数本体更稳。
     */
    function callPageQueryHandler() {
        try {
            var scripts = q("script");
            var names = [];
            for (var i = 0; i < scripts.length; i++) {
                var t = scripts[i].textContent || "";
                if (!t || t.length > 400000) continue;
                var re1 = /btn_cx[\s\S]{0,120}?\.(?:click|on|bind)\(\s*([A-Za-z_$][\w$]*)/g;
                var m;
                while ((m = re1.exec(t))) { if (m[1] && names.indexOf(m[1]) < 0) names.push(m[1]); }
                var re2 = /function\s+(query\w*|search\w*|cxData|cxPm\w*)\s*\(/g;
                while ((m = re2.exec(t))) { if (m[1] && names.indexOf(m[1]) < 0) names.push(m[1]); }
            }
            for (var k = 0; k < names.length; k++) {
                var fn = window[names[k]];
                if (typeof fn !== "function") continue;
                try {
                    fn();
                    window.__sgCalledFn = names[k];
                    return true;
                } catch (e) { }
            }
        } catch (e) { }
        return false;
    }

    /** 页面内联脚本里出现过的 cjpmtj 接口地址（最靠谱的来源） */
    function scriptEndpointCandidates() {
        var out = [];
        try {
            var scripts = q("script");
            for (var i = 0; i < scripts.length; i++) {
                var t = scripts[i].textContent || "";
                if (!t || t.length > 400000) continue;
                var re = /["']([^"'\s<>]*cjpmtj[^"'\s<>]*\.html[^"'\s<>]*)["']/g;
                var m;
                while ((m = re.exec(t))) {
                    if (out.indexOf(m[1]) < 0) out.push(m[1]);
                }
            }
        } catch (e) { }
        return out;
    }

    function endpointCandidates() {
        var out = [];
        try {
            var base = location.href.replace(/[?#].*$/, "");
            var dir = base.replace(/[^\/]*$/, "");
            var file = base.replace(/^.*\//, "");
            var stem = file.replace(/Index\.html?$/i, "").replace(/\.html?$/i, "");
            var stems = [];
            if (stem) stems.push(stem);
            var s2 = stem.replace(/_cx/i, "");
            if (s2 && stems.indexOf(s2) < 0) stems.push(s2);
            if (stems.indexOf("cjpmtj_cxPjxfjdpmcx") < 0) stems.push("cjpmtj_cxPjxfjdpmcx");
            var tails = [
                ".html?doType=query&gnmkdm=N309106",
                "Index.html?doType=query&gnmkdm=N309106",
                ".html?gnmkdm=N309106"
            ];
            for (var i = 0; i < stems.length; i++) {
                for (var t = 0; t < tails.length; t++) {
                    var u = dir + stems[i] + tails[t];
                    if (out.indexOf(u) < 0) out.push(u);
                }
            }
            var sc = scriptEndpointCandidates();
            for (var s = 0; s < sc.length; s++) {
                var abs;
                try { abs = new URL(sc[s], location.href).href; } catch (e) { continue; }
                if (out.indexOf(abs) < 0) out.unshift(abs);
            }
        } catch (e) { }
        return out;
    }

    /**
     * 自己发查询请求：参数用页面控件的真实 name（不猜字段），
     * 地址优先用页面脚本里出现过的接口，其次按 Index 页面的命名规律推。
     * 同一个地址先 POST 再 GET，任何一次返回能解析出行就算成功。
     */
    async function replayQuery() {
        var body = buildQueryBody();
        if (!body) return [];
        window.__sgProbe = [];
        var cands = endpointCandidates();
        var maxTry = Math.min(cands.length, 9);
        for (var i = 0; i < maxTry; i++) {
            var url = cands[i];
            for (var pm = 0; pm < 2; pm++) {
                var method = pm === 0 ? "POST" : "GET";
                try {
                    var resp;
                    if (method === "POST") {
                        resp = await fetch(url, {
                            method: "POST",
                            credentials: "include",
                            headers: {
                                "Content-Type": "application/x-www-form-urlencoded; charset=UTF-8",
                                "X-Requested-With": "XMLHttpRequest"
                            },
                            body: body
                        });
                    } else {
                        var joiner = url.indexOf("?") >= 0 ? "&" : "?";
                        resp = await fetch(url + joiner + body, {
                            credentials: "include",
                            headers: { "X-Requested-With": "XMLHttpRequest" }
                        });
                    }
                    var txt = await resp.text();
                    window.__sgProbe.push(method + " " + url + " -> " + resp.status + " len=" + (txt ? txt.length : 0) +
                        " head=" + String(txt || "").replace(/\s+/g, " ").slice(0, 90));
                    if (!txt) continue;
                    var rows = rowsFromHtml(txt, document);
                    if (!rows.length) rows = rowsFromJson(txt);
                    if (rows.length) {
                        window.__sgProbeHit = method + " " + url;
                        return rows;
                    }
                } catch (e) {
                    window.__sgProbe.push(method + " " + url + " ERR " + (e && e.message ? e.message : e));
                }
            }
        }
        return [];
    }

    /**
     * 找出「查询」真正打到的接口地址。
     * 抓包日志里哪一条能解析出排名行，它就是接口；找不到再退回页面脚本推断的候选地址。
     */
    function findQueryEndpoint() {
        // replayQuery 已经试出过能用的地址时优先用它 —— 抓包日志不一定记录得到
        var hit = String(window.__sgProbeHit || window.__sgReplayUrl || "");
        var m = hit.match(/^(POST|GET|FETCH)\s+(.+)$/);
        if (m) return { url: m[2], method: m[1] === "GET" ? "GET" : "POST" };
        var log = window.__sgNetLog || [];
        for (var i = log.length - 1; i >= 0; i--) {
            var e = log[i];
            if (!e || !e.url) continue;
            var t = e.text || "";
            if (!t) continue;
            if (rowsFromHtml(t, document).length || rowsFromJson(t).length) {
                return { url: e.url, method: (e.method || "POST").toUpperCase() };
            }
        }
        var cands = endpointCandidates();
        if (cands.length) return { url: cands[0], method: "POST" };
        return null;
    }

    /**
     * 带超时、可取消、失败重试一次的 fetch。
     *
     * 年级专业要算整个专业，比班级慢很多；上一版固定 5 秒会被直接掐断，
     * 日志里就成了 NO_RESPONSE。这里给 15 秒并重试一次，同时记录
     * 状态码 / 耗时 / 异常，方便判断到底是慢还是真错。
     */
    async function fetchWithTimeout(url, opt, ms) {
        var limit = ms || 15000;
        var started = Date.now();
        var ctrl = null;
        try { ctrl = new AbortController(); } catch (e) { }
        var o = {};
        for (var k in opt) { if (Object.prototype.hasOwnProperty.call(opt, k)) o[k] = opt[k]; }
        if (ctrl) o.signal = ctrl.signal;
        var timer = null;
        try {
            var race = await Promise.race([
                fetch(url, o).then(function (r) { return { ok: true, status: r.status, text: r.text() }; },
                    function (err) { return { ok: false, status: 0, err: String(err && err.message ? err.message : err) }; }),
                new Promise(function (res) {
                    timer = setTimeout(function () {
                        try { if (ctrl) ctrl.abort(); } catch (e) { }
                        res({ ok: false, status: -1, err: "timeout" });
                    }, limit);
                })
            ]);
            if (timer) clearTimeout(timer);
            window.__sgLastFetchMeta = (race.ok ? ("HTTP " + race.status) : (race.err || "fail")) +
                " / " + (Date.now() - started) + "ms";
            if (race.ok) {
                var txt = await race.text;
                return txt;
            }
            return null;
        } catch (e) {
            if (timer) clearTimeout(timer);
            window.__sgLastFetchMeta = "ERR " + (e && e.message ? e.message : e) + " / " + (Date.now() - started) + "ms";
            return null;
        }
    }

    /** 页面表单的原始 name/value 对（不修改 DOM） */
    function basePairs() {
        var f = queryForm();
        if (!f) return [];
        var pairs = formPairs(f);
        var have = {};
        for (var i = 0; i < pairs.length; i++) have[pairs[i][0]] = 1;
        var forms = q("form");
        for (var k = 0; k < forms.length; k++) {
            if (forms[k] === f) continue;
            var hs = forms[k].querySelectorAll("input[type=hidden]");
            for (var j = 0; j < hs.length; j++) {
                var nm = hs[j].name;
                if (!nm || have[nm]) continue;
                have[nm] = 1;
                pairs.push([nm, hs[j].value == null ? "" : hs[j].value]);
            }
        }
        return pairs;
    }

    /** 文字 → 真实 value 的映射（单选 / 复选 / 下拉），只读不改 DOM */
    function optionValueMap() {
        var map = {};
        try {
            var labels = q("label");
            for (var i = 0; i < labels.length; i++) {
                var box = labels[i].querySelector("input");
                if (!box) continue;
                var t = norm(text(labels[i]));
                if (!t) continue;
                if (map[t] === undefined) map[t] = box.value;
            }
            var selects = q("select");
            for (var k = 0; k < selects.length; k++) {
                for (var j = 0; j < selects[k].options.length; j++) {
                    var o = selects[k].options[j];
                    var txt = norm(text(o));
                    if (txt && map[txt] === undefined) map[txt] = o.value;
                }
            }
        } catch (e) { }
        return map;
    }

    function putPair(pairs, name, value) {
        var out = [];
        for (var i = 0; i < pairs.length; i++) {
            if (pairs[i][0] !== name) out.push(pairs[i]);
        }
        out.push([name, value == null ? "" : String(value)]);
        return out;
    }

    function putMulti(pairs, name, values) {
        var out = [];
        for (var i = 0; i < pairs.length; i++) {
            if (pairs[i][0] !== name) out.push(pairs[i]);
        }
        for (var k = 0; k < values.length; k++) out.push([name, values[k]]);
        return out;
    }

    function encodePairs(pairs) {
        var parts = [];
        for (var i = 0; i < pairs.length; i++) {
            parts.push(encodeURIComponent(pairs[i][0]) + "=" + encodeURIComponent(pairs[i][1]));
        }
        return parts.join("&");
    }

    /**
     * 按组合直接拼出查询请求体（完全不触碰页面控件）。
     * 旧写法每换一组都要点一遍单选/复选，页面会跟着发请求刷新表格，
     * 单组要 ~3 秒；改成拼参数后单组只要一两百毫秒，
     * 才可能把「任意起止学期」的所有组合一次性抓完。
     */
    function rawBody(opt) {
        var pairs = basePairs();
        pairs = putPair(pairs, "tjfw", opt.scopeVal);
        pairs = putPair(pairs, "cjxzm", opt.modeVal);
        pairs = putPair(pairs, "qsXnxq", opt.startVal);
        pairs = putPair(pairs, "zzXnxq", opt.endVal);
        pairs = putMulti(pairs, "cjbjArr", opt.courseVals);
        return encodePairs(pairs);
    }

    /**
     * 直接发一次原始请求并解析，返回 { rows, info, len }。
     * info 带着这一组的请求体 / 状态 / 长度，并发抓取时不能再用全局的
     * __sgLastFetch（会被别的请求覆盖，日志里就对不上号了）。
     */
    async function fetchBoardRaw(opt, ep, bodyOverride) {
        if (!ep || !ep.url) return { rows: [], info: "NO_EP", len: 0 };
        var body = bodyOverride || rawBody(opt);
        var txt = await fetchWithTimeout(ep.url, {
            method: "POST",
            credentials: "include",
            headers: {
                "Content-Type": "application/x-www-form-urlencoded; charset=UTF-8",
                "X-Requested-With": "XMLHttpRequest"
            },
            body: body
        }, 12000);
        var meta = window.__sgLastFetchMeta || "";
        var info = "body=" + body.slice(0, 190) + " | " + meta + " | len=" + (txt ? txt.length : 0);
        if (!txt) return { rows: [], info: info, len: 0 };
        var rs = rowsFromHtml(txt, document);
        if (!rs.length) rs = rowsFromJson(txt);
        return { rows: rs, info: info, len: txt.length };
    }

    /**
     * 按一组条件取一份排名行：
     * 先把页面控件调成这组条件（复用 applyFilter），再按表单当前值自己发一次请求。
     * 这样不依赖「查询」按钮，也不用重复点页面。
     */
    async function fetchBoardBy(f, ep) {
        if (!ep || !ep.url) return [];
        try { applyFilter(f); } catch (e) { }
        await sleep(80);
        var body = buildQueryBody();
        function doFetch() {
            if (ep.method === "GET") {
                var j = ep.url.indexOf("?") >= 0 ? "&" : "?";
                return fetchWithTimeout(ep.url + j + body, {
                    credentials: "include",
                    headers: { "X-Requested-With": "XMLHttpRequest" }
                }, 15000);
            }
            return fetchWithTimeout(ep.url, {
                method: "POST",
                credentials: "include",
                headers: {
                    "Content-Type": "application/x-www-form-urlencoded; charset=UTF-8",
                    "X-Requested-With": "XMLHttpRequest"
                },
                body: body
            }, 15000);
        }
        var txt = await doFetch();
        var retried = false;
        // 预算快用完时不再重试，避免一轮导入被单个组合拖死
        var budgetLeft = (window.__sgImportDeadline || 0) - Date.now();
        if (!txt && budgetLeft > 16000) {
            retried = true;
            await sleep(400);
            txt = await doFetch();
        }
        var meta = window.__sgLastFetchMeta || "";
        if (!txt) {
            window.__sgLastFetch = "无响应(" + meta + (retried ? "，已重试" : "") + ") body=" + body.slice(0, 200);
            return [];
        }
        var rs0 = rowsFromHtml(txt, document);
        if (!rs0.length) rs0 = rowsFromJson(txt);
        window.__sgLastFetch = "body=" + body.slice(0, 200) + " | " + meta +
            " | len=" + txt.length +
            (rs0.length ? (" | 行=" + rs0.length) : (" | head=" + String(txt).replace(/\s+/g, " ").slice(0, 160)));
        var rs = rowsFromHtml(txt, document);
        if (!rs.length) rs = rowsFromJson(txt);
        return rs;
    }

    /** 课程范围原文（多选时用「、」连接，保持与教务页面一致） */
    function courseScopeText(list) {
        return (list && list.length) ? list.join("、") : "主修";
    }

    var SCRIPT_VER = "rank-20261213-62c";

    /** 页面上所有 select 的 name + 选中值 + 前几个选项，排查学期格式用 */
    function selectDigest() {
        var out = [];
        try {
            var selects = q("select");
            for (var i = 0; i < selects.length && i < 6; i++) {
                var sel = selects[i];
                var cur = sel.options[sel.selectedIndex];
                var opts = [];
                for (var j = 0; j < sel.options.length && j < 6; j++) opts.push(text(sel.options[j]));
                out.push((sel.name || sel.id || ("#" + i)) + "=" + (cur ? text(cur) : "") +
                    " [" + sel.options.length + "] " + opts.join(","));
            }
        } catch (e) { }
        return out.join(" || ");
    }

    /** 教务页「起始 / 终止学年学期」下拉当前选中的值（默认就是 2024-2025-1 / 2024-2025-2） */
    function selectedTermTexts() {
        var out = [];
        try {
            var selects = q("select");
            for (var i = 0; i < selects.length; i++) {
                var nm = selects[i].name || "";
                if (!/qsXnxq|zzXnxq/i.test(nm)) continue;
                var o = selects[i].options[selects[i].selectedIndex];
                var t = o ? text(o) : "";
                if (t && out.indexOf(t) < 0) out.push(t);
            }
        } catch (e) { }
        return out;
    }

    /** 教务页面上「起始/终止学年学期」下拉里的全部有效学期（去掉「全部」「请选择」），新 → 旧 */
    function termOptionList(limit) {
        var out = [];
        try {
            var selects = q("select");
            var termSel = null;
            for (var i = 0; i < selects.length; i++) {
                var nm = selects[i].name || "";
                if (/qsXnxq|zzXnxq/i.test(nm)) { termSel = selects[i]; break; }
            }
            if (!termSel) {
                // 没有 name 线索就选「选项里大量 2024-2025-1 这种格式」的那个
                for (var k = 0; k < selects.length; k++) {
                    var hits = 0;
                    for (var j = 0; j < selects[k].options.length; j++) {
                        if (/\d{4}\s*[-—~至]\s*\d{4}/.test(text(selects[k].options[j]))) hits++;
                    }
                    if (hits >= 3) { termSel = selects[k]; break; }
                }
            }
            if (termSel) {
                for (var m = 0; m < termSel.options.length; m++) {
                    var t = text(termSel.options[m]);
                    // 教务写法可能是 2024-2025-1，也可能是 2024-2025学年第一学期
                    if (!/\d{4}\s*[-—~至]\s*\d{4}/.test(t)) continue;
                    if (out.indexOf(t) < 0) out.push(t);
                }
            }
        } catch (e) { }
        out.sort(function (a, b) { return a < b ? 1 : (a > b ? -1 : 0); });
        return out.slice(0, limit || 6);
    }

    /**
     * 学期维度改成「学年区间」。
     *
     * 教务页默认就是「起始 2024-2025-1 ~ 终止 2024-2025-2」这种一个学年的区间，
     * 只抓「全部 / 单个学期」的话，用户选默认区间时永远没有缓存。
     * 这里按起始年分组，每组取「第一学期 ~ 最后学期」作为一个区间。
     */
    /** 中文数字 → 阿拉伯数字（第一学期 / 第二学期 这种写法） */
    function cnNum(ch) {
        var m = { "一": 1, "二": 2, "三": 3, "1": 1, "2": 2, "3": 3 };
        return m[ch] || 0;
    }

    /**
     * 学期文本归一成「2024-2025-1」。
     * 教务可能给「2024-2025-1」「2024-2025学年第一学期」「2024-2025 第2学期」，
     * App 里统一用第一种，缓存 key 才不会对不上。
     */
    function normTermText(t) {
        var raw = String(t || "");
        var ym = raw.match(/20\d{2}/);
        if (!ym) return "";
        var y = ym[0];
        var rest = raw.replace(/20\d{2}\s*[-—~至]\s*20\d{2}/, " ");
        var no = 0;
        var m1 = rest.match(/第\s*([123一二三])\s*学期/);
        if (m1) no = cnNum(m1[1]);
        if (!no) {
            var m2 = rest.match(/([123])(?!\d)/);
            if (m2) no = parseInt(m2[1], 10);
        }
        if (!no) {
            if (/下|二/.test(rest)) no = 2;
            else no = 1;
        }
        return y + "-" + (parseInt(y, 10) + 1) + "-" + no;
    }

    /**
     * 学期维度改成「学年区间」。
     *
     * 教务默认是「起始 2024-2025-1 ~ 终止 2024-2025-2」这种一个学年的区间。
     * 学期来源：App 传来的真实学期（成绩里出现过的）优先，教务下拉只做补充，
     * 这样不会再出现「一个学期都没有、只剩全部」的情况。
     */
    function termSelections(appTerms, enrollYear) {
        var out = [{ s: "全部", e: "全部", key: "全部" }];
        var pool = [];
        var from = enrollYear || 0;
        var to = from ? from + 3 : 0;
        function add(t) {
            var n = normTermText(t);
            if (!n) return;
            var y = parseInt(n.slice(0, 4), 10);
            // 只保留「入学年 ~ 入学年+3」这四届，入学前 / 毕业后的学年一律不抓
            if (from && (y < from || y > to)) return;
            if (pool.indexOf(n) < 0) pool.push(n);
        }
        (appTerms || []).forEach(add);
        var nowY = new Date().getFullYear();
        var opts = termOptionList(41);
        for (var i = 0; i < opts.length; i++) {
            var y = parseInt(String(opts[i]).slice(0, 4), 10);
            if (y > 2000 && y <= nowY) add(opts[i]);
        }

        var byYear = {}, years = [];
        for (var p = 0; p < pool.length; p++) {
            var y2 = String(pool[p]).slice(0, 4);
            if (!byYear[y2]) { byYear[y2] = []; years.push(y2); }
            if (byYear[y2].indexOf(pool[p]) < 0) byYear[y2].push(pool[p]);
        }
        years.sort().reverse();
        for (var k = 0; k < years.length; k++) {
            var list = byYear[years[k]].slice().sort();
            var a = list[0], b = list[list.length - 1];
            out.push({ s: a, e: b, key: (a === b ? a : (a + " ~ " + b)) });
        }
        // 每个单学期也单独抓一份（起止都选同一学期 = 只看这半年，教务允许且真有数据）
        var sortedPool = pool.slice().sort();
        for (var m = 0; m < sortedPool.length; m++) {
            var dup = false;
            for (var n = 0; n < out.length; n++) {
                if (out[n].s === sortedPool[m] && out[n].e === sortedPool[m]) dup = true;
            }
            if (!dup) out.push({ s: sortedPool[m], e: sortedPool[m], key: sortedPool[m], single: true });
        }
        return out;
    }

    /**
     * 导入时把条件矩阵一次性抓完。
     *
     * 维度：统计范围（年级专业 / 班级）× 统计方式（正考 / 最大值 / 首次通过）
     *      × 课程范围（主修 / 全部课程）× 学年学期（全部 + 最近若干个单学期）。
     *
     * 每个组合都是「按表单当前值自己发一次请求」，不点按钮、不刷新页面；
     * 有总时间预算，超时就不再往下抓（已抓到的照样保存），避免把同步卡死。
     */
    async function importAllBoards(firstRows, firstCond) {
        window.__sgImportLog = [];
        window.__sgImportLog.push("VER " + SCRIPT_VER);
        function ilog(line) {
            try { window.__sgImportLog.push(String(line)); } catch (e) { }
        }
        var tStart = Date.now();
        var boards = [];
        var base = readFilter();
        var ep = null;
        try { ep = findQueryEndpoint(); } catch (e) { }

        ilog("EP " + (ep ? ep.method + " " + ep.url : "NONE"));
        ilog("PROBE " + JSON.stringify((window.__sgProbe || []).slice(0, 8)));
        ilog("APPTERMS " + JSON.stringify(base.importTerms || []));
        ilog("SELTERMS " + JSON.stringify(selectedTermTexts()));
        ilog("SELECTS " + selectDigest());

        // 同一口径只存一份（后面「主修结果复制成全部课程」会再来一次，靠这里去重）
        var boardMap = {};
        function push(scope, mode, courseText, rows, termText) {
            if (!rows || !rows.length) return;
            var k = [scope, mode, courseText, termText].join("|");
            if (boardMap[k]) return;
            var b = {
                savedAt: stamp(),
                scope: scope,
                termRange: termText,
                courseScope: courseText,
                statMode: mode,
                rows: rows
            };
            boardMap[k] = b;
            boards.push(b);
        }

        // 先把「刚才真正查出来」的那份放进去，保证至少有一条可用
        push(firstCond.scope, firstCond.statMode, firstCond.courseScope, firstRows, firstCond.termRange);

        if (!ep || !ep.url) {
            ilog("STOP 没有可用的查询接口");
            return boards;
        }

        // 入学年：优先结果行的年级，其次学号前 4 位
        var enrollYear = 0;
        try {
            for (var er = 0; er < firstRows.length && !enrollYear; er++) {
                var g2 = String(firstRows[er].grade || "").replace(/[^0-9]/g, "");
                if (/^20\d{2}$/.test(g2)) enrollYear = parseInt(g2, 10);
                var sid2 = String(firstRows[er].studentId || "");
                if (/^20\d{2}/.test(sid2)) enrollYear = parseInt(sid2.slice(0, 4), 10);
            }
        } catch (e) { }
        window.__sgEnrollYear = enrollYear || 0;
        ilog("ENROLL " + (enrollYear || "?"));

        // 窗口内的单学期清单（归一写法，升序）
        var sems = [];
        try {
            var singles = termSelections(base.importTerms, enrollYear);
            for (var i0 = 0; i0 < singles.length; i0++) {
                if (singles[i0].single) sems.push(singles[i0].s);
            }
        } catch (e) { }
        sems.sort();
        if (!sems.length) sems = ["2024-2025-1", "2024-2025-2"];
        ilog("SEMS " + sems.join(" | "));

        // 任意起止组合（含起止相同）
        var selections = [{ s: "全部", e: "全部", key: "全部" }];
        for (var a = 0; a < sems.length; a++) {
            for (var b = a; b < sems.length; b++) {
                selections.push({
                    s: sems[a],
                    e: sems[b],
                    key: (a === b ? sems[a] : (sems[a] + " ~ " + sems[b]))
                });
            }
        }

        // 文字 → value；学期要按 option 的实际 value 取
        var vm = optionValueMap();
        function termVal(t) {
            if (t === "全部") return vm["全部"] === undefined ? "" : vm["全部"];
            var v = vm[norm(t)];
            if (v !== undefined && v !== "") return v;
            var k = termKey(t);
            var selects = q("select");
            for (var i = 0; i < selects.length; i++) {
                for (var j = 0; j < selects[i].options.length; j++) {
                    if (termKey(text(selects[i].options[j])) === k) return selects[i].options[j].value;
                }
            }
            return "";
        }

        // 教务这个排名页只统计主修（不含第二专业成绩），只抓这一套口径
        var courseSets = [{ text: "主修", list: ["主修"] }];
        var MODE_VAL = { "正考": "zk", "最大值": "zdz", "首次通过": "sctg" };
        // 每份结果的内容签名：用来判断「主修」和「全部课程」这两套口径是不是同一份数据
        // （只有辅修/二专业的学生才会不同），相同就不必再发一遍慢查询
        var sigMap = {};
        function sigRows(rows) {
            return rows.map(function (r) {
                return [r.studentId || "", r.gpa || "", r.rank || ""].join(":");
            }).sort().join("|");
        }

        var deadline = Date.now() + 175000;
        window.__sgImportDeadline = deadline;
        window.__sgImportAbort = false;
        try {
            setTimeout(function () { window.__sgImportAbort = true; }, 195000);
        } catch (e) { }

        var failDetailLeft = 8;
        var total = 0;
        var doneCount = 0;
        var okCount = 0;

        function yieldPhaseHint(txt) {
            try { ilog("PHASE " + txt); } catch (e) { }
        }

        /** 从实际发出的请求体反推这份缓存的口径，避免标签和内容不一致 */
        function boardMeta(body, selKey) {
            var qs = {};
            var parts = body.split("&");
            for (var i = 0; i < parts.length; i++) {
                var kv = parts[i].split("=");
                var k = decodeURIComponent(kv[0] || "");
                var v = decodeURIComponent(kv[1] || "");
                if (qs[k] === undefined) qs[k] = v;
            }
            var scopeTxt = qs.tjfw === "bj" ? "班级" : "年级专业";
            var modeTxt = qs.cjxzm === "zk" ? "正考" : (qs.cjxzm === "sctg" ? "首次通过" : "最大值");
            return { scope: scopeTxt, statMode: modeTxt, termRange: selKey };
        }

        // 每个「起止区间」在班级阶段的成败：全空的区间（未来学期）年级专业不再重复抓
        var selStat = {};
        function bump(selKey, ok) {
            if (!selStat[selKey]) selStat[selKey] = { n: 0, ok: 0 };
            selStat[selKey].n++;
            if (ok) selStat[selKey].ok++;
        }

        /**
         * 并发抓一批组合。
         *
         * 单个请求 0.17 秒（班级）到 4 秒（年级专业），串行抓 100 多组要两三分钟，
         * 用户看到的就是「一直加载」。改成小并发后总时长压进一分钟量级。
         * 某个区间在班级阶段全军覆没（未来学期本来没成绩）→ 年级专业直接跳过。
         *
         * @param courseIdx 要抓的课程口径在 courseSets 里的下标，如 [0] 只抓主修、[0,1] 两套都抓
         */
        async function runPhase(scopeName, selList, courseIdx, modeLimit, conc, skip) {
            var tasks = [];
            var MODE_NAMES = ["正考", "最大值", "首次通过"];
            for (var t = 0; t < selList.length; t++) {
                var sel = selList[t];
                if (skip && skip[sel.key]) continue;
                for (var cx = 0; cx < courseIdx.length; cx++) {
                    var c = courseIdx[cx];
                    if (c >= courseSets.length) continue;
                    var cv = [];
                    for (var ci = 0; ci < courseSets[c].list.length; ci++) {
                        var vv = vm[courseSets[c].list[ci]];
                        if (vv !== undefined) cv.push(vv);
                    }
                    if (!cv.length) cv = ["0"];
                    for (var mi = 0; mi < (modeLimit || 3); mi++) {
                        var opt = {
                            scopeVal: scopeName === "班级" ? "bj" : "njzy",
                            modeVal: MODE_VAL[MODE_NAMES[mi]],
                            startVal: termVal(sel.s),
                            endVal: termVal(sel.e),
                            courseVals: cv
                        };
                        tasks.push({
                            sel: sel,
                            courseText: courseSets[c].text,
                            modeName: MODE_NAMES[mi],
                            opt: opt,
                            body: rawBody(opt)
                        });
                    }
                }
            }

            var cursor = 0;
            async function worker() {
                while (true) {
                    if (window.__sgImportAbort || Date.now() > deadline) return;
                    var idx = cursor++;
                    if (idx >= tasks.length) return;
                    var task = tasks[idx];
                    var r = await fetchBoardRaw(task.opt, ep, task.body);
                    // 空结果先重试：教务偶尔会返回空 items（约 180 字节的壳），
                    // 那不是「这半年没成绩」，隔一会儿重发通常就有了。
                    // 年级专业重查询更慢、更容易被抖动影响，多给一次机会。
                    var maxTries = scopeName === "年级专业" ? 3 : 2;
                    var tries = 1;
                    while (!r.rows.length && r.len < 600 && tries < maxTries &&
                        window.__sgImportDeadline - Date.now() > 25000) {
                        tries++;
                        await sleep(300 * tries);
                        r = await fetchBoardRaw(task.opt, ep, task.body);
                    }
                    total++;
                    doneCount++;
                    if (r.rows.length) okCount++;
                    bump(task.sel.key, r.rows.length > 0);
                    var meta = boardMeta(task.body, task.sel.key);
                    var key = [meta.scope, meta.statMode, task.courseText, task.sel.key].join("|");
                    sigMap[key] = sigRows(r.rows);
                    ilog((r.rows.length ? "OK   " : "FAIL ") + key + " -> " + r.rows.length + " 行" +
                        (r.rows.length || failDetailLeft <= 0 ? "" : " | " + r.info));
                    if (!r.rows.length && failDetailLeft > 0) failDetailLeft--;
                    if (r.rows.length) {
                        push(meta.scope, meta.statMode, task.courseText, r.rows, task.sel.key);
                    }
                    if (doneCount % 10 === 0) {
                        try { toast("正在抓取排名缓存 " + doneCount + " 组…"); } catch (e) { }
                    }
                }
            }
            var ws = [];
            for (var w = 0; w < conc; w++) ws.push(worker());
            await Promise.all(ws);
        }

        /** 班级层面两套课程口径的结果是否完全一致（一致就不用再发一遍慢查询） */
        function courseSameAsMain(scopeName, termKey2, modeName) {
            var a1 = sigMap[[scopeName, termKey2, modeName, "主修"].join("|")];
            var a2 = sigMap[[scopeName, termKey2, modeName, "全部课程"].join("|")];
            return a1 !== undefined && a2 !== undefined && a1 === a2;
        }

        var hasFullCourse = courseSets.length > 1;

        // 阶段 1：班级，两套课程口径 × 全部起止组合（班级单次 ~0.17 秒，多抓一套很便宜）
        yieldPhaseHint("正在抓班级的各起止组合…");
        await runPhase("班级", selections, hasFullCourse ? [0, 1] : [0], 3, 3);

        // 阶段 2：年级专业（单次 4 秒级，最贵）。先只抓「主修」，
        // 两套口径在班级层面逐组比对完全一致时，直接按主修结果复制一份「全部课程」；
        // 只有真的不一致（有辅修/二专业课程的同学）才补发慢查询。
        if (!window.__sgImportAbort && Date.now() < deadline - 20000) {
            var skipSels = {};
            for (var sk in selStat) {
                if (selStat[sk].ok === 0) skipSels[sk] = true;
            }
            yieldPhaseHint("正在补年级专业的各起止组合…");
            await runPhase("年级专业", selections, [0], 3, 3, skipSels);

            if (hasFullCourse && !window.__sgImportAbort && Date.now() < deadline - 20000) {
                var fullSels = [];
                for (var s2 = 0; s2 < selections.length; s2++) {
                    var sel2 = selections[s2];
                    if (skipSels[sel2.key]) continue;
                    var need = false;
                    for (var mi2 = 0; mi2 < 3; mi2++) {
                        var mn2 = ["正考", "最大值", "首次通过"][mi2];
                        var njSig = sigMap[["年级专业", sel2.key, mn2, "主修"].join("|")];
                        if (njSig === undefined || !njSig) continue; // 这组本来没数据，不用补
                        if (!courseSameAsMain("班级", sel2.key, mn2)) need = true;
                    }
                    if (need) fullSels.push(sel2);
                }
                if (fullSels.length) {
                    yieldPhaseHint("正在补全部课程口径（" + fullSels.length + " 组区间）…");
                    await runPhase("年级专业", fullSels, [1], 3, 3, null);
                }
                // 两套口径一致的组合，直接按主修结果复制成「全部课程」，省下发慢请求
                var baseList = boards.slice();
                var cloned = 0;
                for (var bi = 0; bi < baseList.length; bi++) {
                    var b2 = baseList[bi];
                    if (b2.scope.indexOf("年级专业") < 0 || b2.courseScope !== "主修") continue;
                    if (!courseSameAsMain("班级", b2.termRange, b2.statMode)) continue;
                    var before = boards.length;
                    push("年级专业", b2.statMode, "全部课程", b2.rows, b2.termRange);
                    if (boards.length > before) cloned++;
                }
                if (cloned) ilog("NOTE 主修 / 全部课程口径一致，" + cloned + " 组按主修结果复制");
            }
        }

        ilog("DONE 组合 " + boards.length + " 组（成功 " + okCount + "/" + total + " 次请求），用时 " + (Date.now() - tStart) + "ms");
        return boards;
    }

    async function run() {
        // ---- 第 1 趟：不在排名页就跳过去 ----
        if (!isRankPage()) {
            toast("正在打开「平均学分绩点排名查询」…");
            // 跳转次数护栏：找不到页面时最多跳两次，避免门户 ↔ 排名页来回刷新
            var hops = parseInt(sessionStorage.getItem("__sgRankHops") || "0", 10) || 0;
            if (hops >= 2) {
                window.__sgLastTaskOk = false;
                window.__sgRankRunning = false;
                toast("未能自动定位排名页，请在内置教务系统里手动打开一次");
                return;
            }
            var url = await locateRankUrl();
            if (!url) {
                window.__sgLastTaskOk = false;
                window.__sgRankRunning = false;
                toast("未找到排名查询页：请在内置教务系统里打开一次该页面后重试");
                return;
            }
            if (url.replace(/#.*$/, "") === location.href.replace(/#.*$/, "")) {
                window.__sgLastTaskOk = false;
                window.__sgRankRunning = false;
                toast("未能自动定位排名页，请在内置教务系统里手动打开一次");
                return;
            }
            sessionStorage.setItem("__sgRankHops", String(hops + 1));
            location.href = url;
            return;
        }
        sessionStorage.removeItem("__sgRankHops");

        // ---- 第 2 趟：在排名页，填条件 → 查询 → 解析 → 保存 ----
        toast("正在查询平均学分绩点排名…");
        // V54：优先用 App 里选好的条件；没有就用教务默认值兜底。
        // 注意：这里不能再调 ensureDefaults / ensureTermAll，否则会把用户选的
        // 「辅修 / 正考 / 指定学期」又改回「主修 / 最大值 / 全部」。
        applyFilter();
        ensureSelectValid();
        await sleep(500);

        // 有可能表格里已经有数据（上一轮点了表单提交、整页刷新回来），先看一眼
        var rows = [];
        var t0 = findRankTable();
        if (t0) rows = parseRows(t0);

        var how = "";
        if (!rows.length) {
            how = clickQuery();
            var replayed = false;
            var calledFn = false;
            var resubmitted = false;
            var termReset = false;
            for (var i = 0; i < 20; i++) {
                await sleep(1000);
                var table = findRankTable();
                if (table) rows = parseRows(table);
                if (!rows.length) rows = parseFromCachedNet();
                if (rows.length) break;
                // 2 秒：先试直接调用页面绑在「查询」上的函数
                if (i === 1 && !calledFn) {
                    calledFn = true;
                    if (callPageQueryHandler()) how += "+fn:" + (window.__sgCalledFn || "?");
                }
                // 4 秒还没动静：页面自己的 ajax 多半没跑起来，自己按表单参数发一次
                if (i === 3 && !replayed) {
                    replayed = true;
                    rows = await replayQuery();
                    how += "+replay";
                    if (rows.length) break;
                }
                // 7 秒还没结果：有些页面「查询」只认表单提交
                if (i === 6 && !resubmitted) {
                    resubmitted = true;
                    var sj = parseInt(sessionStorage.getItem("__sgSubmitOnce") || "0", 10) || 0;
                    if (sj < 1) {
                        sessionStorage.setItem("__sgSubmitOnce", String(sj + 1));
                        if (submitQueryForm()) how += "+form";
                    }
                }
                // 12 秒仍空：条件可能过窄（指定学期没有数据），学年学期退回「全部」再查
                if (i === 11 && !termReset) {
                    termReset = true;
                    setSelectByNearLabel("起始学年学期", "全部", 0);
                    setSelectByNearLabel("终止学年学期", "全部", 1);
                    clickQuery();
                }
            }
        }

        if (!rows.length) {
            window.__sgLastTaskOk = false;
            window.__sgRankRunning = false;
            var dbg = collectDebug() + "\nHOW " + (how || "none") + "\n" +
                ((window.__sgImportLog || []).join("\n"));
            window.__sgRankDebug = dbg;
            toast("排名查询没有返回数据（" + tableDigest() + "）：诊断信息已存到成绩页排名卡，点「诊断」可复制");
            showDebugOverlay(dbg);
            // 同步等待页会盖住网页，所以同时把诊断写进学业缓存，回成绩页也能复制
            try {
                if (bridgeP && typeof bridgeP.saveAcademicReport === "function") {
                    await bridgeP.saveAcademicReport(JSON.stringify({ rankDebugText: dbg }));
                }
            } catch (e) { }
            return;
        }
        try { sessionStorage.removeItem("__sgSubmitOnce"); } catch (e) { }

        var cond = pageConditions();

        // 先落一条心跳：即使后面卡住，回成绩页也能看到「到哪一步了」
        try {
            if (bridgeP && typeof bridgeP.saveAcademicReport === "function") {
                await bridgeP.saveAcademicReport(JSON.stringify({
                    rankDebugText: "VER " + SCRIPT_VER + " 开始导入排名（条件 " +
                        [cond.scope, cond.termRange, cond.courseScope, cond.statMode].join(" · ") +
                        "）" + new Date().toLocaleString()
                }));
            }
        } catch (e) { }

        // 导入时把「年级专业 / 班级」×「正考 / 最大值 / 首次通过」都抓一遍，
        // 成绩页的筛选就只读本地缓存（秒切、不跳教务）
        var boards = [];
        try {
            boards = await importAllBoards(rows, cond);
        } catch (e) { }
        if (!boards.length) {
            boards = [{
                savedAt: stamp(),
                scope: cond.scope,
                termRange: cond.termRange,
                courseScope: cond.courseScope,
                statMode: cond.statMode,
                rows: rows
            }];
        }
        var primary = boards[0];
        var payload = {
            rankBoards: boards,
            rankBoard: primary,
            // 教务页「起始/终止学年学期」下拉里的选项（去掉尚未到来的未来学期）
            // 下拉只需要「单个学期」（2024-2025-1 这种），区间由用户自己选起止拼出来
            rankTermChoices: (function () {
                var nowY = new Date().getFullYear();
                var out = [];
                function push(t) {
                    var n = normTermText(t);
                    if (n && out.indexOf(n) < 0) out.push(n);
                }
                var appT = (window.__sgRankFilter && window.__sgRankFilter.importTerms) || [];
                for (var ai = 0; ai < appT.length; ai++) push(appT[ai]);
                var all = termOptionList(41);
                for (var i = 0; i < all.length; i++) {
                    var y = parseInt(String(all[i]).slice(0, 4), 10);
                    if (y > 2000 && y <= nowY) push(all[i]);
                }
                var enroll2 = window.__sgEnrollYear || 0;
                if (enroll2) {
                    out = out.filter(function (t) {
                        var y = parseInt(String(t).slice(0, 4), 10);
                        return y >= enroll2 && y <= enroll2 + 3;
                    });
                }
                out.sort(function (a, b) { return a < b ? 1 : (a > b ? -1 : 0); });
                return out;
            })()
        };
        try {
            payload.rankDebugText = (window.__sgImportLog || []).join("\n") +
                "\nJSERR " + JSON.stringify((window.__sgErrors || []).slice(0, 5));
        } catch (e) { }

        try {
            if (bridgeP && typeof bridgeP.saveAcademicReport === "function") {
                await bridgeP.saveAcademicReport(JSON.stringify(payload));
            }
            window.__sgRankDone = true;
            window.__sgLastTaskOk = true;
            var me = rows[0];
            toast("排名已同步（" + boards.length + " 组条件）：平均学分绩点 " + (me.gpa || "—") + "，名次 " + (me.rank || "—"));
        } catch (e) {
            window.__sgLastTaskOk = false;
            toast("排名数据保存失败：" + (e && e.message ? e.message : e));
        } finally {
            window.__sgRankRunning = false;
        }
    }

    run().catch(function (e) {
        window.__sgLastTaskOk = false;
        window.__sgRankRunning = false;
        var msg = "VER " + SCRIPT_VER + " 排名同步异常：" + (e && e.stack ? e.stack : (e && e.message ? e.message : e));
        try { toast("排名同步异常：" + (e && e.message ? e.message : e)); } catch (x) { }
        try {
            if (bridgeP && typeof bridgeP.saveAcademicReport === "function") {
                bridgeP.saveAcademicReport(JSON.stringify({ rankDebugText: msg }));
            }
        } catch (x) { }
    });
})();
