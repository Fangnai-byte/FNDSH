package com.dsh.app;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** 极简 Markdown → HTML（够渲染第三方许可这种文档：标题/列表/代码/粗体/链接/分隔线）。 */
final class Markdown {
    private Markdown() { }

    static String toHtml(String md) {
        StringBuilder out = new StringBuilder();
        boolean inCode = false;
        boolean inList = false;
        String[] lines = md.replace("\r\n", "\n").replace('\r', '\n').split("\n", -1);
        boolean inTable = false;
        for (int li = 0; li < lines.length; li++) {
            String line = lines[li];

            // 表格：| a | b |  紧跟 |---|---|
            if (!inCode && line.matches("^\\s*\\|.*\\|\\s*$")) {
                boolean isSep = line.matches("^\\s*\\|[\\s:|-]+\\|\\s*$");
                if (!inTable && !isSep) {
                    if (inList) { out.append("</ul>\n"); inList = false; }
                    out.append("<table>\n");
                    inTable = true;
                    appendRow(out, line, "th");
                    // 跳过下一行的分隔行
                    if (li + 1 < lines.length && lines[li + 1].matches("^\\s*\\|[\\s:|-]+\\|\\s*$")) li++;
                    continue;
                }
                if (inTable && isSep) continue;
                if (inTable) { appendRow(out, line, "td"); continue; }
            } else if (inTable) {
                out.append("</table>\n");
                inTable = false;
            }

            if (line.startsWith("```")) {
                if (inList) { out.append("</ul>\n"); inList = false; }
                inCode = !inCode;
                out.append(inCode ? "<pre><code>" : "</code></pre>\n");
                continue;
            }
            if (inCode) {
                out.append(esc(line)).append('\n');
                continue;
            }
            if (line.trim().isEmpty()) {
                if (inList) { out.append("</ul>\n"); inList = false; }
                continue;
            }
            int hashes = 0;
            while (hashes < line.length() && line.charAt(hashes) == '#') hashes++;
            if (hashes > 0 && hashes <= 6 && line.length() > hashes && line.charAt(hashes) == ' ') {
                if (inList) { out.append("</ul>\n"); inList = false; }
                String text = inline(line.substring(hashes + 1).trim());
                out.append("<h").append(hashes).append('>').append(text)
                        .append("</h").append(hashes).append(">\n");
                continue;
            }
            if (line.matches("^\\s*[-*+]\\s+.*")) {
                if (!inList) { out.append("<ul>\n"); inList = true; }
                out.append("<li>").append(inline(line.replaceFirst("^\\s*[-*+]\\s+", ""))).append("</li>\n");
                continue;
            }
            if (line.matches("^\\s*\\d+[.)]\\s+.*")) {
                if (!inList) { out.append("<ul>\n"); inList = true; }
                out.append("<li>").append(inline(line.replaceFirst("^\\s*\\d+[.)]\\s+", ""))).append("</li>\n");
                continue;
            }
            if (line.trim().matches("^(-{3,}|\\*{3,}|_{3,})$")) {
                if (inList) { out.append("</ul>\n"); inList = false; }
                out.append("<hr>\n");
                continue;
            }
            if (inList) { out.append("</ul>\n"); inList = false; }
            out.append("<p>").append(inline(line)).append("</p>\n");
        }
        if (inTable) out.append("</table>\n");
        if (inList) out.append("</ul>\n");
        if (inCode) out.append("</code></pre>\n");
        return out.toString();
    }

    /** 输出一行表格。 */
    private static void appendRow(StringBuilder out, String line, String cell) {
        String body = line.trim();
        if (body.startsWith("|")) body = body.substring(1);
        if (body.endsWith("|")) body = body.substring(0, body.length() - 1);
        out.append("<tr>");
        for (String c : body.split("\\|", -1)) {
            out.append('<').append(cell).append('>').append(inline(c.trim()))
                    .append("</").append(cell).append('>');
        }
        out.append("</tr>\n");
    }

    private static String inline(String s) {
        String r = esc(s);
        r = r.replaceAll("`([^`]+)`", "<code>$1</code>");
        r = r.replaceAll("\\*\\*([^*]+)\\*\\*", "<b>$1</b>");
        r = r.replaceAll("\\[([^\\]]+)\\]\\(([^)]+)\\)", "<a href=\"$2\">$1</a>");
        return r;
    }

    static String esc(String s) {
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }

    /** 完整页面（暖色主题，跟 App 一致）。 */
    static String page(String md) {
        return "<!doctype html><html><head><meta charset=\"utf-8\">"
                + "<meta name=\"viewport\" content=\"width=device-width,initial-scale=1\">"
                + "<style>"
                + "body{margin:0;padding:16px 18px 40px;background:#140F0C;color:#EDE6E0;"
                + "font:14px/1.7 -apple-system,'Noto Sans SC',sans-serif;-webkit-text-size-adjust:100%}"
                + "h1,h2,h3,h4{color:#F7C9D8;margin:22px 0 8px;line-height:1.35}"
                + "h1{font-size:19px}h2{font-size:17px}h3{font-size:15px}"
                + "p{margin:8px 0;color:#D8CFC8}"
                + "ul{margin:8px 0;padding-left:20px}li{margin:4px 0;color:#D8CFC8}"
                + "code{background:rgba(247,201,216,.12);color:#F2A6BE;padding:1px 5px;border-radius:4px;"
                + "font:12.5px ui-monospace,monospace}"
                + "pre{background:rgba(0,0,0,.35);border:1px solid rgba(247,201,216,.14);border-radius:10px;"
                + "padding:12px;overflow:auto}pre code{background:none;color:#E9BECE;padding:0}"
                + "a{color:#F2A08C;text-decoration:none}"
                + "hr{border:none;border-top:1px solid rgba(247,201,216,.18);margin:18px 0}"
                + "table{width:100%;border-collapse:collapse;margin:10px 0;font-size:12.5px}"
                + "th,td{border:1px solid rgba(247,201,216,.18);padding:5px 8px;text-align:left;color:#D8CFC8}"
                + "th{background:rgba(247,201,216,.10);color:#F7C9D8;font-weight:600}"
                + "tr:nth-child(even) td{background:rgba(255,255,255,.02)}"
                + "</style></head><body>" + toHtml(md) + "</body></html>";
    }
}
