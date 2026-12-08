/**
 * 广东海洋大学 · 导入成绩和考试日程（教务系统页抓取）v1.2
 * @date 2026-11-30
 *
 * 用法：学业概览「+」→「导入成绩和考试日程」进入教务网关网页，
 * 企业微信登录后切到「考试成绩」或「考试查询」页面，数据加载出来后点「执行导入」。
 *
 * v1.2 修复（相对 v1.1）：
 *  - 成绩页是【卡片式】而非 table：新增 parseGradeCards（课程号-课程名 / 成绩 / 学分 / 绩点）；
 *    原 parseGradeTable 只认 <table>，导致成绩永远为 0、只导到考试。
 *  - 成绩接口改为手机版 pkmdgl/cjmdglMobile 路径（原 cjcx/xscjcx 路径 404）。
 *  - 待定考试（「考试时间：无」）无论卡片还是接口都保留，归入「其他安排」。
 *  - 考试/成绩各自按顶层 key 写入，互不覆盖，且不会覆盖课表/排名。
 */
(function () {

function num(v) {
    const x = parseFloat(v);
    return isNaN(x) ? 0 : x;
}

/** 递归收集主文档 + 所有同源 iframe 的纯文本（页面嵌在 WebView 内层时 body 是空壳） */
function collectAllText() {
    const parts = [];
    const seen = new Set();
    function walk(doc, depth) {
        if (!doc || depth > 4) return;
        try {
            if (doc.body) {
                const t = (doc.body.innerText || doc.body.textContent || "").trim();
                if (t) parts.push(t);
            }
        } catch (e) { /* 跨域 iframe */ }
        let frames = [];
        try { frames = doc.querySelectorAll ? doc.querySelectorAll("iframe, frame") : []; } catch (e) {}
        for (const fr of frames) {
            try {
                const d = fr.contentDocument || (fr.contentWindow && fr.contentWindow.document);
                if (d && !seen.has(d)) { seen.add(d); walk(d, depth + 1); }
            } catch (e) { /* 跨域 iframe */ }
        }
    }
    try { walk(document, 0); } catch (e) {}
    return parts.join("\n");
}

/** 由 time 文本拆出 ISO 日期与时段；无法解析时 date 为空（待定） */
function splitTime(timeText) {
    const s = String(timeText || "");
    const m = s.match(/(\d{4})[-\/.年](\d{1,2})[-\/.月](\d{1,2})[\s(（]*(\d{1,2}:\d{2})\s*[-~至]\s*(\d{1,2}:\d{2})/);
    if (m) return {
        date: m[1] + "-" + m[2].padStart(2, "0") + "-" + m[3].padStart(2, "0"),
        range: m[4] + "-" + m[5]
    };
    const d = s.match(/(\d{4})[-\/.年](\d{1,2})[-\/.月](\d{1,2})/);
    if (d) return { date: d[1] + "-" + d[2].padStart(2, "0") + "-" + d[3].padStart(2, "0"), range: "" };
    return { date: "", range: "" };
}

/** 卡片标题 → 课程名：「食品科技学院-12111601x0/食品安全学」或「12153101x0-食品烘焙实验」→ 课程名 */
function courseFromTitle(title) {
    const t = String(title || "").trim();
    const slash = t.indexOf("/");
    if (slash !== -1) return t.slice(slash + 1).trim();
    // 课程号-课程名：取最后一个「-」之后（课程名一般不含连字符）
    const parts = t.split(/[-－—]/);
    if (parts.length >= 2) {
        // 若最后一段像课程名（含中文），取之；否则退回整体去学院前缀
        const last = parts[parts.length - 1].trim();
        if (/[\u4e00-\u9fa5]/.test(last)) return last;
    }
    return t.replace(/^.*?学院\s*[-－]\s*/, "").trim();
}

/** 判断一行是否像「课程号-课程名」标题行 */
function isCourseTitleLine(line) {
    const s = String(line || "").trim();
    if (!/[\u4e00-\u9fa5]/.test(s)) return false;
    if (/成绩|学分|绩点|学年|学期|考试|地点|座位|时间|总分|平均/.test(s)) return false;
    // 含「课程号-课程名」结构（数字/字母 + 连字符 + 中文），或学院-课程号/课程名
    return /[0-9A-Za-z]{4,}\s*[-－—]\s*[\s\S]*[\u4e00-\u9fa5]/.test(s) ||
           /学院\s*[-－]\s*\S+[\/／]\S*[\u4e00-\u9fa5]/.test(s);
}

/**
 * 卡片式成绩解析（手机版考试成绩页）：
 *   12153101x0-食品烘焙实验
 *   成绩：84
 *   学分：0.5
 *   绩点：3.00
 * 也可能字段顺序不同、或集中在同一行。逐行扫描，标题行开新记录，字段行填值。
 */
function parseGradeCards(text) {
    const out = [];
    const lines = String(text || "").split(/\n/).map(s => s.trim()).filter(Boolean);
    let cur = null;
    const flush = () => {
        if (cur && cur.course && (cur.score !== "" || cur.credit > 0)) out.push(cur);
    };
    for (const ln of lines) {
        if (isCourseTitleLine(ln)) {
            flush();
            cur = { course: courseFromTitle(ln), score: "", credit: 0, gradePoint: 0, term: "", passed: false };
            continue;
        }
        if (!cur) continue;
        let m;
        if ((m = ln.match(/成绩\s*[:：]\s*([^\s，,]+)/))) cur.score = m[1];
        else if ((m = ln.match(/学分\s*[:：]\s*([\d.]+)/))) cur.credit = num(m[1]);
        else if ((m = ln.match(/绩点\s*[:：]\s*([\d.]+)/))) cur.gradePoint = num(m[1]);
    }
    flush();
    for (const g of out) {
        const s = num(g.score);
        g.passed = /优秀|良好|中等|及格|合格|免修|P/.test(g.score) ||
            (g.score !== "" && !isNaN(s) ? s >= 60 : false);
    }
    return out;
}

/** 读取页面学年/学期 → {xn, xqm, label} */
function pickTerm() {
    const text = collectAllText();
    const flat = text.replace(/\s+/g, " ");
    const xnM = flat.match(/学年[:：]?\s*(20\d{2})\s*[-－]\s*(20\d{2})/);
    const xqM = flat.match(/学期[:：]?\s*(\d)/);
    const xn = xnM ? xnM[1] + "-" + xnM[2] : "";
    const xqm = xqM ? xqM[1] : "";
    return { xn: xn, xqm: xqm, label: xn ? xn + " 第" + (xqm || "?") + "学期" : "" };
}

/** 解析考试查询页卡片文本 */
function parseExamCards(text) {
    const out = [];
    const segs = String(text || "").split(/考试时间[:：]/);
    for (let i = 1; i < segs.length; i++) {
        const prevLines = segs[i - 1].split(/\n/).map(s => s.trim()).filter(Boolean);
        const title = [...prevLines].reverse().find(l => isCourseTitleLine(l));
        if (!title) continue;
        const curLines = segs[i].split(/\n/).map(s => s.trim()).filter(Boolean);
        const time = curLines.length ? curLines[0] : "";
        const placeM = segs[i].match(/考试地点[:：]\s*([^\n]+)/);
        const place = placeM ? placeM[1].trim() : "";
        const course = courseFromTitle(title);
        if (!course) continue;
        const isPending = !/\d{4}/.test(time); // 「无」等 → 待定
        const t = isPending ? { date: "", range: "" } : splitTime(time);
        out.push({
            course, time: isPending ? "待定" : time, place, seat: "",
            examDate: t.date, timeRange: t.range
        });
    }
    return out;
}

/** 解析成绩表格（table 版兜底，部分页面可能仍是表格） */
function parseGradeTable() {
    if (!document.querySelectorAll) return [];
    const grades = [];
    const tables = document.querySelectorAll("table");
    for (const table of tables) {
        const rows = table.querySelectorAll("tr");
        if (rows.length < 2) continue;
        const header = Array.from(rows[0].querySelectorAll("th,td")).map(c => (c.innerText || "").trim());
        const pick = (names) => header.findIndex(h => names.some(n => h.includes(n)));
        const cCourse = pick(["课程名", "课程"]);
        const cScore = pick(["成绩"]);
        const cCredit = pick(["学分"]);
        const cJd = pick(["绩点"]);
        if (cCourse === -1 || cScore === -1) continue;
        for (let i = 1; i < rows.length; i++) {
            const cells = Array.from(rows[i].querySelectorAll("td")).map(c => (c.innerText || "").trim());
            if (!cells.length || cells.length <= Math.max(cCourse, cScore)) continue;
            const course = courseFromTitle(cells[cCourse]);
            const scoreRaw = cells[cScore] || "";
            if (!course || !scoreRaw) continue;
            grades.push({
                term: "", course, score: scoreRaw,
                credit: cCredit >= 0 ? num(cells[cCredit]) : 0,
                gradePoint: cJd >= 0 ? num(cells[cJd]) : 0,
                passed: /优秀|良好|中等|及格|合格|免修/.test(scoreRaw) ||
                    (!isNaN(num(scoreRaw)) ? num(scoreRaw) >= 60 : false)
            });
        }
    }
    return grades;
}

/** 解析考试表格（jqGrid 兜底） */
function parseExamTable() {
    if (!document.querySelectorAll) return [];
    const exams = [];
    const tables = document.querySelectorAll("table");
    for (const table of tables) {
        const rows = table.querySelectorAll("tr");
        if (rows.length < 2) continue;
        const header = Array.from(rows[0].querySelectorAll("th,td")).map(c => (c.innerText || "").trim());
        const pick = (names) => header.findIndex(h => names.some(n => h.includes(n)));
        const cCourse = pick(["课程名", "课程"]);
        const cTime = pick(["考试时间", "时间"]);
        const cPlace = pick(["考试地点", "地点", "考场"]);
        const cSeat = pick(["座位"]);
        if (cCourse === -1) continue;
        for (let i = 1; i < rows.length; i++) {
            const cells = Array.from(rows[i].querySelectorAll("td")).map(c => (c.innerText || "").trim());
            if (!cells.length || cells.length <= cCourse) continue;
            const course = courseFromTitle(cells[cCourse]);
            const time = cTime >= 0 ? cells[cTime] || "" : "";
            if (!course) continue;
            const t = /\d{4}/.test(time) ? splitTime(time) : { date: "", range: "" };
            exams.push({
                course, time: /\d{4}/.test(time) ? time : (time || "待定"),
                place: cPlace >= 0 ? cells[cPlace] || "" : "",
                seat: cSeat >= 0 ? cells[cSeat] || "" : "",
                examDate: t.date, timeRange: t.range
            });
        }
    }
    return exams;
}

/** fetch 手机版页面 HTML → 纯文本（用 DOMParser，不依赖页面已渲染） */
async function fetchPageText(paths) {
    for (const p of paths) {
        try {
            const resp = await fetch(p, { credentials: "include" });
            if (!resp.ok) continue;
            let html = await resp.text();
            // DOMParser 文档无渲染树，innerText 恒为空、textContent 无换行；
            // 先把块级标签换成换行，保证卡片式逐行解析可用。
            html = html.replace(/<(br|\/div|\/p|\/li|\/tr|\/h[1-6]|\/section|\/article)\b[^>]*>/gi, "\n");
            const doc = new DOMParser().parseFromString(html, "text/html");
            if (doc && doc.body) {
                const t = (doc.body.innerText || doc.body.textContent || "")
                    .replace(/[ \t]+/g, " ").replace(/\n\s*\n+/g, "\n").trim();
                if (t && t.length > 40) return t;
            }
        } catch (e) { /* 下一个 */ }
    }
    return "";
}

/** 主动 fetch 接口 JSON（服务端渲染接口兜底） */
async function fetchJson(paths) {
    for (const p of paths) {
        for (const method of ["POST", "GET"]) {
            try {
                const opt = { method, credentials: "include" };
                if (method === "POST") {
                    opt.headers = { "Content-Type": "application/x-www-form-urlencoded;charset=UTF-8", "x-requested-with": "XMLHttpRequest" };
                    opt.body = "queryModel.showCount=1000";
                }
                const resp = await fetch(p, opt);
                if (!resp.ok) continue;
                const raw = await resp.text();
                const a = raw.indexOf("{"), b = raw.lastIndexOf("}");
                if (a === -1 || b <= a) continue;
                const j = JSON.parse(raw.slice(a, b + 1));
                if (j && Array.isArray(j.items)) return j.items;
            } catch (e) { /* 试下一个 */ }
        }
    }
    return null;
}

/** 从考试记录中尽力提取教室：覆盖正方各版本字段名 + 值特征兜底 */
function examPlaceOf(r) {
    const courseTitle = String(r.kcmc || r.kc || r.ksmc || "").trim();
    const cname = courseFromTitle(courseTitle);
    const clean = (v) => {
        if (v == null) return "";
        const s = String(v).trim();
        if (!s || s === "null" || s === "undefined" || s === "-" || s === "无") return "";
        if (/^\d{4}[-\/]/.test(s) || /^\d{1,2}:\d{2}/.test(s)) return "";  // 日期 / 时间
        if (s.length > 40) return "";
        if (courseTitle && (s === courseTitle || s === cname)) return "";
        return s;
    };
    // ① 明确表示地点的字段（本校选课接口地点用 jxdd，考试接口各版本命名不同）
    const primary = [
        "ksdd", "ksddmc", "kscd", "kscdmc", "cdmc", "cdmc1", "cdbh", "cdid",
        "jxcdmc", "jxdd", "jxcd", "cd", "ksdz", "ksd", "dd",
        "place", "room", "address", "addr", "考试地点", "考场", "教室"
    ];
    for (const k of primary) { const s = clean(r[k]); if (s) return s; }
    // ② 歧义字段（jsmc 在本校选课接口里是教师名），仅当值像教室才采用
    for (const k of ["ksjsmc", "ksjs", "jsmc", "jsdm", "jsmc1", "kcd"]) {
        const s = clean(r[k]);
        if (s && /(楼|室|区|栋|座|校区|场|馆|实验室|中心)/.test(s)) return s;
    }
    // ③ 全字段值特征兜底：找含地点特征的字符串
    for (const k in r) {
        const v = r[k];
        if (typeof v !== "string") continue;
        const s = clean(v);
        if (!s || !/(楼|室|区|栋|座|校区|场|馆|实验室|中心)/.test(s)) continue;
        const kl = k.toLowerCase();
        if (kl.indexOf("kcmc") >= 0 || kl.indexOf("course") >= 0 ||
            kl.indexOf("ksrq") >= 0 || kl.indexOf("kssj") >= 0) continue;
        return s;
    }
    return "";
}

let EXAM_RAW_KEYS = "";
function examsFromItems(items) {
    // 记录首条原始记录的字段名，教室抓不到时写进诊断，便于一次截图定位真实字段
    if (items.length && !EXAM_RAW_KEYS) {
        try { EXAM_RAW_KEYS = Object.keys(items[0]).join(","); } catch (e) { /* 忽略 */ }
    }
    const out = [];
    for (const r of items) {
        const course = courseFromTitle(r.kcmc || r.kc || r.ksmc || "");
        if (!course) continue;
        const time = String(r.kssj || r.ksrq || r.kstime || "");
        const t = /\d{4}/.test(time) ? splitTime(time) : { date: "", range: "" };
        out.push({
            course, time: /\d{4}/.test(time) ? time : "待定",
            place: examPlaceOf(r),
            seat: String(r.zwh || r.zw || r.xskszh || ""),
            examDate: t.date, timeRange: t.range
        });
    }
    return out;
}

function gradesFromItems(items) {
    const out = [];
    for (const r of items) {
        const course = courseFromTitle(r.kcmc || r.ksmc || "");
        if (!course) continue;
        const scoreRaw = String(r.cj ?? r.zcj ?? r.zpcj ?? r.bfzcj ?? "").trim();
        if (!scoreRaw) continue;
        const score = num(scoreRaw);
        out.push({
            term: String(r.xnmc || ""),
            course, score: scoreRaw,
            credit: num(r.xf), gradePoint: num(r.jd ?? r.jcjd),
            passed: isNaN(score) ? /优秀|良好|中等|及格|合格/.test(scoreRaw) : score >= 60
        });
    }
    return out;
}

// ==================== v1.4 后台成绩接口抓取（对齐课表/考试成功范式） ====================
// V13 真机诊断失败根因：
//  ① POST + "Accept" 自定义头触发 CORS 预检，企业微信网关返回 HTTP910；
//     项目里课表(xkmdcx)/考试(kscx) 成功的范式是 fetch(p,{credentials:"include"})
//     纯 GET + 参数全拼在 URL 上，只带 CORS-safelisted 头，不触发预检。
//  ② 正方系统要求先 GET 成绩功能入口页激活 gnmkdm session，否则查询接口
//     返回登录/入口页 HTML（截图中的「JSON解析失败」）。
// V14：先激活入口页 → 按「GET URL参数 / POST 标准FormData」两范式探测 →
//      HTML 表格兜底 → 诊断带响应片段（一次截图即可锁定真实接口）。

const GRADE_ENTRY_PATHS = [
    "/https://jw.gdou.edu.cn/cjcx/cjcx_cxDgXscj.html?gnmkdm=N305005&layout=default",
    "/https://jw.gdou.edu.cn/cjcx/cjcx_cxDgXscj.html?gnmkdm=N305005"
];

const GRADE_API_CANDIDATES = [
    "/https://jw.gdou.edu.cn/cjcx/cjcx_cxDgXscj.html?doType=query&gnmkdm=N305005",
    "/https://jw.gdou.edu.cn/cjcx/cjcx_cxDgXscj.html?doType=query",
    "/https://jw.gdou.edu.cn/cjcx/cjcx_cxXsgrcj.html?doType=query&gnmkdm=N305005",
    "/https://jw.gdou.edu.cn/cjcx/cjcx_cxXsgrcjmdx.html?doType=query&gnmkdm=N305005",
    "/https://jw.gdou.edu.cn/cjcx/cjcx_cxXscjIndex.html?doType=query",
    "/https://jw.gdou.edu.cn/xscjcx/xscjcx_cxXsgrcjmdx.html?doType=query"
];

function gnum(v) { const x = parseFloat(v); return isNaN(x) ? 0 : x; }

/** 响应片段清洗，用于诊断（去标签/压空白/限长） */
function gdiag(raw, n) {
    return String(raw == null ? "" : raw)
        .replace(/<[^>]*>/g, " ").replace(/&nbsp;/g, " ")
        .replace(/\s+/g, " ").trim().slice(0, n || 46) || "(空)";
}

/** 统一请求：只用 CORS-safelisted 头，绝不触发预检 */
async function gfetch(url, method, body) {
    const opt = { method: method, credentials: "include" };
    if (method === "POST") {
        opt.headers = {
            "Content-Type": "application/x-www-form-urlencoded;charset=UTF-8",
            "x-requested-with": "XMLHttpRequest"
        };
        opt.body = body || "queryModel.showCount=1000";
    }
    const resp = await fetch(url, opt);
    let raw = "";
    try { raw = await resp.text(); } catch (e) { /* 忽略 */ }
    return { ok: resp.ok, status: resp.status, raw: raw };
}

/** 从响应中提取成绩数组（兼容 items / data / 裸数组） */
function gparseItems(raw) {
    const a = raw.indexOf("{"), b = raw.lastIndexOf("}");
    if (a < 0 || b <= a) return null;
    let j;
    try { j = JSON.parse(raw.slice(a, b + 1)); } catch (e) { return null; }
    if (Array.isArray(j)) return j;
    if (j && Array.isArray(j.items)) return j.items;
    if (j && Array.isArray(j.data)) return j.data;
    return null;
}

/** HTML 响应兜底：有些定制版直接返回服务端渲染的成绩表格 */
function gradesFromHtml(raw) {
    if (!raw || !/<\s*(table|div|ul|li|tr|td)/i.test(raw)) return [];
    const html = raw.replace(/<(br|\/div|\/p|\/li|\/tr|\/h[1-6]|\/section|\/article)\b[^>]*>/gi, "\n");
    const text = html.replace(/<[^>]*>/g, " ").replace(/&nbsp;/g, " ")
        .replace(/[ \t]+/g, " ").replace(/\n\s*\n+/g, "\n").trim();
    try { return parseGradeCards(text) || []; } catch (e) { return []; }
}

/** 正方标准 Form Data */
function gform(combo) {
    return "xnm=" + encodeURIComponent(combo.xnm) +
        "&xqm=" + encodeURIComponent(combo.xqm) +
        "&kcbj=&_search=false&nd=" + Date.now() +
        "&queryModel.showCount=1000&queryModel.currentPage=1" +
        "&queryModel.sortName=&queryModel.sortOrder=asc&time=0";
}

/** GET 范式：把学年学期补到 URL 上（课表接口同款） */
function gurl(path, combo) {
    let u = path;
    if (u.indexOf("queryModel.showCount") < 0) u += "&queryModel.showCount=1000";
    if (combo.xnm) u += "&xnm=" + encodeURIComponent(combo.xnm);
    if (combo.xqm) u += "&xqm=" + encodeURIComponent(combo.xqm);
    return u;
}

/** 学年学期组合：xnm 为学年起始年，xqm 3=上 / 12=下 / 空=全部 */
function gradeTermCombos() {
    const now = new Date();
    let y = now.getFullYear();
    if (now.getMonth() + 1 < 8) y -= 1;
    const combos = [{ xnm: "", xqm: "" }];
    for (let i = 0; i < 4; i++) {
        const yn = y - i;
        combos.push({ xnm: String(yn), xqm: "" });
        combos.push({ xnm: String(yn), xqm: "3" });
        combos.push({ xnm: String(yn), xqm: "12" });
    }
    return combos;
}

/** 判断原始记录是否像成绩（有课程名 + 成绩/学分/绩点之一） */
function isGradeRecord(r) {
    if (!r || typeof r !== "object") return false;
    const hasCourse = r.kcmc || r.kcm || r.kkcmc || r.courseName;
    const hasScore = (r.cj !== undefined && r.cj !== null && r.cj !== "") ||
        r.zcj || r.zpcj || r.bfzcj || r.xscj || r.xf || r.jd;
    return !!(hasCourse && hasScore);
}

/** 正方成绩 JSON → 统一 GradeItem 列表 */
function gradeItemsFromApi(items) {
    const out = [];
    for (const r of items) {
        if (!isGradeRecord(r)) continue;
        const course = courseFromTitle(r.kcmc || r.kcm || r.kkcmc || r.courseName || "");
        if (!course) continue;
        const scoreRaw = String(
            r.cj ?? r.zcj ?? r.zpcj ?? r.bfzcj ?? r.xscj ?? r.cjmc ?? ""
        ).trim();
        if (!scoreRaw || scoreRaw === "null" || scoreRaw === "undefined") continue;
        const xn = String(r.xnmc || r.xnm || r.xn || "").trim();
        const xq = String(r.xqmmc || r.xqm || r.xq || "").trim();
        const s = gnum(scoreRaw);
        out.push({
            term: xn ? xn + (xq ? " " + xq : "") : "",
            course: course, score: scoreRaw,
            credit: gnum(r.xf),
            gradePoint: gnum(r.jd ?? r.jcjd ?? r.jdmc),
            passed: isNaN(parseFloat(scoreRaw))
                ? /优秀|良好|中等|及格|合格|通过|P/.test(scoreRaw)
                : s >= 60
        });
    }
    return out;
}

/** 合并去重 */
function gmerge(dst, src) {
    const seen = new Set(dst.map(g => g.course + "|" + g.score));
    let added = 0;
    for (const g of src) {
        const k = g.course + "|" + g.score;
        if (seen.has(k)) continue;
        seen.add(k); dst.push(g); added++;
    }
    return added;
}

/** 激活成绩功能菜单（正方要求），并从入口页源码自动发现真实接口路径 */
async function activateGradeModule(diag) {
    const found = [], grades = [];
    for (const p of GRADE_ENTRY_PATHS) {
        try {
            const r = await gfetch(p, "GET", null);
            diag.push("激活页 HTTP" + r.status + " len" + r.raw.length + " | " + gdiag(r.raw, 32));
            if (!r.ok) continue;
            const hg = gradesFromHtml(r.raw);
            if (hg.length) gmerge(grades, hg);
            const re = /[\/"'(]([\w./-]+\.html(?:\?[\w=&.-]*)?)/g;
            let m;
            while ((m = re.exec(r.raw)) !== null && found.length < 10) {
                const s = m[1];
                if (/(cjcx|cjmdgl|xscjcx|score|grade)/i.test(s) && found.indexOf(s) < 0) found.push(s);
            }
            break;
        } catch (e) { diag.push("激活异常 " + String(e && e.message || e)); }
    }
    return { found: found, grades: grades };
}

/** 探测一个接口：GET（课表范式）→ POST（标准FormData）→ HTML 表格 */
async function probeGradeApi(path, combo) {
    const attempts = [
        { method: "GET", url: gurl(path, combo), body: null },
        { method: "POST", url: path, body: gform(combo) }
    ];
    let last = "无响应";
    for (const t of attempts) {
        try {
            const r = await gfetch(t.url, t.method, t.body);
            if (!r.ok) {
                last = t.method + " HTTP" + r.status + " | " + gdiag(r.raw, 38);
                continue;
            }
            const items = gparseItems(r.raw);
            if (items && items.length) {
                const gs = gradeItemsFromApi(items);
                if (gs.length) return { ok: true, grades: gs, status: t.method + " OK " + gs.length + "条" };
            }
            last = t.method + " HTTP" + r.status + " 非成绩 | " + gdiag(r.raw, 38);
            const hg = gradesFromHtml(r.raw);
            if (hg.length) return { ok: true, grades: hg, status: t.method + " HTML " + hg.length + "条" };
        } catch (e) { last = t.method + " 异常 " + String(e && e.message || e); }
    }
    return { ok: false, status: last, grades: [] };
}

/** 后台抓成绩：激活 → 探测 → 遍历补全；返回 {grades, diag} */
async function fetchGradesViaApi() {
    const diag = [];
    let grades = [], workingPath = "";

    const act = await activateGradeModule(diag);
    if (act.grades.length) { gmerge(grades, act.grades); diag.push("入口页直接得 " + grades.length + " 条"); }
    if (act.found.length) diag.push("源码发现: " + act.found.slice(0, 4).join(" , ").slice(0, 56));

    const candidates = GRADE_API_CANDIDATES.slice();
    for (const f of act.found) {
        let p = f.indexOf("/https://") === 0 ? f : ("/https://jw.gdou.edu.cn/" + f.replace(/^\/+/, ""));
        if (p.indexOf("doType=query") < 0) p += (p.indexOf("?") >= 0 ? "&" : "?") + "doType=query";
        if (candidates.indexOf(p) < 0 && candidates.length < 12) candidates.push(p);
    }

    for (const p of candidates) {
        const r = await probeGradeApi(p, { xnm: "", xqm: "" });
        diag.push(p.split("/").pop().replace(/\?.*/, "") + " → " + r.status);
        if (r.ok && r.grades.length) {
            workingPath = p;
            gmerge(grades, r.grades);
            break;
        }
    }

    if (workingPath && grades.length < 3) {
        let added = 0;
        for (const c of gradeTermCombos().slice(1)) {
            const r = await probeGradeApi(workingPath, c);
            if (r.ok) added += gmerge(grades, r.grades);
            if (grades.length >= 3) break;
        }
        diag.push("遍历补全 +" + added + " 条，共 " + grades.length + " 条");
    }
    return { grades: grades, diag: diag };
}

/** 供三合一复用：抓取成绩与考试，返回 {exams, grades, term, gradeDiag} */
async function collectGradeExam() {
    const term = pickTerm();
    const pageText = collectAllText();
    const diag = [];

    // ① 当前页可见文字（成绩页点导入时最可靠，保留原有能力）
    let grades = parseGradeCards(pageText);
    if (!grades.length) grades = parseGradeTable();
    if (grades.length) diag.push("页面文字 " + grades.length + " 条");

    // ② 后台接口（对齐课表/考试范式，教务首页也能拿到）——本次核心修改
    try {
        const api = await fetchGradesViaApi();
        const brief = api.diag.slice(0, 8).map(s => String(s).slice(0, 62));
        diag.push.apply(diag, brief);
        if (api.grades.length) {
            const added = gmerge(grades, api.grades);
            diag.push("后台合并 +" + added + " 条，成绩共 " + grades.length + " 条");
        }
    } catch (e) { diag.push("后台异常 " + String(e && e.message || e)); }

    // ③ 兜底：fetch 手机版成绩页 HTML 解析
    if (!grades.length) {
        const t = await fetchPageText([
            "/https://jw.gdou.edu.cn/pkmdgl/cjmdglMobile_cxCjmdglIndex.html?hasHeader=true",
            "/https://jw.gdou.edu.cn/pkmdgl/cjmdglMobile_cxXscjmdglIndex.html?hasHeader=true"
        ]);
        if (t) grades = parseGradeCards(t);
    }

    // ④ 考试（原有逻辑不变）
    let exams = parseExamCards(pageText);
    if (!exams.length) exams = parseExamTable();
    if (!exams.length) {
        const t = await fetchPageText([
            "/https://jw.gdou.edu.cn/pkmdgl/ksmdglMobile_cxKsmdglIndex.html?hasHeader=true"
        ]);
        if (t) exams = parseExamCards(t);
    }
    if (!exams.length) {
        const items = await fetchJson(["/https://jw.gdou.edu.cn/kwgl/kscx_cxXsksxxIndex.html?doType=query"]);
        if (items) exams = examsFromItems(items);
    }

    // ④.5 教室补齐：后台接口常不带考试地点，从手机版考试页（服务端渲染，
    //      明确含「考试地点：广学楼328(多)」）按课程名回填 place。
    if (exams.length && exams.every(e => !e.place)) {
        if (EXAM_RAW_KEYS) diag.push("接口字段: " + EXAM_RAW_KEYS.slice(0, 54));
        const t = await fetchPageText([
            "/https://jw.gdou.edu.cn/pkmdgl/ksmdglMobile_cxKsmdglIndex.html?hasHeader=true",
            "/https://jw.gdou.edu.cn/kwgl/kscx_cxXsksxxIndex.html?gnmkdm=N358105&layout=default"
        ]);
        if (t) {
            const cards = parseExamCards(t);
            if (cards.length) {
                let filled = 0;
                for (const e of exams) {
                    if (e.place) continue;
                    const hit = cards.find(c =>
                        c.course === e.course ||
                        (c.course && e.course && (c.course.indexOf(e.course) >= 0 || e.course.indexOf(c.course) >= 0))
                    );
                    if (hit && hit.place) {
                        e.place = hit.place;
                        if (!e.seat && hit.seat) e.seat = hit.seat;
                        filled++;
                    }
                }
                if (filled) diag.push("教室回填 " + filled + " 条");
            }
        }
    }
    return { exams: exams, grades: grades, term: term, gradeDiag: diag };
}


async function runImportFlow() {
    const bridge = window.shiguangBridge;
    const bridgeP = window.shiguangBridgePromise;
    if (!bridge || !bridgeP) return;

    bridge.showToast("正在识别当前页的成绩/考试数据…");
    const { exams, grades, term, gradeDiag } = await collectGradeExam();
    const diagText = (gradeDiag && gradeDiag.length)
        ? "\n\n【成绩接口探测】\n" + gradeDiag.join("\n") +
          "\n当前页：" + String(location.href || "").slice(0, 76)
        : "";

    if (!exams.length && !grades.length) {
        await bridgeP.showAlert(
            "未识别到成绩或考试数据",
            "请打开教务系统「成绩查询」或「考试日程」页，等数据加载出来后再点「执行导入」。\n\n" +
            "（请把下面的接口探测结果截图发给开发者，用于定位真实成绩接口）" + diagText,
            "我知道了"
        );
        return;
    }

    const payload = {};
    if (term.xn) payload.terms = [{ xn: term.xn, xqm: term.xqm, label: term.label }];
    if (exams.length) payload.exams = exams.map(e => Object.assign({ term: term.label }, e));
    if (grades.length) payload.grades = { list: grades.map(g => Object.assign({ term: g.term || term.label }, g)) };

    try {
        await bridgeP.saveAcademicReport(JSON.stringify(payload));
    } catch (e) {
        await bridgeP.showAlert("保存失败", String(e && e.message || e), "知道了");
        return;
    }

    const parts = [];
    if (exams.length) parts.push(`考试 ${exams.length} 场`);
    if (grades.length) parts.push(`成绩 ${grades.length} 条`);
    const noPlace = exams.length > 0 && exams.every(e => !e.place);
    bridge.showToast(`已导入：${parts.join(" / ")}`);
    await bridgeP.showAlert(
        "导入完成",
        `已识别并同步 ${parts.join("、")}。可回到「学业概览」页查看。` +
        (noPlace
            ? "\n\n考试未带出教室" + (EXAM_RAW_KEYS ? "，接口字段：" + EXAM_RAW_KEYS.slice(0, 50) : "")
            : "") +
        (!grades.length
            ? "\n\n成绩接口未通：打开教务「成绩查询」页、等成绩显示后再点一次「执行导入」，即可用页面文字方式导入。" + diagText
            : ""),
        "完成"
    );
    bridge.notifyTaskCompletion();
}

runImportFlow();

})();
