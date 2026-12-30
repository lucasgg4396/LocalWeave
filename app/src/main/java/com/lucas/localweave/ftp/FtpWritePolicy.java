package com.lucas.localweave.ftp;

import com.lucas.localweave.AppSettings;
import com.lucas.localweave.LocalWeaveApp;

import java.io.File;
import java.util.Set;

/**
 * 写权限按「共享根 + 一级项」配置，默认全部只读。
 * key 带完整共享根路径，因此不同共享目录下的同名文件夹互相独立，切换目录再切回来各自保留。
 */
public final class FtpWritePolicy {
    private FtpWritePolicy() { }

    public static boolean canWrite(File root, File target) {
        String virtual = FtpPaths.of(root, target);
        if (virtual == null) {
            return false;
        }
        AppSettings settings = LocalWeaveApp.get().settings();
        // 总开关与逐项开关是「或」关系：任一开启即可写；两者都按共享根分别保存。
        if (settings.isWriteAllEnabled(root)) {
            return true;
        }
        Set<String> writable = settings.getWritableTops();
        return writable.contains(keyFor(root, virtual, target));
    }

    /**
     * 条目自身能否被改名或删除（与「目录内可写」不同）：
     * 一级文件夹的名字与存亡属于共享目录这一层的操作，共享目录开关同样授权，
     * 否则用户只在「共享目录本身」开了写权限，却动不了根目录下的文件夹。
     */
    public static boolean canModifyEntry(File root, File target) {
        if (canWrite(root, target)) {
            return true;
        }
        String virtual = FtpPaths.of(root, target);
        if (virtual == null || virtual.length() <= 1 || !target.isDirectory()) {
            return false;
        }
        if (virtual.indexOf('/', 1) >= 0) {
            return false;
        }
        return LocalWeaveApp.get().settings().getWritableTops().contains(rootKey(root));
    }

    /** 共享根自身的 key，用结尾斜杠区分于同名文件夹。 */
    public static String rootKey(File root) {
        return trim(root.getAbsolutePath()) + "/";
    }

    public static String folderKey(File root, String name) {
        return trim(root.getAbsolutePath()) + "/" + name;
    }

    /**
     * 判定某个路径归哪个开关管：
     * 二级及以下按第一层文件夹；共享根下的一级文件夹用它自己的开关，
     * 而直接放在共享根里的文件（包括还没创建的新文件）由「共享目录本身」控制。
     */
    public static String keyFor(File root, String virtual, File target) {
        if (virtual == null || "/".equals(virtual)) {
            return rootKey(root);
        }
        String path = virtual.startsWith("/") ? virtual.substring(1) : virtual;
        int slash = path.indexOf('/');
        if (slash > 0) {
            return folderKey(root, path.substring(0, slash));
        }
        return target != null && target.isDirectory() ? folderKey(root, path) : rootKey(root);
    }

    private static String trim(String path) {
        String value = path;
        while (value.length() > 1 && value.endsWith("/")) {
            value = value.substring(0, value.length() - 1);
        }
        return value;
    }
}
