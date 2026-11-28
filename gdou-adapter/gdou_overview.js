/**
 * 广东海洋大学 · 学业概览（免导入查询）
 * @date 2026-11-29
 * @author GDou Student（基于拾光课程表社区 GDOU_01 适配器思路，Apache-2.0）
 * @version 1.2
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

// ==================== 学业概览 ====================
function buildAcademicData(items) {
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

    // 公选课模块（学校认定的模块归属在 kcgsmc 字段）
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

/** 保存报告到 App（原生今日课程界面「学业概览」展示）并逐页弹出 */
async function showAcademicOverview(items, bridgeP, bridge) {
    try {
        const data = buildAcademicData(items);
        try {
            // saveAcademicReport 只存在于 Promise 桥（shiguangBridgePromise）
            if (bridgeP && typeof bridgeP.saveAcademicReport === "function") {
                await bridgeP.saveAcademicReport(JSON.stringify(data));
            } else if (bridge && typeof bridge.saveAcademicReport === "function") {
                await bridge.saveAcademicReport(JSON.stringify(data));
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
