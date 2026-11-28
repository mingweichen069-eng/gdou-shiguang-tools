package com.gdou.shiguang.sync;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.CookieManager;
import android.webkit.JavascriptInterface;
import android.webkit.WebChromeClient;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.GridLayout;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

public class MainActivity extends Activity {
    private static final String KB_URL =
            "https://wfw.gdou.edu.cn/https://jw.gdou.edu.cn/kbcx/xskbcxMobile_cxXskbcxIndex.html?hasHeader=true";
    private static final String XK_URL =
            "https://wfw.gdou.edu.cn/https://jw.gdou.edu.cn/xkcx/xkmdcx_cxXkmdcxIndex.html?doType=query&gnmkdm=N255010"
                    + "&xnm=&xqm=&kzlx=ck&queryModel.showCount=1000&queryModel.sortName=xnmc";

    /** 12 种柔和底色，与拾光的 color 序号对应。 */
    private static final int[] PALETTE = {
            0xFFF8BBD0, 0xFFDCEDC8, 0xFFFFECB3, 0xFFB3E5FC, 0xFFD1C4E9, 0xFFFFCCBC,
            0xFFC8E6C9, 0xFFB2DFDB, 0xFFFFF9C4, 0xFFE1BEE7, 0xFFFFE0B2, 0xFFCFD8DC,
    };

    private final Handler ui = new Handler(Looper.getMainLooper());
    private LinearLayout rootLayout;
    private WebView web;
    private ScrollView timetable;
    private TextView status;
    private TextView overlayText;
    private LinearLayout overlay;
    private EditText startEdit;
    private String rawJson;
    private JsonConverter.Result lastResult;
    private JsonConverter.Result timetableBuiltFor;
    private volatile boolean fetching;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        rootLayout = new LinearLayout(this);
        rootLayout.setOrientation(LinearLayout.VERTICAL);
        rootLayout.setBackgroundColor(Color.WHITE);

        status = new TextView(this);
        status.setTextSize(13f);
        status.setTextColor(Color.parseColor("#263238"));
        status.setPadding(dp(14), dp(10), dp(14), dp(8));
        status.setText("正在打开登录页…首次使用请用企业微信扫码，授权后自动解析。");
        rootLayout.addView(status);

        LinearLayout row1 = buttonRow();
        row1.addView(button("查看课表", v -> showTimetable()));
        row1.addView(button("网页", v -> showWeb()));
        row1.addView(button("重新加载", v -> {
            showWeb();
            web.loadUrl(XK_URL);
        }));
        row1.addView(button("粘贴 JSON", v -> pasteJson()));
        rootLayout.addView(row1);

        LinearLayout row2 = buttonRow();
        row2.addView(button("分享 schedule.json", v -> share("schedule.json")));
        row2.addView(button("分享计分表", v -> share("公选课计分.csv")));
        row2.addView(button("清除登录", v -> {
            CookieManager.getInstance().removeAllCookies(null);
            CookieManager.getInstance().flush();
            status.setText("已清除本机登录状态，下次需重新扫码。");
        }));
        rootLayout.addView(row2);

        LinearLayout startRow = new LinearLayout(this);
        startRow.setOrientation(LinearLayout.HORIZONTAL);
        startRow.setPadding(dp(14), dp(2), dp(14), dp(2));
        startRow.setGravity(Gravity.CENTER_VERTICAL);
        TextView startLabel = new TextView(this);
        startLabel.setText("学期开始日");
        startLabel.setTextSize(12f);
        startLabel.setPadding(0, 0, dp(8), 0);
        startRow.addView(startLabel);
        startEdit = new EditText(this);
        startEdit.setText("2026-08-31");
        startEdit.setSingleLine(true);
        startEdit.setTextSize(12f);
        startRow.addView(startEdit, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        rootLayout.addView(startRow);

        web = new WebView(this);
        WebSettings ws = web.getSettings();
        ws.setJavaScriptEnabled(true);
        ws.setDomStorageEnabled(true);
        ws.setDatabaseEnabled(true);
        ws.setLoadWithOverviewMode(true);
        ws.setUseWideViewPort(true);
        ws.setDefaultTextEncodingName("utf-8");
        web.addJavascriptInterface(new Bridge(), "SHIGUANG");
        web.setWebChromeClient(new WebChromeClient());
        web.setWebViewClient(new WebViewClient() {
            @Override
            public void onPageFinished(WebView view, String url) {
                if (isTarget(url)) {
                    fetchViaJs();
                } else {
                    status.setText("请在此页面用企业微信扫码登录；授权后会自动打开数据页并解析。");
                }
            }
        });
        web.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        rootLayout.addView(web);
        setContentView(rootLayout);

        showOverlay("正在打开登录页…\n请用企业微信扫码登录");
        web.loadUrl(XK_URL);
    }

    private static boolean isTarget(String url) {
        return url != null && (url.contains("doType=query") || url.contains("xkmdcx"));
    }

    /** 登录完成后，在页面上下文里用 fetch 取完整响应文本，交给本地解析。 */
    private void fetchViaJs() {
        if (fetching) return;
        fetching = true;
        showOverlay("解析中…");
        String js = "(function(){fetch(location.href,{credentials:'include'})"
                + ".then(function(r){return r.text()})"
                + ".then(function(t){window.SHIGUANG.onBody(t)})"
                + ".catch(function(e){window.SHIGUANG.onErr(String(e))})})()";
        web.evaluateJavascript(js, null);
    }

    private class Bridge {
        @JavascriptInterface
        public void onBody(String body) {
            ui.post(() -> {
                fetching = false;
                if (TextUtils.isEmpty(body) || !HttpFetch.looksLikeJson(body)) {
                    hideOverlay();
                    showWeb();
                    status.setText("当前页面返回的不是 JSON（可能是网页课表）。\n请点「重新加载」改走选课记录接口，或点「粘贴 JSON」。");
                    return;
                }
                try {
                    JsonConverter.Result r = JsonConverter.convert(body, startEdit.getText().toString());
                    lastResult = r;
                    rawJson = body;
                    hideOverlay();
                    String msg = "解析成功：" + r.courseCount + " 个时间段；公选 "
                            + r.publicCount + " 门 / " + String.format("%.1f", r.totalCredits) + " 学分。";
                    if (!r.issues.isEmpty()) {
                        msg += "\n注意：" + r.issues.get(0)
                                + (r.issues.size() > 1 ? "（共 " + r.issues.size() + " 条）" : "");
                    }
                    status.setText(msg);
                    saveFiles();
                    showTimetable(); // 解析成功直接进入课表预览
                } catch (Exception e) {
                    hideOverlay();
                    showWeb();
                    status.setText("解析失败：" + e.getMessage()
                            + "\n可点「粘贴 JSON」重试，或把该错误截图发回给开发者。");
                }
            });
        }

        @JavascriptInterface
        public void onErr(String err) {
            ui.post(() -> {
                fetching = false;
                hideOverlay();
                showWeb();
                status.setText("取数失败：" + err);
            });
        }
    }

    private void pasteJson() {
        ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
        if (cm == null || !cm.hasPrimaryClip() || cm.getPrimaryClip().getItemCount() == 0) {
            Toast.makeText(this, "剪贴板里没有 JSON", Toast.LENGTH_SHORT).show();
            return;
        }
        CharSequence text = cm.getPrimaryClip().getItemAt(0).getText();
        if (text == null || !HttpFetch.looksLikeJson(text.toString())) {
            Toast.makeText(this, "剪贴板内容不是 JSON", Toast.LENGTH_SHORT).show();
            return;
        }
        final String body = text.toString();
        final String startDate = startEdit.getText().toString();
        showOverlay("解析中…");
        new Thread(() -> {
            try {
                JsonConverter.Result r = JsonConverter.convert(body, startDate);
                ui.post(() -> {
                    lastResult = r;
                    rawJson = body;
                    hideOverlay();
                    status.setText("解析成功：" + r.courseCount + " 个时间段；公选 "
                            + r.publicCount + " 门 / " + String.format("%.1f", r.totalCredits) + " 学分。");
                    saveFiles();
                    showTimetable();
                });
            } catch (Exception e) {
                ui.post(() -> {
                    hideOverlay();
                    showWeb();
                    status.setText("解析失败：" + e.getMessage());
                });
            }
        }).start();
    }

    // ------------------------------------------------------------------
    // 课表预览
    // ------------------------------------------------------------------

    private void showTimetable() {
        if (lastResult == null) {
            Toast.makeText(this, "请先解析一次", Toast.LENGTH_SHORT).show();
            return;
        }
        if (timetable == null || timetableBuiltFor != lastResult) {
            if (timetable != null) rootLayout.removeView(timetable);
            timetable = buildTimetable(lastResult);
            timetable.setLayoutParams(new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
            rootLayout.addView(timetable);
            timetableBuiltFor = lastResult;
        }
        timetable.setVisibility(View.VISIBLE);
        web.setVisibility(View.GONE);
    }

    private void showWeb() {
        if (timetable != null) timetable.setVisibility(View.GONE);
        web.setVisibility(View.VISIBLE);
    }

    private ScrollView buildTimetable(JsonConverter.Result r) {
        JSONArray courses = r.doc.optJSONArray("courses");
        if (courses == null) courses = new JSONArray();

        GridLayout grid = new GridLayout(this);
        grid.setColumnCount(8);
        grid.setBackgroundColor(Color.WHITE);

        String[] days = {"周一", "周二", "周三", "周四", "周五", "周六", "周日"};
        grid.addView(headerCell(""));
        for (String day : days) grid.addView(headerCell(day));

        int maxSec = 1;
        for (int i = 0; i < courses.length(); i++) {
            JSONObject c = courses.optJSONObject(i);
            if (c == null) continue;
            maxSec = Math.max(maxSec, c.optInt("endSection", 0));
        }
        maxSec = Math.min(Math.max(maxSec, 1), 15);

        for (int sec = 1; sec <= maxSec; sec++) {
            TextView label = cell("", 0xFFECEFF1);
            label.setTypeface(Typeface.DEFAULT_BOLD);
            label.setGravity(Gravity.CENTER);
            String time = JsonConverter.slotStartTime(sec);
            label.setText(time.isEmpty() ? ("第" + sec + "节") : ("第" + sec + "节\n" + time));
            grid.addView(label);

            for (int day = 1; day <= 7; day++) {
                List<JSONObject> hit = new ArrayList<>();
                for (int i = 0; i < courses.length(); i++) {
                    JSONObject c = courses.optJSONObject(i);
                    if (c == null) continue;
                    if (c.optInt("day", 0) != day) continue;
                    int start = c.optInt("startSection", 0);
                    int end = c.optInt("endSection", start);
                    if (start <= 0) continue;
                    if (sec < start || sec > end) continue;
                    hit.add(c);
                }
                if (hit.isEmpty()) {
                    grid.addView(cell("", 0xFFFAFAFA));
                    continue;
                }
                JSONObject firstCourse = hit.get(0);
                int color = PALETTE[Math.abs(firstCourse.optInt("color", 0)) % PALETTE.length];
                StringBuilder sb = new StringBuilder();
                for (int i = 0; i < hit.size(); i++) {
                    JSONObject c = hit.get(i);
                    if (i > 0) sb.append("\n——\n");
                    sb.append(shortName(c.optString("name", "")));
                    String pos = c.optString("position", "");
                    if (!pos.isEmpty() && !pos.equals("null")) sb.append('\n').append(pos);
                    String weeks = compactWeeks(c.optJSONArray("weeks"));
                    if (!weeks.isEmpty()) sb.append('\n').append(weeks).append("周");
                }
                grid.addView(cell(sb.toString(), color));
            }
        }

        ScrollView sv = new ScrollView(this);
        LinearLayout wrap = new LinearLayout(this);
        wrap.setOrientation(LinearLayout.VERTICAL);
        TextView tip = new TextView(this);
        tip.setTextSize(11f);
        tip.setTextColor(Color.parseColor("#78909C"));
        tip.setPadding(dp(10), dp(6), dp(10), dp(2));
        tip.setText("全部学期合并预览 · 点「网页」回到数据页");
        wrap.addView(tip);
        wrap.addView(grid);
        sv.addView(wrap);
        return sv;
    }

    private TextView headerCell(String text) {
        TextView tv = cell(text, 0xFFECEFF1);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        tv.setGravity(Gravity.CENTER);
        return tv;
    }

    private TextView cell(String text, int bg) {
        TextView tv = new TextView(this);
        tv.setTextSize(9f);
        tv.setTextColor(Color.parseColor("#263238"));
        tv.setBackgroundColor(bg);
        tv.setPadding(dp(2), dp(2), dp(2), dp(2));
        tv.setMinHeight(dp(54));
        tv.setText(text);
        GridLayout.LayoutParams p = new GridLayout.LayoutParams();
        p.columnSpec = GridLayout.spec(GridLayout.UNDEFINED, 1f);
        p.width = 0;
        p.setMargins(1, 1, 1, 1);
        tv.setLayoutParams(p);
        return tv;
    }

    private static String shortName(String name) {
        if (name.length() <= 14) return name;
        return name.substring(0, 13) + "…";
    }

    /** [1,2,3,7,10,11,12] → "1-3,7,10-12"。 */
    private static String compactWeeks(JSONArray weeks) {
        if (weeks == null || weeks.length() == 0) return "";
        List<Integer> list = new ArrayList<>();
        for (int i = 0; i < weeks.length(); i++) {
            int v = weeks.optInt(i, 0);
            if (v > 0) list.add(v);
        }
        if (list.isEmpty()) return "";
        StringBuilder sb = new StringBuilder();
        int prev = Integer.MIN_VALUE;
        int start = Integer.MIN_VALUE;
        for (int v : list) {
            if (v == prev + 1) {
                prev = v;
                continue;
            }
            flushRange(sb, start, prev);
            start = prev = v;
        }
        flushRange(sb, start, prev);
        return sb.toString();
    }

    private static void flushRange(StringBuilder sb, int start, int end) {
        if (start == Integer.MIN_VALUE) return;
        if (sb.length() > 0) sb.append(',');
        if (start == end) sb.append(start);
        else sb.append(start).append('-').append(end);
    }

    // ------------------------------------------------------------------

    private void showOverlay(String text) {
        if (overlay == null) {
            overlay = new LinearLayout(this);
            overlay.setOrientation(LinearLayout.VERTICAL);
            overlay.setGravity(Gravity.CENTER);
            overlay.setBackgroundColor(Color.parseColor("#E6FFFFFF"));
            ProgressBar bar = new ProgressBar(this);
            overlay.addView(bar, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT));
            overlayText = new TextView(this);
            overlayText.setTextSize(15f);
            overlayText.setTextColor(Color.parseColor("#263238"));
            overlayText.setPadding(dp(24), dp(16), dp(24), 0);
            overlayText.setGravity(Gravity.CENTER);
            overlay.addView(overlayText);
            addContentView(overlay, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        }
        overlayText.setText(text);
        overlay.setVisibility(View.VISIBLE);
    }

    private void hideOverlay() {
        if (overlay != null) overlay.setVisibility(View.GONE);
    }

    private void saveFiles() {
        if (lastResult == null) return;
        File dir = getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS);
        if (dir == null) return;
        if (!dir.exists() && !dir.mkdirs()) return;
        try {
            write(dir, "schedule.json", lastResult.doc.toString(2));
            write(dir, "公选课计分.csv", lastResult.csv);
            write(dir, "公选课计分.txt", lastResult.txt);
            status.append("\n已保存到 " + dir.getAbsolutePath());
        } catch (Exception e) {
            status.setText("保存失败：" + e.getMessage());
        }
    }

    private static void write(File dir, String name, String content) throws Exception {
        FileOutputStream out = new FileOutputStream(new File(dir, name));
        try {
            out.write(content.getBytes(StandardCharsets.UTF_8));
        } finally {
            out.close();
        }
    }

    private void share(String fileName) {
        File dir = getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS);
        if (dir == null || !new File(dir, fileName).exists()) {
            Toast.makeText(this, "请先解析成功一次", Toast.LENGTH_SHORT).show();
            return;
        }
        Uri uri = AppFileProvider.uriFor(fileName);
        Intent intent = new Intent(Intent.ACTION_SEND);
        intent.setType(fileName.endsWith(".csv") ? "text/csv" : "application/json");
        intent.putExtra(Intent.EXTRA_STREAM, uri);
        intent.setClipData(ClipData.newRawUri("", uri));
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try {
            startActivity(Intent.createChooser(intent, "分享文件"));
        } catch (Exception e) {
            Toast.makeText(this, "没有可分享的应用", Toast.LENGTH_SHORT).show();
        }
    }

    private LinearLayout buttonRow() {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setPadding(dp(6), dp(4), dp(6), dp(2));
        return row;
    }

    private Button button(String text, View.OnClickListener listener) {
        Button b = new Button(this);
        b.setText(text);
        b.setTextSize(11f);
        b.setAllCaps(false);
        b.setPadding(0, dp(2), 0, dp(2));
        b.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        b.setOnClickListener(listener);
        return b;
    }

    private int dp(int value) {
        return (int) (value * getResources().getDisplayMetrics().density);
    }

    @Override
    public void onBackPressed() {
        if (timetable != null && timetable.getVisibility() == View.VISIBLE) {
            showWeb();
            return;
        }
        if (web != null && web.canGoBack()) web.goBack();
        else super.onBackPressed();
    }
}
