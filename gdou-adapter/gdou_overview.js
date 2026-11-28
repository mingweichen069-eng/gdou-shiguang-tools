/**
 * 广东海洋大学 · 学业概览（免导入查询）
 * @date 2026-11-29
 * @author GDou Student（基于拾光课程表社区 GDOU_01 适配器思路，Apache-2.0）
 * @version 1.0
 *
 * 与「广海·企业微信网关同步」共用数据源，但只查询不导入：
 * 选择本适配器 → 登录网关（企业微信扫码）→ 点「执行导入」→
 * 依次展示：学分统计（总学分/各学期/公选模块/限选/创新类）
 * → 毕业缺口（教务学分页）→ 加权绩点（成绩页）→ 考试安排（考试查询页）。
 * 脚本不读取、不保存任何学号/姓名/证件号等个人身份字段，也不修改课表。
 */

(function () {

// ==================== 常量 ====================

const GATEWAY_JSON_PATH =
    "/https://jw.gdou.edu.cn/xkcx/xkmdcx_cxXkmdcxIndex.html" +
    "?doType=query&gnmkdm=N255010&xnm=&xqm=&kzlx=ck" +
    "&queryModel.showCount=1000&queryModel.sortName=xnmc";

const GATEWAY_CREDIT_PATH =
    "/https://jw.gdou.edu.cn/xkcx/xkmdcx_cxXkxfhtqkIndex.html" +
    "?gnmkdm=N255076&layout=default&hasHeader=true";

const GATEWAY_EXAM_PATH =
    "/https://jw.gdou.edu.cn/pkmdgl/ksmdglMobile_cxKsmdglIndex.html?hasHeader=true";

const GATEWAY_GRADE_PATHS = [
    "/https://jw.gdou.edu.cn/pkmdgl/cjmdglMobile_cxCjmdglIndex.html?hasHeader=true",
    "/https://jw.gdou.edu.cn/pkmdgl/cjmdglMobile_cxXscjmdglIndex.html?hasHeader=true"
];

const TERM_MAP = { "3": "第1学期", "12": "第2学期", "16": "第3学期" };
const TERM_ORDER = { "3": 0, "12": 1, "16": 2 };

// ==================== 数据获取 ====================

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

function whiteout() {
    try {
        const style = document.createElement("style");
        style.textContent = "html,body{background:#ffffff !important;margin:0 !important}";
        (document.head || document.documentElement).appendChild(style);
        document.body.innerHTML = "";
    } catch (e) { /* 白屏失败不影响查询 */ }
}

// ==================== 页面渲染与解析 ====================

/** 在隐藏 iframe 里真实加载教务手机版页面，轮询等 Angular 渲染完再读文本 */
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

/** 解析考试查询页文本 → [{name, time, loc}]（过滤无安排的与模板占位符） */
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
    const valid = exams.filter(e =>
        e.name.indexOf("{{") === -1 && /\d{4}-\d{2}-\d{2}/.test(e.time));
    valid.sort((a, b) => a.time.localeCompare(b.time));
    return valid;
}

/** 解析成绩页文本 → 加权绩点统计 */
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

// ==================== 学业概览 ====================

function buildAcademicOverview(items) {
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

    const xx = recs.filter(r => String(r.kcxzmc || "") === "限选");
    const zxrx = recs.filter(r => String(r.kcxzmc || "") === "专业任选");
    lines.push(`▸ 限选课：${xx.length} 门 ${xx.reduce((s, r) => s + xf(r), 0).toFixed(1)} 分`);
    lines.push(`▸ 专业任选：${zxrx.length} 门 ${zxrx.reduce((s, r) => s + xf(r), 0).toFixed(1)} 分`);
    lines.push("");

    const cx = recs.filter(r => String(r.kclbmc || "") === "通识实践与创新训练");
    lines.push(`▸ 创新实践类（通识实践与创新训练）：${cx.length} 门 ${cx.reduce((s, r) => s + xf(r), 0).toFixed(1)} 分`);

    const text = lines.join("\n");
    const pages = [];
    for (let i = 0; i < text.length; i += 500) pages.push(text.slice(i, i + 500));
    return pages;
}

async function showAcademicOverview(items, bridgeP, bridge) {
    const pages = buildAcademicOverview(items);
    const push = (text) => {
        for (let i = 0; i < text.length; i += 500) pages.push(text.slice(i, i + 500));
    };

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
    } else {
        push(`【毕业进度】未能读取教务学分页数据（会话可能过期，请重新登录后重试）。`);
    }

    const grade = gradeText ? parseGradeStats(gradeText) : null;
    if (grade) {
        push(`【加权绩点】\n` +
             `按 ${grade.count} 门有成绩课程、共 ${grade.credits.toFixed(1)} 学分计算：\n` +
             `平均绩点 ${grade.gpa.toFixed(2)}` +
             (grade.fail ? `\n不及格 ${grade.fail} 门（建议尽快重修）` : `\n暂无不及格课程 ✓`));
    }

    const exams = examText ? parseExamList(examText) : null;
    if (exams && exams.length) {
        push(`【考试安排】（教务考试查询）`);
        push(exams.map(e =>
            `• ${e.name}\n  时间：${e.time}${e.loc ? `\n  地点：${e.loc}` : ""}`
        ).join("\n"));
    } else if (examText) {
        push(`【考试安排】当前学期暂无已安排的考试。`);
    }

    try {
        for (let i = 0; i < pages.length; i++) {
            const last = i === pages.length - 1;
            await bridgeP.showAlert(
                "学业概览" + (pages.length > 1 ? `（${i + 1}/${pages.length}）` : ""),
                pages[i],
                last ? "完成" : "下一页"
            );
        }
    } catch (e) { /* 展示失败不阻断 */ }
}

// ==================== 主流程 ====================

async function runOverviewFlow() {
    const bridge = window.shiguangBridge;
    const bridgeP = window.shiguangBridgePromise;
    if (!bridge || !bridgeP) return;

    bridge.showToast("正在读取选课记录…");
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
    await showAcademicOverview(items, bridgeP, bridge);
    bridge.showToast("学业概览展示完毕，未修改课表。");
}

runOverviewFlow();

})();
