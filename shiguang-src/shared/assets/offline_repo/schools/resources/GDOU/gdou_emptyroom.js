/**
 * 广东海洋大学 · 空教室查询适配器（V30）
 * @date 2026-12-08
 * @version 3.0
 *
 * 目标页面：信息查询 → 查询空闲教室（gnmkdm=N2155）
 *   https://wfw.gdou.edu.cn/https://jw.gdou.edu.cn/cdjy/cdjy_cxKxcdlb.html?gnmkdm=N2155
 *
 * 数据来源（来自 PC 端 kxcdlb.js / ym1.txt，接口已确认）：
 *   1) POST /cdjy/cdjy_cxQtlb.html           → dqzcxq.DQZC / DQXQ / ZXRQ（当前周次 / 星期 / 起始日）
 *   2) GET  /cdjy/cdjy_cxXqjc.html           → jcList[]（真实节次，不再写死 1-10 节）
 *   3) POST /cdjy/cdjy_cxDateInforma.html    → 反查 zcd/xqj 对应的日期，校验换算是否准确
 *   4) POST /cdjy/cdjy_cxKxcdlb.html?doType=query
 *      参数 xnm / xqm / xqh_id / lh / jyfs=0 / zcd=2^(周次-1) / xqj=星期 / jcd=节次位掩码
 *      返回 jqGrid JSON：rows[]，字段 cdbh / cdmc / jxlmc / cdlbmc / zws
 *
 * V30 修复：
 *   - 一次登录批量导入所选日期前后 7 天（共 15 天），按日期缓存；
 *     UI 切换日期直接读缓存，不再反复登录。
 *   - 本地最多保留两个时间段，今天所在段优先；超限由 App 弹窗选择删除或新增。
 *   - 不再写死五个时间段；动态读取教务节次，按真实节次分组生成 jcd。
 *   - 用 cxDateInforma 反查日期，发现换算偏差时自动纠正周次/星期。
 *   - 登录页只注入不查询；页面真正就绪后才自动导入，无需点「执行导入」。
 *   - 星期兜底修正：周日=7，不再误当成周一=1。
 *
 * 探测面板保留：hook XMLHttpRequest / fetch，点「保存到 App」可回传原始请求日志。
 */
(function () {
    // ==================== 常量 ====================

    var GW = "/https://jw.gdou.edu.cn";               // 企业微信网关内的教务根路径
    var PAGE_URL = GW + "/cdjy/cdjy_cxKxcdlb.html?gnmkdm=N2155";
    var QUERY_URL = GW + "/cdjy/cdjy_cxKxcdlb.html?doType=query&gnmkdm=N2155";
    var WEEK_URL = GW + "/cdjy/cdjy_cxQtlb.html";

    // 三栋楼（lh 来自 PC 页「楼号」下拉框），阳江校区不在此范围
    var BUILDINGS = [
        { key: "guangxue", name: "广学楼", lh: "18" },
        { key: "mingde", name: "明德楼", lh: "1" },
        { key: "zhonghai", name: "钟海楼", lh: "17" }
    ];

    // 接口不可用时的兜底时间段（jcd = Σ 2^(节次-1)）；正常情况由 buildSlots() 按真实节次生成
    var FALLBACK_SLOTS = [
        { key: "s1", name: "早八", timeRange: "08:00 — 10:00", jcd: 3 },      // 1-2 节
        { key: "s2", name: "上午第二节", timeRange: "10:00 — 12:00", jcd: 12 }, // 3-4 节
        { key: "s3", name: "下午第一节", timeRange: "14:00 — 16:00", jcd: 48 }, // 5-6 节
        { key: "s4", name: "下午第二节", timeRange: "16:00 — 18:00", jcd: 192 },// 7-8 节
        { key: "s5", name: "晚上", timeRange: "19:00 — 21:00", jcd: 768 }      // 9-10 节
    ];

    var MAX_LOG = 9000;
    var BATCH_RADIUS = 7;         // 一次登录导入所选日期前后 7 天（共 15 天）
    var QUERY_CONCURRENCY = 3;    // 每页最多 3 个并发，兼顾速度与网关压力
    var captured = [];        // 探测面板捕获的请求
    var probeLogLines = [];   // 汇总写入报告的日志
    var lastRealReport = null;

    // ==================== 工具 ====================

    function nowText() {
        var d = new Date();
        function p(v) { return (v < 10 ? "0" : "") + v; }
        return d.getFullYear() + "/" + (d.getMonth() + 1) + "/" + d.getDate() +
            " " + p(d.getHours()) + ":" + p(d.getMinutes()) + ":" + p(d.getSeconds());
    }

    function log(line) {
        probeLogLines.push(line);
        var s = probeLogLines.join("\n");
        if (s.length > MAX_LOG) {
            s = s.slice(-MAX_LOG);
            probeLogLines = [s];
        }
    }

    function toast(msg) {
        try { if (window.shiguangBridge) window.shiguangBridge.showToast(msg); } catch (e) {}
    }

    function jqVal(sel, fallback) {
        try {
            if (window.jQuery) {
                var v = window.jQuery(sel).val();
                if (v !== undefined && v !== null && v !== "") return String(v);
            }
        } catch (e) {}
        try {
            var el = document.querySelector(sel);
            if (el && el.value) return String(el.value);
        } catch (e) {}
        return fallback || "";
    }

    function formEncode(map) {
        var out = [];
        for (var k in map) {
            if (!Object.prototype.hasOwnProperty.call(map, k)) continue;
            out.push(encodeURIComponent(k) + "=" + encodeURIComponent(map[k] == null ? "" : map[k]));
        }
        return out.join("&");
    }

    function withTimeout(promise, ms) {
        return new Promise(function (resolve, reject) {
            var done = false;
            var t = setTimeout(function () {
                if (!done) { done = true; reject(new Error("请求超时 " + ms + "ms")); }
            }, ms);
            promise.then(function (v) {
                if (!done) { done = true; clearTimeout(t); resolve(v); }
            }, function (e) {
                if (!done) { done = true; clearTimeout(t); reject(e); }
            });
        });
    }

    /** 网关 POST（urlencoded），返回 {status, text, json} */
    function gwPost(url, map) {
        var body = formEncode(map);
        return withTimeout(fetch(url, {
            method: "POST",
            credentials: "include",
            headers: {
                "Content-Type": "application/x-www-form-urlencoded;charset=UTF-8",
                "Accept": "application/json, text/javascript, */*; q=0.01",
                "X-Requested-With": "XMLHttpRequest"
            },
            body: body
        }).then(function (resp) {
            return resp.text().then(function (text) {
                var json = null;
                try { json = JSON.parse(text); } catch (e) {}
                return { status: resp.status, text: text, json: json };
            });
        }), 15000);
    }

    /** GET 兜底：jqGrid 默认 mtype 可能是 GET，参数需拼在 URL 上 */
    function gwGet(url, map) {
        var qs = formEncode(map);
        var full = url + (url.indexOf("?") >= 0 ? "&" : "?") + qs;
        return withTimeout(fetch(full, {
            method: "GET",
            credentials: "include",
            headers: {
                "Accept": "application/json, text/javascript, */*; q=0.01",
                "X-Requested-With": "XMLHttpRequest"
            }
        }).then(function (resp) {
            return resp.text().then(function (text) {
                var json = null;
                try { json = JSON.parse(text); } catch (e) {}
                return { status: resp.status, text: text, json: json };
            });
        }), 15000);
    }

    /** 从各种可能的 jqGrid/JSON 结构里抽出教室行数组 */
    function extractRows(json, text) {
        if (json) {
            var candidates = [json.rows, json.items, json.list, json.data, json.result,
                json.data && json.data.rows, json.items && json.items.rows,
                json.gridModel, json.root];
            for (var i = 0; i < candidates.length; i++) {
                if (Object.prototype.toString.call(candidates[i]) === "[object Array]") {
                    return candidates[i];
                }
            }
            if (Object.prototype.toString.call(json) === "[object Array]") return json;
            // 某些版本包一层 { "rows": {...} }，递归找一层数组
            for (var k in json) {
                if (Object.prototype.toString.call(json[k]) === "[object Array]" && json[k].length) {
                    return json[k];
                }
            }
        }
        // HTML 表格兜底（服务端直接返回片段）
        if (text && text.indexOf("<tr") >= 0) {
            try {
                var doc = new DOMParser().parseFromString(text, "text/html");
                var trs = doc.querySelectorAll("tr");
                var rows = [];
                for (var r = 0; r < trs.length; r++) {
                    var tds = trs[r].querySelectorAll("td");
                    if (!tds.length) continue;
                    var obj = { _cells: [] };
                    for (var c = 0; c < tds.length; c++) {
                        obj._cells.push((tds[c].textContent || "").trim());
                    }
                    rows.push(obj);
                }
                return rows;
            } catch (e) {}
        }
        return null;
    }

    function pickRoomName(row) {
        if (!row) return "";
        if (row._cells && row._cells.length) {
            // 场地名称通常是含「楼/室/教室」的第 2~3 列
            for (var i = 0; i < row._cells.length; i++) {
                var c = row._cells[i];
                if (c && /(楼|室|教室|机房)/.test(c) && c.length < 30) return c;
            }
            return row._cells[1] || row._cells[0] || "";
        }
        var v = row.cdmc || row.CDMC || row.cdbh || row.CDBH ||
            row.jxlmc || row.cd_id || row.CD_ID || "";
        if (v && row.jxlmc && String(v).indexOf(String(row.jxlmc)) < 0) {
            v = row.jxlmc + " " + v;
        }
        return String(v || "").trim();
    }

    // ==================== A. 主动查询 ====================

    function currentTerm() {
        // 一体化导入时由 gdou_wecom.js 传入学期参数（网关页没有空教室表单）
        var o = window.__sgTermOverride;
        if (o && o.xnm) {
            return {
                xnm: String(o.xnm),
                xqm: String(o.xqm || "3"),
                xqh_id: String(o.xqh_id || "1"),
                // 显式传空字符串表示“全部场地类别”，不要误收窄成多媒体教室
                cdlb_id: (o.cdlb_id === undefined || o.cdlb_id === null) ? "" : String(o.cdlb_id)
            };
        }
        // 优先读页面表单；页面未加载完成时用源码里的默认值兜底
        return {
            xnm: jqVal("#xnm", "2026"),
            xqm: jqVal("#xqm", "3"),
            xqh_id: jqVal("#xqh_id", "1"),
            cdlb_id: jqVal("#cdlb_id", "")
        };
    }

    /**
     * 把 yyyy-MM-dd 日期按学期起始日 ZXRQ 换算成 {zc, xq}。
     * ZXRQ 是学期第 1 周周一的日期（PC 条件页内联变量已确认 2026-08-31 = 周一），
     * 因此：相差天数 days → 周次 = floor(days/7)+1，星期 = days%7+1（周一=1，与教务 xqj 一致）。
     * 用 UTC 构造日期，避免本地时区把"相差天数"算偏一天。
     */
    function weekFromDate(dateStr, zxrqStr, maxZc) {
        var m = /^(\d{4})-(\d{1,2})-(\d{1,2})$/.exec(String(dateStr || ""));
        var s = /^(\d{4})-(\d{1,2})-(\d{1,2})$/.exec(String(zxrqStr || ""));
        if (!m || !s) return null;
        var target = Date.UTC(+m[1], +m[2] - 1, +m[3]);
        var start = Date.UTC(+s[1], +s[2] - 1, +s[3]);
        var days = Math.round((target - start) / 86400000);
        if (days < 0) return null;                       // 早于学期起始日
        var zc = Math.floor(days / 7) + 1;
        // 不再用 maxZc(19) 硬拦：那是条件页的可选周默认值，考试周/延后周仍可能有效。
        // 只有明显离谱（>60 周）才拒绝。
        if (zc > 60) return null;
        return { zc: zc, xq: (days % 7) + 1, days: days, capped: maxZc > 0 && zc > maxZc };
    }

    /**
     * 读取选定日期（yyyy-MM-dd），三路兜底，任一命中即可：
     *   1) App 注入的全局变量 window.__sgQueryDate
     *   2) URL 查询参数 ?sgdate= / &sgdate=（导航时拼入，防全局变量注入未生效）
     *   3) 教务页面隐藏域（若页面本身带日期）
     */
    function queryDateFromApp() {
        var v = "";
        try { v = String(window.__sgQueryDate || "").trim(); } catch (e) {}
        if (/^\d{4}-\d{1,2}-\d{1,2}$/.test(v)) return v;
        try {
            var u = String(window.location && window.location.href || "");
            var mm = /[?&]sgdate=(\d{4}-\d{1,2}-\d{1,2})/.exec(u);
            if (mm) return mm[1];
        } catch (e) {}
        try {
            var el = document.querySelector('input[name="sgdate"],#sgdate');
            if (el && /^\d{4}-\d{1,2}-\d{1,2}$/.test(String(el.value || "").trim())) {
                return String(el.value).trim();
            }
        } catch (e) {}
        return "";
    }

    /** 自动执行只应在教务空教室页运行，避免登录页/网关中间页误报空数据 */
    function isTargetPage() {
        var href = "";
        try { href = String(window.location && window.location.href || ""); } catch (e) {}
        return /cdjy_cxKxcdlb/.test(href) || /gnmkdm=N2155/.test(href) ||
            /jw\.gdou\.edu\.cn\/cdjy\//.test(href);
    }

    /** yyyy-MM-dd 加/减天数（UTC，避免本地时区跨日） */
    function formatUtcDate(ymd, deltaDays) {
        var m = /^(\d{4})-(\d{1,2})-(\d{1,2})$/.exec(String(ymd || ""));
        if (!m) return "";
        var d = new Date(Date.UTC(+m[1], +m[2] - 1, +m[3]) + (deltaDays || 0) * 86400000);
        function p(v) { return (v < 10 ? "0" : "") + v; }
        return d.getUTCFullYear() + "-" + p(d.getUTCMonth() + 1) + "-" + p(d.getUTCDate());
    }

    /**
     * 读取教务真实节次：GET /cdjy/cdjy_cxXqjc.html → jcList[]。
     * 失败时返回 FALLBACK_SLOTS，保证旧环境仍可用。
     */
    function fetchJcList(term) {
        var url = GW + "/cdjy/cdjy_cxXqjc.html";
        var qs = formEncode({ xqh_id: term.xqh_id, xnm: term.xnm, xqm: term.xqm });
        return withTimeout(fetch(url + "?" + qs, {
            credentials: "include",
            headers: { "Accept": "application/json, text/javascript, */*; q=0.01", "X-Requested-With": "XMLHttpRequest" }
        }).then(function (r) {
            return r.text().then(function (text) {
                var json = null;
                try { json = JSON.parse(text); } catch (e) {}
                var list = json && (json.jcList || json.rows || json.list || json.data) || null;
                if (list && Object.prototype.toString.call(list) !== "[object Array]") {
                    list = list.jcList || list.rows || list.list || null;
                }
                if (Object.prototype.toString.call(list) !== "[object Array]" || !list.length) {
                    log("[节次接口] 未拿到 jcList，沿用兜底 1-10 节 · " + text.slice(0, 160).replace(/\s+/g, " "));
                    return FALLBACK_SLOTS;
                }
                var periods = [];
                for (var i = 0; i < list.length; i++) {
                    var num = parseInt(list[i].JCMC || list[i].jcmc || list[i].JCM || list[i].value, 10);
                    if (!num || num < 1) continue;
                    periods.push({
                        num: num,
                        label: String(list[i].RSDJCMC || list[i].JCMC || list[i].jcmc || num),
                        group: String(list[i].RSDMC || "")
                    });
                }
                periods.sort(function (a, b) { return a.num - b.num; });
                if (!periods.length) return FALLBACK_SLOTS;
                var slots = buildSlots(periods);
                log("[节次接口] 真实节次 " + periods.map(function (p) { return p.num; }).join(",") +
                    " → " + slots.map(function (s) { return s.key + ":jcd=" + s.jcd; }).join(" "));
                return slots;
            });
        }), 15000).catch(function (e) {
            log("[节次接口] 失败：" + e.message + "，沿用兜底 1-10 节");
            return FALLBACK_SLOTS;
        });
    }

    /** 把真实节次按两组一段生成 jcd；超过 10 节时自动追加 s6/s7… */
    function buildSlots(periods) {
        if (!periods || !periods.length) return FALLBACK_SLOTS;
        var names = ["早八", "上午第二节", "下午第一节", "下午第二节", "晚上"];
        var ranges = ["08:00 — 10:00", "10:00 — 12:00", "14:00 — 16:00", "16:00 — 18:00", "19:00 — 21:00"];
        var slots = [];
        for (var i = 0; i < periods.length; i += 2) {
            var group = periods.slice(i, i + 2);
            var jcd = 0;
            var nums = [];
            for (var j = 0; j < group.length; j++) {
                jcd += Math.pow(2, group[j].num - 1);
                nums.push(group[j].num);
            }
            var idx = slots.length;
            var last = group[group.length - 1];
            slots.push({
                key: "s" + (idx + 1),
                name: idx < names.length ? names[idx] : ("第" + nums.join("/") + "节"),
                timeRange: idx < ranges.length ? ranges[idx] : (group[0].label + " — " + last.label),
                jcd: Math.round(jcd),
                periods: nums
            });
        }
        return slots;
    }

    /** 用 cxDateInforma 反查 zcd/xqj 对应的日期，纠正日期换算偏差 */
    function verifyDateRange(term, week, queryDate) {
        var url = GW + "/cdjy/cdjy_cxDateInforma.html";
        function ask(w) {
            return gwPost(url, {
                zcd: Math.round(Math.pow(2, w.zc - 1)),
                xqj: String(w.xq),
                xnm: term.xnm,
                xqm: term.xqm
            }).then(function (r) {
                var dates = [];
                var collect = function (v) {
                    if (typeof v === "string") {
                        var mm = v.match(/\d{4}-\d{1,2}-\d{1,2}/g);
                        if (mm) dates = dates.concat(mm);
                    } else if (v && typeof v === "object") {
                        for (var k in v) {
                            if (Object.prototype.hasOwnProperty.call(v, k)) collect(v[k]);
                        }
                    }
                };
                collect(r.json);
                if (!dates.length) collect(r.text);
                return Array.prototype.filter.call(dates, function (d, i, arr) { return arr.indexOf(d) === i; });
            }).catch(function () { return []; });
        }
        return ask(week).then(function (dates) {
            log("[日期反查] zcd周" + week.zc + "/星期" + week.xq + " → " +
                (dates.join(",") || "无返回") + "；目标 " + queryDate);
            if (dates.indexOf(queryDate) >= 0) {
                return Object.assign({}, week, { dateVerified: true, dateInfo: dates.join(",") });
            }
            // 容忍 ZXRQ 相差 1-2 天：逐个偏移重算并反查，命中目标日期即采用
            var offsets = [1, -1, 2, -2];
            var chain = Promise.resolve(null);
            for (var i = 0; i < offsets.length; i++) {
                (function (off) {
                    chain = chain.then(function (found) {
                        if (found) return found;
                        var altYmd = formatUtcDate(queryDate, off);
                        var conv = weekFromDate(altYmd, week.zxrq, week.maxZc);
                        if (!conv) return null;
                        var altWeek = Object.assign({}, week, { zc: conv.zc, xq: conv.xq });
                        return ask(altWeek).then(function (ds) {
                            if (ds.indexOf(queryDate) >= 0) {
                                log("[日期反查] 偏移 " + off + " 天后命中目标，改用 周" + conv.zc + "/星期" + conv.xq);
                                return Object.assign({}, altWeek, { dateVerified: true, dateInfo: ds.join(",") });
                            }
                            return null;
                        });
                    });
                })(offsets[i]);
            }
            return chain.then(function (found) {
                if (found) return found;
                log("[日期反查] 未命中目标日期，保留周" + week.zc + "/星期" + week.xq + "（请检查学期参数）");
                return Object.assign({}, week, { dateVerified: false, dateInfo: dates.join(",") });
            });
        });
    }

    /**
     * 缓存策略："auto"（默认，最多保留两个时间段，今天所在段优先）、
     * "keepAll"（保留并新增）、"drop:yyyy-MM-dd"（删除指定中心日期的时间段）。
     */
    function cachePolicyFromApp() {
        var v = "";
        try { v = String(window.__sgCachePolicy || "").trim(); } catch (e) {}
        if (v) return v;
        try {
            var u = String(window.location && window.location.href || "");
            var m = /[?&]sgpolicy=([^&]+)/.exec(u);
            if (m) return decodeURIComponent(m[1]);
        } catch (e2) {}
        return "auto";
    }

    function readWeekInfo(term) {
        // 接口返回 { dqzcxq: { DQZC, DQXQ, ZXRQ, ZDKXZC, ... }, nxqzcList: [...] }
        return gwPost(WEEK_URL, {
            xnm: term.xnm, xqm: term.xqm, xqh_id: term.xqh_id, flag: "0"
        }).then(function (r) {
            log("[周次接口] " + WEEK_URL + " → HTTP " + r.status +
                " · " + (r.text || "").slice(0, 260).replace(/\s+/g, " "));
            var d = r.json && (r.json.dqzcxq || r.json) || null;
            if (d && (d.DQZC || d.DQXQ)) {
                return {
                    zc: parseInt(d.DQZC, 10) || 1,
                    xq: parseInt(d.DQXQ, 10) || (function () { var x = new Date().getDay(); return x === 0 ? 7 : x; })(),
                    zxrq: String(d.ZXRQ || ""),
                    maxZc: parseInt(d.ZDKXZC, 10) || 0,
                    from: "接口"
                };
            }
            // 兜底：页面内联变量
            var zc = 0, xq = 0, zxrq = "";
            try { zc = parseInt(window.dqzc, 10); } catch (e) {}
            try { xq = parseInt(window.dqxq, 10); } catch (e) {}
            try { zxrq = String(window.zxrq || ""); } catch (e) {}
            return {
                zc: zc > 0 ? zc : 1,
                xq: xq > 0 ? xq : (function () { var x = new Date().getDay(); return x === 0 ? 7 : x; })(),
                zxrq: zxrq,
                maxZc: 0,
                from: "页面内联变量（可能不准）"
            };
        }).catch(function (e) {
            log("[周次接口] 失败：" + e.message);
            var day = new Date().getDay();
            var zxrq = "";
            try { zxrq = String(window.zxrq || ""); } catch (e2) {}
            return { zc: 1, xq: day === 0 ? 7 : day, zxrq: zxrq, maxZc: 0, from: "本地兜底" };
        });
    }

    function queryOne(term, week, building, slot) {
        var zcd = Math.pow(2, week.zc - 1);
        var map = {
            xqh_id: term.xqh_id,
            xnm: term.xnm,
            xqm: term.xqm,
            cdlb_id: term.cdlb_id,
            cdejlb_id: "",
            qszws: "",
            jszws: "",
            cdmc: "",
            cd_id: "",
            lh: building.lh,
            jyfs: "0",
            cdjylx: "",
            zcd: zcd,
            xqj: String(week.xq),
            jcd: slot.jcd,
            gnmkdm: "N2155",
            // jqGrid 分页参数（正方通用）
            "queryModel.showCount": "500",
            "queryModel.currentPage": "1",
            "queryModel.sortName": "",
            "queryModel.sortOrder": "asc",
            "time": "0"
        };

        function parse(r, tag) {
            var rows = extractRows(r.json, r.text);
            var rooms = [];
            if (rows) {
                for (var i = 0; i < rows.length; i++) {
                    var n = pickRoomName(rows[i]);
                    if (n && rooms.indexOf(n) < 0) rooms.push(n);
                }
            }
            var snippet = (r.text || "").slice(0, 180).replace(/\s+/g, " ");
            log("[查询" + tag + "] " + building.name + " / " + slot.name +
                " lh=" + building.lh + " jcd=" + slot.jcd + " zcd=" + zcd + " xqj=" + week.xq +
                " → HTTP " + r.status + " · rows=" + (rows ? rows.length : "未解析") +
                " · 空闲=" + rooms.length + " · " + snippet);
            return {
                key: slot.key,
                name: slot.name,
                timeRange: slot.timeRange,
                freeCount: rooms.length,
                totalCount: 0,
                rooms: rooms,
                ok: !!rows
            };
        }

        // 先 POST；若响应不是可解析的 JSON（jqGrid 有些配置走 GET / 返回登录页），再试 GET
        return gwPost(QUERY_URL, map).then(function (r) {
            var result = parse(r, " POST");
            if (result.ok) return result;
            return gwGet(QUERY_URL, map).then(function (r2) {
                var g = parse(r2, " GET");
                return g.ok ? g : result;
            }).catch(function (e) {
                log("[查询 GET] " + building.name + " / " + slot.name + " 失败：" + e.message);
                return result;
            });
        }).catch(function (e) {
            log("[查询 POST] " + building.name + " / " + slot.name + " 失败：" + e.message);
            return gwGet(QUERY_URL, map).then(function (r2) {
                return parse(r2, " GET");
            }).catch(function (e2) {
                log("[查询 GET] 同样失败：" + e2.message);
                return {
                    key: slot.key, name: slot.name, timeRange: slot.timeRange,
                    freeCount: 0, totalCount: 0, rooms: [], ok: false
                };
            });
        });
    }

    /** 生成单日结果（date / weekInfo / buildings / batchCenter） */
    function buildDayReport(date, week, results, slots, dayOk, batchCenter) {
        slots = slots || FALLBACK_SLOTS;
        var buildings = [];
        for (var b = 0; b < BUILDINGS.length; b++) {
            var bld = BUILDINGS[b];
            var buildingSlots = [];
            var union = {};
            for (var s = 0; s < slots.length; s++) {
                var r = results[bld.key + "_" + slots[s].key];
                if (!r) continue;
                for (var i = 0; i < r.rooms.length; i++) union[r.rooms[i]] = 1;
                buildingSlots.push({
                    key: r.key, name: r.name, timeRange: r.timeRange,
                    freeCount: r.freeCount, totalCount: 0, rooms: r.rooms
                });
            }
            var total = Object.keys(union).length;
            if (total === 0) {
                for (var s2 = 0; s2 < buildingSlots.length; s2++) {
                    total = Math.max(total, buildingSlots[s2].freeCount);
                }
            }
            for (var s3 = 0; s3 < buildingSlots.length; s3++) {
                buildingSlots[s3].totalCount = total;
            }
            buildings.push({ key: bld.key, name: bld.name, lh: bld.lh, slots: buildingSlots });
        }
        var verifyText = week.dateVerified === true ? " · 日期已反查" :
            (week.dateVerified === false ? " · 日期未反查" : "");
        var weekInfo = "查询 " + date + " · 第 " + week.zc + " 周 星期 " + week.xq +
            "（" + week.from + "）" + verifyText;
        return {
            date: date,
            weekInfo: weekInfo,
            buildings: buildings,
            batchCenter: batchCenter || date,
            isReal: !!dayOk
        };
    }

    /** 汇总多日报告；顶层 date/buildings 指向用户所选日期，兼容旧 UI */
    function buildReport(selectedDate, orderedDates, dayReports, anyOk) {
        var days = [];
        var selected = null;
        for (var i = 0; i < orderedDates.length; i++) {
            var d = dayReports[orderedDates[i]];
            if (!d) continue;
            days.push({
                date: d.date,
                weekInfo: d.weekInfo,
                buildings: d.buildings,
                batchCenter: d.batchCenter || selectedDate
            });
            if (d.date === selectedDate) selected = d;
        }
        if (!selected && days.length) selected = days[0];
        if (!selected) selected = { date: selectedDate, weekInfo: "", buildings: [] };
        return {
            date: selected.date,
            weekInfo: selected.weekInfo,
            savedAt: nowText(),
            isReal: !!anyOk,
            buildings: selected.buildings,
            days: days,
            cachePolicy: cachePolicyFromApp(),
            probeLog: probeLogLines.join("\n")
        };
    }

    /** 以 center 为中心生成前后 BATCH_RADIUS 天（含首尾） */
    function batchDates(center) {
        var out = [];
        for (var i = -BATCH_RADIUS; i <= BATCH_RADIUS; i++) {
            var d = formatUtcDate(center, i);
            if (d) out.push(d);
        }
        return out;
    }

    /** 有限并发执行，避免 15 天 × 3 楼 × 多节次全部串行过慢 */
    function runWithConcurrency(items, limit, worker) {
        return new Promise(function (resolve) {
            var index = 0, active = 0;
            function next() {
                if (index >= items.length && active === 0) return resolve();
                while (active < limit && index < items.length) {
                    (function (item) {
                        active++;
                        worker(item).then(function () {
                            active--; next();
                        }, function () {
                            active--; next();
                        });
                    })(items[index++]);
                }
            }
            next();
        });
    }

    function runAutoQuery() {
        var term = currentTerm();
        log("=== 空教室查询 V30（批量 15 天）" + nowText() + " ===");
        log("[参数] xnm=" + term.xnm + " xqm=" + term.xqm +
            " xqh_id=" + term.xqh_id + " cdlb_id=" + (term.cdlb_id || "(全部)"));
        log("[页面] " + (window.location ? window.location.href : ""));

        // 先 GET 一次入口页，确保 gnmkdm 会话已激活（V14 成绩抓取踩过未激活的坑）
        return fetch(PAGE_URL, { credentials: "include" })
            .then(function (r) { log("[激活] 入口页 HTTP " + r.status); return r.text(); })
            .catch(function (e) { log("[激活] 失败：" + e.message); })
            .then(function () {
                return Promise.all([readWeekInfo(term), fetchJcList(term)]);
            })
            .then(function (pair) {
                var week = pair[0];
                var slots = pair[1];
                log("[周次] 第 " + week.zc + " 周 / 星期 " + week.xq + "（" + week.from +
                    "） · ZXRQ=" + (week.zxrq || "无") + " maxZc=" + (week.maxZc || 0));
                log("[时间段] 共 " + slots.length + " 组：" + slots.map(function (s) {
                    return s.key + "(" + s.name + ",jcd=" + s.jcd + ")";
                }).join(" "));

                var d = new Date();
                function p(v) { return (v < 10 ? "0" : "") + v; }
                var todayStr = d.getFullYear() + "-" + p(d.getMonth() + 1) + "-" + p(d.getDate());
                var queryDate = queryDateFromApp() || todayStr;
                var afterDate = Promise.resolve(week);
                var conv = weekFromDate(queryDate, week.zxrq, week.maxZc);
                if (conv) {
                    log("[日期换算] " + queryDate + "（距 " + week.zxrq + " " + conv.days +
                        " 天）→ 第 " + conv.zc + " 周 星期 " + conv.xq);
                    afterDate = Promise.resolve(Object.assign({}, week, {
                        zc: conv.zc, xq: conv.xq,
                        zxrq: week.zxrq, maxZc: week.maxZc,
                        from: "选定日期 " + queryDate
                    }));
                } else {
                    log("[日期换算] " + queryDate + " 超出学期范围或缺少 ZXRQ，沿用当前周次星期");
                }

                return afterDate.then(function (w) {
                    return verifyDateRange(term, w, queryDate).then(function (verified) {
                        week = verified;
                        var dates = batchDates(queryDate);
                        var dayReports = {};
                        var ordered = [];
                        var anyOk = false;
                        var chain = Promise.resolve();

                        dates.forEach(function (date) {
                            chain = chain.then(function () {
                                var c = weekFromDate(date, week.zxrq, week.maxZc);
                                if (!c) {
                                    log("[批量日期] " + date + " 超出学期范围，跳过");
                                    return null;
                                }
                                var dayWeek = (date === queryDate) ? week : Object.assign({}, week, {
                                    zc: c.zc, xq: c.xq,
                                    zxrq: week.zxrq, maxZc: week.maxZc,
                                    from: "批量导入",
                                    dateVerified: undefined
                                });
                                var jobs = [];
                                for (var b = 0; b < BUILDINGS.length; b++) {
                                    for (var s = 0; s < slots.length; s++) {
                                        jobs.push({ b: BUILDINGS[b], s: slots[s] });
                                    }
                                }
                                var results = {};
                                var dayOk = false;
                                return runWithConcurrency(jobs, QUERY_CONCURRENCY, function (job) {
                                    return queryOne(term, dayWeek, job.b, job.s).then(function (r) {
                                        results[job.b.key + "_" + job.s.key] = r;
                                        if (r.ok) dayOk = true;
                                    });
                                }).then(function () {
                                    var day = buildDayReport(date, dayWeek, results, slots, dayOk, queryDate);
                                    dayReports[date] = day;
                                    ordered.push(date);
                                    if (dayOk) anyOk = true;
                                    log("[批量汇总] " + date + " · 第" + dayWeek.zc + "周 星期" +
                                        dayWeek.xq + " · isReal=" + day.isReal);
                                });
                            });
                        });

                        return chain.then(function () {
                            ordered.sort();
                            var report = buildReport(queryDate, ordered, dayReports, anyOk);
                            lastRealReport = report;
                            log("[汇总] isReal=" + report.isReal + " · 缓存 " + report.days.length +
                                " 天 · 三楼各 " + (report.buildings[0] ? report.buildings[0].slots.length : 0) + " 个时段");
                            return report;
                        });
                    });
                });
            });
    }

    // ==================== B. 探测面板 ====================

    function isNoise(url) {
        return /\.(js|css|png|jpg|jpeg|gif|svg|ico|woff2?|ttf)(\?|$)/i.test(url || "");
    }

    function addCapture(method, url, body, respText) {
        var item = {
            t: nowText(),
            method: method || "GET",
            url: String(url || ""),
            body: String(body || "").slice(0, 500),
            resp: String(respText || "").slice(0, 600)
        };
        captured.push(item);
        if (captured.length > 60) captured.shift();
        log("[捕获] " + item.method + " " + item.url +
            (item.body ? " · 参数 " + item.body.slice(0, 220) : "") +
            "\n       响应 " + item.resp.slice(0, 220).replace(/\s+/g, " "));
        renderPanel();
    }

    function hookNetwork() {
        // XMLHttpRequest
        try {
            var X = window.XMLHttpRequest;
            if (X && !X.prototype.__sgHooked) {
                var origOpen = X.prototype.open;
                var origSend = X.prototype.send;
                X.prototype.open = function (m, u) {
                    this.__sgMethod = m; this.__sgUrl = u;
                    return origOpen.apply(this, arguments);
                };
                X.prototype.send = function (body) {
                    var self = this;
                    try {
                        this.addEventListener("loadend", function () {
                            if (isNoise(self.__sgUrl)) return;
                            var txt = "";
                            try { txt = self.responseText || ""; } catch (e) {}
                            addCapture(self.__sgMethod, self.__sgUrl, body, txt);
                        });
                    } catch (e) {}
                    return origSend.apply(this, arguments);
                };
                X.prototype.__sgHooked = true;
                log("[探测] 已挂钩 XMLHttpRequest");
            }
        } catch (e) { log("[探测] XHR hook 失败：" + e.message); }

        // fetch
        try {
            if (window.fetch && !window.fetch.__sgHooked) {
                var origFetch = window.fetch;
                var wrapped = function (input, init) {
                    var url = typeof input === "string" ? input : (input && input.url) || "";
                    var method = (init && init.method) || (input && input.method) || "GET";
                    var body = init && init.body;
                    return origFetch.apply(this, arguments).then(function (resp) {
                        if (!isNoise(url)) {
                            try {
                                resp.clone().text().then(function (t) {
                                    addCapture(method, url, body, t);
                                }).catch(function () {});
                            } catch (e) {}
                        }
                        return resp;
                    });
                };
                wrapped.__sgHooked = true;
                window.fetch = wrapped;
                log("[探测] 已挂钩 fetch");
            }
        } catch (e) { log("[探测] fetch hook 失败：" + e.message); }
    }

    var panelEl = null;
    var panelBodyEl = null;
    var panelCountEl = null;
    var panelCollapsed = false;

    function renderPanel() {
        if (!panelBodyEl) return;
        var html = "";
        var list = captured.slice(-12).reverse();
        for (var i = 0; i < list.length; i++) {
            var c = list[i];
            html += '<div style="border-top:1px solid #e3e3e3;padding:6px 0;font:11px/1.5 monospace;word-break:break-all;">' +
                '<b>' + escapeHtml(c.method) + '</b> ' + escapeHtml(c.url) +
                (c.body ? '<br><span style="color:#666;">参数 ' + escapeHtml(c.body.slice(0, 160)) + '</span>' : "") +
                '<br><span style="color:#888;">响应 ' + escapeHtml(c.resp.slice(0, 160)) + '</span>' +
                '</div>';
        }
        if (!html) html = '<div style="padding:8px 0;color:#666;font:12px/1.6 sans-serif;">' +
            '尚未捕获到请求。请在本页正常选好条件、点「查询」，请求会实时出现在这里。</div>';
        panelBodyEl.innerHTML = html;
        if (panelCountEl) panelCountEl.textContent = "已捕获 " + captured.length + " 条";
    }

    function escapeHtml(s) {
        return String(s == null ? "" : s)
            .replace(/&/g, "&amp;").replace(/</g, "&lt;")
            .replace(/>/g, "&gt;").replace(/"/g, "&quot;");
    }

    function saveToApp() {
        var report = lastRealReport ? JSON.parse(JSON.stringify(lastRealReport)) : {
            date: "", weekInfo: "", savedAt: nowText(), isReal: false,
            buildings: [], probeLog: ""
        };
        // 拼上人工捕获的明细，确保「保存到 App」一定能拿到日志
        var manual = captured.map(function (c) {
            return "--- " + c.t + " " + c.method + " " + c.url + "\n参数: " + c.body + "\n响应: " + c.resp;
        }).join("\n");
        report.probeLog = (probeLogLines.join("\n") + "\n\n=== 手动捕获明细 ===\n" + manual).slice(-MAX_LOG);
        report.savedAt = nowText();

        var P = window.shiguangBridgePromise;
        if (!P || typeof P.saveEmptyRoomReport !== "function") {
            toast("当前版本不支持空教室保存，请升级到 V18 及以上");
            log("[保存] 桥接 saveEmptyRoomReport 不存在");
            return;
        }
        P.saveEmptyRoomReport(JSON.stringify(report)).then(function () {
            toast("日志已保存到 App，回到「学业概览 → 空教室」查看");
            try { window.shiguangBridge.notifyTaskCompletion(); } catch (e) {}
        }).catch(function (e) {
            toast("保存失败：" + (e && e.message ? e.message : e));
        });
    }

    function mountPanel() {
        if (panelEl || !document.body) return;
        try {
            panelEl = document.createElement("div");
            panelEl.id = "__sg_emptyroom_probe";
            panelEl.style.cssText = "position:fixed;right:8px;bottom:78px;width:min(340px,92vw);" +
                "max-height:52vh;z-index:2147483647;background:#fff;color:#222;" +
                "border:1px solid #cfd8d3;border-radius:12px;box-shadow:0 6px 22px rgba(0,0,0,.28);" +
                "font-family:sans-serif;overflow:hidden;";
            panelEl.innerHTML =
                '<div id="__sg_hdr" style="display:flex;align-items:center;gap:8px;padding:9px 12px;' +
                'background:#2f5d46;color:#fff;cursor:pointer;">' +
                '<b style="font-size:13px;flex:1;">🔍 空教室接口探测</b>' +
                '<span id="__sg_cnt" style="font-size:11px;opacity:.85;">已捕获 0 条</span>' +
                '<span id="__sg_toggle" style="font-size:14px;">▾</span></div>' +
                '<div id="__sg_body" style="max-height:34vh;overflow:auto;padding:0 10px;"></div>' +
                '<div style="display:flex;gap:8px;padding:9px 10px;border-top:1px solid #eee;">' +
                '<button id="__sg_save" style="flex:1;padding:8px;border:0;border-radius:8px;' +
                'background:#2f5d46;color:#fff;font-size:13px;font-weight:bold;cursor:pointer;">保存到 App</button>' +
                '<button id="__sg_clear" style="padding:8px 12px;border:1px solid #ccc;border-radius:8px;' +
                'background:#fff;color:#555;font-size:12px;cursor:pointer;">清空</button></div>';
            document.body.appendChild(panelEl);

            panelBodyEl = panelEl.querySelector("#__sg_body");
            panelCountEl = panelEl.querySelector("#__sg_cnt");

            panelEl.querySelector("#__sg_hdr").addEventListener("click", function () {
                panelCollapsed = !panelCollapsed;
                if (panelBodyEl) panelBodyEl.style.display = panelCollapsed ? "none" : "block";
                var t = panelEl.querySelector("#__sg_toggle");
                if (t) t.textContent = panelCollapsed ? "▸" : "▾";
            });
            panelEl.querySelector("#__sg_save").addEventListener("click", saveToApp);
            panelEl.querySelector("#__sg_clear").addEventListener("click", function () {
                captured = []; renderPanel();
            });
            renderPanel();
            log("[探测] 面板已挂载");
        } catch (e) {
            log("[探测] 面板挂载失败：" + e.message);
        }
    }

    // ==================== 主流程 ====================

    /** 判断页面是否已真正进入空教室查询页（而不是登录页/统一身份认证页） */
    function pageReady() {
        try {
            if (document.querySelector('input[type="password"]')) return false;
            var title = String(document.title || "");
            if (/登录|统一身份认证|CAS|认证平台/.test(title)) return false;
            if (document.querySelector('#tabGrid,#selectTR_ZC,#lh,#search_go')) return true;
            return /空闲教室|教室查询/.test(title);
        } catch (e) {
            return false;
        }
    }

    /** 等待登录完成 / DOM 就绪，最多 maxMs；页面跳转后旧文档的计时器自然失效 */
    function waitForPageReady(maxMs) {
        return new Promise(function (resolve) {
            var start = Date.now();
            (function tick() {
                if (pageReady()) return resolve(true);
                if (Date.now() - start >= maxMs) return resolve(false);
                setTimeout(tick, 400);
            })();
        });
    }

    /**
     * options:
     *   combined   由 gdou_wecom.js 全量导入后调用（网关页，不是空教室页）
     *   date       指定导入中心日期（默认 App 注入 / 今天）
     *   cachePolicy auto / keepAll / drop:...
     *   todayExists 今天已有空教室数据时先询问
     *   term       { xnm, xqm, xqh_id, cdlb_id }，网关页没有表单时使用
     */
    function runImport(options) {
        options = options || {};
        var combined = !!options.combined;
        if (options.date) window.__sgQueryDate = options.date;
        if (options.cachePolicy) window.__sgCachePolicy = options.cachePolicy;
        if (options.term) window.__sgTermOverride = options.term;

        if (!combined && !isTargetPage()) {
            log("[主流程] 当前不是空教室页，跳过自动查询：" +
                (window.location ? window.location.href : ""));
            return Promise.resolve(false);
        }

        var queryDate = queryDateFromApp();
        if (window.__sgEmptyRoomDone &&
            (!queryDate || window.__sgEmptyRoomDone === queryDate)) {
            log("[主流程] " + window.__sgEmptyRoomDone + " 已导入过，跳过重复执行");
            return Promise.resolve(false);
        }
        if (window.__sgEmptyRoomRunning) {
            log("[主流程] 已有空教室查询在运行，跳过本次重复触发");
            return Promise.resolve(false);
        }
        window.__sgEmptyRoomRunning = true;

        function begin() {
            if (!combined) {
                hookNetwork();
                mountPanel();
            }
            toast(combined
                ? "课程已导入，正在同步当天区间空教室（约 1 分钟）…"
                : "空教室自动导入已启动：15 天 × 三栋楼 × 全部节次…");

            return runAutoQuery().then(function (report) {
                log("[结果] isReal=" + report.isReal + " · date=" + report.date +
                    " · combined=" + combined);
                var P = window.shiguangBridgePromise;
                if (!P || typeof P.saveEmptyRoomReport !== "function") {
                    toast("当前版本不支持空教室保存，请升级到 V18 及以上");
                    return false;
                }
                return P.saveEmptyRoomReport(JSON.stringify(report)).then(function () {
                    if (report.isReal) {
                        window.__sgEmptyRoomDone = report.date;
                        toast("空教室数据已同步：15 天 × 三栋楼 × 全部节次");
                        // 单独空教室导入时自行回课表；一体化导入由 gdou_wecom 统一通知
                        if (!combined) {
                            try { window.shiguangBridge.notifyTaskCompletion(); } catch (e) {}
                        }
                        return true;
                    }
                    toast("未能自动解析出真实数据，请点网页「查询」一次，再点面板「保存到 App」");
                    log("[提示] 自动查询未成功，已保留探测面板等待手动查询");
                    return false;
                });
            }).catch(function (e) {
                log("[主流程] 异常：" + (e && e.message ? e.message : e));
                toast("查询未成功，请点网页「查询」后用面板保存日志");
                return false;
            }).then(function (ok) {
                window.__sgEmptyRoomRunning = false;
                return ok;
            });
        }

        // 一体化导入：今天已有数据时先询问，避免 1 分钟重复导入
        if (combined && options.todayExists) {
            var P = window.shiguangBridgePromise;
            if (!P || typeof P.showSingleSelection !== "function") {
                window.__sgEmptyRoomRunning = false;
                log("[一体化] 无法弹窗确认，跳过空教室导入");
                return Promise.resolve(false);
            }
            return P.showSingleSelection(
                "今天已有空教室数据",
                JSON.stringify(["重新导入空教室（约 1 分钟）", "跳过空教室"]),
                1
            ).then(function (idx) {
                if (idx !== 0) {
                    window.__sgEmptyRoomRunning = false;
                    log("[一体化] 用户选择跳过空教室导入");
                    return false;
                }
                return begin();
            }).catch(function () {
                window.__sgEmptyRoomRunning = false;
                log("[一体化] 确认窗失败，跳过空教室导入");
                return false;
            });
        }

        if (combined) return begin();

        // 单独空教室页：等登录完成 / DOM 就绪
        return waitForPageReady(15000).then(function (ready) {
            if (!ready) {
                window.__sgEmptyRoomRunning = false;
                log("[主流程] 15 秒内未检测到空教室页面（可能在登录页），本次跳过，登录后会自动重试");
                return false;
            }
            return begin();
        });
    }

    // 暴露给 gdou_wecom.js 做一体化导入
    window.__sgRunEmptyRoomImport = runImport;

    // 单独打开空教室页时自动执行；一体化模式由 gdou_wecom 主动调用
    if (!window.__sgCombinedImport) {
        if (document.readyState === "loading") {
            document.addEventListener("DOMContentLoaded", function () { setTimeout(function () { runImport(); }, 400); });
        } else {
            setTimeout(function () { runImport(); }, 300);
        }
    }
})();
