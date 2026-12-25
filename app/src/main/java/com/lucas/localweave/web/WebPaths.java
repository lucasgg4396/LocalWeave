package com.lucas.localweave.web;

import java.io.File;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Locale;

/** 网页路径与共享根内真实文件的换算，以及 URL / HTML 转义。归一化后不会越出共享根。 */
final class WebPaths {
    private WebPaths() { }

    static String normalize(String path) {
        Deque<String> segments = new ArrayDeque<>();
        String source = path == null ? "" : path;
        for (String segment : source.split("/")) {
            if (segment.isEmpty() || ".".equals(segment)) {
                continue;
            }
            if ("..".equals(segment)) {
                if (!segments.isEmpty()) {
                    segments.removeLast();
                }
                continue;
            }
            segments.addLast(segment);
        }
        StringBuilder builder = new StringBuilder();
        for (String segment : segments) {
            builder.append('/').append(segment);
        }
        return builder.length() == 0 ? "/" : builder.toString();
    }

    static File resolve(File root, String virtual) {
        String path = normalize(virtual);
        return "/".equals(path) ? root : new File(root, path.substring(1));
    }

    static String parent(String virtual) {
        int index = virtual.lastIndexOf('/');
        return index <= 0 ? "/" : virtual.substring(0, index);
    }

    static String child(String virtual, String name) {
        return ("/".equals(virtual) ? "" : virtual) + "/" + name;
    }

    /** 逐段做百分号编码，保留作为分隔符的斜杠。 */
    static String encodePath(String path) {
        return encode(path, true);
    }

    /** RFC 5987 的文件名编码，用于 Content-Disposition。 */
    static String encodeName(String name) {
        return encode(name, false);
    }

    private static String encode(String value, boolean keepSlash) {
        StringBuilder builder = new StringBuilder(value.length() + 16);
        for (byte item : value.getBytes(java.nio.charset.StandardCharsets.UTF_8)) {
            int code = item & 0xFF;
            boolean plain = (code >= '0' && code <= '9') || (code >= 'A' && code <= 'Z')
                    || (code >= 'a' && code <= 'z') || code == '-' || code == '.' || code == '_'
                    || code == '~' || code == '!' || code == '$' || code == '&' || code == '+'
                    || code == '^' || code == '`' || code == '|' || (keepSlash && code == '/');
            if (plain) {
                builder.append((char) code);
            } else {
                builder.append('%').append(String.format(Locale.US, "%02X", code));
            }
        }
        return builder.toString();
    }

    static String escapeHtml(String value) {
        StringBuilder builder = new StringBuilder(value.length() + 16);
        for (int i = 0; i < value.length(); i++) {
            char item = value.charAt(i);
            switch (item) {
                case '&':
                    builder.append("&amp;");
                    break;
                case '<':
                    builder.append("&lt;");
                    break;
                case '>':
                    builder.append("&gt;");
                    break;
                case '"':
                    builder.append("&quot;");
                    break;
                case '\'':
                    builder.append("&#39;");
                    break;
                default:
                    builder.append(item);
                    break;
            }
        }
        return builder.toString();
    }
}
