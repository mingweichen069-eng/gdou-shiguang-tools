/**
 * 广东海洋大学 · 导入各学期课表（选课记录版）
 * @date 2026-11-29
 * @author GDou Student（基于拾光课程表社区 GDOU_01 适配器思路，Apache-2.0）
 * @version 2.1
 *
 * V56：成绩的学期号统一成「第N学期」再拼进 term，供原生按
 * 「学年 + 学期 + 入学年」推断年级；修复只有大二/大三成绩时被错放成大一大二。
 *
 * V59：成绩按「学年 × 学期」分别查询。
 *   教务在 xqm 留空时按「第一学期」处理，且成绩行普遍不带学期字段，
 *   于是每个学年都只剩第1学期（上学期独占、下学期全空）。
 *   现对每个学年分别查 xqm=3（上）与 xqm=12（下），学期由查询参数盖章；
 *   若两次返回完全一致（服务器忽略学期参数）则按第1学期合并并在日志注明。
 *
 * V58：成绩补齐所有学年。
 *   ① 旧逻辑「已有 ≥3 条就不再逐学年补全」+「一到 3 条立刻 break」，
 *      导致只拿到教务默认返回的近两个学期（大二上 / 大三上）；
 *   ② 去重键是「课程|成绩」，不同学期的同名同分课程会被判重丢弃；
 *   现改为：按选课记录里的真实学年逐学年查询，连续 3 个学年无新增才停；
 *   去重键带上学期，页面解析的无学期条目按「课程+成绩」认领并补学期。
 *
 * V50：本入口**仅**导入个人各学期课表（选课记录 → 课程 / 学分 / 公选模块 /
 * 开学日期 / 作息）。成绩、考试、空教室等其他数据请点击首页右上角「数据中心」导入，
 * 那条路径会注入 window.__sgSyncModules 由用户逐项勾选；没有该对象即视为
 * 「从课表选择页进来」，此时不抓成绩与考试（courseOnlyEntry）。
 *
 * 与官方 GDOU_01（直连教务 PC 接口）互补：
 *   本适配器走学校 WebVPN 网关（wfw.gdou.edu.cn）读取「选课记录」接口，
 *   数据源为手机端可用的 xkmdcx 接口，时间信息在 sksj 字段中（一门课多个时段用分号分隔）。
 *
 * 使用前提：在当前页面完成统一身份认证登录（支持企业微信扫码），然后点击 App 底部
 * 「执行导入」按钮运行本脚本。脚本不读取、不保存任何学号/姓名/证件号等个人身份字段。
 *
 * V30：课程/成绩/考试保存后，若 App 开启一体化导入，会调用 gdou_emptyroom 的
 * __sgRunEmptyRoomImport 顺带导入当天前后 7 天空教室（今天已有数据时先询问）。
 */

(function () {

// ==================== 常量 ====================

// 选课记录接口（网关路径）。xnm/xqm 留空 = 返回全部学期的选课记录。
const GATEWAY_JSON_PATH =
    "/https://jw.gdou.edu.cn/xkcx/xkmdcx_cxXkmdcxIndex.html" +
    "?doType=query&gnmkdm=N255010&xnm=&xqm=&kzlx=ck" +
    "&queryModel.showCount=1000&queryModel.sortName=xnmc";

// 开学日期查询接口（网关路径），用于把第 1 周日期写入课表配置。
const GATEWAY_WEEK_PATH =
    "/https://jw.gdou.edu.cn/kbcx/xskbcxZccx_cxZcByXnxq.html?gnmkdm=N2154";

// 学生选课学分及退课情况查询页（网关路径）：含毕业要求学分、创新创业要求学分、已获得学分
const GATEWAY_CREDIT_PATH =
    "/https://jw.gdou.edu.cn/xkcx/xkmdcx_cxXkxfhtqkIndex.html" +
    "?gnmkdm=N255076&layout=default&hasHeader=true";

// 考试查询页（手机版，服务端渲染，含考试时间/地点）
const GATEWAY_EXAM_PATH =
    "/https://jw.gdou.edu.cn/pkmdgl/ksmdglMobile_cxKsmdglIndex.html?hasHeader=true";

// 成绩查询页（手机版）候选路径，逐个尝试，验证特征词「成绩」
const GATEWAY_GRADE_PATHS = [
    "/https://jw.gdou.edu.cn/pkmdgl/cjmdglMobile_cxCjmdglIndex.html?hasHeader=true",
    "/https://jw.gdou.edu.cn/pkmdgl/cjmdglMobile_cxXscjmdglIndex.html?hasHeader=true"
];

// 全校统一作息时间（1-10 节），与官方 GDOU_01 适配器一致（湛江主校区）
const TimeSlots = [
    { number: 1, startTime: "08:10", endTime: "08:55" },
    { number: 2, startTime: "09:00", endTime: "09:45" },
    { number: 3, startTime: "10:15", endTime: "11:00" },
    { number: 4, startTime: "11:05", endTime: "11:50" },
    { number: 5, startTime: "14:30", endTime: "15:15" },
    { number: 6, startTime: "15:20", endTime: "16:05" },
    { number: 7, startTime: "16:30", endTime: "17:15" },
    { number: 8, startTime: "17:20", endTime: "18:05" },
    { number: 9, startTime: "19:30", endTime: "20:15" },
    { number: 10, startTime: "20:25", endTime: "21:10" }
];

// 阳江校区教学楼错峰作息（1-10 节），与官方 GDOUYJ_01 适配器一致
const TimeSlotsYangjiang = [
    { number: 1, startTime: "08:10", endTime: "08:55" },
    { number: 2, startTime: "09:05", endTime: "09:50" },
    { number: 3, startTime: "10:20", endTime: "11:05" },
    { number: 4, startTime: "11:15", endTime: "12:00" },
    { number: 5, startTime: "14:30", endTime: "15:15" },
    { number: 6, startTime: "15:20", endTime: "16:05" },
    { number: 7, startTime: "16:20", endTime: "17:05" },
    { number: 8, startTime: "17:10", endTime: "17:55" },
    { number: 9, startTime: "19:30", endTime: "20:15" },
    { number: 10, startTime: "20:25", endTime: "21:10" }
];

const DAY_MAP = { "一": 1, "二": 2, "三": 3, "四": 4, "五": 5, "六": 6, "日": 7 };
const TERM_MAP = { "3": "第1学期", "12": "第2学期", "16": "第3学期" };
const TERM_ORDER = { "3": 0, "12": 1, "16": 2 };

/**
 * V56：学期号统一成「第N学期」，供原生按「学年 + 学期 + 入学年」定年级。
 * 旧写法 term 直接拼 xqm，遇到正方代码 3 / 12 / 16 时，原生会把它读成
 * 「第3学期」（短学期）或干脆丢掉，导致「大二上 / 大三上」被错放成「大一上 / 大一下」。
 * 优先用中文名（xqmmc），没有才按正方代码映射：3=第一、12=第二、16=第三。
 */
function termNoLabel(v) {
    const s = String(v == null ? "" : v).trim();
    if (!s) return "";
    const cn = s.match(/第\s*([123一二三])\s*学期/);
    if (cn) return "第" + ({ "一": 1, "二": 2, "三": 3 }[cn[1]] || parseInt(cn[1], 10)) + "学期";
    if (/短学期|暑期/.test(s)) return "第3学期";
    if (/下学期/.test(s)) return "第2学期";
    if (/上学期/.test(s)) return "第1学期";
    if (TERM_MAP[s]) return TERM_MAP[s];              // 正方代码 3 / 12 / 16
    if (/^[123]$/.test(s)) return "第" + s + "学期";   // 1 / 2 / 3
    return "";
}

// ======== 成绩/考试解析（三合一复用，来自 gdou_exam.js） ========
function geNum(v) {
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
        else if ((m = ln.match(/学分\s*[:：]\s*([\d.]+)/))) cur.credit = geNum(m[1]);
        else if ((m = ln.match(/绩点\s*[:：]\s*([\d.]+)/))) cur.gradePoint = geNum(m[1]);
    }
    flush();
    for (const g of out) {
        const s = geNum(g.score);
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
                credit: cCredit >= 0 ? geNum(cells[cCredit]) : 0,
                gradePoint: cJd >= 0 ? geNum(cells[cJd]) : 0,
                passed: /优秀|良好|中等|及格|合格|免修/.test(scoreRaw) ||
                    (!isNaN(geNum(scoreRaw)) ? geNum(scoreRaw) >= 60 : false)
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
        const score = geNum(scoreRaw);
        const xnPage = String(r.xnmc || "");
        const xqPage = termNoLabel(r.xqmmc || r.xqm || r.xq);
        out.push({
            term: xnPage ? xnPage + (xqPage ? " " + xqPage : "") : "",
            course, score: scoreRaw,
            credit: geNum(r.xf), gradePoint: geNum(r.jd ?? r.jcjd),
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

/**
 * 逐学年补全用的查询组合：xnm 为学年起始年，xqm 留空 = 该学年上下两个学期一起返回。
 *
 * V58：优先用选课记录里**真实出现过**的学年（knownTerms，来自 GATEWAY_JSON_PATH 的全量选课记录），
 * 再用近 6 个学年兜底。旧的固定 4 年 + 上/下拆开查，既漏了插班/延毕的学年，
 * 又多花一倍请求，且「全部学年」一次查询在部分定制版上只返回近两学期。
 */
function gradeTermCombos(knownTerms) {
    const out = [], seen = new Set();
    const push = (xnm) => {
        const y = String(xnm == null ? "" : xnm).trim();
        if (!/^\d{4}$/.test(y) || seen.has(y)) return;
        seen.add(y);
        out.push({ xnm: y, xqm: "" });
    };
    for (const t of (knownTerms || [])) push(t && (t.xn || t.xnm));
    const now = new Date();
    let y = now.getFullYear();
    if (now.getMonth() + 1 < 8) y -= 1;
    for (let i = 0; i < 6; i++) push(y - i);
    return out;
}

/**
 * V59：抓一个学年的成绩——**按学期分别查**，不依赖记录自带学期。
 *
 * 旧做法只查 xnm=学年、xqm 留空，而教务在 xqm 为空时按「第一学期」处理，
 * 加上成绩行本身没有学期字段，结果每个学年都只剩第1学期。
 * 这里对同一学年分别查 xqm=3（上）与 xqm=12（下），学期由查询参数盖章。
 *
 * 有些定制版会忽略 xqm，两次返回完全一样：此时按第1学期合并，并在日志里写明，
 * 避免把同一批课重复算成上、下两个学期。
 */
function gradeSignature(list) {
    return list.map(function (g) { return g.course + "|" + g.score; }).sort().join(";");
}

async function fetchYearGrades(path, year, diag) {
    const up = await probeGradeApi(path, { xnm: year, xqm: "3" });
    const down = await probeGradeApi(path, { xnm: year, xqm: "12" });
    let A = up.ok ? up.grades : [], B = down.ok ? down.grades : [];
    if (A.length && B.length && gradeSignature(A) === gradeSignature(B)) {
        // 学期参数被忽略：再试两学期制的 2，仍一样就只能按第1学期收
        const alt = await probeGradeApi(path, { xnm: year, xqm: "2" });
        const C = alt.ok ? alt.grades : [];
        if (C.length && gradeSignature(C) !== gradeSignature(A)) {
            diag.push("学年 " + year + " 用 xqm=2 取到下学期 " + C.length + " 条");
            B = C;
        } else {
            diag.push("学年 " + year + " 学期参数无效，按第1学期合并 " + A.length + " 条");
            return { grades: A };
        }
    }
    return { grades: A.concat(B) };
}

/** 判断原始记录是否像成绩（有课程名 + 成绩/学分/绩点之一） */
function isGradeRecord(r) {
    if (!r || typeof r !== "object") return false;
    const hasCourse = r.kcmc || r.kcm || r.kkcmc || r.courseName;
    const hasScore = (r.cj !== undefined && r.cj !== null && r.cj !== "") ||
        r.zcj || r.zpcj || r.bfzcj || r.xscj || r.xf || r.jd;
    return !!(hasCourse && hasScore);
}

/** 正方成绩 JSON → 统一 GradeItem 列表（combo = 本次查询的学年，用于缺失学年时的兜底） */
function gradeItemsFromApi(items, combo) {
    const out = [];
    const comboXn = String((combo && combo.xnm) || "").trim();
    for (const r of items) {
        if (!isGradeRecord(r)) continue;
        const course = courseFromTitle(r.kcmc || r.kcm || r.kkcmc || r.courseName || "");
        if (!course) continue;
        const scoreRaw = String(
            r.cj ?? r.zcj ?? r.zpcj ?? r.bfzcj ?? r.xscj ?? r.cjmc ?? ""
        ).trim();
        if (!scoreRaw || scoreRaw === "null" || scoreRaw === "undefined") continue;
        // V58：记录里常没有 xnmc，此时若不给学年，term 会只剩「第1学期」，
        // 原生侧全部塞进「未标注学期」，看着就像「其他年份没数据」。用查询的学年补上。
        const xn = String(r.xnmc || r.xnm || r.xn || "").trim() || comboXn;
        // V59：成绩行普遍不带学期字段（或为空），此时由「本次查询的学期参数」盖章。
        // 教务在 xqm 为空时按第一学期处理，这也是「每个学年只有第1学期」的直接原因。
        let xq = termNoLabel(r.xqmmc || r.xqm || r.xq);
        if (!xq && combo && combo.xqm) xq = termNoLabel(combo.xqm);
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

/**
 * 合并去重。
 *
 * V58：键从「课程|成绩」改成「学期|课程|成绩」。
 * 旧键会把不同学期的同名同分课程（大学英语、体育、高等数学重修等）判成同一条并丢弃，
 * 也会让逐学年补全的结果互相覆盖——这是「只有大二上/大三上、其他年份没有数据」的第二成因。
 */
function gmerge(dst, src) {
    const gkey = g => String(g.term || "").trim() + "|" + g.course + "|" + g.score;
    const seen = new Set(dst.map(gkey));
    let added = 0;
    for (const g of src) {
        const k = gkey(g);
        if (seen.has(k)) continue;
        const term = String(g.term || "").trim();
        // 页面解析的条目经常没有学期：按「课程+成绩」认领已有条目，补上学期而不是再加一条
        const samePair = d => d.course === g.course && d.score === g.score;
        if (!term) {
            if (dst.some(d => samePair(d) && String(d.term || "").trim())) continue;
        } else {
            const hit = dst.find(d => samePair(d) && !String(d.term || "").trim());
            if (hit) {
                hit.term = term;
                seen.add(k);
                continue;
            }
        }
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
                const gs = gradeItemsFromApi(items, combo);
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
async function fetchGradesViaApi(knownTerms) {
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

    // 先探一次接口：只用来确认哪条路径能用，结果留作兜底（不直接并进主表，
    // 因为它不带学期，混进来会占掉「第1学期」的位置）
    let fallback = [];
    for (const p of candidates) {
        const r = await probeGradeApi(p, { xnm: "", xqm: "" });
        diag.push(p.split("/").pop().replace(/\?.*/, "") + " → " + r.status);
        if (r.ok && r.grades.length) {
            workingPath = p;
            fallback = r.grades;
            break;
        }
    }

    // 逐学年 × 逐学期补全。不做任何「够几条就停」的判断，
    // 连续 3 个学年都没有新增才认为到尽头（插班 / 延毕的年份在中间也不会被跳过）。
    if (workingPath) {
        let added = 0, idle = 0, tried = 0;
        for (const c of gradeTermCombos(knownTerms)) {
            if (tried >= 8 || idle >= 3) break;
            tried++;
            const r = await fetchYearGrades(workingPath, c.xnm, diag);
            const inc = gmerge(grades, r.grades);
            added += inc;
            idle = inc > 0 ? 0 : idle + 1;
            diag.push("学年 " + c.xnm + (inc > 0 ? " +" + inc : " 无"));
        }
        // 逐学年一条都没补进来（接口对 xnm/xqm 不认），才退回「整表」结果
        if (added === 0 && fallback.length) {
            gmerge(grades, fallback);
            diag.push("逐学年无结果，回退整表 " + grades.length + " 条");
        }
        diag.push("遍历补全 +" + added + " 条，共 " + grades.length + " 条");
    }
    return { grades: grades, diag: diag };
}

/** 供三合一复用：抓取成绩与考试，返回 {exams, grades, term, gradeDiag} */
async function collectGradeExam(knownTerms) {
    const term = pickTerm();
    const pageText = collectAllText();
    const diag = [];

    // ① 当前页可见文字（成绩页点导入时最可靠，保留原有能力）
    let grades = parseGradeCards(pageText);
    if (!grades.length) grades = parseGradeTable();
    if (grades.length) diag.push("页面文字 " + grades.length + " 条");

    // ② 后台接口（对齐课表/考试范式，教务首页也能拿到）——本次核心修改
    try {
        const api = await fetchGradesViaApi(knownTerms);
        const brief = api.diag.slice(0, 8).map(s => String(s).slice(0, 62));
        diag.push.apply(diag, brief);
        if (api.grades.length) {
            const added = gmerge(grades, api.grades);
            diag.push("后台合并 +" + added + " 条，成绩共 " + grades.length + " 条");
        }
        // 学期分布：排查「某个年级没有数据」时直接看这行
        const bucket = new Map();
        for (const g of grades) {
            const t = String(g.term || "未标注学期");
            bucket.set(t, (bucket.get(t) || 0) + 1);
        }
        diag.push("学期分布 " + [...bucket.entries()].map(([t, c]) => t + "×" + c).join(" , ").slice(0, 96));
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


// ==================== 解析函数 ====================

/**
 * 展开周次字符串："2-4周(双),7周,10-12周(单)" → [2,4,7,10,12]
 * (单) 保留奇数周，(双) 保留偶数周，全角逗号兼容
 */
function parseWeeks(weekStr) {
    if (!weekStr) return [];
    const groups = String(weekStr).replace(/，/g, ",").split(",");
    const weeks = [];
    for (const raw of groups) {
        const item = raw.trim();
        if (!item) continue;
        const rangeMatch = item.match(/(\d+)\s*-\s*(\d+)/);
        const singleMatch = item.match(/^(\d+)/);
        let start = 0, end = 0, matched = false;
        if (rangeMatch) {
            start = Number(rangeMatch[1]);
            end = Number(rangeMatch[2]);
            matched = true;
        } else if (singleMatch) {
            start = end = Number(singleMatch[1]);
            matched = true;
        }
        if (!matched) continue;
        const oddOnly = item.indexOf("(单)") !== -1;
        const evenOnly = item.indexOf("(双)") !== -1;
        for (let w = start; w <= end; w++) {
            if (oddOnly && w % 2 === 0) continue;
            if (evenOnly && w % 2 !== 0) continue;
            if (w >= 1 && w <= 30) weeks.push(w);
        }
    }
    return [...new Set(weeks)].sort((a, b) => a - b);
}

/**
 * 解析 sksj："星期二第9-10节{8周};星期六第3-4节{2-4周(双)}"
 * 返回 [{day, startSection, endSection, weeks}]；地点由 jxdd 按分号对齐
 */
function parseSksj(sksj) {
    const slots = [];
    if (!sksj) return slots;
    for (const seg of String(sksj).split(";")) {
        const m = seg.trim().match(/星期([一二三四五六日])\s*第\s*(\d+)\s*(?:-\s*(\d+))?\s*节\s*\{([^}]*)\}/);
        if (!m) continue;
        const day = DAY_MAP[m[1]];
        if (!day) continue;
        const start = Number(m[2]);
        const end = m[3] ? Number(m[3]) : start;
        const weeks = parseWeeks(m[4]);
        if (start < 1 || end < start || weeks.length === 0) continue;
        slots.push({ day, startSection: start, endSection: end, weeks });
    }
    return slots;
}

/**
 * 从选课记录构造拾光课程数组。
 * 返回 { courses, skippedEmpty, dropped }
 */
function buildCourses(items, xnmc, xqm) {
    const courses = [];
    const seen = new Set();
    let skippedEmpty = 0;
    const dropped = [];

    for (const raw of items) {
        const name = String(raw.kcmc || "").trim();
        if (!name) continue;
        // 只筛选所选学期的记录（xnm + xqm 双保险）
        if (xnmc && String(raw.xnmc || "") !== xnmc) continue;
        if (xqm && String(raw.xqm || "") !== xqm) continue;

        const slots = parseSksj(raw.sksj);
        if (slots.length === 0) {
            skippedEmpty++;
            continue;
        }

        const locations = String(raw.jxdd || "").split(";").map(s => s.trim());
        const teacher = String(raw.jsmc || "").trim();
        const credit = parseFloat(raw.xf);

        slots.forEach((slot, idx) => {
            const position = locations[idx] || locations[0] || "";
            const key = [name, slot.day, slot.startSection, slot.endSection,
                         slot.weeks.join(","), position].join("|");
            if (seen.has(key)) return;
            seen.add(key);
            const course = {
                name: name,
                teacher: teacher,
                position: position,
                day: slot.day,
                startSection: slot.startSection,
                endSection: slot.endSection,
                weeks: slot.weeks
            };
            if (!isNaN(credit) && credit > 0) course.credit = credit;
            courses.push(course);
        });
    }
    return { courses, skippedEmpty, dropped };
}

// ==================== 数据获取 ====================

/** 依次尝试：当前页面文本 → 网关相对路径 fetch → 双斜杠变体。全部失败返回 null。 */
async function obtainJson() {
    try {
        const text = document.body && document.body.innerText;
        if (text) {
            const j = JSON.parse(text);
            if (j && Array.isArray(j.items)) return j;
        }
    } catch (e) { /* 当前页不是 JSON，继续尝试 fetch */ }

    const paths = [GATEWAY_JSON_PATH,
                   GATEWAY_JSON_PATH.replace("jw.gdou.edu.cn/xkcx", "jw.gdou.edu.cn//xkcx")];
    for (const p of paths) {
        try {
            const resp = await fetch(p, { credentials: "include" });
            if (!resp.ok) continue;
            const j = JSON.parse(await resp.text());
            if (j && Array.isArray(j.items)) return j;
        } catch (e) { /* 下一个 */ }
    }
    return null;
}

/**
 * 把各种日期写法（2026/8/31、2026.8.31、2026年8月31日、2026-08-31 等）
 * 统一为 App 要求的 ISO 格式 "2026-08-31"；无法识别返回 null。
 * 关键：App 课表页会直接 LocalDate.parse 该字符串，格式不合规会闪退！
 */
function normalizeStartDate(value) {
    const m = String(value || "").match(/(\d{4})[-\/.年](\d{1,2})[-\/.月](\d{1,2})/);
    if (!m) return null;
    return m[1] + "-" + m[2].padStart(2, "0") + "-" + m[3].padStart(2, "0");
}

/**
 * 查询指定学期周次安排，取第 1 周日期作开学日期（失败返回 null，不影响主流程）
 */
async function fetchSemesterInfo(xnm, xqm) {
    const body = `xnm=${encodeURIComponent(xnm)}&xqm=${encodeURIComponent(xqm)}`;
    try {
        const resp = await fetch(GATEWAY_WEEK_PATH, {
            method: "POST",
            headers: {
                "accept": "application/json, text/javascript, */*; q=0.01",
                "Content-Type": "application/x-www-form-urlencoded;charset=UTF-8",
                "x-requested-with": "XMLHttpRequest"
            },
            body,
            credentials: "include"
        });
        if (!resp.ok) return null;
        const weeks = await resp.json();
        if (!Array.isArray(weeks) || weeks.length === 0) return null;
        const firstWeek = weeks.find(w => w && (String(w.zs) === "1" || String(w.zsmc) === "1")) || weeks[0];
        let startDate = null;
        if (firstWeek && typeof firstWeek === "object") {
            for (const f of ["zrq", "zcrq", "rq", "ksrq"]) {
                startDate = normalizeStartDate(firstWeek[f]);
                if (startDate) break;
            }
        } else if (firstWeek != null) {
            startDate = normalizeStartDate(firstWeek);
        }
        // 终极防线：只允许严格的 ISO 格式进入课表配置
        if (!/^\d{4}-\d{2}-\d{2}$/.test(startDate || "")) startDate = null;
        return { startDate, totalWeeks: weeks.length };
    } catch (e) {
        return null;
    }
}

// ==================== 交互 ====================

/** 白屏：清空页面显示的原始字符，避免用户看到大段 JSON */
/** 按学期分组并排序（新学期在前），返回 [{key, label, count}] */
function groupSemesters(items) {
    const map = new Map();
    for (const it of items) {
        const xnmc = String(it.xnmc || it.xnm || "未知学年");
        const xqm = String(it.xqm || "");
        const key = xnmc + "|" + xqm;
        if (!map.has(key)) map.set(key, { xnmc, xqm, count: 0 });
        map.get(key).count++;
    }
    const list = [...map.values()];
    list.sort((a, b) => {
        const ya = parseInt(a.xnmc, 10) || 0, yb = parseInt(b.xnmc, 10) || 0;
        if (ya !== yb) return yb - ya;
        return (TERM_ORDER[a.xqm] ?? 9) - (TERM_ORDER[b.xqm] ?? 9);
    });
    for (const g of list) {
        const term = TERM_MAP[g.xqm] || ("学期代码" + (g.xqm || "?"));
        g.label = `${g.xnmc}学年 ${term}（${g.count}条）`;
    }
    return list;
}

// ==================== 学业概览（合并版：导课表 + 学业数据） ====================
//
// 培养方案规则库（开发者硬编码，按「专业」匹配，不再写死单一专业）。
// 只有导入数据里解析出的专业命中规则时才显示方案要求；未命中则不展示，
// 避免给食品以外专业的用户显示错误要求。规则结构 = 培养方案工具/plan_rules.json。
// 新增专业：用桌面脚本 培养方案工具/解析培养方案.py 生成规则后追加到本数组。
const PLAN_RULES = [
    {
        major: "食品科学与工程",
        grade: "",
        totalCredits: 171,
        publicElective: 7,
        innovation: 7,
        modules: { "人文艺术类": 2, "大数据及信息技术类": 2, "外语拓展类": 1.5 },
        moduleNames: [
            "人文艺术类", "大数据及信息技术类", "外语拓展类", "科研与创新教育类",
            "科技文明与海洋科学类", "农业发展与生态文明类", "道德法律与经济管理类"
        ],
        moduleAliases: {
            "文学(人文)艺术类": "人文艺术类", "文学（人文）艺术类": "人文艺术类",
            "科研 与创新教育类": "科研与创新教育类"
        },
        source: "食品科学与工程专业人才培养方案.pdf"
    }
];

/** 数字归一化 */
function num(v) {
    const x = parseFloat(v);
    return isNaN(x) ? 0 : x;
}

/** 从选课记录里解析专业名 / 年级 / 学院（字段因接口而异，逐个尝试） */
function extractProfile(items) {
    let major = "", grade = "", college = "", studentId = "";
    for (const it of items) {
        // V57：学号（成绩/课表记录里的 xh 字段），成绩页要靠它算年级
        if (!studentId) {
            const sid = String(it.xh_id || it.xh || it.xsxh || it.studentId || "").trim();
            if (/^\d{8,20}$/.test(sid)) studentId = sid;
        }
        if (!major && (it.zymc || it.zy || it.major)) {
            major = String(it.zymc || it.zy || it.major).trim();
        }
        if (!college && (it.jgmc || it.kkxymc || it.college)) {
            college = String(it.jgmc || it.kkxymc || it.college).trim();
        }
        if (!grade && it.xnmc) {
            const m = String(it.xnmc).match(/(\d{4})/);
            if (m) grade = m[1];
        }
    }
    if (!studentId) {
        const m = String(collectAllText() || "").match(/学号[:：\s]*(\d{8,20})/);
        if (m) studentId = m[1];
    }
    return { major, grade, college, studentId };
}

/** 按专业匹配硬编码培养方案；未命中返回 matched:false（不写死任何专业） */
function matchPlan(profile) {
    if (!profile.major) return { matched: false, manual: false };
    for (const p of PLAN_RULES) {
        const gradeOk = !p.grade || p.grade === profile.grade;
        if (gradeOk && (profile.major === p.major || profile.major.indexOf(p.major) !== -1)) {
            return {
                major: p.major, grade: profile.grade, college: p.college || "",
                matched: true, manual: false,
                publicElective: p.publicElective, totalCredits: p.totalCredits,
                innovation: p.innovation, modules: p.modules || {},
                moduleNames: p.moduleNames || [], moduleAliases: p.moduleAliases || {},
                source: p.source || ""
            };
        }
    }
    return { major: profile.major, grade: profile.grade, matched: false, manual: false };
}

/** 逐条课程学分明细（供原生「课程」Tab 展示） */
function buildCourseCredits(items) {
    const seen = new Set();
    const list = [];
    for (const it of items) {
        const key = [it.xnmc, it.xqm, it.kcmc, it.jxb_id || it.jxbmc].join("|");
        if (seen.has(key)) continue;
        seen.add(key);
        const xn = String(it.xnmc || "");
        const xq = String(it.xqm || "");
        list.push({
            course: String(it.kcmc || "").trim(),
            code: String(it.kch || "").trim(),
            credit: num(it.xf),
            term: xn + " " + (TERM_MAP[xq] || termNoLabel(xq) || ("第" + xq + "学期")),
            xn: xn, xq: xq,
            nature: String(it.kcxzmc || "").trim(),
            category: String(it.kclbmc || "").trim(),
            module: String(it.kcgsmc || "").trim(),
            teacher: String(it.jsmc || "").trim(),
            place: String(it.jxdd || "").trim()
        });
    }
    list.sort((a, b) => {
        const ya = parseInt(a.xn, 10) || 0, yb = parseInt(b.xn, 10) || 0;
        if (ya !== yb) return yb - ya;
        return (TERM_ORDER[a.xq] ?? 9) - (TERM_ORDER[b.xq] ?? 9);
    });
    return list;
}

/** 公选学分统计（按模块，套培养方案别名与要求） */
function buildPublicCredits(courses, plan) {
    const alias = (plan && plan.moduleAliases) || {};
    const modMap = new Map();
    for (const r of courses) {
        let m = r.module;
        if (!m || m === "None" || m === "无") continue;
        m = alias[m] || m;
        modMap.set(m, (modMap.get(m) || 0) + r.credit);
    }
    const req = (plan && plan.modules) || {};
    const modules = [...modMap.entries()].sort((a, b) => b[1] - a[1]).map(([name, credit]) => ({
        name: name,
        credit: Number(credit.toFixed(1)),
        count: courses.filter(r => (alias[r.module] || r.module) === name).length,
        required: Object.prototype.hasOwnProperty.call(req, name) ? num(req[name]) : null
    }));
    for (const [name, c] of Object.entries(req)) {
        if (!modMap.has(name)) modules.push({ name: name, credit: 0, count: 0, required: num(c) });
    }
    const total = Number(courses.filter(r => r.module && r.module !== "None" && r.module !== "无")
        .reduce((s, r) => s + r.credit, 0).toFixed(1));
    return { total, count: modules.reduce((s, m) => s + m.count, 0), modules, plan };
}

/** 结构化概览（旧字段，向后兼容） */
function buildAcademicData(items, courses) {
    const total = courses.reduce((s, r) => s + r.credit, 0);
    const termMap = new Map();
    for (const r of courses) {
        const k = r.xn + "|" + r.xq;
        if (!termMap.has(k)) termMap.set(k, { xn: r.xn, xq: r.xq, credit: 0, count: 0 });
        const g = termMap.get(k);
        g.credit += r.credit;
        g.count++;
    }
    const terms = [...termMap.values()].sort((a, b) => {
        const ya = parseInt(a.xn, 10) || 0, yb = parseInt(b.xn, 10) || 0;
        if (ya !== yb) return yb - ya;
        return (TERM_ORDER[a.xq] ?? 9) - (TERM_ORDER[b.xq] ?? 9);
    });
    const gx = courses.filter(r => r.module && r.module !== "None" && r.module !== "无");
    const modMap = new Map();
    for (const r of gx) modMap.set(r.module, (modMap.get(r.module) || 0) + r.credit);
    const xx = courses.filter(r => r.nature === "限选");
    const zxrx = courses.filter(r => r.nature === "专业任选");
    const cx = courses.filter(r => r.category === "通识实践与创新训练");

    const sections = [];
    sections.push({
        title: "各学期学分",
        lines: terms.map(t =>
            `${t.xn} ${TERM_MAP[t.xq] || ("学期" + t.xq)}：${t.credit.toFixed(1)} 分（${t.count} 门）`)
    });
    sections.push({
        title: `公选课（校公选模块）：${gx.length} 门 ${gx.reduce((s, r) => s + r.credit, 0).toFixed(1)} 分`,
        lines: [...modMap.entries()].sort((a, b) => b[1] - a[1])
            .map(([m, c]) => `- ${m}：${c.toFixed(1)} 分`)
    });
    sections.push({
        title: "限选 / 专业任选",
        lines: [
            `限选课：${xx.length} 门 ${xx.reduce((s, r) => s + r.credit, 0).toFixed(1)} 分`,
            `专业任选：${zxrx.length} 门 ${zxrx.reduce((s, r) => s + r.credit, 0).toFixed(1)} 分`
        ]
    });
    sections.push({
        title: "创新实践类（通识实践与创新训练）",
        lines: [`${cx.length} 门 ${cx.reduce((s, r) => s + r.credit, 0).toFixed(1)} 分`]
    });
    return {
        savedAt: new Date().toLocaleString("zh-CN", { hour12: false }),
        summary: [`课程 ${courses.length} 门 · 总学分 ${total.toFixed(1)}`],
        sections: sections
    };
}

/** 结构化数据 → 弹窗文本分页 */
function buildAcademicPages(data) {
    const lines = [];
    lines.push("【学业概览】基于全部选课记录");
    lines.push(...data.summary);
    lines.push("");
    for (const s of data.sections) {
        lines.push("▸ " + s.title);
        lines.push(...s.lines);
        lines.push("");
    }
    lines.push("数据已同步到「学业概览」页（主界面）。");
    const text = lines.join("\n");
    const pages = [];
    for (let i = 0; i < text.length; i += 500) pages.push(text.slice(i, i + 500));
    return pages;
}

/** 保存完整学业报告到 App（原生「学业概览」页消费）；成绩/考试留空由专门入口抓取 */
async function showAcademicOverview(items, bridgeP, bridge) {
    try {
        const courses = buildCourseCredits(items);
        const profile = extractProfile(items);
        const plan = matchPlan(profile);
        const data = buildAcademicData(items, courses);
        // 学期下拉选项（驱动成绩/考试页换学期）
        const termMap = new Map();
        for (const c of courses) {
            const k = c.xn + "|" + c.xq;
            if (!termMap.has(k)) termMap.set(k, { xn: c.xn, xqm: c.xq, label: c.term });
        }
        const terms = [...termMap.values()];
        // V50：本入口（课表选择页里的「导入各学期课表」）只负责个人各学期课表。
        // 成绩 / 考试 / 空教室等数据请走首页右上角「数据中心」（那里会注入
        // window.__sgSyncModules，由用户逐项勾选）。没有这个对象 = 从课表选择页进来。
        const courseOnlyEntry = !window.__sgSyncModules;

        // 三合一：数据中心勾了「考试日程与成绩」时，顺带抓考试 + 成绩（失败不阻断课表导入）
        let exams = [], grades = [], geTerm = null;
        if (!courseOnlyEntry) try {
            bridge.showToast("课表已就绪，正在同步考试与成绩…");
            // 选课记录里已经有全部学期，直接交给成绩抓取当「要查哪些学年」的清单
            const ge = await collectGradeExam(terms);
            exams = ge.exams || [];
            grades = ge.grades || [];
            geTerm = ge.term;
            // 用考试/成绩页读到的学期补齐 terms（若选课记录里没有）
            if (geTerm && geTerm.xn) {
                const k = geTerm.xn + "|" + geTerm.xqm;
                if (!terms.some(t => (t.xn + "|" + t.xqm) === k)) {
                    terms.push({ xn: geTerm.xn, xqm: geTerm.xqm, label: geTerm.label });
                }
            }
        } catch (e) { /* 抓取失败不影响课表与学业概览 */ }

        // 完整报告：课表/学业/考试/成绩一次写入（按顶层 key 合并，不覆盖排名）
        // V42：只勾「考试日程与成绩」时，不再把课程/学分相关字段写进报告。
        // 否则学业概览里的课程学分、公选列表会跟着更新，看起来像「同时导入了课表」。
        const wantCourse = !(window.__sgSyncModules && window.__sgSyncModules.course === false);
        const report = {
            savedAt: data.savedAt,
            terms: terms
        };
        if (wantCourse) {
            report.summary = data.summary;
            report.sections = data.sections;
            report.courses = courses;
            report.profile = profile;
            report.publicCredits = buildPublicCredits(courses, plan);
        }
        if (exams.length) report.exams = exams.map(e => Object.assign({ term: e.term || (geTerm && geTerm.label) || "" }, e));
        if (grades.length) report.grades = { list: grades.map(g => Object.assign({ term: g.term || (geTerm && geTerm.label) || "" }, g)) };

        // 注意：saveAcademicReport 只在 Promise 桥上；按顶层 key 合并，不覆盖排名。
        // V50：只要本次写了任一顶层 key 就要保存——课表选择页那条路没有 examGrade，
        // 若沿用旧条件，课程学分 / 公选学分这些「课表侧」字段会一起丢掉。
        const wantExamGrade = !!window.__sgSyncModules && window.__sgSyncModules.examGrade !== false;
        if ((wantCourse || wantExamGrade) && bridgeP && typeof bridgeP.saveAcademicReport === "function") {
            await bridgeP.saveAcademicReport(JSON.stringify(report));
        }
        const parts = [`${courses.length} 门课`];
        if (exams.length) parts.push(`考试 ${exams.length} 场`);
        if (grades.length) parts.push(`成绩 ${grades.length} 条`);
        bridge.showToast(`学业数据已同步：${parts.join(" / ")}`);
    } catch (e) { /* 概览失败不阻断导入 */ }
}


// ==================== 主流程 ====================

async function runImportFlow() {
    const bridge = window.shiguangBridge;
    const bridgeP = window.shiguangBridgePromise;
    if (!bridge || !bridgeP) return;

    // 数据同步中心驱动：跳过确认/学期/校区弹窗，直接用默认项；失败时立即回传，避免前端一直读条
    const AUTO = !!window.__sgSyncAuto;
    const SKIP_COURSES = !!window.__sgSyncSkipCourses;
    const MODULES = window.__sgSyncModules || null;

    // 1. 获取选课记录 JSON
    bridge.showToast("正在读取选课记录…");
    const data = await obtainJson();
    if (!data) {
        if (AUTO) {
            window.__sgLastTaskOk = false;
            bridge.showToast("未获取到课表数据，请确认已登录教务系统");
            try { bridge.notifyTaskCompletion(); } catch (e) {}
            return;
        }
        await bridgeP.showAlert(
            "未获取到课表数据",
            "当前页面没有选课记录 JSON，接口请求也失败了。\n\n" +
            "请先在本页面完成统一身份认证登录（可用企业微信扫码），" +
            "登录成功后页面会显示课表数据，再点击底部「执行导入」。",
            "我知道了"
        );
        return;
    }
    const items = data.items;
    bridge.showToast(`已读取 ${items.length} 条选课记录`);

    // 1.3 学业概览（学分/公选/限选/创新 + 课程学分明细 + 培养方案匹配）
    await showAcademicOverview(items, bridgeP, bridge);

    // 1.4 确认窗：确认 = 继续导入，取消 = 退回前一页
    let confirmed = 0;
    if (!AUTO) {
        try {
            confirmed = await bridgeP.showSingleSelection(
                "确认导入",
                JSON.stringify(["确认导入", "取消"]),
                0
            );
        } catch (e) { confirmed = -1; }
        if (confirmed !== 0) {
            bridge.showToast("已取消导入，返回上一页。");
            try { history.back(); } catch (e2) { /* 无法后退时留在原地 */ }
            return;
        }
    }

    // 1.5 选择校区作息（阳江校区使用错峰作息）
    let activeTimeSlots = TimeSlots;
    if (!AUTO) {
        try {
            const campusIdx = await bridgeP.showSingleSelection(
                "选择校区作息",
                JSON.stringify(["湛江主校区（默认作息）", "阳江校区（错峰作息）"]),
                0
            );
            if (campusIdx === 1) {
                activeTimeSlots = TimeSlotsYangjiang;
                bridge.showToast("已选择阳江校区错峰作息。");
            }
        } catch (e) { /* 弹窗失败时按主校区处理 */ }
    }

    // 2. 选择学期（默认最新学期）
    const semesters = groupSemesters(items);
    const semIndex = AUTO ? 0 : await bridgeP.showSingleSelection(
        "选择要导入的学期",
        JSON.stringify(semesters.map(g => g.label)),
        0
    );
    if (!AUTO && (semIndex === null || semIndex === -1)) {
        bridge.showToast("未选择学期，导入已取消。");
        return;
    }
    const chosen = semesters[semIndex];

    // 3. 解析课程
    const { courses, skippedEmpty } = buildCourses(items, chosen.xnmc, chosen.xqm);
    if (courses.length === 0) {
        if (AUTO) {
            window.__sgLastTaskOk = false;
            bridge.showToast("没有可导入的课程，请确认所选学期有上课时间");
            try { bridge.notifyTaskCompletion(); } catch (e) {}
            return;
        }
        await bridgeP.showAlert("没有可导入的课程",
            `所选学期「${chosen.label}」的记录都没有上课时间（sksj 为空）。`,
            "我知道了");
        return;
    }

    // 4. 汇总提示（确认已在弹窗完成）

    // 5. 查询开学日期（失败不影响导入）
    const semInfo = await fetchSemesterInfo(String(chosen.xnmc).split("-")[0], chosen.xqm);
    const maxWeek = courses.reduce((m, c) => Math.max(m, ...c.weeks), 0);
    const config = {
        semesterStartDate: semInfo ? semInfo.startDate : null,
        semesterTotalWeeks: Math.max(maxWeek, semInfo ? semInfo.totalWeeks : 20)
    };

    // 6. 保存课程（同步中心未勾选「课程表」时跳过）
    if (!SKIP_COURSES) {
        try {
            const ok = await bridgeP.saveImportedCourses(JSON.stringify(courses));
            if (ok !== true) {
                bridge.showToast("课程保存未成功，请查看日志。");
                return;
            }
        } catch (error) {
            bridge.showToast("课程保存失败: " + error.message);
            return;
        }
    }

    // 7. 保存课表配置与作息
    if (!SKIP_COURSES) try {
        await bridgeP.saveCourseConfig(JSON.stringify(config));
        let msg = `课表配置已更新！总周数：${config.semesterTotalWeeks}周。`;
        if (config.semesterStartDate) msg += ` 开学日期：${config.semesterStartDate}`;
        bridge.showToast(msg);
    } catch (error) {
        bridge.showToast("课表配置保存失败: " + error.message);
    }
    // V42：作息也属于课表数据，未勾选「课程表」时不写入，避免顺手改掉课表节次时间
    if (!SKIP_COURSES) try {
        await bridgeP.savePresetTimeSlots(JSON.stringify(activeTimeSlots));
    } catch (error) { /* 作息导入失败不阻断 */ }

    // 8. 一体化导入：课程等数据完成后，顺带导入当天区间（前后 7 天）空教室。
    //    今天已有空教室数据时由 gdou_emptyroom 弹窗询问，避免每次重复等 1 分钟。
    if (window.__sgCombinedImport && typeof window.__sgRunEmptyRoomImport === "function") {
        try {
            const now = new Date();
            const p2 = v => (v < 10 ? "0" : "") + v;
            const today = now.getFullYear() + "-" + p2(now.getMonth() + 1) + "-" + p2(now.getDate());
            await window.__sgRunEmptyRoomImport({
                combined: true,
                date: today,
                cachePolicy: "auto",
                todayExists: !!window.__sgEmptyRoomTodayExists,
                term: {
                    xnm: String(chosen.xnmc || "").slice(0, 4),
                    xqm: String(chosen.xqm || "3"),
                    xqh_id: "1",
                    cdlb_id: ""
                }
            });
        } catch (e) {
            bridge.showToast("空教室同步失败，不影响课程导入：" + (e && e.message ? e.message : e));
        }
    }

    window.__sgLastTaskOk = true;
    bridge.showToast(SKIP_COURSES
        ? "考试与成绩已同步。"
        : `导入完成！共 ${courses.length} 个时间段，可回到课表查看。`);
    bridge.notifyTaskCompletion();
}

runImportFlow();

})();
