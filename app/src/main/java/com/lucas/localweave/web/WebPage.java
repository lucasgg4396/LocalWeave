package com.lucas.localweave.web;

import com.lucas.localweave.LocalWeaveApp;
import com.lucas.localweave.R;

import java.io.File;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/** 只读浏览页的 HTML：目录列表与文件信息，样式跟随浏览器深浅色。 */
final class WebPage {
    private static final String STYLE = "body{font-family:system-ui,-apple-system,'Segoe UI',sans-serif;"
            + "max-width:760px;margin:0 auto;padding:24px;background:#fff;color:#1b1b1f}"
            + "h1{font-size:20px;margin:0 0 6px}p.hint,p.empty{color:#6b6b73;font-size:13px;margin:0 0 16px}"
            + "ul{list-style:none;padding:0;margin:0}"
            + "li{border-bottom:1px solid #e6e6ea}"
            + "a{display:flex;justify-content:space-between;gap:12px;padding:12px 2px;"
            + "color:inherit;text-decoration:none}"
            + "a:active{background:#f2f2f5}span.meta{color:#6b6b73;font-size:13px;white-space:nowrap}"
            + ".actions{display:flex;gap:10px;flex-wrap:wrap;margin:0 0 18px}"
            + ".btn{display:inline-block;padding:10px 14px;border:1px solid #c9c9d1;border-radius:10px;"
            + "font-size:14px;color:inherit;text-decoration:none;background:transparent;cursor:pointer}"
            + "@media (prefers-color-scheme:dark){body{background:#131316;color:#ececf1}"
            + "li{border-color:#2a2a30}p.hint,p.empty,span.meta{color:#9a9aa3}"
            + ".btn{border-color:#3a3a42}"
            + "a:active{background:#202027}}";

    private WebPage() { }

    static String directory(String virtual, String realPath, List<File> children,
                            String deviceName, String ftpUrl) {
        LocalWeaveApp app = LocalWeaveApp.get();
        List<File> folders = new ArrayList<>();
        List<File> files = new ArrayList<>();
        for (File child : children) {
            if (child.isDirectory()) {
                folders.add(child);
            } else if (child.isFile()) {
                files.add(child);
            }
        }
        Comparator<File> byName = (first, second) ->
                first.getName().compareToIgnoreCase(second.getName());
        Collections.sort(folders, byName);
        Collections.sort(files, byName);

        String title = app.getString(R.string.web_title);
        StringBuilder html = new StringBuilder(4096);
        html.append("<!DOCTYPE html><html lang=\"").append(language()).append("\"><head>")
                .append("<meta charset=\"utf-8\">")
                .append("<meta name=\"viewport\" content=\"width=device-width,initial-scale=1\">")
                .append("<title>").append(WebPaths.escapeHtml(title)).append("</title>")
                .append("<style>").append(STYLE).append("</style></head><body>")
                .append("<h1>").append(WebPaths.escapeHtml(title)).append("</h1>")
                .append("<p class=\"hint\">")
                .append(WebPaths.escapeHtml(app.getString(R.string.web_hint, realPath)))
                .append("</p>");
        String open = WebPaths.escapeHtml(app.getString(R.string.web_ftp_open));
        String copy = WebPaths.escapeHtml(app.getString(R.string.web_ftp_copy));
        String address = WebPaths.escapeHtml(ftpUrl);
        html.append("<div class=\"actions\"><a class=\"btn\" href=\"").append(address)
                .append("\">").append(open).append("</a>")
                .append("<button class=\"btn\" type=\"button\" id=\"copy\">").append(copy)
                .append("</button></div>");
        html.append("<ul>");
        if (!"/".equals(virtual)) {
            html.append("<li><a href=\"").append(WebPaths.encodePath(WebPaths.parent(virtual)))
                    .append("\"><span>")
                    .append(WebPaths.escapeHtml(app.getString(R.string.folder_parent)))
                    .append("</span></a></li>");
        }
        for (File folder : folders) {
            html.append("<li><a href=\"")
                    .append(WebPaths.encodePath(WebPaths.child(virtual, folder.getName()) + "/"))
                    .append("\"><span>").append(WebPaths.escapeHtml(folder.getName()))
                    .append("/</span></a></li>");
        }
        SimpleDateFormat format = new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault());
        for (File file : files) {
            html.append("<li><a href=\"")
                    .append(WebPaths.encodePath(WebPaths.child(virtual, file.getName())))
                    .append("\"><span>").append(WebPaths.escapeHtml(file.getName()))
                    .append("</span><span class=\"meta\">")
                    .append(size(file.length())).append(" · ")
                    .append(format.format(new Date(file.lastModified())))
                    .append("</span></a></li>");
        }
        html.append("</ul>");
        if (folders.isEmpty() && files.isEmpty()) {
            html.append("<p class=\"empty\">")
                    .append(WebPaths.escapeHtml(app.getString(R.string.web_empty)))
                    .append("</p>");
        }
        html.append("<p class=\"hint\">").append(WebPaths.escapeHtml(deviceName)).append("</p>");
        // 浏览器无法直接拉起资源管理器，只能把地址复制出来粘贴到地址栏
        String script = ftpUrl.replace("\\", "\\\\").replace("'", "\\'").replace("<", "\\u003c");
        html.append("<script>var b=document.getElementById('copy'),u='").append(script)
                .append("',t='").append(WebPaths.escapeHtml(app.getString(R.string.copied)))
                .append("';b.onclick=function(){var e=document.createElement('textarea');e.value=u;")
                .append("document.body.appendChild(e);e.select();document.execCommand('copy');")
                .append("document.body.removeChild(e);b.textContent=t;}</script>");
        html.append("</body></html>");
        return html.toString();
    }

    static String contentType(String name) {
        String lower = name.toLowerCase(Locale.US);
        if (lower.endsWith(".jpg") || lower.endsWith(".jpeg")) {
            return "image/jpeg";
        }
        if (lower.endsWith(".png")) {
            return "image/png";
        }
        if (lower.endsWith(".gif")) {
            return "image/gif";
        }
        if (lower.endsWith(".webp")) {
            return "image/webp";
        }
        if (lower.endsWith(".mp4")) {
            return "video/mp4";
        }
        if (lower.endsWith(".mp3")) {
            return "audio/mpeg";
        }
        if (lower.endsWith(".pdf")) {
            return "application/pdf";
        }
        if (lower.endsWith(".txt") || lower.endsWith(".md") || lower.endsWith(".json")) {
            return "text/plain; charset=utf-8";
        }
        return "application/octet-stream";
    }

    private static String size(long bytes) {
        if (bytes < 1024) {
            return bytes + " B";
        }
        double kilobytes = bytes / 1024.0;
        if (kilobytes < 1024) {
            return String.format(Locale.US, "%.0f KB", kilobytes);
        }
        double megabytes = kilobytes / 1024.0;
        if (megabytes < 1024) {
            return String.format(Locale.US, "%.1f MB", megabytes);
        }
        return String.format(Locale.US, "%.1f GB", megabytes / 1024.0);
    }

    private static String language() {
        return Locale.getDefault().toString().replace('_', '-');
    }
}
