package com.lucas.localweave.smb;

import java.io.IOException;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;

/** 用 NetBIOS 名称服务（UDP 137）查询电脑名，让列表显示 "W12700" 而不是只有 IP。 */
final class NbnsResolver {
    private static final int NBNS_PORT = 137;
    private static final int TIMEOUT_MS = 500;

    private NbnsResolver() { }

    static String lookup(String address) {
        DatagramSocket socket = null;
        try {
            byte[] query = nodeStatusQuery();
            socket = new DatagramSocket();
            socket.setSoTimeout(TIMEOUT_MS);
            InetAddress target = InetAddress.getByName(address);
            socket.send(new DatagramPacket(query, query.length, target, NBNS_PORT));
            byte[] buffer = new byte[1024];
            DatagramPacket packet = new DatagramPacket(buffer, buffer.length);
            socket.receive(packet);
            return parse(packet.getData(), packet.getLength());
        } catch (IOException | RuntimeException e) {
            return null;
        } finally {
            if (socket != null) {
                socket.close();
            }
        }
    }

    private static byte[] nodeStatusQuery() {
        byte[] data = new byte[12 + 1 + 32 + 1 + 4];
        // 事务 ID 与标志位全部为 0，QDCOUNT = 1
        data[5] = 1;
        int pos = 12;
        data[pos++] = 0x20;
        byte[] name = new byte[16];
        name[0] = '*';
        for (int i = 0; i < 16; i++) {
            data[pos++] = (byte) ('A' + ((name[i] >> 4) & 0x0F));
            data[pos++] = (byte) ('A' + (name[i] & 0x0F));
        }
        data[pos++] = 0;
        data[pos++] = 0x00;
        data[pos++] = 0x21;
        data[pos++] = 0x00;
        data[pos] = 0x01;
        return data;
    }

    private static String parse(byte[] data, int length) {
        if (length < 12 || (data[2] & 0x80) == 0) {
            return null;
        }
        int questions = u16(data, 4);
        int answers = u16(data, 6);
        int pos = 12;
        for (int i = 0; i < questions; i++) {
            pos = skipName(data, pos, length);
            if (pos < 0) {
                return null;
            }
            pos += 4;
        }
        for (int i = 0; i < answers; i++) {
            pos = skipName(data, pos, length);
            if (pos < 0 || pos + 10 > length) {
                return null;
            }
            int type = u16(data, pos);
            int dataLength = u16(data, pos + 8);
            pos += 10;
            if (pos + dataLength > length) {
                return null;
            }
            if (type == 0x0021) {
                String name = readNodeNames(data, pos, dataLength);
                if (name != null) {
                    return name;
                }
            }
            pos += dataLength;
        }
        return null;
    }

    private static int skipName(byte[] data, int pos, int length) {
        while (pos < length) {
            int labelLength = data[pos] & 0xFF;
            if ((labelLength & 0xC0) == 0xC0) {
                return pos + 2;
            }
            if (labelLength == 0) {
                return pos + 1;
            }
            pos += labelLength + 1;
        }
        return -1;
    }

    private static String readNodeNames(byte[] data, int pos, int dataLength) {
        if (dataLength < 1) {
            return null;
        }
        int count = data[pos] & 0xFF;
        int start = pos + 1;
        for (int i = 0; i < count; i++) {
            int entry = start + i * 18;
            if (entry + 18 > pos + dataLength) {
                return null;
            }
            int suffix = data[entry + 15] & 0xFF;
            int flags = u16(data, entry + 16);
            if (suffix != 0x00 || (flags & 0x8000) != 0) {
                continue;
            }
            String name = readAsciiName(data, entry);
            if (name != null) {
                return name;
            }
        }
        return null;
    }

    private static String readAsciiName(byte[] data, int offset) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 15; i++) {
            int value = data[offset + i] & 0xFF;
            if (value == 0 || value == 0x20) {
                break;
            }
            if (value < 0x21 || value > 0x7E) {
                return null;
            }
            sb.append((char) value);
        }
        return sb.length() == 0 ? null : sb.toString();
    }

    private static int u16(byte[] data, int offset) {
        return ((data[offset] & 0xFF) << 8) | (data[offset + 1] & 0xFF);
    }
}
