package com.lucas.localweave.ftp;

import android.media.MediaScannerConnection;

import com.lucas.localweave.LocalWeaveApp;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

/**
 * 单个 FTP 控制连接的会话：解析命令、维护当前目录，并在数据连接上传送目录列表与文件内容。
 * 只支持匿名访问，读写范围始终被限制在共享根目录内。
 */
final class FtpSession implements Runnable {
    /** 空闲超过 30 分钟才断开控制连接：Windows 资源管理器在连接被静默关闭后不会自动重连。 */
    private static final int CONTROL_IDLE_MS = 30 * 60 * 1000;
    private static final int DATA_TIMEOUT_MS = 20000;
    private static final int MAX_LINE = 4096;

    /** 部分 Windows 客户端按系统代码页发文件名，取不到 GBK 时退回 UTF-8。 */
    private static final Charset GBK = gbkCharset();

    private static final Comparator<File> BY_NAME =
            (left, right) -> left.getName().compareToIgnoreCase(right.getName());

    private final FtpServerCore core;
    private final Socket control;

    private InputStream controlInput;
    private OutputStream writer;
    /** 本会话与客户端通信使用的编码：默认 UTF-8，识别到对端按本地代码页发名字时切到 GBK。 */
    private Charset sessionCharset = StandardCharsets.UTF_8;
    private String cwd = "/";
    private ServerSocket passive;
    private InetSocketAddress activeTarget;
    private long restartOffset;
    private File renameFrom;

    FtpSession(FtpServerCore core, Socket control) {
        this.core = core;
        this.control = control;
    }

    @Override
    public void run() {
        try {
            control.setSoTimeout(CONTROL_IDLE_MS);
            control.setTcpNoDelay(true);
            control.setKeepAlive(true);
            controlInput = new BufferedInputStream(control.getInputStream());
            writer = new BufferedOutputStream(control.getOutputStream());
            reply("220 LocalWeave FTP ready");
            String line;
            while ((line = readLine(controlInput)) != null) {
                if (!handle(line)) {
                    break;
                }
            }
        } catch (SocketTimeoutException ignored) {
            // 空闲超时：先告知客户端再断开，避免客户端拿着已失效的连接继续发命令
            try {
                reply("421 Idle timeout, closing control connection");
            } catch (IOException replyFailed) {
                // 连接已不可写，直接断开
            }
        } catch (IOException ignored) {
            // 客户端异常断开
        } finally {
            closeQuietly();
            core.remove(this);
        }
    }

    void close() {
        closeQuietly();
    }

    private void closeQuietly() {
        closePassive();
        if (activeTarget != null) {
            activeTarget = null;
        }
        try {
            control.close();
        } catch (IOException ignored) {
            // 已关闭
        }
    }

    private boolean handle(String line) throws IOException {
        if (line.isEmpty()) {
            return true;
        }
        int space = line.indexOf(' ');
        String command = (space < 0 ? line : line.substring(0, space)).toUpperCase(Locale.US);
        String argument = space < 0 ? "" : line.substring(space + 1).trim();
        if (argument.length() >= 2 && argument.startsWith("\"") && argument.endsWith("\"")) {
            argument = argument.substring(1, argument.length() - 1);
        }
        switch (command) {
            case "USER":
                reply("331 Anonymous login ok, send any password");
                return true;
            case "PASS":
                reply("230 Logged in");
                return true;
            case "ACCT":
                reply("202 Account not required");
                return true;
            case "SYST":
                reply("215 UNIX Type: L8");
                return true;
            case "FEAT":
                features();
                return true;
            case "OPTS":
                // 不宣告 UTF8：Windows 资源管理器在 UTF-8 路径上会把中文名的字节改坏
                // （实测「比特币.txt」被拼成「比特币币.txt」或丢掉字节），
                // 让它退回本地代码页（GBK）发送，名字反而完整。
                if ("UTF8 ON".equalsIgnoreCase(argument)
                        || "UTF-8 ON".equalsIgnoreCase(argument)) {
                    reply("502 UTF8 not supported, use your local codepage");
                } else if ("UTF8 OFF".equalsIgnoreCase(argument)
                        || "UTF-8 OFF".equalsIgnoreCase(argument)) {
                    reply("200 Local codepage mode");
                } else {
                    reply("501 Unsupported OPTS parameter");
                }
                return true;
            case "CLNT":
                reply("200 Noted");
                return true;
            case "NOOP":
                reply("200 OK");
                return true;
            case "QUIT":
                reply("221 Bye");
                return false;
            case "PWD":
            case "XPWD":
                reply("257 \"" + cwd.replace("\"", "\"\"") + "\" is the current directory");
                return true;
            case "CWD":
            case "XCWD":
                changeDirectory(argument);
                return true;
            case "CDUP":
            case "XCUP":
                changeDirectory("..");
                return true;
            case "TYPE":
                reply("200 Type set to I");
                return true;
            case "MODE":
                reply("200 Mode set to S");
                return true;
            case "STRU":
                reply("200 Structure set to F");
                return true;
            case "ALLO":
                reply("202 No storage allocation necessary");
                return true;
            case "REST":
                restart(argument);
                return true;
            case "PASV":
                passive();
                return true;
            case "EPSV":
                extendedPassive(argument);
                return true;
            case "PORT":
                active(argument);
                return true;
            case "EPRT":
                extendedActive(argument);
                return true;
            case "LIST":
                list(argument, false);
                return true;
            case "NLST":
                list(argument, true);
                return true;
            case "MLSD":
                machineList(argument);
                return true;
            case "MLST":
                machineSingle(argument);
                return true;
            case "SIZE":
                size(argument);
                return true;
            case "MDTM":
                modifyTime(argument);
                return true;
            case "RETR":
                retrieve(argument);
                return true;
            case "STOR":
                store(argument, false);
                return true;
            case "APPE":
                store(argument, true);
                return true;
            case "DELE":
                delete(argument);
                return true;
            case "RNFR":
                renameSource(argument);
                return true;
            case "RNTO":
                renameTarget(argument);
                return true;
            case "MKD":
            case "XMKD":
                makeDirectory(argument);
                return true;
            case "RMD":
            case "XRMD":
                removeDirectory(argument);
                return true;
            case "ABOR":
                reply("226 Abort successful");
                return true;
            case "STAT":
                reply("211 LocalWeave FTP status ok");
                return true;
            default:
                reply("502 Command not implemented");
                return true;
        }
    }

    private void features() throws IOException {
        writer.write(("211-Features:\r\n"
                + " MLST type*;size*;modify*;perm*;\r\n"
                + " MLSD\r\n"
                + " SIZE\r\n"
                + " MDTM\r\n"
                + " REST STREAM\r\n"
                + " TVFS\r\n"
                + " EPSV\r\n"
                + " PASV\r\n"
                + "211 End\r\n").getBytes(StandardCharsets.UTF_8));
        writer.flush();
    }

    private void changeDirectory(String argument) throws IOException {
        File target = currentFile(argument);
        if (!target.isDirectory()) {
            reply("550 Not a directory");
            return;
        }
        String virtual = FtpPaths.of(root(), target);
        if (virtual == null) {
            reply("550 Not accessible");
            return;
        }
        cwd = virtual;
        reply("250 Directory changed to " + cwd);
    }

    private void restart(String argument) throws IOException {
        try {
            restartOffset = Math.max(0, Long.parseLong(argument.trim()));
            reply("350 Restarting at " + restartOffset);
        } catch (NumberFormatException e) {
            reply("501 Invalid restart offset");
        }
    }

    private void passive() throws IOException {
        closePassive();
        passive = new ServerSocket(0, 1);
        int port = passive.getLocalPort();
        String address = control.getLocalAddress().getHostAddress();
        String[] parts = address.split("\\.");
        if (parts.length != 4) {
            reply("425 Cannot determine local address");
            closePassive();
            return;
        }
        reply("227 Entering Passive Mode (" + parts[0] + "," + parts[1] + ","
                + parts[2] + "," + parts[3] + "," + (port >> 8) + "," + (port & 0xFF) + ")");
    }

    private void extendedPassive(String argument) throws IOException {
        if ("2".equals(argument)) {
            reply("522 Network protocol not supported, use (1)");
            return;
        }
        closePassive();
        passive = new ServerSocket(0, 1);
        reply("229 Entering Extended Passive Mode (|||" + passive.getLocalPort() + "|)");
    }

    private void active(String argument) throws IOException {
        String[] parts = argument.split(",");
        if (parts.length != 6) {
            reply("501 Invalid PORT command");
            return;
        }
        try {
            int port = (Integer.parseInt(parts[4].trim()) << 8) | Integer.parseInt(parts[5].trim());
            activeTarget = new InetSocketAddress(
                    InetAddress.getByName(parts[0].trim() + "." + parts[1].trim()
                            + "." + parts[2].trim() + "." + parts[3].trim()), port);
            closePassive();
            reply("200 PORT command successful");
        } catch (IOException | NumberFormatException e) {
            activeTarget = null;
            reply("501 Invalid PORT command");
        }
    }

    private void extendedActive(String argument) throws IOException {
        String[] parts = argument.split("\\|");
        if (parts.length < 5) {
            reply("501 Invalid EPRT command");
            return;
        }
        try {
            activeTarget = new InetSocketAddress(
                    InetAddress.getByName(parts[2]), Integer.parseInt(parts[3]));
            closePassive();
            reply("200 EPRT command successful");
        } catch (IOException | NumberFormatException e) {
            activeTarget = null;
            reply("501 Invalid EPRT command");
        }
    }

    private void list(String argument, boolean namesOnly) throws IOException {
        String path = stripOptions(argument);
        File target = currentFile(path);
        if (!target.exists()) {
            reply("550 No such file or directory");
            return;
        }
        List<File> entries = new ArrayList<>();
        if (target.isDirectory()) {
            File[] children = target.listFiles();
            if (children == null) {
                reply("550 Cannot list directory");
                return;
            }
            Arrays.sort(children, BY_NAME);
            entries.addAll(Arrays.asList(children));
        } else {
            entries.add(target);
        }
        reply("150 Here comes the directory listing");
        Socket data = openData();
        if (data == null) {
            reply("425 Cannot open data connection");
            return;
        }
        try (Socket socket = data; OutputStream output = socket.getOutputStream()) {
            StringBuilder builder = new StringBuilder();
            for (File entry : entries) {
                if (namesOnly) {
                    builder.append(entry.getName()).append("\r\n");
                } else {
                    builder.append(FtpListing.list(entry, FtpWritePolicy.canWrite(root(), entry)))
                            .append("\r\n");
                }
            }
            output.write(builder.toString().getBytes(sessionCharset));
            output.flush();
        } catch (IOException e) {
            reply("426 Transfer aborted");
            return;
        }
        reply("226 Transfer complete");
    }

    private void machineList(String argument) throws IOException {
        File target = currentFile(stripOptions(argument));
        if (!target.isDirectory()) {
            reply("550 Not a directory");
            return;
        }
        File[] children = target.listFiles();
        if (children == null) {
            reply("550 Cannot list directory");
            return;
        }
        Arrays.sort(children, BY_NAME);
        reply("150 Here comes the directory listing");
        Socket data = openData();
        if (data == null) {
            reply("425 Cannot open data connection");
            return;
        }
        try (Socket socket = data; OutputStream output = socket.getOutputStream()) {
            StringBuilder builder = new StringBuilder();
            for (File child : children) {
                builder.append(FtpListing.mlsd(child,
                        FtpWritePolicy.canWrite(root(), child),
                        FtpWritePolicy.canModifyEntry(root(), child))).append("\r\n");
            }
            output.write(builder.toString().getBytes(sessionCharset));
            output.flush();
        } catch (IOException e) {
            reply("426 Transfer aborted");
            return;
        }
        reply("226 Transfer complete");
    }

    private void machineSingle(String argument) throws IOException {
        File target = currentFile(stripOptions(argument));
        if (!target.exists()) {
            reply("550 No such file or directory");
            return;
        }
        String virtual = FtpPaths.of(root(), target);
        reply("250-File details:");
        reply(" " + FtpListing.mlsd(target,
                FtpWritePolicy.canWrite(root(), target),
                FtpWritePolicy.canModifyEntry(root(), target))
                + " " + (virtual == null ? cwd : virtual));
        reply("250 End");
    }

    private void size(String argument) throws IOException {
        File target = currentFile(argument);
        if (!target.isFile()) {
            reply("550 Not a plain file");
            return;
        }
        reply("213 " + target.length());
    }

    private void modifyTime(String argument) throws IOException {
        File target = currentFile(argument);
        if (!target.exists()) {
            reply("550 No such file or directory");
            return;
        }
        reply("213 " + FtpListing.stamp(target.lastModified()));
    }

    private void retrieve(String argument) throws IOException {
        File target = currentFile(argument);
        if (!target.isFile() || !target.canRead()) {
            reply("550 Cannot open file");
            return;
        }
        long offset = restartOffset;
        restartOffset = 0;
        reply("150 Opening BINARY mode data connection");
        Socket data = openData();
        if (data == null) {
            reply("425 Cannot open data connection");
            return;
        }
        try (Socket socket = data;
             InputStream input = new BufferedInputStream(new FileInputStream(target));
             OutputStream output = socket.getOutputStream()) {
            skipFully(input, offset);
            copy(input, output);
            output.flush();
        } catch (IOException e) {
            reply("426 Transfer aborted");
            return;
        }
        reply("226 Transfer complete");
    }

    private void store(String argument, boolean append) throws IOException {
        File target = currentFile(argument);
        if (target.isDirectory()) {
            reply("550 Is a directory");
            return;
        }
        if (!FtpWritePolicy.canWrite(root(), target)) {
            reply("550 Permission denied, write access is disabled for this folder");
            return;
        }
        File parent = target.getParentFile();
        if (parent == null || !parent.isDirectory()) {
            reply("550 Parent directory does not exist");
            return;
        }
        long offset = restartOffset;
        restartOffset = 0;
        // 先尝试落盘再等数据连接：名字里带设备不接受的字符或没有写权限时直接给出 550，
        // 否则客户端只拿到一个 426，界面上表现为「文件复制后不见了」。
        OutputStream output = null;
        RandomAccessFile random = null;
        try {
            if (offset > 0) {
                random = new RandomAccessFile(target, "rw");
                random.seek(offset);
            } else {
                output = new FileOutputStream(target, append);
            }
        } catch (IOException e) {
            closeQuietly(output, random);
            reply("550 Cannot create file, the name is rejected by this device");
            return;
        }
        reply("150 Opening BINARY mode data connection");
        Socket data = openData();
        if (data == null) {
            closeQuietly(output, random);
            reply("425 Cannot open data connection");
            return;
        }
        try (Socket socket = data;
             InputStream input = new BufferedInputStream(socket.getInputStream())) {
            if (random != null) {
                copyToRandomAccess(input, random);
            } else {
                copy(input, output);
            }
        } catch (IOException e) {
            reply("426 Transfer aborted");
            return;
        } finally {
            closeQuietly(output, random);
        }
        scan(target);
        reply("226 Transfer complete");
    }

    private void delete(String argument) throws IOException {
        File target = currentFile(argument);
        if (!target.isFile()) {
            reply("550 Not a plain file");
            return;
        }
        if (!FtpWritePolicy.canModifyEntry(root(), target)) {
            reply("550 Permission denied");
            return;
        }
        reply(target.delete() ? "250 File deleted" : "550 Delete failed");
    }

    private void renameSource(String argument) throws IOException {
        File target = currentFile(argument);
        if (!target.exists()) {
            reply("550 No such file or directory");
            return;
        }
        if (!FtpWritePolicy.canModifyEntry(root(), target)) {
            reply("550 Permission denied");
            return;
        }
        renameFrom = target;
        reply("350 Ready for destination name");
    }

    private void renameTarget(String argument) throws IOException {
        if (renameFrom == null) {
            reply("503 RNFR required first");
            return;
        }
        File source = renameFrom;
        renameFrom = null;
        File target = currentFile(argument);
        File parent = target.getParentFile();
        if (parent == null || !parent.isDirectory()) {
            reply("550 Destination directory missing");
            return;
        }
        // 能否改名取决于目标所在目录是否可写，而不是目标条目自身（它可能还不存在）。
        if (!FtpWritePolicy.canWrite(root(), parent)) {
            reply("550 Permission denied");
            return;
        }
        if (target.equals(source)) {
            reply("250 Rename successful");
            return;
        }
        // Windows 的移动/覆盖是直接 RNTO 到已存在的名字，先清掉目标再改名。
        if (target.exists() && !target.delete()) {
            reply("550 Destination already exists");
            return;
        }
        reply(source.renameTo(target) ? "250 Rename successful" : "550 Rename failed");
    }

    private void makeDirectory(String argument) throws IOException {
        File target = currentFile(argument);
        if (!FtpWritePolicy.canWrite(root(), target)) {
            reply("550 Permission denied");
            return;
        }
        if (target.exists()) {
            reply("550 Already exists");
            return;
        }
        if (target.mkdir()) {
            String virtual = FtpPaths.of(root(), target);
            reply("257 \"" + (virtual == null ? argument : virtual) + "\" created");
        } else {
            reply("550 Create directory failed");
        }
    }

    private void removeDirectory(String argument) throws IOException {
        File target = currentFile(argument);
        if ("/".equals(FtpPaths.of(root(), target))) {
            reply("550 Cannot remove the shared root");
            return;
        }
        if (!target.isDirectory()) {
            reply("550 Not a directory");
            return;
        }
        if (!FtpWritePolicy.canModifyEntry(root(), target)) {
            reply("550 Permission denied");
            return;
        }
        reply(target.delete() ? "250 Directory removed" : "550 Remove failed");
    }

    private String stripOptions(String argument) {
        if (argument == null || argument.isEmpty()) {
            return argument;
        }
        String value = argument.trim();
        if (value.startsWith("-")) {
            int space = value.indexOf(' ');
            return space < 0 ? "" : value.substring(space + 1).trim();
        }
        return value;
    }

    private File currentFile(String argument) {
        return FtpPaths.resolve(root(), FtpPaths.normalize(argument, cwd));
    }

    private File root() {
        return core.root();
    }

    private Socket openData() {
        try {
            if (passive != null) {
                passive.setSoTimeout(DATA_TIMEOUT_MS);
                Socket socket = passive.accept();
                socket.setSoTimeout(DATA_TIMEOUT_MS);
                socket.setTcpNoDelay(true);
                closePassive();
                return socket;
            }
            if (activeTarget != null) {
                Socket socket = new Socket();
                socket.connect(activeTarget, DATA_TIMEOUT_MS);
                socket.setSoTimeout(DATA_TIMEOUT_MS);
                socket.setTcpNoDelay(true);
                activeTarget = null;
                return socket;
            }
        } catch (IOException ignored) {
            // 数据连接建立失败
        }
        closePassive();
        activeTarget = null;
        return null;
    }

    private void closePassive() {
        if (passive != null) {
            try {
                passive.close();
            } catch (IOException ignored) {
                // 已关闭
            }
            passive = null;
        }
    }

    private static long copy(InputStream input, OutputStream output) throws IOException {
        byte[] buffer = new byte[64 * 1024];
        long total = 0;
        int read;
        while ((read = input.read(buffer)) > 0) {
            output.write(buffer, 0, read);
            total += read;
        }
        return total;
    }

    private static long copyToRandomAccess(InputStream input, RandomAccessFile output)
            throws IOException {
        byte[] buffer = new byte[64 * 1024];
        long total = 0;
        int read;
        while ((read = input.read(buffer)) > 0) {
            output.write(buffer, 0, read);
            total += read;
        }
        return total;
    }

    private static void skipFully(InputStream input, long count) throws IOException {
        long remaining = count;
        while (remaining > 0) {
            long skipped = input.skip(remaining);
            if (skipped <= 0) {
                if (input.read() < 0) {
                    return;
                }
                remaining--;
            } else {
                remaining -= skipped;
            }
        }
    }

    private static Charset gbkCharset() {
        try {
            return Charset.forName("GBK");
        } catch (RuntimeException e) {
            return StandardCharsets.UTF_8;
        }
    }

    /** 按行读控制连接：去掉行尾 CRLF，行内字节交给 decode。 */
    private String readLine(InputStream input) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream(64);
        int value;
        while ((value = input.read()) != -1) {
            if (value == '\n') {
                break;
            }
            if (value != '\r') {
                bytes.write(value);
            }
            if (bytes.size() > MAX_LINE) {
                throw new IOException("command line too long");
            }
        }
        if (value == -1 && bytes.size() == 0) {
            return null;
        }
        return decode(bytes.toByteArray());
    }

    /**
     * 正常按 UTF-8 解码；坏字节占非 ASCII 字符一半以上说明整条不是 UTF-8
     * （客户端按本地代码页 GBK 发名字），改按 GBK 解，并把本会话的回包也切到 GBK。
     * 只是零星坏字节时仍按 UTF-8 解，保住名字里剩下的中文，坏字节由 FtpPaths 清洗。
     */
    private String decode(byte[] bytes) {
        String utf8 = new String(bytes, StandardCharsets.UTF_8);
        int broken = 0;
        int nonAscii = 0;
        for (int i = 0; i < utf8.length(); i++) {
            char value = utf8.charAt(i);
            if (value > 0x7F) {
                nonAscii++;
                if (value == '\uFFFD') {
                    broken++;
                }
            }
        }
        if (broken == 0 || broken * 2 < nonAscii) {
            return utf8;
        }
        String legacy = new String(bytes, GBK);
        if (legacy.indexOf('\uFFFD') >= 0) {
            return utf8;
        }
        sessionCharset = GBK;
        return legacy;
    }

    private static void closeQuietly(OutputStream output, RandomAccessFile random) {
        try {
            if (output != null) {
                output.close();
            }
        } catch (IOException ignored) {
            // 已关闭
        }
        try {
            if (random != null) {
                random.close();
            }
        } catch (IOException ignored) {
            // 已关闭
        }
    }

    /** 写入共享存储后通知媒体库，避免电脑上传的文件在图库/文件管理器里查不到。 */
    private static void scan(File file) {
        try {
            MediaScannerConnection.scanFile(LocalWeaveApp.get(),
                    new String[]{file.getAbsolutePath()}, null, null);
        } catch (RuntimeException ignored) {
            // 扫描失败不影响传输结果
        }
    }

    private void reply(String line) throws IOException {
        writer.write((line + "\r\n").getBytes(sessionCharset));
        writer.flush();
    }
}
