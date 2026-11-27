package com.ruida.ephemeris;

import java.io.*;
import java.nio.ByteBuffer;
import java.util.*;
import java.util.zip.DataFormatException;

final class Frames {
    static final int MAX_TOTAL = 65535;
    static final int MAX_CHUNK = MAX_TOTAL - 14;
    private static final byte[] HEAD = {'E', 'T', 'H', 'E'};
    private static final byte[] ROUTE_ID = new byte[12];
    static { Arrays.fill(ROUTE_ID, (byte) 0x16); }

    record Frame(int device, int kind, byte[] payload, byte[] gateway) {
        boolean heartbeat() {
            return (device == 3 || device == 6 || device == 254) && kind == 1 && payload.length == 0;
        }
    }
    record Chunk(int total, int offset, byte[] data) {}

    static byte checksum(byte[] bytes, int from, int until) {
        int sum = 0;
        for (int i = from; i < until; i++) sum += bytes[i];
        return (byte) sum;
    }

    static byte[] encode(Frame frame) {
        ByteBuffer out = ByteBuffer.allocate(frame.payload.length + 22);
        out.put(HEAD).putShort((short) frame.payload.length).put((byte) frame.device).put((byte) frame.kind);
        out.put(frame.payload).put(frame.gateway);
        out.put(checksum(out.array(), 4, out.position())).put((byte) 'M');
        return out.array();
    }

    // 一次只消费一条完整的 ETHE 帧，兼容 TCP 拆包和粘包。
    static Frame read(DataInputStream in) throws IOException {
        byte[] head = in.readNBytes(4);
        if (head.length == 0) return null;
        if (!Arrays.equals(head, HEAD)) throw new IOException("无效的 ETHE 帧头");
        int length = in.readUnsignedShort();
        int device = in.readUnsignedByte();
        int kind = in.readUnsignedByte();
        byte[] body = new byte[length];
        byte[] id = new byte[12];
        in.readFully(body);
        in.readFully(id);
        int sum = (length >>> 8) + length + device + kind + checksum(body, 0, length) + checksum(id, 0, 12);
        if (in.readByte() != (byte) sum || in.readUnsignedByte() != 'M') throw new IOException("ETHE 校验或帧尾错误");
        return new Frame(device, kind, body, id);
    }

    static byte[] star(byte[] source, int offset, int length, int sequence) {
        ByteBuffer body = ByteBuffer.allocate(length + 14);
        body.put((byte) 'H').put((byte) 'J').put((byte) sequence).put((byte) 10).putShort((short) 1);
        body.putShort((short) length).putShort((short) source.length).putShort((short) offset);
        body.put(source, offset, length);
        body.put(checksum(body.array(), 2, body.position())).put((byte) 'E');
        return encode(new Frame(0xaa, 1, body.array(), ROUTE_ID));
    }

    // 先校验整条内帧，确认所有组合法后，才将分片交给组包器。
    static List<Chunk> chunks(Frame frame) throws DataFormatException {
        byte[] body = frame.payload;
        if (body.length < 4 || body[0] != 'H' || body[1] != 'J' || body[3] != 10) return List.of();
        if (body.length < 8 || body[body.length - 1] != 'E'
                || body[body.length - 2] != checksum(body, 2, body.length - 2))
            throw new DataFormatException("HJ 星历帧校验失败");
        ByteBuffer groups = ByteBuffer.wrap(body, 4, body.length - 6);
        int count = Short.toUnsignedInt(groups.getShort());
        if (count == 0) throw new DataFormatException("星历组数为零");
        List<Chunk> result = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            if (groups.remaining() < 6) throw new DataFormatException("星历分片头不完整");
            int size = Short.toUnsignedInt(groups.getShort());
            int total = Short.toUnsignedInt(groups.getShort());
            int offset = Short.toUnsignedInt(groups.getShort());
            if (size == 0 || size > groups.remaining() || offset + size > total)
                throw new DataFormatException("星历分片范围错误");
            byte[] data = new byte[size];
            groups.get(data);
            result.add(new Chunk(total, offset, data));
        }
        if (groups.hasRemaining()) throw new DataFormatException("星历组数与长度不符");
        return result;
    }

    static final class Assembly {
        private byte[] buffer;
        private int next;
        byte[] accept(Chunk chunk) {
            if (chunk.offset == 0) {
                buffer = new byte[chunk.total];
                next = 0;
            }
            if (buffer == null || chunk.total != buffer.length || chunk.offset != next) {
                buffer = null;
                return null;
            }
            System.arraycopy(chunk.data, 0, buffer, next, chunk.data.length);
            next += chunk.data.length;
            if (next != buffer.length) return null;
            byte[] complete = buffer;
            buffer = null;
            return complete;
        }
    }
}
