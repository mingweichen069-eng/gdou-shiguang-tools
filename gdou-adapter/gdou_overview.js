/**
 * 广东海洋大学 · 学业概览（免导入查询）
 * @date 2026-11-29
 * @author GDou Student（基于拾光课程表社区 GDOU_01 适配器思路，Apache-2.0）
 * @version 2.0
 *
 * 与「广海·企业微信网关同步」共用数据源，但只查询不导入：
 * 选择本适配器 → 登录网关（企业微信扫码）→ 点「执行导入」→
 * 在 WebView 内直接呈现「成绩 / 考试 / 公选学分」三个标签页
 * （布局对齐参考界面 55555 文件夹截图），同时把结构化数据经
 * saveAcademicReport 桥写入应用，原生「学业概览」页随时可看。
 * 脚本不读取、不保存任何学号/姓名/证件号等个人身份字段，也不修改课表。
 */

(function () {

// ==================== 常量 ====================

const GATEWAY_JSON_PATH =
    "/https://jw.gdou.edu.cn/xkcx/xkmdcx_cxXkmdcxIndex.html" +
    "?doType=query&gnmkdm=N255010&xnm=&xqm=&kzlx=ck" +
    "&queryModel.showCount=1000&queryModel.sortName=xnmc";

// 成绩候选：正方标准个人成绩接口 + 移动版页面（用于接口自动发现兜底）
const GRADE_API_PATHS = [
    "/https://jw.gdou.edu.cn/cjcx/xscjcx_cxXsgrcjmdx.html" +
        "?doType=query&gnmkdm=N305005&queryModel.showCount=1000",
    "https://jw.gdou.edu.cn/cjcx/xscjcx_cxXsgrcjmdx.html" +
        "?doType=query&gnmkdm=N305005&queryModel.showCount=1000",
    "/https://jw.gdou.edu.cn/cjcx/xscjcx_cxXsgrcj.html?gnmkdm=N305005"
];
const GRADE_PAGE_PATHS = [
    "/https://jw.gdou.edu.cn/pkmdgl/cjmdglMobile_cxCjmdglIndex.html?hasHeader=true",
    "/https://jw.gdou.edu.cn/pkmdgl/cjmdglMobile_cxXscjmdglIndex.html?hasHeader=true"
];

// 考试候选：正方标准学生考试安排接口 + 移动版页面
const EXAM_API_PATHS = [
    "/https://jw.gdou.edu.cn/xsapx/xsapx_cxXsksapIndex.html" +
        "?doType=query&gnmkdm=N355106&queryModel.showCount=200",
    "https://jw.gdou.edu.cn/xsapx/xsapx_cxXsksapIndex.html" +
        "?doType=query&gnmkdm=N355106&queryModel.showCount=200"
];
const EXAM_PAGE_PATHS = [
    "/https://jw.gdou.edu.cn/pkmdgl/ksmdglMobile_cxKsmdglIndex.html?hasHeader=true"
];

// 学分及退课情况页（页面文本含培养方案要求总学分，用于公选学分进度兜底）
const GATEWAY_CREDIT_PATH =
    "/https://jw.gdou.edu.cn/xkcx/xkmdcx_cxXkxfhtqkIndex.html" +
    "?gnmkdm=N255076&layout=default&hasHeader=true";

const TERM_MAP = { "3": "第1学期", "12": "第2学期", "16": "第3学期" };
const TERM_ORDER = { "3": 0, "12": 1, "16": 2 };

/**
 * 培养方案规则（本地配置，按专业关键字匹配）。
 * 不同专业培养方案不一样，这里按「专业名称关键字 + 年级」维护要求值；
 * 匹配不到时「方案要求」显示 “—”，一切以本人培养方案为准。
 * 维护方法见 文档/培养方案差异化方案.md
 */
const PLAN_RULES = [
    {
        major: "食品科学与工程",        // 专业名称（完整名或唯一关键字）
        grade: "",                     // 年级（如 "2024"），留空表示任意年级
        totalCredits: 166,             // 毕业要求总学分
        publicElective: 12,            // 公选课要求学分
        modules: {},                   // 公选模块要求，如 {"人文社科类":4}
        innovation: 4                  // 创新创业实践要求学分
    }
];

// ==================== 白屏（构建脚本会替换为空实现） ====================
function whiteout() {
    try {
        const style = document.createElement("style");
        style.textContent = "html,body{background:#ffffff !important;margin:0 !important}";
        (document.head || document.documentElement).appendChild(style);
        document.body.innerHTML = "";
    } catch (e) { /* 白屏失败不影响查询 */ }
}

// ==================== 基础工具 ====================

function num(v) {
    const x = parseFloat(v);
    return isNaN(x) ? 0 : x;
}

/** 通用回包解析：只要 items 数组 */
function parseItems(text) {
    const s = String(text || "");
    const a = s.indexOf("{"), b = s.lastIndexOf("}");
    if (a === -1 || b <= a) return null;
    try {
        const j = JSON.parse(s.slice(a, b + 1));
        if (j && Array.isArray(j.items)) return j;
    } catch (e) { }
    return null;
}

/** 多路径请求：POST(表单)/GET 依次尝试，返回首个 items 回包 */
async function fetchItems(paths, params) {
    const body = params ? Object.keys(params)
        .map(k => k + "=" + encodeURIComponent(params[k])).join("&") : null;
    for (const p of paths) {
        for (const method of ["POST", "GET"]) {
            try {
                const opt = { method: method, credentials: "include" };
                if (method === "POST" && body !== null) {
                    opt.headers = {
                        "accept": "application/json, text/javascript, */*; q=0.01",
                        "Content-Type": "application/x-www-form-urlencoded;charset=UTF-8",
                        "x-requested-with": "XMLHttpRequest"
                    };
                    opt.body = body;
                }
                const resp = await fetch(p, opt);
                if (!resp.ok) continue;
                const j = parseItems(await resp.text());
                if (j && j.items.length > 0) return j;
            } catch (e) { /* 下一个 */ }
        }
    }
    return null;
}

/** 从移动版 Angular 页面自动发现数据接口并请求（gdou_probe 思路的生产版） */
async function discoverAndFetch(pagePaths, params) {
    for (const pageUrl of pagePaths) {
        let srcs = [];
        try {
            const resp = await fetch(pageUrl, { credentials: "include" });
            if (!resp.ok) continue;
            const html = await resp.text();
            const re = /<script[^>]+src=["']([^"']+)["']/gi;
            let m;
            while ((m = re.exec(html)) !== null && srcs.length < 5) {
                try { srcs.push(new URL(m[1], pageUrl).href); } catch (e) { }
            }
        } catch (e) { continue; }
        const found = new Set();
        for (const s of srcs) {
            try {
                const r2 = await fetch(s, { credentials: "include" });
                if (!r2.ok) continue;
                const js = await r2.text();
                for (const re2 of [/[\w/]*_[cC][xX][\w]*\.html[^"'`\s)<>,]*/g, /gnmkdm=[NA]\d+/g]) {
                    let m2;
                    while ((m2 = re2.exec(js)) !== null) found.add(m2[0]);
                }
            } catch (e) { }
        }
        const candidates = [...found].filter(u => /_cx.*\.html|gnmkdm=N\d+/.test(u)).slice(0, 8);
        for (const frag of candidates) {
            let url;
            try { url = new URL(frag, pageUrl).href; } catch (e) { continue; }
            // 统一走网关代理路径，避免直连被墙
            if (/^https:\/\/jw\.gdou\.edu\.cn/.test(url)) url = "/" + url;
            const j = await fetchItems([url], params || { xnm: "", xqm: "" });
            if (j) return j;
        }
    }
    return null;
}

// ==================== 选课记录（原 v1.2 逻辑，公选分数据源） ====================

async function obtainJson() {
    try {
        const text = document.body && document.body.innerText;
        if (text) {
            const j = parseItems(text);
            if (j) return j;
        }
    } catch (e) { }
    const paths = [GATEWAY_JSON_PATH,
                   GATEWAY_JSON_PATH.replace("jw.gdou.edu.cn/xkcx", "jw.gdou.edu.cn//xkcx")];
    return await fetchItems(paths, null);
}

// ==================== 数据构建 ====================

/** 学分统计（保留 v1.2 结构，供旧版原生页与弹窗兜底展示） */
function buildAcademicData(items) {
    const seen = new Set();
    const recs = [];
    for (const it of items) {
        const key = [it.xnmc, it.xqm, it.kcmc, it.jxb_id || it.jxbmc].join("|");
        if (seen.has(key)) continue;
        seen.add(key);
        recs.push(it);
    }
    const xf = r => num(r.xf);
    const total = recs.reduce((s, r) => s + xf(r), 0);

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

    const gx = recs.filter(r => {
        const g = String(r.kcgsmc || "").trim();
        return g && g !== "None" && g !== "无";
    });
    const gxTotal = gx.reduce((s, r) => s + xf(r), 0);
    const modMap = new Map();
    for (const r of gx) {
        const m = String(r.kcgsmc).trim();
        modMap.set(m, (modMap.get(m) || 0) + xf(r));
    }

    const xx = recs.filter(r => String(r.kcxzmc || "") === "限选");
    const zxrx = recs.filter(r => String(r.kcxzmc || "") === "专业任选");
    const cx = recs.filter(r => String(r.kclbmc || "") === "通识实践与创新训练");
    const cxCredit = cx.reduce((s, r) => s + xf(r), 0);

    const sections = [];
    sections.push({
        title: "各学期学分",
        lines: terms.map(t =>
            `${t.xn} ${TERM_MAP[t.xq] || ("学期" + t.xq)}：${t.credit.toFixed(1)} 分（${t.count} 门）`)
    });
    sections.push({
        title: `公选课（校公选模块）：${gx.length} 门 ${gxTotal.toFixed(1)} 分`,
        lines: [...modMap.entries()].sort((a, b) => b[1] - a[1])
            .map(([m, c]) => `- ${m}：${c.toFixed(1)} 分`)
    });
    sections.push({
        title: "限选 / 专业任选",
        lines: [
            `限选课：${xx.length} 门 ${xx.reduce((s, r) => s + xf(r), 0).toFixed(1)} 分`,
            `专业任选：${zxrx.length} 门 ${zxrx.reduce((s, r) => s + xf(r), 0).toFixed(1)} 分`
        ]
    });
    sections.push({
        title: "创新实践类（通识实践与创新训练）",
        lines: [`${cx.length} 门 ${cxCredit.toFixed(1)} 分`]
    });

    return {
        savedAt: new Date().toLocaleString("zh-CN", { hour12: false }),
        summary: [`课程 ${recs.length} 门 · 总学分 ${total.toFixed(1)}`],
        sections
    };
}

/** 成绩列表：正方回包字段宽容解析 → 统一结构 */
function buildGrades(rawItems) {
    const grades = [];
    const seen = new Set();
    for (const r of rawItems) {
        const course = String(r.kcmc || r.kcmc_id || "").trim();
        if (!course) continue;
        const term = String(r.xnmc || "") + " " + (TERM_MAP[String(r.xqm)] || ("学期" + r.xqm));
        const key = term + "|" + course;
        if (seen.has(key)) continue;
        seen.add(key);
        const scoreRaw = String(r.cj ?? r.zcj ?? r.zpcj ?? r.bfzcj ?? "").trim();
        const score = num(scoreRaw);
        const passed = scoreRaw !== "" && (isNaN(score) ? /及格|优秀|良好|中等|合格/.test(scoreRaw) : score >= 60);
        const credit = num(r.xf);
        const gp = num(r.jd ?? r.jcjd);
        grades.push({
            term: term,
            course: course,
            score: scoreRaw,
            credit: credit,
            gradePoint: gp,
            type: String(r.kcxzmc || ""),
            module: String(r.kcgsmc || "").trim(),
            passed: passed
        });
    }
    // 统计
    const earned = grades.filter(g => g.passed).reduce((s, g) => s + g.credit, 0);
    const attempted = grades.reduce((s, g) => s + g.credit, 0);
    const gpBase = grades.filter(g => g.passed && g.gradePoint > 0);
    const avgGp = gpBase.length
        ? gpBase.reduce((s, g) => s + g.gradePoint * g.credit, 0) /
          gpBase.reduce((s, g) => s + g.credit, 0)
        : 0;
    const stats = {
        earnedCredit: Number(earned.toFixed(1)),
        avgGradePoint: Number(avgGp.toFixed(2)),
        attemptedCredit: Number(attempted.toFixed(1)),
        courseCount: grades.length
    };
    return { stats: stats, list: grades };
}

/** 考试列表：字段宽容解析 */
function buildExams(rawItems) {
    const exams = [];
    for (const r of rawItems) {
        const course = String(r.kcmc || "").trim();
        if (!course) continue;
        let time = String(r.kssj || "");
        if (Array.isArray(r.kssj)) time = r.kssj.join(" ");
        exams.push({
            term: String(r.xnmc || "") + " " + (TERM_MAP[String(r.xqm)] || ("学期" + r.xqm)),
            course: course,
            time: time || "待定",
            place: String(r.cdmc || r.jsmc || r.jxcdmc || "").trim() || "待定",
            seat: String(r.zwh || r.zh || "").trim()
        });
    }
    return exams;
}

/** 公选学分统计：选课记录 kcgsmc 模块 + 培养方案规则匹配 */
function buildPublicCredits(items, plan) {
    const seen = new Set();
    const recs = [];
    for (const it of items) {
        const key = [it.xnmc, it.xqm, it.kcmc, it.jxb_id || it.jxbmc].join("|");
        if (seen.has(key)) continue;
        seen.add(key);
        recs.push(it);
    }
    const gx = recs.filter(r => {
        const g = String(r.kcgsmc || "").trim();
        return g && g !== "None" && g !== "无";
    });
    const modMap = new Map();
    for (const r of gx) {
        const m = String(r.kcgsmc).trim();
        modMap.set(m, (modMap.get(m) || 0) + num(r.xf));
    }
    const modules = [...modMap.entries()]
        .sort((a, b) => b[1] - a[1])
        .map(([name, credit]) => ({
            name: name,
            credit: Number(credit.toFixed(1)),
            count: gx.filter(r => String(r.kcgsmc).trim() === name).length
        }));
    const total = Number(gx.reduce((s, r) => s + num(r.xf), 0).toFixed(1));
    return {
        total: total,
        count: gx.length,
        modules: modules,
        plan: plan
    };
}

/** 培养方案规则匹配（专业名来自成绩回包 zymc / 选课记录，逐级兜底） */
function matchPlan(items, gradeItems) {
    let major = "", grade = "";
    for (const r of (gradeItems || [])) {
        if (r.zymc) { major = String(r.zymc).trim(); break; }
    }
    for (const r of (gradeItems || [])) {
        const m = String(r.xnmc || "").match(/(\d{4})/);
        if (m) { grade = m[1]; break; }
    }
    for (const p of PLAN_RULES) {
        if (!major) break;
        const gradeOk = !p.grade || p.grade === grade;
        if (gradeOk && (major === p.major || major.indexOf(p.major) !== -1)) {
            return {
                major: p.major, grade: grade,
                publicElective: num(p.publicElective) || null,
                totalCredits: num(p.totalCredits) || null,
                innovation: num(p.innovation) || null,
                matched: true
            };
        }
    }
    return { major: major || "", grade: grade, matched: false };
}

// ==================== 三 Tab 查看器（复刻参考界面布局） ====================

const C = {
    bg: "#f4f6f3", card: "#ffffff", mint: "#e7f2ea", mintDeep: "#3d9e6f",
    ink: "#26312b", sub: "#8a938d", line: "#eceeee", red: "#e05a4e"
};

function el(tag, css, text) {
    const e = document.createElement(tag);
    if (css) e.style.cssText = css;
    if (text !== undefined && text !== null) e.textContent = String(text);
    return e;
}

function card(css) {
    return el("div", css + "background:" + C.card + ";border-radius:16px;padding:16px;");
}

function statRow(entries) {
    const row = el("div", "display:flex;margin-top:10px;");
    entries.forEach(e => {
        const cell = el("div", "flex:1;text-align:center;");
        cell.appendChild(el("div", "font-size:12px;color:" + C.sub + ";", e[0]));
        const v = el("div", "font-size:22px;font-weight:700;color:" + C.ink + ";margin-top:4px;",
            e[1] === null ? "—" : e[1]);
        if (e[2]) v.style.color = e[2];
        cell.appendChild(v);
        row.appendChild(cell);
    });
    return row;
}

function emptyCard(icon, text) {
    const c = card("display:flex;flex-direction:column;align-items:center;padding:34px 16px;");
    c.appendChild(el("div", "font-size:30px;opacity:.45;", icon));
    c.appendChild(el("div", "margin-top:10px;color:" + C.sub + ";font-size:14px;", text));
    return c;
}

function termOptions(list) {
    const set = new Set();
    list.forEach(g => set.add(g.term));
    return [...set];
}

/** 主查看器：覆盖全屏，内部三个 Tab */
function renderTabsView(data) {
    const root = document.createElement("div");
    root.id = "ov-root";
    root.style.cssText =
        "position:fixed;left:0;top:0;right:0;bottom:0;z-index:2147483646;overflow:auto;" +
        "background:" + C.bg + ";font:15px/1.5 -apple-system,'PingFang SC','Microsoft YaHei',sans-serif;" +
        "color:" + C.ink + ";padding:14px 14px 40px;-webkit-overflow-scrolling:touch;";

    // ── Tab 行 ──
    const tabRow = el("div", "display:flex;gap:26px;padding:4px 2px 0;");
    const tabs = [];
    const tabBar = el("div", "flex:0 0 auto;position:relative;margin-bottom:2px;");
    let active = 0;
    const pages = [];

    function underline() {
        tabRow.querySelectorAll(".ov-tab-line").forEach(l => l.remove());
        const t = tabs[active];
        const line = el("div", "position:absolute;left:0;right:0;bottom:0;height:3px;border-radius:3px;background:" + C.mintDeep + ";");
        line.className = "ov-tab-line";
        t.appendChild(line);
        tabs.forEach((x, i) => {
            x.firstChild.style.color = i === active ? C.ink : C.sub;
            x.firstChild.style.fontWeight = i === active ? "700" : "400";
        });
    }

    ["成绩", "考试", "公选学分"].forEach((name, i) => {
        const t = el("div", "flex:0 0 auto;position:relative;padding:6px 0 8px;");
        t.appendChild(el("span", "font-size:17px;", name));
        t.onclick = function () { active = i; pages.forEach((p, j) => p.style.display = j === i ? "block" : "none"); underline(); window.scrollTo(0, 0); root.scrollTop = 0; };
        tabs.push(t);
        tabRow.appendChild(t);
    });

    // ── 成绩页 ──
    function buildGradePage() {
        const page = el("div", "");
        const g = data.grades;

        // 右上胶囊
        const pillWrap = el("div", "display:flex;justify-content:flex-end;margin:8px 0;");
        pillWrap.appendChild(el("span",
            "background:" + C.mint + ";color:" + C.mintDeep + ";font-size:12px;padding:4px 12px;border-radius:12px;",
            "刷新成绩"));
        page.appendChild(pillWrap);

        // 统计卡
        const stat = card("background:" + C.mint + ";border-radius:16px;padding:14px 16px 12px;");
        stat.appendChild(statRow([
            ["已获得学分", g ? g.stats.earnedCredit.toFixed(1) : null],
            ["平均绩点", g ? g.stats.avgGradePoint.toFixed(2) : null],
            ["所修学分", g ? g.stats.attemptedCredit.toFixed(1) : null]
        ]));
        stat.appendChild(el("div", "margin-top:10px;font-size:11px;color:" + C.sub + ";",
            "本机成绩汇总 · 按已抓取成绩在本机统计，统计说明以教务口径为准。"));
        page.appendChild(stat);

        // 学期筛选
        const terms = g ? termOptions(g.list) : [];
        if (terms.length > 1) {
            const sel = document.createElement("select");
            sel.style.cssText = "width:100%;margin-top:12px;padding:10px 12px;border-radius:12px;border:0;background:#eceeec;color:" + C.ink + ";font-size:14px;";
            sel.appendChild(el("option", "", "全部学期"));
            terms.forEach(t => sel.appendChild(el("option", "", t)));
            const listWrap = el("div", "margin-top:12px;");
            const renderList = function () {
                listWrap.innerHTML = "";
                const f = sel.selectedIndex === 0 ? null : terms[sel.selectedIndex - 1];
                const list = g.list.filter(x => !f || x.term === f);
                if (!list.length) { listWrap.appendChild(emptyCard("📊", "暂无成绩记录")); return; }
                list.forEach(x => {
                    const c = card("padding:13px 15px;");
                    const head = el("div", "display:flex;justify-content:space-between;align-items:center;");
                    head.appendChild(el("div", "font-weight:600;font-size:14px;flex:1;", x.course));
                    const sc = el("div", "font-size:20px;font-weight:700;", x.score || "—");
                    if (!x.passed) sc.style.color = C.red;
                    head.appendChild(sc);
                    c.appendChild(head);
                    c.appendChild(el("div", "margin-top:6px;font-size:12px;color:" + C.sub + ";",
                        x.term + " · 学分 " + x.credit + " · 绩点 " + (x.gradePoint || 0)));
                    listWrap.appendChild(c);
                });
            };
            sel.onchange = renderList;
            page.appendChild(sel);
            page.appendChild(listWrap);
            renderList();
        } else if (g && g.list.length) {
            const wrap = el("div", "margin-top:12px;");
            g.list.forEach(x => {
                const c = card("padding:13px 15px;");
                const head = el("div", "display:flex;justify-content:space-between;align-items:center;");
                head.appendChild(el("div", "font-weight:600;font-size:14px;flex:1;", x.course));
                const sc = el("div", "font-size:20px;font-weight:700;", x.score || "—");
                if (!x.passed) sc.style.color = C.red;
                head.appendChild(sc);
                c.appendChild(head);
                c.appendChild(el("div", "margin-top:6px;font-size:12px;color:" + C.sub + ";",
                    x.term + " · 学分 " + x.credit + " · 绩点 " + (x.gradePoint || 0)));
                wrap.appendChild(c);
            });
            page.appendChild(wrap);
        } else {
            const sp = el("div", "margin-top:14px;");
            sp.appendChild(emptyCard("📊", "暂无成绩记录"));
            page.appendChild(sp);
        }
        return page;
    }

    // ── 考试页 ──
    function buildExamPage() {
        const page = el("div", "");
        const exams = data.exams || [];

        const pillWrap = el("div", "display:flex;justify-content:flex-end;margin:8px 0;");
        pillWrap.appendChild(el("span",
            "background:" + C.mint + ";color:" + C.mintDeep + ";font-size:12px;padding:4px 12px;border-radius:12px;",
            "刷新考试"));
        page.appendChild(pillWrap);

        const tip = el("div", "margin:2px 0 10px;font-size:12px;color:" + C.sub + ";",
            "按本次抓取的考试安排展示，最新安排以学校页面为准。");
        page.appendChild(tip);

        // 状态卡
        const st = card("background:" + C.mint + ";border-radius:16px;padding:14px 16px;display:flex;align-items:center;justify-content:space-between;");
        const left = el("div", "display:flex;align-items:center;");
        left.appendChild(el("span", "margin-right:8px;", "🗓"));
        left.appendChild(el("span", "font-size:14px;font-weight:600;",
            exams.length ? "考试安排已更新" : "考试安排待更新"));
        st.appendChild(left);
        const right = el("div", "text-align:right;");
        right.appendChild(el("div", "width:64px;height:6px;border-radius:4px;background:" + (exams.length ? C.mintDeep : "#d7ded9") + ";margin-left:auto;"));
        right.appendChild(el("div", "margin-top:6px;font-size:12px;color:" + C.sub + ";",
            exams.length ? "已抓取 " + exams.length + " 场" : "待抓取"));
        st.appendChild(right);
        page.appendChild(st);

        if (exams.length) {
            // 简单分组：按 term
            const byTerm = new Map();
            exams.forEach(x => {
                if (!byTerm.has(x.term)) byTerm.set(x.term, []);
                byTerm.get(x.term).push(x);
            });
            for (const [term, arr] of byTerm) {
                const block = el("div", "margin-top:12px;");
                block.appendChild(el("div", "margin:4px 2px 8px;font-size:13px;font-weight:700;color:" + C.mintDeep + ";", term));
                arr.forEach(x => {
                    const c = card("padding:13px 15px;");
                    c.appendChild(el("div", "font-weight:600;font-size:14px;", x.course));
                    c.appendChild(el("div", "margin-top:6px;font-size:12px;color:" + C.sub + ";",
                        "时间：" + x.time));
                    c.appendChild(el("div", "margin-top:3px;font-size:12px;color:" + C.sub + ";",
                        "地点：" + x.place + (x.seat ? " · 座位 " + x.seat : "")));
                    block.appendChild(c);
                });
                page.appendChild(block);
            }
        } else {
            const sp = el("div", "margin-top:14px;");
            sp.appendChild(emptyCard("📅", "暂无考试记录"));
            page.appendChild(sp);
        }
        return page;
    }

    // ── 公选学分页 ──
    function buildPublicPage() {
        const page = el("div", "");
        const pc = data.publicCredits;
        const plan = pc && pc.plan;

        // 进度卡
        const prog = card("padding:16px;");
        prog.appendChild(el("div", "font-weight:700;font-size:15px;", "公选学分进度"));
        const req = plan && plan.matched ? plan.publicElective : null;
        prog.appendChild(statRow([
            ["已确认学分", pc ? pc.total.toFixed(1) : null],
            ["方案要求", req === null ? "—" : req.toFixed(1)],
            ["还差学分",
                (pc && req !== null) ? Math.max(0, req - pc.total).toFixed(1) : null,
                (pc && req !== null && pc.total >= req) ? C.mintDeep : C.red]
        ]));
        // 进度条
        const barOuter = el("div", "margin-top:12px;height:8px;border-radius:6px;background:#f0f2ef;overflow:hidden;");
        const barInner = el("div", "height:100%;border-radius:6px;background:" + C.mintDeep + ";");
        if (pc && req) barInner.style.width = Math.min(100, pc.total / req * 100) + "%";
        else barInner.style.width = "0%";
        barOuter.appendChild(barInner);
        prog.appendChild(barOuter);
        prog.appendChild(el("div", "margin-top:10px;font-size:11px;color:" + C.sub + ";",
            plan && plan.matched
                ? "已按本地培养方案规则（" + plan.major + (plan.grade ? " " + plan.grade + " 级" : "") + "）匹配。毕业要求和专项认定以本人培养方案为准。"
                : "导入成绩后自动匹配培养方案；未匹配到规则时以本人培养方案为准。"));
        page.appendChild(prog);

        // 已确认公选学分（折叠）
        if (pc && pc.modules.length) {
            const box = card("background:" + C.mint + ";border-radius:16px;padding:14px 16px;margin-top:12px;");
            const head = el("div", "display:flex;justify-content:space-between;align-items:center;cursor:pointer;");
            head.appendChild(el("div", "font-weight:700;font-size:14px;", "已确认公选学分"));
            const arrow = el("span", "font-size:12px;color:" + C.sub + ";", "︿");
            head.appendChild(arrow);
            const body = el("div", "");
            body.appendChild(el("div", "margin-top:8px;font-size:18px;font-weight:700;",
                pc.total.toFixed(1) + " 学分 · " + pc.count + " 门"));
            pc.modules.forEach(m => {
                body.appendChild(el("div", "margin-top:8px;display:flex;justify-content:space-between;font-size:13px;",
                    m.name, m.credit.toFixed(1) + " 分（" + m.count + " 门）"));
            });
            body.appendChild(el("div", "margin-top:10px;font-size:11px;color:" + C.sub + ";",
                "按已抓取选课记录在本机统计；模块归属以教务认定为准。"));
            let open = true;
            body.style.display = "block";
            head.onclick = function () { open = !open; body.style.display = open ? "block" : "none"; arrow.textContent = open ? "︿" : "﹀"; };
            box.appendChild(head);
            box.appendChild(body);
            page.appendChild(box);
        } else {
            const sp = el("div", "margin-top:12px;");
            sp.appendChild(emptyCard("🎓", "导入成绩后查看公选学分"));
            page.appendChild(sp);
        }
        return page;
    }

    pages.push(buildGradePage(), buildExamPage(), buildPublicPage());
    pages.forEach((p, i) => p.style.display = i === 0 ? "block" : "none");

    const body = el("div", "margin-top:10px;");
    pages.forEach(p => body.appendChild(p));

    // 底部关闭按钮
    const foot = el("div", "margin-top:16px;text-align:center;");
    const closeBtn = el("button",
        "padding:12px 40px;border:0;border-radius:14px;background:" + C.mintDeep + ";color:#fff;font-size:15px;font-weight:600;",
        "完成");
    closeBtn.onclick = function () { try { root.remove(); } catch (e) { } };
    foot.appendChild(closeBtn);

    root.appendChild(tabRow);
    root.appendChild(body);
    root.appendChild(foot);
    underline();
    (document.body || document.documentElement).appendChild(root);
    return root;
}

// ==================== 弹窗兜底（旧版原生页兼容） ====================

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

async function showAcademicOverview(items, bridgeP, bridge) {
    try {
        const data = buildAcademicData(items);
        try {
            if (bridge && typeof bridge.saveAcademicReport === "function") {
                await bridge.saveAcademicReport(JSON.stringify(data));
            } else if (window.shiguangBridge && typeof window.shiguangBridge.saveAcademicReport === "function") {
                await window.shiguangBridge.saveAcademicReport(JSON.stringify(data));
            }
        } catch (e) { /* 保存失败不阻断 */ }
        const pages = buildAcademicPages(data);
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

async function runOverviewFlow() {
    const bridge = window.shiguangBridge;
    const bridgeP = window.shiguangBridgePromise;
    if (!bridge || !bridgeP) return;

    bridge.showToast("正在读取学业数据…");
    const data = await obtainJson();
    if (!data) {
        await bridgeP.showAlert(
            "未获取到选课数据",
            "当前页面没有选课记录 JSON，接口请求也失败了。\n\n" +
            "请先完成统一身份认证登录（可用企业微信扫码），再点击底部「执行导入」。",
            "我知道了"
        );
        return;
    }
    const items = data.items;
    whiteout();

    // 并行抓取：成绩 / 考试 / 培养方案要求页
    bridge.showToast("正在抓取成绩与考试安排…");
    const gradeRes = await fetchItems(GRADE_API_PATHS, { xnm: "", xqm: "" })
        .catch(() => null) || await discoverAndFetch(GRADE_PAGE_PATHS, { xnm: "", xqm: "" });
    const examRes = await fetchItems(EXAM_API_PATHS, { xnm: "", xqm: "" })
        .catch(() => null) || await discoverAndFetch(EXAM_PAGE_PATHS, { xnm: "", xqm: "" });

    const gradeItems = gradeRes ? gradeRes.items : null;
    const examItems = examRes ? examRes.items : null;

    const plan = matchPlan(items, gradeItems);
    const report = buildAcademicData(items);

    // v2.0 扩展结构（旧版原生解析时 ignoreUnknownKeys 会忽略新字段，向后兼容）
    const overview = {
        savedAt: report.savedAt,
        summary: report.summary,
        sections: report.sections,
        grades: gradeItems ? buildGrades(gradeItems) : null,
        exams: examItems ? buildExams(examItems) : [],
        publicCredits: buildPublicCredits(items, plan)
    };

    // 写入原生学业概览页
    try {
        if (bridgeP && typeof bridgeP.saveAcademicReport === "function") {
            await bridgeP.saveAcademicReport(JSON.stringify(overview));
        }
    } catch (e) { /* 保存失败不阻断展示 */ }

    // WebView 内三 Tab 查看
    try {
        renderTabsView(overview);
        bridge.showToast("学业概览加载完毕，未修改课表。");
    } catch (e) {
        // 渲染失败退回弹窗分页（旧路径）
        await showAcademicOverview(items, bridgeP, bridge);
    }
}

runOverviewFlow();

})();
