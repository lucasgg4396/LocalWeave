package com.lucas.localweave.smb;

import android.util.Log;

import java.io.ByteArrayOutputStream;
import java.io.Closeable;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.List;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * 只读的极简 SMB2 客户端：访客（空密码）认证 + 浏览目录 + 下载文件 + 枚举共享名。
 * 只协商 SMB 2.0.2 / 2.1，不涉及 SMB1、签名、加密与 NTLMv1。
 */
public final class SmbConnection implements Closeable {
    private static final String TAG = "LocalWeaveSmb";
    private static final int CMD_NEGOTIATE = 0x0000;
    private static final int CMD_SESSION_SETUP = 0x0001;
    private static final int CMD_TREE_CONNECT = 0x0003;
    private static final int CMD_CREATE = 0x0005;
    private static final int CMD_CLOSE = 0x0006;
    private static final int CMD_READ = 0x0008;
    private static final int CMD_WRITE = 0x0009;
    private static final int CMD_QUERY_DIRECTORY = 0x000E;

    private static final int STATUS_SUCCESS = 0;
    private static final int STATUS_PENDING = 0x00000103;
    private static final int STATUS_MORE_PROCESSING_REQUIRED = 0xC0000016;
    private static final int STATUS_END_OF_FILE = 0xC0000011;
    private static final int STATUS_NO_MORE_FILES = 0x80000006;

    /** 空密码的 NT 哈希是固定常量，省掉 MD4 自实现。 */
    private static final byte[] NT_HASH_EMPTY = hex("31d6cfe0d16ae931b73c59d7e0c089c0");
    private static final byte[] OID_SPNEGO = {0x06, 0x06, 0x2b, 0x06, 0x01, 0x05, 0x05, 0x02};
    private static final byte[] OID_NTLM = {0x06, 0x0a, 0x2b, 0x06, 0x01, 0x04, 0x01,
            (byte) 0x82, 0x37, 0x02, 0x02, 0x0a};
    // UUID_NDR byte order for srvsvc: 4b324fc8-1670-01d3-1278-5a47bf6ee188.
    private static final byte[] UUID_SRVSVC = hex("c84f324b7016d30112785a47bf6ee188");
    private static final byte[] UUID_NDR32 = hex("045d888aeb1cc9119fe808002b104860");

    private static final int PTYPE_RESPONSE = 2;
    private static final int PTYPE_FAULT = 3;
    private static final int PTYPE_BIND = 11;
    private static final int PTYPE_BIND_ACK = 12;
    private static final int PTYPE_BIND_NAK = 13;

    private static final int READ_CHUNK = 64 * 1024;

    private final String host;
    private Socket socket;
    private InputStream in;
    private OutputStream out;
    private long messageId;
    private long sessionId;
    private final ByteArrayOutputStream rpcBuffer = new ByteArrayOutputStream();

    public SmbConnection(String host) {
        this.host = host;
    }

    // ---------- 连接与认证 ----------

    public void connect() throws IOException {
        socket = new Socket();
        socket.connect(new InetSocketAddress(host, 445), 5000);
        socket.setSoTimeout(15000);
        in = socket.getInputStream();
        out = socket.getOutputStream();
        negotiate();
        authenticate();
    }

    private void negotiate() throws IOException {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        put16(b, 36);
        put16(b, 2);
        put16(b, 0x01);
        put16(b, 0);
        put32(b, 0);
        byte[] guid = new byte[16];
        new SecureRandom().nextBytes(guid);
        b.write(guid, 0, 16);
        put64(b, 0);
        put16(b, 0x0202);
        put16(b, 0x0210);
        byte[] resp = request(CMD_NEGOTIATE, b.toByteArray(), 0, 0);
        expect(resp, "NEGOTIATE");
    }

    /** 先尝试 SMB null session，再尝试空用户名和 Guest 的空密码 NTLM 登录。 */
    private void authenticate() throws IOException {
        IOException last = null;
        try {
            if (authenticateAnonymous()) {
                return;
            }
        } catch (IOException e) {
            last = e;
            Log.w(TAG, "anonymous session failed", e);
        }
        String[] users = {"", "Guest"};
        for (String user : users) {
            try {
                if (authenticateAs(user)) {
                    return;
                }
            } catch (IOException e) {
                last = e;
                Log.w(TAG, "session user=" + user + " failed", e);
            }
            reconnectAndNegotiate();
        }
        throw last == null ? new IOException("guest logon failed") : last;
    }

    /** SMB null session uses an empty security buffer, not an NTLM response for an empty user. */
    private boolean authenticateAnonymous() throws IOException {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        put16(b, 25);
        b.write(0);
        b.write(0x01);
        put32(b, 0);
        put32(b, 0);
        put16(b, 0);
        put16(b, 0);
        put64(b, 0);
        byte[] resp = request(CMD_SESSION_SETUP, b.toByteArray(), 0, 0);
        int code = status(resp);
        if (code == STATUS_SUCCESS) {
            sessionId = u64(resp, 40);
            Log.i(TAG, "session anonymous flags=0x" + Integer.toHexString(u16(resp, 66)));
            return true;
        }
        throw new IOException("anonymous SESSION_SETUP " + statusName(code));
    }

    private void reconnectAndNegotiate() throws IOException {
        closeQuietly();
        sessionId = 0;
        socket = new Socket();
        socket.connect(new InetSocketAddress(host, 445), 5000);
        socket.setSoTimeout(15000);
        in = socket.getInputStream();
        out = socket.getOutputStream();
        negotiate();
    }

    private boolean authenticateAs(String user) throws IOException {
        sessionId = 0;
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        put16(b, 25);
        b.write(0);
        b.write(0x01);
        put32(b, 0);
        put32(b, 0);
        byte[] token = spnegoInit(ntlmType1());
        put16(b, 88);
        put16(b, token.length);
        put64(b, 0);
        b.write(token, 0, token.length);
        byte[] resp = request(CMD_SESSION_SETUP, b.toByteArray(), 0, 0);
        int status = status(resp);
        sessionId = u64(resp, 40);
        if (status == STATUS_SUCCESS) {
            return true;
        }
        if (status != STATUS_MORE_PROCESSING_REQUIRED) {
            throw new IOException("SESSION_SETUP " + statusName(status));
        }
        int secOffset = u16(resp, 68);
        int secLength = u16(resp, 70);
        if (secLength <= 0 || secOffset + secLength > resp.length) {
            throw new IOException("SESSION_SETUP challenge missing");
        }
        byte[] challenge = new byte[secLength];
        System.arraycopy(resp, secOffset, challenge, 0, secLength);
        byte[] type2 = extractNtlm(challenge);
        if (type2 == null) {
            throw new IOException("SESSION_SETUP challenge invalid");
        }

        ByteArrayOutputStream c = new ByteArrayOutputStream();
        put16(c, 25);
        c.write(0);
        c.write(0x01);
        put32(c, 0);
        put32(c, 0);
        byte[] auth = spnegoResp(ntlmType3(user, type2));
        put16(c, 88);
        put16(c, auth.length);
        put64(c, 0);
        c.write(auth, 0, auth.length);
        byte[] done = request(CMD_SESSION_SETUP, c.toByteArray(), 0, sessionId);
        int code = status(done);
        if (code == STATUS_SUCCESS) {
            sessionId = u64(done, 40);
            Log.i(TAG, "session user=" + user + " flags=0x"
                    + Integer.toHexString(u16(done, 66)));
            return true;
        }
        throw new IOException("SESSION_SETUP " + statusName(code));
    }

    // ---------- 共享与目录 ----------

    /** 打开某个共享（如 Users），返回供后续目录操作使用的树 ID。 */
    public int openShare(String share) throws IOException {
        return treeConnect(share);
    }

    private int treeConnect(String share) throws IOException {
        byte[] path = ("\\\\" + host + "\\" + share).getBytes(StandardCharsets.UTF_16LE);
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        put16(b, 9);
        b.write(0);
        b.write(0);
        put16(b, 72);
        put16(b, path.length);
        b.write(path, 0, path.length);
        byte[] resp = request(CMD_TREE_CONNECT, b.toByteArray(), 0, sessionId);
        expect(resp, "TREE_CONNECT " + share);
        return (int) u32(resp, 36);
    }

    /** path 为共享内相对路径，空串表示共享根目录。 */
    public List<SmbEntry> list(int treeId, String path) throws IOException {
        byte[] fileId = new byte[16];
        int status = create(treeId, path, 0x00100081, 0x00, 0x01, fileId);
        if (status != STATUS_SUCCESS) {
            throw new IOException("CREATE " + path + " " + statusName(status));
        }
        List<SmbEntry> entries = new ArrayList<>();
        byte[] mask = "*".getBytes(StandardCharsets.UTF_16LE);
        try {
            while (true) {
                ByteArrayOutputStream q = new ByteArrayOutputStream();
                put16(q, 33);
                q.write(0x25);
                q.write(0);
                put32(q, 0);
                q.write(fileId, 0, 16);
                put16(q, 96);
                put16(q, mask.length);
                put32(q, READ_CHUNK);
                q.write(mask, 0, mask.length);
                byte[] resp = request(CMD_QUERY_DIRECTORY, q.toByteArray(), treeId, sessionId);
                int code = status(resp);
                if (code == STATUS_NO_MORE_FILES) {
                    break;
                }
                if (code != STATUS_SUCCESS) {
                    throw new IOException("QUERY_DIRECTORY " + statusName(code));
                }
                int offset = u16(resp, 66);
                int length = u16(resp, 68);
                int end = Math.min(offset + length, resp.length);
                int pos = offset;
                while (pos + 104 <= end) {
                    int next = (int) u32(resp, pos);
                    int attrs = (int) u32(resp, pos + 56);
                    int nameLength = (int) u32(resp, pos + 60);
                    long size = u64(resp, pos + 40);
                    if (nameLength > 0 && pos + 104 + nameLength <= end) {
                        String name = new String(resp, pos + 104, nameLength,
                                StandardCharsets.UTF_16LE);
                        if (!".".equals(name) && !"..".equals(name)) {
                            entries.add(new SmbEntry(name, (attrs & 0x10) != 0, size));
                        }
                    }
                    if (next <= 0) {
                        break;
                    }
                    pos += next;
                }
            }
        } finally {
            closeFile(treeId, fileId);
        }
        return entries;
    }

    public void retrieve(int treeId, String path, OutputStream output) throws IOException {
        byte[] fileId = new byte[16];
        int status = create(treeId, path, 0x00120089, 0x00, 0x00, fileId);
        if (status != STATUS_SUCCESS) {
            throw new IOException("CREATE " + path + " " + statusName(status));
        }
        try {
            long offset = 0;
            byte[] buffer = new byte[READ_CHUNK];
            while (true) {
                ByteArrayOutputStream r = new ByteArrayOutputStream();
                put16(r, 49);
                r.write(0);
                r.write(0);
                put32(r, READ_CHUNK);
                put64(r, offset);
                r.write(fileId, 0, 16);
                put32(r, 0);
                put32(r, 0);
                put32(r, 0);
                put16(r, 0);
                put16(r, 0);
                r.write(0);
                byte[] resp = request(CMD_READ, r.toByteArray(), treeId, sessionId);
                int code = status(resp);
                if (code == STATUS_END_OF_FILE) {
                    break;
                }
                if (code != STATUS_SUCCESS) {
                    throw new IOException("READ " + statusName(code));
                }
                int dataOffset = resp[66] & 0xFF;
                int dataLength = (int) u32(resp, 68);
                if (dataLength <= 0) {
                    break;
                }
                if (dataLength > buffer.length) {
                    buffer = new byte[dataLength];
                }
                System.arraycopy(resp, dataOffset, buffer, 0, dataLength);
                output.write(buffer, 0, dataLength);
                offset += dataLength;
            }
            output.flush();
        } finally {
            closeFile(treeId, fileId);
        }
    }

    private int create(int treeId, String path, int access, int attrs, int options,
            byte[] fileIdOut) throws IOException {
        byte[] name = path.getBytes(StandardCharsets.UTF_16LE);
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        put16(b, 57);
        b.write(0);
        b.write(0);
        put32(b, 2);
        put64(b, 0);
        put64(b, 0);
        put32(b, access);
        put32(b, attrs);
        put32(b, 7);
        put32(b, 1);
        put32(b, options);
        put16(b, 120);
        put16(b, name.length);
        put32(b, 0);
        put32(b, 0);
        b.write(name, 0, name.length);
        // 根目录名长度为 0 时仍要留 1 字节缓冲，否则服务端判为参数非法
        if (name.length == 0) {
            b.write(0);
        }
        byte[] resp = request(CMD_CREATE, b.toByteArray(), treeId, sessionId);
        int code = status(resp);
        if (code == STATUS_SUCCESS) {
            System.arraycopy(resp, 128, fileIdOut, 0, 16);
        }
        return code;
    }

    private void closeFile(int treeId, byte[] fileId) throws IOException {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        put16(b, 24);
        put16(b, 0);
        put32(b, 0);
        b.write(fileId, 0, 16);
        request(CMD_CLOSE, b.toByteArray(), treeId, sessionId);
    }

    // ---------- 共享名枚举（IPC$ + SRVSVC） ----------

    /**
     * 通过 srvsvc 的 NetrShareEnum（level 0）取共享名，过滤掉 IPC$ 等隐藏共享。
     * 访客/匿名会话下多数 Windows 电脑也能列出；若服务端策略禁止，调用方退化为手动输入。
     */
    public List<String> shares() throws IOException {
        try {
            return enumerateShares();
        } catch (IOException e) {
            Log.i(TAG, "srvsvc enumerate failed: " + e.getMessage());
            throw e;
        }
    }

    private List<String> enumerateShares() throws IOException {
        Log.i(TAG, "enumerating shares via srvsvc host=" + host);
        int ipcTree = treeConnect("IPC$");
        byte[] pipe = new byte[16];
        int status = create(ipcTree, "srvsvc", 0x0012019F, 0x00, 0x00, pipe);
        if (status != STATUS_SUCCESS) {
            throw new IOException("srvsvc " + statusName(status));
        }
        try {
            rpcBuffer.reset();
            long callId = 1 + new SecureRandom().nextInt(0x3FFF);
            writePipe(ipcTree, pipe, bindPdu(callId));
            byte[] ack = readPdu(ipcTree, pipe);
            Log.i(TAG, "srvsvc bind response type=" + (ack[2] & 0xFF));
            int type = ack[2] & 0xFF;
            if (type == PTYPE_BIND_NAK) {
                throw new IOException("bind nak " + u16(ack, 16));
            }
            if (type != PTYPE_BIND_ACK) {
                throw new IOException("bind pkt " + type);
            }
            int result = bindResult(ack);
            if (result != 0) {
                throw new IOException("bind rejected " + result);
            }
            writePipe(ipcTree, pipe, requestPdu(callId + 1, 15, shareEnumStub()));
            byte[] resp = readPdu(ipcTree, pipe);
            Log.i(TAG, "srvsvc enum response type=" + (resp[2] & 0xFF));
            int respType = resp[2] & 0xFF;
            if (respType == PTYPE_FAULT) {
                throw new IOException("fault 0x" + Long.toHexString(u32(resp, 24)));
            }
            if (respType != PTYPE_RESPONSE) {
                throw new IOException("enum pkt " + respType);
            }
            int stubLength = Math.max(0, Math.min(u16(resp, 8) - 24, resp.length - 24));
            if (stubLength < 28) {
                throw new IOException("enum empty");
            }
            byte[] stub = new byte[stubLength];
            System.arraycopy(resp, 24, stub, 0, stubLength);
            long code = u32(stub, stub.length - 4);
            if (code != 0) {
                throw new IOException("enum status 0x" + Long.toHexString(code));
            }
            List<String> names = new ArrayList<>();
            for (String name : parseShareEnum(stub)) {
                if (!name.isEmpty() && !name.endsWith("$")) {
                    names.add(name);
                }
            }
            return names;
        } finally {
            closeQuietly(ipcTree, pipe);
        }
    }

    private static byte[] bindPdu(long callId) {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        b.write(5);
        b.write(0);
        b.write(PTYPE_BIND);
        b.write(0x03);
        b.write(0x10);
        b.write(0);
        b.write(0);
        b.write(0);
        put16(b, 72);
        put16(b, 0);
        put32(b, callId);
        put16(b, 4280);
        put16(b, 4280);
        put32(b, 0);
        b.write(1);
        b.write(0);
        put16(b, 0);
        put16(b, 0);
        b.write(1);
        b.write(0);
        b.write(UUID_SRVSVC, 0, 16);
        put16(b, 3);
        put16(b, 0);
        b.write(UUID_NDR32, 0, 16);
        put16(b, 2);
        put16(b, 0);
        return b.toByteArray();
    }

    /** bind_ack 的结果项：sec_addr 后按 4 字节对齐，然后是 num_results 与首个 result。 */
    private static int bindResult(byte[] ack) {
        int pos = 26 + u16(ack, 24);
        pos += (4 - (pos % 4)) % 4;
        if (pos + 6 > ack.length || (ack[pos] & 0xFF) == 0) {
            return -1;
        }
        return u16(ack, pos + 4);
    }

    private static byte[] requestPdu(long callId, int opnum, byte[] stub) {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        b.write(5);
        b.write(0);
        b.write(0);
        b.write(0x03);
        b.write(0x10);
        b.write(0);
        b.write(0);
        b.write(0);
        put16(b, 24 + stub.length);
        put16(b, 0);
        put32(b, callId);
        put32(b, stub.length);
        put16(b, 0);
        put16(b, opnum);
        b.write(stub, 0, stub.length);
        return b.toByteArray();
    }

    /** NetrShareEnum level 0 的 NDR 请求体：数组指针留空，由服务端回填。 */
    private byte[] shareEnumStub() {
        byte[] name = ("\\\\" + host).getBytes(StandardCharsets.UTF_16LE);
        int chars = name.length / 2 + 1;
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        put32(b, 0x00020000);
        put32(b, chars);
        put32(b, 0);
        put32(b, chars);
        b.write(name, 0, name.length);
        put16(b, 0);
        while (b.size() % 4 != 0) {
            b.write(0);
        }
        put32(b, 0); // SHARE_ENUM_STRUCT.Level
        put32(b, 0); // SHARE_ENUM_UNION switch (level 0)
        put32(b, 0x00020004); // SHARE_INFO_0_CONTAINER pointer
        // Empty SHARE_INFO_0_CONTAINER supplied for the out result.
        put32(b, 0);
        put32(b, 0);
        put32(b, 0xFFFFFFFFL); // PreferedMaximumLength
        put32(b, 0); // null ResumeHandle
        return b.toByteArray();
    }

    private static List<String> parseShareEnum(byte[] stub) {
        List<String> names = new ArrayList<>();
        if (stub.length < 28 || u32(stub, 0) != 0) {
            return names;
        }
        long countValue = u32(stub, 12);
        if (countValue > 65536) {
            return names;
        }
        int count = (int) countValue;
        int pointers = 24;
        int strings = pointers + count * 4;
        if (strings > stub.length - 4) {
            return names;
        }
        for (int i = 0; i < count; i++) {
            int pointerOffset = pointers + i * 4;
            long stringPointer = u32(stub, pointerOffset);
            if (stringPointer == 0 || strings + 12 > stub.length - 4) {
                continue;
            }
            long maxChars = u32(stub, strings);
            long offset = u32(stub, strings + 4);
            long chars = u32(stub, strings + 8);
            if (offset > maxChars || chars > maxChars - offset
                    || chars > (stub.length - strings - 16) / 2) {
                continue;
            }
            int byteLength = (int) chars * 2;
            names.add(new String(stub, strings + 12 + (int) offset * 2, byteLength,
                    StandardCharsets.UTF_16LE).replace("\u0000", ""));
            strings = (strings + 12 + (int) (offset + chars) * 2 + 3) & ~3;
        }
        return names;
    }

    private void closeQuietly(int treeId, byte[] fileId) {
        try {
            closeFile(treeId, fileId);
        } catch (IOException ignored) {
            // 管道已断开时忽略
        }
    }

    private void writePipe(int treeId, byte[] pipeId, byte[] data) throws IOException {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        put16(b, 49);
        put16(b, 112);
        put32(b, data.length);
        put64(b, 0);
        b.write(pipeId, 0, 16);
        put32(b, 0);
        put32(b, 0);
        put16(b, 0);
        put16(b, 0);
        put32(b, 0);
        b.write(data, 0, data.length);
        byte[] resp = request(CMD_WRITE, b.toByteArray(), treeId, sessionId);
        expect(resp, "WRITE pipe");
    }

    private byte[] readPipe(int treeId, byte[] pipeId) throws IOException {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        put16(b, 49);
        b.write(0);
        b.write(0);
        put32(b, 4280);
        put64(b, 0);
        b.write(pipeId, 0, 16);
        put32(b, 0);
        put32(b, 0);
        put32(b, 0);
        put16(b, 0);
        put16(b, 0);
        b.write(0);
        byte[] resp = request(CMD_READ, b.toByteArray(), treeId, sessionId);
        expect(resp, "READ pipe");
        int dataOffset = resp[66] & 0xFF;
        int dataLength = (int) u32(resp, 68);
        byte[] data = new byte[dataLength];
        System.arraycopy(resp, dataOffset, data, 0, dataLength);
        return data;
    }

    private byte[] readPdu(int treeId, byte[] pipeId) throws IOException {
        for (int attempt = 0; attempt < 40; attempt++) {
            byte[] buffered = rpcBuffer.toByteArray();
            if (buffered.length >= 16) {
                int fragLength = u16(buffered, 8);
                if (fragLength >= 16 && buffered.length >= fragLength) {
                    byte[] pdu = new byte[fragLength];
                    System.arraycopy(buffered, 0, pdu, 0, fragLength);
                    rpcBuffer.reset();
                    rpcBuffer.write(buffered, fragLength, buffered.length - fragLength);
                    return pdu;
                }
            }
            byte[] chunk = readPipe(treeId, pipeId);
            if (chunk.length == 0) {
                throw new IOException("srvsvc closed");
            }
            rpcBuffer.write(chunk, 0, chunk.length);
        }
        throw new IOException("srvsvc timeout");
    }

    // ---------- 报文与 NTLM ----------

    private byte[] request(int command, byte[] body, int treeId, long sid) throws IOException {
        ByteArrayOutputStream msg = new ByteArrayOutputStream();
        msg.write(0xFE);
        msg.write('S');
        msg.write('M');
        msg.write('B');
        put16(msg, 64);
        put16(msg, 1);
        put32(msg, 0);
        put16(msg, command);
        put16(msg, 1);
        put32(msg, 0);
        put32(msg, 0);
        put64(msg, messageId++);
        put32(msg, 0xFEFF);
        put32(msg, treeId);
        put64(msg, sid);
        msg.write(new byte[16], 0, 16);
        msg.write(body, 0, body.length);
        byte[] data = msg.toByteArray();
        out.write((byte) 0);
        out.write((data.length >> 16) & 0xFF);
        out.write((data.length >> 8) & 0xFF);
        out.write(data.length & 0xFF);
        out.write(data);
        out.flush();
        while (true) {
            byte[] header = new byte[4];
            readFully(header, 0, 4);
            int length = ((header[1] & 0xFF) << 16) | ((header[2] & 0xFF) << 8)
                    | (header[3] & 0xFF);
            byte[] response = new byte[length];
            readFully(response, 0, length);
            // Named-pipe reads may complete asynchronously; the final response follows
            // STATUS_PENDING on the same SMB connection.
            if (status(response) != STATUS_PENDING) {
                return response;
            }
        }
    }

    private void readFully(byte[] buffer, int offset, int length) throws IOException {
        int read = 0;
        while (read < length) {
            int count = in.read(buffer, offset + read, length - read);
            if (count < 0) {
                throw new IOException("connection closed");
            }
            read += count;
        }
    }

    private static void expect(byte[] response, String action) throws IOException {
        int code = status(response);
        if (code != STATUS_SUCCESS) {
            throw new IOException(action + " " + statusName(code));
        }
    }

    private static int status(byte[] message) {
        return message.length < 12 ? -1 : (int) u32(message, 8);
    }

    private static String statusName(int code) {
        switch (code) {
            case STATUS_SUCCESS:
                return "ok";
            case 0xC0000022:
                return "access denied";
            case 0xC0000034:
                return "not found";
            case 0xC000006D:
            case 0xC000006E:
                return "guest logon denied";
            case 0xC00000CC:
                return "share not found";
            case 0xC00000BB:
                return "not supported";
            case 0x80000006:
                return "no more files";
            default:
                return String.format("0x%08X", code);
        }
    }

    private static byte[] ntlmType1() {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        b.write("NTLMSSP\0".getBytes(StandardCharsets.ISO_8859_1), 0, 8);
        put32(b, 1);
        put32(b, 0x00088207);
        put16(b, 0);
        put16(b, 0);
        put32(b, 0);
        put16(b, 0);
        put16(b, 0);
        put32(b, 0);
        return b.toByteArray();
    }

    private byte[] ntlmType3(String user, byte[] type2) throws IOException {
        byte[] serverChallenge = new byte[8];
        System.arraycopy(type2, 24, serverChallenge, 0, 8);
        int targetLength = type2.length > 44 ? u16(type2, 40) : 0;
        int targetOffset = type2.length > 48 ? (int) u32(type2, 44) : 0;
        byte[] targetInfo = new byte[0];
        if (targetLength > 0 && targetOffset + targetLength <= type2.length) {
            targetInfo = new byte[targetLength];
            System.arraycopy(type2, targetOffset, targetInfo, 0, targetLength);
        }
        byte[] key = hmacMd5(NT_HASH_EMPTY,
                user.toUpperCase().getBytes(StandardCharsets.UTF_16LE));
        byte[] clientChallenge = new byte[8];
        new SecureRandom().nextBytes(clientChallenge);
        ByteArrayOutputStream blob = new ByteArrayOutputStream();
        blob.write(0x01);
        blob.write(0x01);
        blob.write(new byte[6], 0, 6);
        put64(blob, (System.currentTimeMillis() + 11644473600000L) * 10000L);
        blob.write(clientChallenge, 0, 8);
        blob.write(new byte[4], 0, 4);
        blob.write(targetInfo, 0, targetInfo.length);
        blob.write(new byte[4], 0, 4);
        byte[] blobBytes = blob.toByteArray();
        byte[] proof = hmacMd5(key, concat(serverChallenge, blobBytes));
        byte[] ntResponse = concat(proof, blobBytes);
        byte[] lmResponse = concat(hmacMd5(key, concat(serverChallenge, clientChallenge)),
                clientChallenge);

        byte[] userBytes = user.getBytes(StandardCharsets.UTF_16LE);
        byte[] hostBytes = host.getBytes(StandardCharsets.UTF_16LE);
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        b.write("NTLMSSP\0".getBytes(StandardCharsets.ISO_8859_1), 0, 8);
        put32(b, 3);
        put16(b, lmResponse.length);
        put16(b, lmResponse.length);
        put32(b, 64L + ntResponse.length);
        put16(b, ntResponse.length);
        put16(b, ntResponse.length);
        put32(b, 64);
        put16(b, 0);
        put16(b, 0);
        put32(b, 64L + ntResponse.length + lmResponse.length);
        put16(b, userBytes.length);
        put16(b, userBytes.length);
        put32(b, 64L + ntResponse.length + lmResponse.length);
        put16(b, hostBytes.length);
        put16(b, hostBytes.length);
        put32(b, 64L + ntResponse.length + lmResponse.length + userBytes.length);
        put16(b, 0);
        put16(b, 0);
        put32(b, 64L + ntResponse.length + lmResponse.length + userBytes.length
                + hostBytes.length);
        put32(b, 0x00088201);
        b.write(ntResponse, 0, ntResponse.length);
        b.write(lmResponse, 0, lmResponse.length);
        b.write(userBytes, 0, userBytes.length);
        b.write(hostBytes, 0, hostBytes.length);
        return b.toByteArray();
    }

    private static byte[] spnegoInit(byte[] ntlm) {
        byte[] mechTypes = der(0xA0, der(0x30, OID_NTLM));
        byte[] mechToken = der(0xA2, der(0x04, ntlm));
        byte[] negTokenInit = der(0x30, concat(mechTypes, mechToken));
        return der(0x60, concat(OID_SPNEGO, der(0xA0, negTokenInit)));
    }

    private static byte[] spnegoResp(byte[] ntlm) {
        return der(0xA1, der(0x30, der(0xA2, der(0x04, ntlm))));
    }

    private static byte[] der(int tag, byte[] content) {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        o.write(tag);
        int length = content.length;
        if (length < 0x80) {
            o.write(length);
        } else if (length < 0x100) {
            o.write(0x81);
            o.write(length);
        } else if (length < 0x10000) {
            o.write(0x82);
            o.write((length >> 8) & 0xFF);
            o.write(length & 0xFF);
        } else {
            o.write(0x83);
            o.write((length >> 16) & 0xFF);
            o.write((length >> 8) & 0xFF);
            o.write(length & 0xFF);
        }
        o.write(content, 0, length);
        return o.toByteArray();
    }

    private static byte[] extractNtlm(byte[] blob) {
        byte[] magic = "NTLMSSP\0".getBytes(StandardCharsets.ISO_8859_1);
        for (int i = 0; i + magic.length <= blob.length; i++) {
            boolean match = true;
            for (int j = 0; j < magic.length; j++) {
                if (blob[i + j] != magic[j]) {
                    match = false;
                    break;
                }
            }
            if (match) {
                byte[] out = new byte[blob.length - i];
                System.arraycopy(blob, i, out, 0, out.length);
                return out;
            }
        }
        return null;
    }

    private static byte[] hmacMd5(byte[] key, byte[] data) throws IOException {
        try {
            Mac mac = Mac.getInstance("HmacMD5");
            mac.init(new SecretKeySpec(key, "HmacMD5"));
            return mac.doFinal(data);
        } catch (Exception e) {
            throw new IOException("HMAC-MD5 unavailable");
        }
    }

    @Override
    public void close() {
        closeQuietly();
    }

    private void closeQuietly() {
        if (socket != null) {
            try {
                socket.close();
            } catch (IOException ignored) {
                // 已断开
            }
            socket = null;
        }
    }

    private static byte[] hex(String value) {        byte[] out = new byte[value.length() / 2];
        for (int i = 0; i < out.length; i++) {
            out[i] = (byte) Integer.parseInt(value.substring(i * 2, i * 2 + 2), 16);
        }
        return out;
    }

    private static byte[] concat(byte[] a, byte[] b) {
        byte[] out = new byte[a.length + b.length];
        System.arraycopy(a, 0, out, 0, a.length);
        System.arraycopy(b, 0, out, a.length, b.length);
        return out;
    }

    private static void put16(ByteArrayOutputStream b, int value) {
        b.write(value & 0xFF);
        b.write((value >> 8) & 0xFF);
    }

    private static void put32(ByteArrayOutputStream b, long value) {
        b.write((int) (value & 0xFF));
        b.write((int) ((value >> 8) & 0xFF));
        b.write((int) ((value >> 16) & 0xFF));
        b.write((int) ((value >> 24) & 0xFF));
    }

    private static void put32(ByteArrayOutputStream b, int value) {
        put32(b, (long) value);
    }

    private static void put64(ByteArrayOutputStream b, long value) {
        put32(b, value & 0xFFFFFFFFL);
        put32(b, (value >>> 32) & 0xFFFFFFFFL);
    }

    private static int u16(byte[] b, int offset) {
        return (b[offset] & 0xFF) | ((b[offset + 1] & 0xFF) << 8);
    }

    private static long u32(byte[] b, int offset) {
        return (b[offset] & 0xFFL) | ((b[offset + 1] & 0xFFL) << 8)
                | ((b[offset + 2] & 0xFFL) << 16) | ((b[offset + 3] & 0xFFL) << 24);
    }

    private static long u64(byte[] b, int offset) {
        return u32(b, offset) | (u32(b, offset + 4) << 32);
    }
}
