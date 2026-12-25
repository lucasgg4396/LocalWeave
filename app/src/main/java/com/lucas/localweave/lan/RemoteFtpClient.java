package com.lucas.localweave.lan;

import java.io.BufferedReader;
import java.io.Closeable;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** 只读的极简 FTP 客户端：匿名登录、列目录、下载文件，用于浏览局域网上的其它共享。 */
public final class RemoteFtpClient implements Closeable {
    private static final Pattern PASSIVE = Pattern.compile(
            "(\\d+),(\\d+),(\\d+),(\\d+),(\\d+),(\\d+)");
    private static final Pattern UNIX_LIST = Pattern.compile(
            "^([-dl])\\S{9}\\s+\\S+\\s+\\S+\\s+\\S+\\s+(\\d+)\\s+\\S+\\s+\\S+\\s+\\S+\\s+(.+)$");
    private static final Pattern DOS_LIST = Pattern.compile(
            "^\\d{2}-\\d{2}-\\d{2,4}\\s+(\\d{1,2}:\\d{2}(?:AM|PM)?)\\s+(<DIR>|\\d+)\\s+(.+)$",
            Pattern.CASE_INSENSITIVE);

    public static final class Entry {
        public final String name;
        public final boolean directory;
        public final long size;

        Entry(String name, boolean directory, long size) {
            this.name = name;
            this.directory = directory;
            this.size = size;
        }
    }

    private Socket control;
    private BufferedReader reader;
    private OutputStream writer;

    public synchronized void connect(String host, int port) throws IOException {        control = new Socket();
        control.connect(new InetSocketAddress(host, port), 5000);
        control.setSoTimeout(15000);
        reader = new BufferedReader(
                new InputStreamReader(control.getInputStream(), StandardCharsets.UTF_8));
        writer = control.getOutputStream();
        expect(220, readReply());
        send("USER anonymous");
        expect(readReply(), 230, 331);
        send("PASS anonymous@");
        expect(readReply(), 230, 202);
        send("TYPE I");
        expect(readReply(), 200);
        send("OPTS UTF8 ON");
        readReply();
    }

    public synchronized List<Entry> list(String path) throws IOException {
        Socket data = openPassive();
        send("LIST " + path);
        Reply reply = readReply();
        if (reply.code != 150 && reply.code != 125) {
            closeQuietly(data);
            throw new IOException(reply.text);
        }
        List<Entry> entries = new ArrayList<>();
        try (BufferedReader stream = new BufferedReader(
                new InputStreamReader(data.getInputStream(), StandardCharsets.UTF_8))) {
            String line;
            while ((line = stream.readLine()) != null) {
                Entry entry = parseLine(line);
                if (entry != null) {
                    entries.add(entry);
                }
            }
        } finally {
            closeQuietly(data);
        }
        readReply();
        return entries;
    }

    public synchronized void retrieve(String path, OutputStream output) throws IOException {
        Socket data = openPassive();
        send("RETR " + path);
        Reply reply = readReply();
        if (reply.code != 150 && reply.code != 125) {
            closeQuietly(data);
            throw new IOException(reply.text);
        }
        try (Socket socket = data; InputStream input = socket.getInputStream()) {
            byte[] buffer = new byte[64 * 1024];
            int read;
            while ((read = input.read(buffer)) > 0) {
                output.write(buffer, 0, read);
            }
            output.flush();
        }
        readReply();
    }

    /** 直接关闭控制连接：不等待 QUIT 应答，避免传输卡住时把调用线程一起阻塞。 */
    @Override
    public void close() {
        if (control != null) {
            closeQuietly(control);
            control = null;
        }
    }

    private Socket openPassive() throws IOException {
        send("PASV");
        Reply reply = readReply();
        if (reply.code != 227) {
            throw new IOException(reply.text);
        }
        Matcher matcher = PASSIVE.matcher(reply.text);
        if (!matcher.find()) {
            throw new IOException(reply.text);
        }
        int port = Integer.parseInt(matcher.group(5)) * 256 + Integer.parseInt(matcher.group(6));
        String host = control.getInetAddress().getHostAddress();
        Socket data = new Socket();
        try {
            data.connect(new InetSocketAddress(host, port), 8000);
            data.setSoTimeout(15000);
            return data;
        } catch (IOException e) {
            closeQuietly(data);
            throw e;
        }
    }

    private Entry parseLine(String line) {
        Matcher unix = UNIX_LIST.matcher(line);
        if (unix.matches()) {
            String name = unix.group(3).trim();
            if (name.isEmpty() || ".".equals(name) || "..".equals(name)) {
                return null;
            }
            boolean directory = "d".equals(unix.group(1)) || "l".equals(unix.group(1));
            long size = 0;
            try {
                size = Long.parseLong(unix.group(2));
            } catch (NumberFormatException ignored) {
                // 目录不带大小
            }
            return new Entry(name, directory, size);
        }
        Matcher dos = DOS_LIST.matcher(line);
        if (dos.matches()) {
            String name = dos.group(3).trim();
            if (name.isEmpty()) {
                return null;
            }
            boolean directory = "<DIR>".equalsIgnoreCase(dos.group(2));
            long size = 0;
            if (!directory) {
                try {
                    size = Long.parseLong(dos.group(2));
                } catch (NumberFormatException ignored) {
                    // 保持 0
                }
            }
            return new Entry(name, directory, size);
        }
        return null;
    }

    private void send(String command) throws IOException {
        writer.write((command + "\r\n").getBytes(StandardCharsets.UTF_8));
        writer.flush();
    }

    private Reply readReply() throws IOException {
        String line = reader.readLine();
        if (line == null) {
            throw new IOException("connection closed");
        }
        if (line.length() < 4) {
            return new Reply(0, line);
        }
        int code = 0;
        try {
            code = Integer.parseInt(line.substring(0, 3));
        } catch (NumberFormatException ignored) {
            // 非标准应答
        }
        String text = line;
        if (line.charAt(3) == '-') {
            StringBuilder builder = new StringBuilder(line);
            String prefix = line.substring(0, 3) + " ";
            while (true) {
                String next = reader.readLine();
                if (next == null) {
                    break;
                }
                builder.append('\n').append(next);
                if (next.startsWith(prefix)) {
                    text = next;
                    break;
                }
            }
        }
        return new Reply(code, text);
    }

    private static void expect(Reply reply, int... codes) throws IOException {
        for (int code : codes) {
            if (reply.code == code) {
                return;
            }
        }
        throw new IOException(reply.text);
    }

    private static void expect(int code, Reply reply) throws IOException {
        expect(reply, code);
    }

    private static void closeQuietly(Closeable closeable) {
        try {
            closeable.close();
        } catch (IOException ignored) {
            // 已关闭
        }
    }

    private static final class Reply {
        final int code;
        final String text;

        Reply(int code, String text) {
            this.code = code;
            this.text = text == null ? "" : text.toLowerCase(Locale.US);
        }
    }
}
