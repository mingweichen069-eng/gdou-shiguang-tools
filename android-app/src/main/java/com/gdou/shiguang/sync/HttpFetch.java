package com.gdou.shiguang.sync;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;

/** 用 WebView 已缓存的 Cookie 直接请求正方查询接口；只接受 JSON 响应。 */
final class HttpFetch {
    private static final String UA = "Mozilla/5.0 (Linux; Android 11; Mobile) "
            + "AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0 Mobile Safari/537.36";

    private HttpFetch() {}

    static String get(String urlString, String cookie) {
        HttpURLConnection conn = null;
        try {
            URL url = new URL(urlString);
            conn = (HttpURLConnection) url.openConnection();
            conn.setRequestMethod("GET");
            conn.setConnectTimeout(15000);
            conn.setReadTimeout(20000);
            conn.setInstanceFollowRedirects(true);
            conn.setRequestProperty("User-Agent", UA);
            conn.setRequestProperty("Accept", "application/json, text/plain, */*");
            conn.setRequestProperty("Referer", "https://wfw.gdou.edu.cn/");
            if (cookie != null && !cookie.trim().isEmpty()) {
                conn.setRequestProperty("Cookie", cookie.trim());
            }
            int code = conn.getResponseCode();
            InputStream in = (code >= 200 && code < 400) ? conn.getInputStream() : conn.getErrorStream();
            if (in == null) return null;
            String body = read(in);
            in.close();
            return looksLikeJson(body) ? body : null;
        } catch (Exception e) {
            return null;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    static boolean looksLikeJson(String s) {
        if (s == null) return false;
        String t = s.trim();
        if (t.isEmpty()) return false;
        // 允许 BOM 和前置空白
        while (!t.isEmpty() && (t.charAt(0) == '\ufeff' || Character.isWhitespace(t.charAt(0)))) {
            t = t.substring(1);
        }
        return t.startsWith("{") || t.startsWith("[");
    }

    private static String read(InputStream in) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) != -1) out.write(buf, 0, n);
        return new String(out.toByteArray(), StandardCharsets.UTF_8);
    }
}
