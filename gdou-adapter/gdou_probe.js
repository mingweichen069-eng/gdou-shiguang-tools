/**
 * 广东海洋大学 · 学业信息探测（调试用）v0.3
 * @author GDou Student
 *
 * 用法：选择本调试适配器 → 在目标页面（教务系统课表/考试/成绩/创新分，
 * 或学工个人中心）点「执行导入」。
 * 输出：页面地址/标题 → 识别结果 → 页面文本 → 数据接口回包。
 * 逐页截图反馈给开发者用于字段校准。不保存任何数据。
 */
(function () {

const MAX_TEXT = 6000;   // 页面文本最多取 6000 字符
const CHUNK = 1100;      // 每个弹窗显示的字符数
const MAX_API = 6;       // 最多探测的数据接口数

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

/** 分页弹出文本，每页等待用户点击「下一页」 */
async function showChunks(bridgeP, titlePrefix, text, maxChars) {
    const t = String(text || "").slice(0, maxChars);
    for (let i = 0, page = 1; i < t.length; i += CHUNK, page++) {
        const hasMore = i + CHUNK < t.length;
        await bridgeP.showAlert(
            titlePrefix + " 第" + page + "页",
            t.slice(i, i + CHUNK),
            hasMore ? "下一页" : "完成"
        );
    }
}

/** 主动请求页面上发现的数据接口，显示回包（GET/POST 各试一次） */
async function probeApis(bridgeP) {
    const urls = collectApiEndpoints();
    for (const base of urls) {
        for (const method of ["POST", "GET"]) {
            try {
                const opt = { method: method, credentials: "include" };
                if (method === "POST") {
                    opt.headers = { "Content-Type": "application/json;charset=UTF-8" };
                    opt.body = "{}";
                }
                const resp = await fetch(base, opt);
                const t = await resp.text();
                await bridgeP.showAlert(
                    "接口回包 [" + method + " " + resp.status + "]",
                    "…" + base.slice(-110) + "\n\n" + t.slice(0, 900),
                    "下一页"
                );
            } catch (e) {
                await bridgeP.showAlert(
                    "接口回包 [" + method + " 失败]",
                    "…" + base.slice(-110) + "\n" + e.message,
                    "下一页"
                );
            }
        }
    }
}

async function run() {
    const bridge = window.shiguangBridge;
    const bridgeP = window.shiguangBridgePromise;
    if (!bridge || !bridgeP) return;

    // 1. 页面概况
    let text = "";
    try { text = ((document.body && document.body.innerText) || "").trim(); } catch (e) {}
    const head =
        "地址: " + String(location.href || "").slice(0, 300) +
        "\n标题: " + String(document.title || "") +
        "\n页面文本: " + text.length + " 字符（截取前 " + MAX_TEXT + "）" +
        "\n\n接下来依次显示：识别结果 → 页面文本 → 接口回包，请每页截图。";
    await bridgeP.showAlert("学业探测 0/概况", head, "开始");

    // 2. 识别结果
    await bridgeP.showAlert("学业探测·识别结果", parseOverview(text), "下一页");

    // 3. 页面可见文本
    await showChunks(bridgeP, "学业探测·页面文本", text, MAX_TEXT);

    // 4. 数据接口回包
    const apis = collectApiEndpoints();
    if (apis.length) {
        await bridgeP.showAlert("学业探测·接口列表",
            apis.map(u => "…" + u.slice(-100)).join("\n"), "开始回包探测");
        await probeApis(bridgeP);
    } else {
        await bridgeP.showAlert("学业探测·接口列表",
            "本页未发现 .do 数据接口（可能页面早已加载完，刷新本页后立刻点执行导入再试）。", "完成");
    }

    bridge.showToast("探测完成！请把所有弹窗截图反馈。");
}

run();

})();
