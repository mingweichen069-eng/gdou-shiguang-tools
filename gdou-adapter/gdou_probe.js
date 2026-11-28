/**
 * 广东海洋大学 · 学业信息探测（调试用）v0.5
 * @author GDou Student
 *
 * 用法：选择本调试适配器 → 在目标页面（教务系统课表/考试/成绩/创新分，
 * 或学工个人中心）点「执行导入」。
 * 输出使用页面内全屏可滚动查看器（不受原生弹窗字数限制），
 * 内容分页显示，可上下滚动看完每一页的全部内容。
 * 逐页截图反馈给开发者用于字段校准。不保存任何数据。
 */
(function () {

const PAGE_CHARS = 2600;  // 每页字符数（页面可滚动，不会被截断）
const MAX_API = 6;        // 最多探测的数据接口数

/** 禁用页面上的白屏遮蔽样式（调试时需要看到原始内容） */
function disableWhiteoutStyles() {
    try {
        document.querySelectorAll("style").forEach(s => {
            if (/color:\s*transparent/i.test(s.textContent || "")) s.disabled = true;
        });
    } catch (e) {}
}

/** 遮盖原页面并创建全屏查看器（文字带 !important，防被白屏样式遮蔽） */
function ensureOverlay() {
    let o = document.getElementById("po_overlay");
    if (o) return o;
    try { document.documentElement.style.background = "#fff"; } catch (e) {}
    o = document.createElement("div");
    o.id = "po_overlay";
    o.style.cssText =
        "position:fixed;left:0;top:0;right:0;bottom:0;z-index:2147483647;" +
        "background:#fff !important;color:#111 !important;" +
        "display:flex;flex-direction:column;";
    const head = document.createElement("div");
    head.id = "po_head";
    head.style.cssText =
        "flex:0 0 auto;padding:10px 12px;font:700 14px/1.4 sans-serif;" +
        "color:#111 !important;background:#f2f2f2 !important;" +
        "border-bottom:1px solid #bbb;word-break:break-all;";
    const body = document.createElement("pre");
    body.id = "po_body";
    body.style.cssText =
        "flex:1 1 auto;overflow:auto;margin:0;padding:10px 12px;" +
        "white-space:pre-wrap;word-break:break-all;" +
        "font:12px/1.5 Menlo,Consolas,monospace;" +
        "color:#111 !important;background:#fff !important;";
    const foot = document.createElement("div");
    foot.style.cssText =
        "flex:0 0 auto;padding:10px 12px;border-top:1px solid #bbb;" +
        "background:#f2f2f2 !important;text-align:center;";
    const btn = document.createElement("button");
    btn.id = "po_btn";
    btn.style.cssText =
        "font-size:15px;padding:10px 30px;" +
        "color:#111 !important;background:#fafafa !important;";
    btn.textContent = "下一页";
    foot.appendChild(btn);
    o.appendChild(head);
    o.appendChild(body);
    o.appendChild(foot);
    (document.body || document.documentElement).appendChild(o);
    return o;
}

/** 显示一页内容（可滚动），点击底部按钮继续 */
function showScreen(title, text, btnLabel) {
    const o = ensureOverlay();
    o.querySelector("#po_head").textContent = title;
    o.querySelector("#po_body").textContent = String(text || "");
    o.querySelector("#po_body").scrollTop = 0;
    const btn = o.querySelector("#po_btn");
    btn.textContent = btnLabel || "下一页";
    return new Promise(function (resolve) {
        btn.onclick = function () { btn.onclick = null; resolve(); };
    });
}

/** 长文本按 PAGE_CHARS 分页逐屏显示 */
async function showPaged(titlePrefix, text) {
    const t = String(text || "");
    const total = Math.max(1, Math.ceil(t.length / PAGE_CHARS));
    for (let i = 0; i < t.length; i += PAGE_CHARS) {
        const page = Math.floor(i / PAGE_CHARS) + 1;
        const label = total > 1 ? "（第 " + page + " / " + total + " 页）" : "";
        const last = i + PAGE_CHARS >= t.length;
        await showScreen(titlePrefix + " " + label,
            t.slice(i, i + PAGE_CHARS),
            last ? "完成" : "下一页");
    }
}

/** 从页面文本中识别已知结构（综测排名等） */
function parseOverview(text) {
    const lines = String(text || "").split("\n").map(s => s.trim()).filter(Boolean);
    const out = [];
    for (let i = 0; i < lines.length; i++) {
        if (/^20\d{2}-20\d{2}学年$/.test(lines[i])) {
            for (let j = i + 1; j < Math.min(i + 5, lines.length); j++) {
                const s = lines[j].match(/^([\d.]+)\s*\/\s*(\d+)\s*\/\s*(\d+)$/);
                if (s) {
                    out.push(lines[i] + "：综测总分 " + s[1] + "，专业排名 " + s[2] + " / " + s[3]);
                    break;
                }
            }
        }
        const m2 = lines[i].match(/创新(?:学分|分|总分|成绩)?[^\d]{0,8}(\d+(?:\.\d+)?)/);
        if (m2 && out.indexOf(lines[i]) === -1) out.push("创新分线索: " + lines[i]);
    }
    return out.length ? out.join("\n") : "（本页未识别到已知结构，属正常，原始文本照样有价值）";
}

/** 收集页面发过的 .do 数据接口（排除静态资源），数据接口排前 */
function collectApiEndpoints() {
    try {
        const seen = new Set();
        const out = [];
        for (const e of (performance.getEntriesByType("resource") || [])) {
            const u = String(e.name || "");
            if (!u || seen.has(u)) continue;
            seen.add(u);
            if (/\.do(\?|$)/.test(u) && /query|check|get|cx|list/i.test(u)) out.push(u);
        }
        // 个人中心数据接口优先（综测/学业等核心数据）
        out.sort((a, b) => {
            const pa = /personalCenter|queryStudent/i.test(a) ? 0 : 1;
            const pb = /personalCenter|queryStudent/i.test(b) ? 0 : 1;
            return pa - pb;
        });
        return out.slice(0, MAX_API);
    } catch (e) {
        return [];
    }
}

/** 主动请求页面上发现的数据接口，显示回包（GET/POST 各试一次） */
async function probeApis() {
    const urls = collectApiEndpoints();
    for (let k = 0; k < urls.length; k++) {
        const base = urls[k];
        for (const method of ["POST", "GET"]) {
            let head = "", text = "";
            try {
                const opt = { method: method, credentials: "include" };
                if (method === "POST") {
                    opt.headers = { "Content-Type": "application/json;charset=UTF-8" };
                    opt.body = "{}";
                }
                const resp = await fetch(base, opt);
                const t = await resp.text();
                head = "接口回包 " + (k + 1) + "/" + urls.length +
                    " [" + method + " " + resp.status + "]";
                text = "接口: " + base + "\n\n" + t;
            } catch (e) {
                head = "接口回包 " + (k + 1) + "/" + urls.length +
                    " [" + method + " 失败]";
                text = "接口: " + base + "\n\n错误: " + e.message;
            }
            await showPaged(head, text);
        }
    }
}

async function run() {
    const bridge = window.shiguangBridge;
    if (!bridge || !window.shiguangBridgePromise) return;

    // 调试模式：解除白屏遮蔽，保证探测内容可见
    disableWhiteoutStyles();

    let text = "";
    try { text = ((document.body && document.body.innerText) || "").trim(); } catch (e) {}

    // 0. 概况（查看器从这一屏开始出现，原页面被遮盖）
    await showScreen("学业探测 0/概况",
        "地址: " + String(location.href || "") +
        "\n标题: " + String(document.title || "") +
        "\n页面文本: " + text.length + " 字符" +
        "\n\n接下来依次显示：识别结果 → 页面文本 → 接口回包。" +
        "\n每页内容都可以上下滚动查看全部，不会被截断；看完点底部按钮继续。请逐页截图。",
        "开始");

    // 1. 识别结果
    await showScreen("学业探测·识别结果", parseOverview(text), "下一页");

    // 2. 页面可见文本
    await showPaged("学业探测·页面文本", text);

    // 3. 数据接口回包
    const apis = collectApiEndpoints();
    if (apis.length) {
        await showScreen("学业探测·接口列表",
            apis.map((u, i) => (i + 1) + ". " + u).join("\n") +
            "\n\n点「开始回包探测」逐个请求并显示服务器回包。",
            "开始回包探测");
        await probeApis();
    } else {
        await showScreen("学业探测·接口列表",
            "本页未发现 .do 数据接口（可能页面早已加载完，刷新本页后立刻点执行导入再试）。",
            "完成");
    }

    bridge.showToast("探测完成！请把所有页面截图反馈。");
}

run();

})();
