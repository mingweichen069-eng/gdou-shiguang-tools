/**
 * 广东海洋大学 · 企业微信网关同步（选课记录版）
 * @date 2026-11-29
 * @author GDou Student（基于拾光课程表社区 GDOU_01 适配器思路，Apache-2.0）
 * @version 1.3
 *
 * 与官方 GDOU_01（直连教务 PC 接口）互补：
 *   本适配器走学校 WebVPN 网关（wfw.gdou.edu.cn）读取「选课记录」接口，
 *   数据源为手机端可用的 xkmdcx 接口，时间信息在 sksj 字段中（一门课多个时段用分号分隔）。
 *
 * 使用前提：在当前页面完成统一身份认证登录（支持企业微信扫码），然后点击 App 底部
 * 「执行导入」按钮运行本脚本。脚本不读取、不保存任何学号/姓名/证件号等个人身份字段。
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
function whiteout() {
    try {
        const style = document.createElement("style");
        style.textContent = "html,body{background:#ffffff !important;margin:0 !important}";
        (document.head || document.documentElement).appendChild(style);
        document.body.innerHTML = "";
    } catch (e) { /* 白屏失败不影响导入 */ }
}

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

// ==================== 学业概览 ====================

/** 抓取网关页面并把 HTML 转成纯文本（失败返回 null） */
async function fetchPageText(path) {
    try {
        const resp = await fetch(path, { credentials: "include" });
        if (!resp.ok) return null;
        let html = await resp.text();
        html = html.replace(/<script[\s\S]*?<\/script>/gi, " ")
                   .replace(/<style[\s\S]*?<\/style>/gi, " ")
                   .replace(/<[^>]+>/g, "\n")
                   .replace(/&nbsp;/g, " ");
        const text = html.split("\n").map(s => s.trim())
                         .filter(Boolean).join("\n");
        return text.length > 50 ? text : null;
    } catch (e) {
        return null;
    }
}

/**
 * 在隐藏 iframe 里真实加载教务手机版页面（同源可读取），
 * 轮询等待 Angular 渲染出数据后返回页面文本（失败/超时返回 null）。
 */
function renderPageText(path, markers, timeoutMs) {
    const limit = timeoutMs || 12000;
    return new Promise(resolve => {
        try {
            const f = document.createElement("iframe");
            f.style.cssText =
                "position:fixed;left:-9999px;top:0;width:1100px;height:800px;border:0;";
            let done = false;
            const finish = txt => {
                if (done) return;
                done = true;
                try { if (f.parentNode) f.parentNode.removeChild(f); } catch (e) {}
                resolve(txt && txt.length > 50 ? txt : null);
            };
            f.onload = () => {
                const start = Date.now();
                const poll = setInterval(() => {
                    try {
                        const doc = f.contentDocument;
                        const t = (doc && doc.body && doc.body.innerText) || "";
                        if (markers.some(m => t.indexOf(m) !== -1)) {
                            clearInterval(poll);
                            finish(t);
                        } else if (Date.now() - start > limit) {
                            clearInterval(poll);
                            finish(t);
                        }
                    } catch (e) {
                        clearInterval(poll);
                        finish(null);
                    }
                }, 300);
            };
            f.onerror = () => finish(null);
            f.src = path;
            (document.body || document.documentElement).appendChild(f);
            setTimeout(() => finish(null), limit + 6000);
        } catch (e) {
            resolve(null);
        }
    });
}

/** 解析学分及退课情况页文本 → 毕业要求/已获得学分 */
function parseCreditSummary(text) {
    const t = String(text || "").replace(/\s+/g, "");
    const req = t.match(/最低修读要求学分是(\d+(?:\.\d+)?)分/);
    const inno = t.match(/创新创业实践学分(\d+(?:\.\d+)?)分/);
    const got = t.match(/已获得(\d+(?:\.\d+)?)学分/);
    const sel = t.match(/共选修了(\d+(?:\.\d+)?)学分/);
    if (!req && !got) return null;
    return {
        required: req ? parseFloat(req[1]) : null,
        innovationRequired: inno ? parseFloat(inno[1]) : null,
        earned: got ? parseFloat(got[1]) : null,
        selected: sel ? parseFloat(sel[1]) : null
    };
}

/** 解析考试查询页文本 → [{name, time, loc}]（过滤无安排的） */
function parseExamList(text) {
    const lines = String(text || "").split("\n").map(s => s.trim());
    const exams = [];
    for (let i = 0; i < lines.length; i++) {
        if (/^考试时间：/.test(lines[i]) && lines[i].indexOf("无") === -1) {
            const time = lines[i].slice(5).trim();
            const loc = String(lines[i + 1] || "").replace(/^考试地点：/, "").trim();
            let name = "";
            for (let j = i - 1; j >= 0; j--) {
                const s = lines[j];
                if (s && !/^考试(时间|地点)：/.test(s)) { name = s; break; }
            }
            exams.push({ name, time, loc: loc === "无" ? "" : loc });
        }
    }
    // 过滤未渲染的模板占位符与无效条目，并按时间排序
    const valid = exams.filter(e =>
        e.name.indexOf("{{") === -1 && /\d{4}-\d{2}-\d{2}/.test(e.time));
    valid.sort((a, b) => a.time.localeCompare(b.time));
    return valid;
}

/** 解析成绩页文本 → 加权绩点统计（成绩：x → 学分：x → 绩点：x 三连行） */
function parseGradeStats(text) {
    const lines = String(text || "").split("\n").map(s => s.trim());
    let credits = 0, points = 0, fail = 0, n = 0;
    for (let i = 0; i < lines.length; i++) {
        const m = lines[i].match(/^成绩：([\d.]+)$/);
        if (!m) continue;
        const score = parseFloat(m[1]);
        const cr = parseFloat(String(lines[i + 1] || "").replace("学分：", ""));
        const gp = parseFloat(String(lines[i + 2] || "").replace("绩点：", ""));
        if (!isNaN(cr) && cr > 0 && !isNaN(gp)) {
            credits += cr;
            points += gp * cr;
            n++;
            if (score < 60) fail++;
        }
    }
    if (!credits) return null;
    return { gpa: points / credits, credits, fail, count: n };
}

/**
 * 从选课记录聚合学业信息（不读取任何个人身份字段）：
 * 总学分、按学期学分、公选课模块明细、限选/专业任选学分、创新实践类学分。
 * 返回多页文本（每页 ≤500 字符，适配原生弹窗容量）。
 */
function buildAcademicOverview(items) {
    // 按学期+课程名+教学班去重（防止重名记录重复计分）
    const seen = new Set();
    const recs = [];
    for (const it of items) {
        const key = [it.xnmc, it.xqm, it.kcmc, it.jxb_id || it.jxbmc].join("|");
        if (seen.has(key)) continue;
        seen.add(key);
        recs.push(it);
    }

    const xf = r => {
        const v = parseFloat(r.xf);
        return isNaN(v) ? 0 : v;
    };
    const total = recs.reduce((s, r) => s + xf(r), 0);
    const lines = [];

    lines.push(`【学业概览】基于全部选课记录`);
    lines.push(`课程 ${recs.length} 门 · 总学分 ${total.toFixed(1)}`);
    lines.push("");

    // 按学期
    const termMap = new Map();
    for (const r of recs) {
        const xn = String(r.xnmc || "未知学年");
        const xq = String(r.xqm || "");
        const k = xn + "|" + xq;
        if (!termMap.has(k)) termMap.set(k, { xn, xq, credit: 0, count: 0 });
        const g = termMap.get(k);
        g.credit += xf(r);
        g.count++;
    }
    const terms = [...termMap.values()].sort((a, b) => {
        const ya = parseInt(a.xn, 10) || 0, yb = parseInt(b.xn, 10) || 0;
        if (ya !== yb) return yb - ya;
        return (TERM_ORDER[a.xq] ?? 9) - (TERM_ORDER[b.xq] ?? 9);
    });
    lines.push("▸ 各学期学分");
    for (const t of terms) {
        const term = TERM_MAP[t.xq] || ("学期" + t.xq);
        lines.push(`  ${t.xn} ${term}：${t.credit.toFixed(1)} 分（${t.count} 门）`);
    }
    lines.push("");

    // 公选课模块（学校认定的模块归属在 kcgsmc 字段）
    const gx = recs.filter(r => {
        const g = String(r.kcgsmc || "").trim();
        return g && g !== "None" && g !== "无";
    });
    const gxTotal = gx.reduce((s, r) => s + xf(r), 0);
    lines.push(`▸ 公选课（校公选模块）：${gx.length} 门 ${gxTotal.toFixed(1)} 分`);
    const modMap = new Map();
    for (const r of gx) {
        const m = String(r.kcgsmc).trim();
        modMap.set(m, (modMap.get(m) || 0) + xf(r));
    }
    for (const [m, c] of [...modMap.entries()].sort((a, b) => b[1] - a[1])) {
        lines.push(`  - ${m}：${c.toFixed(1)} 分`);
    }
    lines.push("");

    // 限选 / 专业任选
    const xx = recs.filter(r => String(r.kcxzmc || "") === "限选");
    const zxrx = recs.filter(r => String(r.kcxzmc || "") === "专业任选");
    lines.push(`▸ 限选课：${xx.length} 门 ${xx.reduce((s, r) => s + xf(r), 0).toFixed(1)} 分`);
    lines.push(`▸ 专业任选：${zxrx.length} 门 ${zxrx.reduce((s, r) => s + xf(r), 0).toFixed(1)} 分`);
    lines.push("");

    // 创新实践类
    const cx = recs.filter(r => String(r.kclbmc || "") === "通识实践与创新训练");
    lines.push(`▸ 创新实践类（通识实践与创新训练）：${cx.length} 门 ${cx.reduce((s, r) => s + xf(r), 0).toFixed(1)} 分`);
    lines.push("");
    lines.push("接下来：毕业缺口 → 绩点 → 考试安排。");

    const text = lines.join("\n");
    const pages = [];
    for (let i = 0; i < text.length; i += 500) pages.push(text.slice(i, i + 500));
    return pages;
}

/** 逐页弹出学业概览（选课记录统计 + 毕业缺口 + 绩点 + 考试安排） */
async function showAcademicOverview(items, bridgeP, bridge) {
    const pages = buildAcademicOverview(items);
    const push = (text) => {
        for (let i = 0; i < text.length; i += 500) pages.push(text.slice(i, i + 500));
    };

    // 并发抓取（隐藏 iframe 真实渲染页面后读取文本）：
    // 学分及退课情况页（毕业要求）、考试页、成绩页
    bridge && bridge.showToast("正在统计毕业缺口 / 绩点 / 考试安排…");
    const [creditText, examText, gradeText] = await Promise.all([
        renderPageText(GATEWAY_CREDIT_PATH, ["修读要求学分", "已获得"]),
        renderPageText(GATEWAY_EXAM_PATH, ["考试时间"]),
        (async () => {
            for (const p of GATEWAY_GRADE_PATHS) {
                const t = await renderPageText(p, ["绩点"]);
                if (t && /成绩/.test(t)) return t;
            }
            return null;
        })()
    ]);

    // 毕业缺口（官方学分页优先，创新类已修按选课记录统计）
    const credit = creditText ? parseCreditSummary(creditText) : null;
    if (credit) {
        const cx = items.filter(r => String(r.kclbmc || "") === "通识实践与创新训练");
        const cxGot = cx.reduce((s, r) => {
            const v = parseFloat(r.xf);
            return s + (isNaN(v) ? 0 : v);
        }, 0);
        const L = ["【毕业进度】（教务学分页）"];
        if (credit.required != null && credit.earned != null) {
            const gap = Math.max(0, credit.required - credit.earned);
            L.push(`毕业要求 ${credit.required} 分 · 已获得 ${credit.earned} 分`,
                   `→ 还差 ${gap.toFixed(1)} 分即可达到毕业要求`);
        }
        if (credit.selected != null) L.push(`已选修（含在读）${credit.selected} 分`);
        if (credit.innovationRequired != null) {
            const igap = Math.max(0, credit.innovationRequired - cxGot);
            L.push(``,
                   `创新创业要求 ${credit.innovationRequired} 分 · 创新类已修 ${cxGot.toFixed(1)} 分`,
                   igap > 0 ? `→ 还差 ${igap.toFixed(1)} 分` : `→ 已达标 ✓`);
        }
        push(L.join("\n"));
    }

    // 绩点
    const grade = gradeText ? parseGradeStats(gradeText) : null;
    if (grade) {
        push(`【加权绩点】\n` +
             `按 ${grade.count} 门有成绩课程、共 ${grade.credits.toFixed(1)} 学分计算：\n` +
             `平均绩点 ${grade.gpa.toFixed(2)}` +
             (grade.fail ? `\n不及格 ${grade.fail} 门（建议尽快重修）` : `\n暂无不及格课程 ✓`));
    }

    // 考试安排
    const exams = examText ? parseExamList(examText) : null;
    if (exams && exams.length) {
        push(`【考试安排】（教务考试查询）`);
        push(exams.map(e =>
            `• ${e.name}\n  时间：${e.time}${e.loc ? `\n  地点：${e.loc}` : ""}`
        ).join("\n"));
    } else if (examText) {
        push(`【考试安排】当前学期暂无已安排的考试。`);
    }

    // 逐页弹出（每页 ≤500 字符，避免原生弹窗截断）
    try {
        for (let i = 0; i < pages.length; i++) {
            const last = i === pages.length - 1;
            await bridgeP.showAlert(
                "学业概览" + (pages.length > 1 ? `（${i + 1}/${pages.length}）` : ""),
                pages[i],
                last ? "继续" : "下一页"
            );
        }
    } catch (e) { /* 概览失败不阻断导入 */ }
}

// ==================== 主流程 ====================

async function runImportFlow() {
    const bridge = window.shiguangBridge;
    const bridgeP = window.shiguangBridgePromise;
    if (!bridge || !bridgeP) return;

    // 1. 获取选课记录 JSON
    bridge.showToast("正在读取选课记录…");
    const data = await obtainJson();
    if (!data) {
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

    // 1.2 白屏：登录完成且已取到数据，把页面上显示的原始字符全部替换为空白
    whiteout();

    // 1.3 学业概览（学分/公选/限选/创新 + 毕业缺口 + 绩点 + 考试安排）
    await showAcademicOverview(items, bridgeP, bridge);

    // 1.4 确认窗：确认 = 继续导入，取消 = 退回前一页
    let confirmed = 0;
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

    // 1.5 选择校区作息（阳江校区使用错峰作息）
    let activeTimeSlots = TimeSlots;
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

    // 2. 选择学期（默认最新学期）
    const semesters = groupSemesters(items);
    const semIndex = await bridgeP.showSingleSelection(
        "选择要导入的学期",
        JSON.stringify(semesters.map(g => g.label)),
        0
    );
    if (semIndex === null || semIndex === -1) {
        bridge.showToast("未选择学期，导入已取消。");
        return;
    }
    const chosen = semesters[semIndex];

    // 3. 解析课程
    const { courses, skippedEmpty } = buildCourses(items, chosen.xnmc, chosen.xqm);
    if (courses.length === 0) {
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

    // 6. 保存课程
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

    // 7. 保存课表配置与作息
    try {
        await bridgeP.saveCourseConfig(JSON.stringify(config));
        let msg = `课表配置已更新！总周数：${config.semesterTotalWeeks}周。`;
        if (config.semesterStartDate) msg += ` 开学日期：${config.semesterStartDate}`;
        bridge.showToast(msg);
    } catch (error) {
        bridge.showToast("课表配置保存失败: " + error.message);
    }
    try {
        await bridgeP.savePresetTimeSlots(JSON.stringify(activeTimeSlots));
    } catch (error) { /* 作息导入失败不阻断 */ }

    bridge.showToast(`导入完成！共 ${courses.length} 个时间段，可回到课表查看。`);
    bridge.notifyTaskCompletion();
}

runImportFlow();

})();
