/**
 * 广东海洋大学 · 学业信息探测（调试用）
 * @author GDou Student
 * @version 0.1
 *
 * 用法：选择本调试适配器 → 在教务系统（课表/考试/成绩/创新分所在页）
 * 或学工个人中心的目标页面点「执行导入」。
 * 脚本会把当前页面的地址、可见文本、后台请求线索分页弹出，
 * 逐页截图反馈给开发者用于字段校准。不保存任何数据。
 */
(function () {

const MAX_TEXT = 6000;   // 页面文本最多取 6000 字符
const CHUNK = 1100;      // 每个弹窗显示的字符数

/** 收集页面发过的 XHR/fetch 请求线索（排除静态资源） */
function collectResources() {
    try {
        const seen = new Set();
        const out = [];
        const entries = performance.getEntriesByType("resource") || [];
        for (const e of entries) {
            const u = String(e.name || "");
            if (!u || seen.has(u)) continue;
            seen.add(u);
            if (/\.(js|css|png|jpe?g|gif|webp|woff2?|ttf|svg|ico|map)(\?|#|$)/i.test(u)) continue;
            const it = String(e.initiatorType || "");
            if (it === "xmlhttprequest" || it === "fetch" || /cx|query|\.do(\?|$)/i.test(u)) {
                out.push("[" + it + "] " + u);
            }
        }
        return out.slice(0, 30);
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

async function run() {
    const bridge = window.shiguangBridge;
    const bridgeP = window.shiguangBridgePromise;
    if (!bridge || !bridgeP) return;

    // 0. 页面概况
    let text = "";
    try { text = ((document.body && document.body.innerText) || "").trim(); } catch (e) {}
    const head =
        "地址: " + String(location.href || "").slice(0, 300) +
        "\n标题: " + String(document.title || "") +
        "\n页面文本: " + text.length + " 字符（截取前 " + MAX_TEXT + "）" +
        "\n\n接下来逐页显示页面文本和接口线索，请把每一页都截图反馈。";
    await bridgeP.showAlert("学业探测 0/概况", head, "开始");

    // 1. 页面可见文本
    await showChunks(bridgeP, "学业探测·页面文本", text, MAX_TEXT);

    // 2. 接口线索
    const res = collectResources();
    if (res.length) {
        await showChunks(bridgeP, "学业探测·接口线索", res.join("\n"), 3000);
    } else {
        await bridgeP.showAlert("学业探测·接口线索", "未捕获到 XHR/fetch 请求（可能页面早已加载完，刷新本页后立刻点执行导入即可捕获）。", "完成");
    }

    bridge.showToast("探测完成！请把所有弹窗截图反馈。");
}

run();

})();
