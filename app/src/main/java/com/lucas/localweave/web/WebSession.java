package com.lucas.localweave.web;

import com.lucas.localweave.ftp.FtpServerManager;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Socket;
import java.net.URI;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** 处理单个 HTTP 请求：目录页、文件下载与 WSD 元数据交换。只读，不接收上传。 */
final class WebSession implements Runnable {
    private static final int MAX_LINE = 4096;
    private static final int MAX_BODY = 65536;
    private static final int TIMEOUT_MS = 15000;
    private static final int BUFFER = 64 * 1024;

    private final WebServerCore server;
    private final Socket socket;

    WebSession(WebServerCore server, Socket socket) {
        this.server = server;
        this.socket = socket;
    }

    @Override
    public void run() {
        try {
            socket.setSoTimeout(TIMEOUT_MS);
            InputStream input = new BufferedInputStream(socket.getInputStream());
            String requestLine = readLine(input);
            if (requestLine == null) {
                return;
            }
            Map<String, String> headers = readHeaders(input);
            String[] parts = requestLine.trim().split("\\s+");
            if (parts.length < 2) {
                respond(400, "Bad Request", "text/plain; charset=utf-8", "bad request", false);
                return;
            }
            String method = parts[0].toUpperCase(Locale.US);
            boolean head = "HEAD".equals(method);
            String target = parts[1];
            int query = target.indexOf('?');
            if (query >= 0) {
                target = target.substring(0, query);
            }
            String path = decode(target);

            if ("/wsd/device".equals(path) || "/wsd/metadata".equals(path)) {
                respondMetadata(method, headers, input);
                return;
            }
            if ("/upnp/description.xml".equals(path)) {
                respond(200, "OK", "text/xml; charset=utf-8",
                        WsdDocuments.upnpDescription(server.deviceName(), server.udn()), head);
                return;
            }
            if (!"GET".equals(method) && !head) {
                respond(405, "Method Not Allowed", "text/plain; charset=utf-8",
                        "method not allowed", false);
                return;
            }

            File file = WebPaths.resolve(server.root(), path);
            if (file.isDirectory()) {
                if (!path.endsWith("/")) {
                    redirect(path + "/");
                    return;
                }
                respondListing(path, file, head);
            } else if (file.isFile()) {
                respondFile(file, head);
            } else {
                respond(404, "Not Found", "text/plain; charset=utf-8", "not found", head);
            }
        } catch (IOException ignored) {
            // 客户端提前断开、超时或写入失败
        } finally {
            close();
            server.remove(this);
        }
    }

    void close() {
        try {
            socket.close();
        } catch (IOException ignored) {
            // 已关闭
        }
    }

    private void respondListing(String path, File dir, boolean head) throws IOException {
        File[] files = dir.listFiles();
        List<File> children = new ArrayList<>();
        if (files != null) {
            Collections.addAll(children, files);
        }
        // 去掉结尾斜杠再拼链接，否则「上一级」「子目录」都会多算一层斜杠
        String virtual = WebPaths.normalize(path);
        String host = socket.getLocalAddress().getHostAddress();
        String ftpUrl = String.format(Locale.US, "ftp://%s:%d/", host,
                FtpServerManager.get().port());
        respond(200, "OK", "text/html; charset=utf-8",
                WebPage.directory(virtual, dir.getAbsolutePath(), children,
                        server.deviceName(), ftpUrl), head);
    }

    private void respondFile(File file, boolean head) throws IOException {
        OutputStream out = new BufferedOutputStream(socket.getOutputStream(), BUFFER);
        String header = "HTTP/1.1 200 OK\r\n"
                + "Content-Type: " + WebPage.contentType(file.getName()) + "\r\n"
                + "Content-Length: " + file.length() + "\r\n"
                + "Content-Disposition: inline; filename*=UTF-8''"
                + WebPaths.encodeName(file.getName()) + "\r\n"
                + "Cache-Control: no-store\r\n"
                + "Connection: close\r\n\r\n";
        out.write(header.getBytes(StandardCharsets.ISO_8859_1));
        if (!head) {
            InputStream in = new FileInputStream(file);
            try {
                byte[] buffer = new byte[BUFFER];
                int count;
                while ((count = in.read(buffer)) != -1) {
                    out.write(buffer, 0, count);
                }
            } finally {
                in.close();
            }
        }
        out.flush();
    }

    private void respondMetadata(String method, Map<String, String> headers, InputStream input)
            throws IOException {
        String presentation = "http://" + socket.getLocalAddress().getHostAddress()
                + ":" + server.port() + "/";
        String body = WsdDocuments.deviceMetadataBody(server.endpoint(), server.deviceName(),
                presentation);
        String document;
        if ("POST".equals(method)) {
            String relatesTo = WsdDocuments.elementValue(readBody(input, headers), "MessageID>");
            document = WsdDocuments.getResponse(body, relatesTo);
        } else {
            document = "<?xml version=\"1.0\" encoding=\"utf-8\"?>" + body;
        }
        respond(200, "OK", "application/soap+xml; charset=utf-8", document, false);
    }

    private void respond(int code, String reason, String contentType, String body, boolean head)
            throws IOException {
        byte[] data = body.getBytes(StandardCharsets.UTF_8);
        OutputStream out = socket.getOutputStream();
        String header = "HTTP/1.1 " + code + " " + reason + "\r\n"
                + "Content-Type: " + contentType + "\r\n"
                + "Content-Length: " + data.length + "\r\n"
                + "Cache-Control: no-store\r\n"
                + "Connection: close\r\n\r\n";
        out.write(header.getBytes(StandardCharsets.ISO_8859_1));
        if (!head) {
            out.write(data);
        }
        out.flush();
    }

    private void redirect(String path) throws IOException {
        String header = "HTTP/1.1 301 Moved Permanently\r\n"
                + "Location: " + WebPaths.encodePath(path) + "\r\n"
                + "Content-Length: 0\r\n"
                + "Connection: close\r\n\r\n";
        OutputStream out = socket.getOutputStream();
        out.write(header.getBytes(StandardCharsets.ISO_8859_1));
        out.flush();
    }

    private static String decode(String value) {
        try {
            String decoded = new URI(value).getPath();
            return decoded == null || decoded.isEmpty() ? "/" : decoded;
        } catch (URISyntaxException e) {
            return value;
        }
    }

    private static String readLine(InputStream input) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream(128);
        int value = -1;
        while ((value = input.read()) != -1) {
            if (value == '\n') {
                break;
            }
            if (value != '\r') {
                bytes.write(value);
            }
            if (bytes.size() > MAX_LINE) {
                throw new IOException("request line too long");
            }
        }
        if (value == -1 && bytes.size() == 0) {
            return null;
        }
        return new String(bytes.toByteArray(), StandardCharsets.ISO_8859_1);
    }

    private static Map<String, String> readHeaders(InputStream input) throws IOException {
        Map<String, String> headers = new HashMap<>();
        String line;
        while ((line = readLine(input)) != null && !line.isEmpty()) {
            int colon = line.indexOf(':');
            if (colon > 0) {
                headers.put(line.substring(0, colon).trim().toLowerCase(Locale.US),
                        line.substring(colon + 1).trim());
            }
        }
        return headers;
    }

    private static String readBody(InputStream input, Map<String, String> headers) {
        String raw = headers.get("content-length");
        if (raw == null) {
            return "";
        }
        int length;
        try {
            length = Integer.parseInt(raw.trim());
        } catch (NumberFormatException e) {
            return "";
        }
        if (length <= 0 || length > MAX_BODY) {
            return "";
        }
        byte[] buffer = new byte[length];
        int read = 0;
        try {
            while (read < length) {
                int count = input.read(buffer, read, length - read);
                if (count < 0) {
                    break;
                }
                read += count;
            }
        } catch (IOException e) {
            return "";
        }
        return new String(buffer, 0, read, StandardCharsets.UTF_8);
    }
}
