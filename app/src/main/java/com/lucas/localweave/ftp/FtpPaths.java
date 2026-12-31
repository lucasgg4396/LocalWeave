package com.lucas.localweave.ftp;

import java.io.File;
import java.util.ArrayDeque;
import java.util.Deque;

/** FTP 虚拟路径（以 / 为共享根）与真实文件路径之间的换算。 */
final class FtpPaths {
    private FtpPaths() { }

    /** 把 client 传入的路径按当前工作目录归一化，越界部分夹在共享根内。 */
    static String normalize(String path, String base) {
        String source = path == null ? "" : path.trim();
        String start;
        if (source.isEmpty()) {
            start = base == null || base.isEmpty() ? "/" : base;
        } else if (source.startsWith("/")) {
            start = source;
        } else {
            start = (base == null || "/".equals(base)) ? "/" + source : base + "/" + source;
        }
        Deque<String> segments = new ArrayDeque<>();
        for (String segment : start.split("/")) {
            if (segment.isEmpty() || ".".equals(segment)) {
                continue;
            }
            if ("..".equals(segment)) {
                if (!segments.isEmpty()) {
                    segments.removeLast();
                }
                continue;
            }
            segments.addLast(sanitize(segment));
        }
        StringBuilder builder = new StringBuilder();
        for (String segment : segments) {
            builder.append('/').append(segment);
        }
        return builder.length() == 0 ? "/" : builder.toString();
    }

    /**
     * 共享存储沿用 FAT 的文件名规则，`\ / : * ? " < > |` 与控制字符无法创建，
     * 统一换成下划线；解码失败留下的 U+FFFD 直接丢掉，避免客户端静默写失败。
     */
    private static String sanitize(String segment) {
        StringBuilder builder = new StringBuilder(segment.length());
        for (int i = 0; i < segment.length(); i++) {
            char value = segment.charAt(i);
            if (value == '\uFFFD') {
                continue;
            }
            if (value < 0x20 || value == 0x7F || "\\/:*?\"<>|".indexOf(value) >= 0) {
                builder.append('_');
            } else {
                builder.append(value);
            }
        }
        String result = builder.toString();
        return result.isEmpty() ? "_" : result;
    }

    static File resolve(File root, String virtual) {
        String path = normalize(virtual, "/");
        if ("/".equals(path)) {
            return root;
        }
        return new File(root, path.substring(1));
    }

    /** 真实路径换算成虚拟路径；不在共享根内时返回 null。 */
    static String of(File root, File target) {
        if (root == null || target == null) {
            return null;
        }
        String rootPath = trimTrailing(root.getAbsolutePath());
        String targetPath = trimTrailing(target.getAbsolutePath());
        if (targetPath.equals(rootPath)) {
            return "/";
        }
        if (!targetPath.startsWith(rootPath + "/")) {
            return null;
        }
        return targetPath.substring(rootPath.length());
    }

    static String parent(String virtual) {
        int index = virtual.lastIndexOf('/');
        return index <= 0 ? "/" : virtual.substring(0, index);
    }

    private static String trimTrailing(String path) {
        String value = path;
        while (value.length() > 1 && value.endsWith("/")) {
            value = value.substring(0, value.length() - 1);
        }
        return value;
    }
}
