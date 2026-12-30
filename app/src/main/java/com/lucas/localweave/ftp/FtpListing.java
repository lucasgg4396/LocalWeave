package com.lucas.localweave.ftp;

import java.io.File;
import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.Date;
import java.util.Locale;
import java.util.TimeZone;

/** 生成 LIST（Unix 风格）与 MLSD 目录项，Windows 资源管理器与常见的 FTP 客户端都依赖这些格式。 */
final class FtpListing {
    private static final String[] MONTHS = {
            "Jan", "Feb", "Mar", "Apr", "May", "Jun",
            "Jul", "Aug", "Sep", "Oct", "Nov", "Dec"
    };
    private static final long SIX_MONTHS_MS = 180L * 24 * 60 * 60 * 1000;

    private FtpListing() { }

    static String list(File file, boolean writable) {
        boolean directory = file.isDirectory();
        StringBuilder builder = new StringBuilder();
        builder.append(directory ? 'd' : '-');
        if (directory) {
            builder.append(writable ? "rwxr-xr-x" : "r-xr-xr-x");
        } else {
            builder.append(writable ? "rw-r--r--" : "r--r--r--");
        }
        builder.append(" 1 ftp ftp ").append(directory ? 0 : file.length()).append(' ');
        builder.append(listTime(file.lastModified())).append(' ').append(file.getName());
        return builder.toString();
    }

    /**
     * MLSD 的 perm 事实是 Windows 资源管理器判断能否改名、删除、移动的依据，
     * 必须与服务端实际允许的操作一致：目录内可写给 c/m/p，目录自身可改名删除给 f/d。
     */
    static String mlsd(File file, boolean writable, boolean modifiable) {
        boolean directory = file.isDirectory();
        StringBuilder builder = new StringBuilder();
        builder.append("type=").append(directory ? "dir" : "file").append(';');
        if (!directory) {
            builder.append("size=").append(file.length()).append(';');
        }
        builder.append("modify=").append(stamp(file.lastModified())).append(';');
        builder.append("perm=").append(perm(directory, writable, modifiable)).append(';');
        builder.append(' ').append(file.getName());
        return builder.toString();
    }

    private static String perm(boolean directory, boolean writable, boolean modifiable) {
        if (!directory) {
            return writable ? "adfrw" : "r";
        }
        StringBuilder builder = new StringBuilder("el");
        if (writable) {
            builder.append("cmp");
        }
        if (modifiable) {
            builder.append("df");
        }
        return builder.toString();
    }

    /** MDTM / MLSD 使用 UTC，避免客户端按本地时区再换算一次。 */
    static String stamp(long millis) {
        SimpleDateFormat format = new SimpleDateFormat("yyyyMMddHHmmss", Locale.US);
        format.setTimeZone(TimeZone.getTimeZone("UTC"));
        return format.format(new Date(millis));
    }

    private static String listTime(long millis) {
        Calendar calendar = Calendar.getInstance();
        calendar.setTimeInMillis(millis);
        int month = calendar.get(Calendar.MONTH);
        int day = calendar.get(Calendar.DAY_OF_MONTH);
        boolean recent = Math.abs(System.currentTimeMillis() - millis) < SIX_MONTHS_MS;
        if (recent) {
            return String.format(Locale.US, "%s %2d %02d:%02d", MONTHS[month], day,
                    calendar.get(Calendar.HOUR_OF_DAY), calendar.get(Calendar.MINUTE));
        }
        return String.format(Locale.US, "%s %2d  %d", MONTHS[month], day,
                calendar.get(Calendar.YEAR));
    }
}
