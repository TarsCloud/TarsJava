/**
 * Tencent is pleased to support the open source community by making Tars available.
 *
 * Copyright (C) 2016 THL A29 Limited, a Tencent company. All rights reserved.
 *
 * Licensed under the BSD 3-Clause License (the "License"); you may not use this file except
 * in compliance with the License. You may obtain a copy of the License at
 *
 * https://opensource.org/licenses/BSD-3-Clause
 *
 * Unless required by applicable law or agreed to in writing, software distributed
 * under the License is distributed on an "AS IS" BASIS, WITHOUT WARRANTIES OR
 * CONDITIONS OF ANY KIND, either express or implied. See the License for the
 * specific language governing permissions and limitations under the License.
 */

package com.qq.tars.protocol.tars;

import com.qq.tars.common.util.Constants;
import com.qq.tars.common.util.HexUtil;
import com.qq.tars.protocol.tars.exc.TarsEncodeException;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.ByteBufUtil;
import io.netty.buffer.Unpooled;

import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.RandomAccess;

public class TarsOutputStream {
    protected Charset sServerEncoding = Constants.DEFAULT_CHARSET;

    public int setServerEncoding(Charset se) {
        this.sServerEncoding = se;
        return 0;
    }

    private ByteBuf bs;

    public TarsOutputStream(ByteBuf bs) {
        this.bs = bs;
    }

    public TarsOutputStream(int capacity) {
        bs = Unpooled.buffer(capacity);
    }

    public TarsOutputStream() {
        this(128);
    }

    public ByteBuf getByteBuffer() {
        return bs;
    }

    public byte[] toByteArray() {
        byte[] newBytes = new byte[bs.readableBytes()];
        bs.getBytes(bs.readerIndex(), newBytes);
        return newBytes;
    }

    public void writeHead(byte type, int tag) {
        if (tag >= 0 && tag < 15) {
            bs.writeByte((tag << 4) | type);
        } else if (tag >= 15 && tag < 256) {
            bs.writeShort(((0xf0 | type) << 8) | tag);
        } else {
            throw new TarsEncodeException("tag is too large: " + tag);
        }
    }

    public void write(boolean b, int tag) {
        if (!b) {
            writeHead(TarsStructBase.ZERO_TAG, tag);
        } else if (tag >= 0 && tag < 15) {
            bs.writeShort((((tag << 4) | TarsStructBase.BYTE) << 8) | 1);
        } else {
            writeHead(TarsStructBase.BYTE, tag);
            bs.writeByte(1);
        }
    }

    public void write(byte b, int tag) {
        if (b == 0) {
            writeHead(TarsStructBase.ZERO_TAG, tag);
        } else if (tag >= 0 && tag < 15) {
            bs.writeShort((((tag << 4) | TarsStructBase.BYTE) << 8) | (b & 0xff));
        } else {
            writeHead(TarsStructBase.BYTE, tag);
            bs.writeByte(b);
        }
    }

    public void write(short n, int tag) {
        if (n >= Byte.MIN_VALUE && n <= Byte.MAX_VALUE) {
            write((byte) n, tag);
        } else {
            writeHead(TarsStructBase.SHORT, tag);
            bs.writeShort(n);
        }
    }

    public void write(int n, int tag) {
        if (n >= Byte.MIN_VALUE && n <= Byte.MAX_VALUE) {
            write((byte) n, tag);
        } else if (n >= Short.MIN_VALUE && n <= Short.MAX_VALUE) {
            writeHead(TarsStructBase.SHORT, tag);
            bs.writeShort(n);
        } else {
            writeHead(TarsStructBase.INT, tag);
            bs.writeInt(n);
        }
    }

    public void write(long n, int tag) {
        if (n >= Integer.MIN_VALUE && n <= Integer.MAX_VALUE) {
            write((int) n, tag);
        } else {
            writeHead(TarsStructBase.LONG, tag);
            bs.writeLong(n);
        }
    }

    public void write(float n, int tag) {
        writeHead(TarsStructBase.FLOAT, tag);
        bs.writeFloat(n);
    }

    public void write(double n, int tag) {
        writeHead(TarsStructBase.DOUBLE, tag);
        bs.writeDouble(n);
    }

    public void writeStringByte(String s, int tag) {
        byte[] by = HexUtil.hexStr2Bytes(s);
        if (by.length > 255) {
            writeHead(TarsStructBase.STRING4, tag);
            //bs.putInt(by.length);
            //bs.put(by);
            bs.writeInt(by.length);
            bs.writeBytes(by);

        } else {
            writeHead(TarsStructBase.STRING1, tag);
            //bs.put((byte) by.length);
            //bs.put(by);
            bs.writeByte((byte) by.length);
            bs.writeBytes(by);
        }
    }

    public void writeByteString(String s, int tag) {
        byte[] by = HexUtil.hexStr2Bytes(s);
        if (by.length > 255) {
            writeHead(TarsStructBase.STRING4, tag);
            bs.writeInt(by.length);
            bs.writeBytes(by);
        } else {
            writeHead(TarsStructBase.STRING1, tag);
            bs.writeByte((byte) by.length);
            bs.writeBytes(by);
        }
    }

    public void write(String s, int tag) {
        if (sServerEncoding == StandardCharsets.UTF_8 || StandardCharsets.UTF_8.equals(sServerEncoding)) {
            int strLen = s.length();
            if (strLen == 0) {
                if (tag >= 0 && tag < 15) {
                    bs.writeShort(((tag << 4) | TarsStructBase.STRING1) << 8);
                } else {
                    writeHead(TarsStructBase.STRING1, tag);
                    bs.writeByte(0);
                }
                return;
            }
            if (strLen <= 85) {
                // Max UTF-8 bytes per UTF-16 char is 3, so 85 * 3 = 255 always fits in STRING1.
                writeHead(TarsStructBase.STRING1, tag);
                int lenIdx = bs.writerIndex();
                bs.writeByte(0);
                int written = ByteBufUtil.writeUtf8(bs, s);
                bs.setByte(lenIdx, written);
                return;
            }
            if (strLen > 255) {
                // Every UTF-16 char emits >= 1 UTF-8 byte, so length > 255 always requires STRING4.
                writeHead(TarsStructBase.STRING4, tag);
                int lenIdx = bs.writerIndex();
                bs.writeInt(0);
                int written = ByteBufUtil.writeUtf8(bs, s);
                bs.setInt(lenIdx, written);
                return;
            }
            int utf8Len = ByteBufUtil.utf8Bytes(s);
            if (utf8Len > 255) {
                writeHead(TarsStructBase.STRING4, tag);
                bs.writeInt(utf8Len);
            } else {
                writeHead(TarsStructBase.STRING1, tag);
                bs.writeByte(utf8Len);
            }
            ByteBufUtil.reserveAndWriteUtf8(bs, s, utf8Len);
            return;
        }
        byte[] by = s.getBytes(sServerEncoding);
        if (by.length > 255) {
            writeHead(TarsStructBase.STRING4, tag);
            bs.writeInt(by.length);
            bs.writeBytes(by);
        } else {
            writeHead(TarsStructBase.STRING1, tag);
            bs.writeByte((byte) by.length);
            bs.writeBytes(by);
        }
    }

    public <K, V> void write(Map<K, V> m, int tag) {
        writeHead(TarsStructBase.MAP, tag);
        if (m == null || m.isEmpty()) {
            bs.writeByte(TarsStructBase.ZERO_TAG);
            return;
        }
        write(m.size(), 0);
        for (Map.Entry<K, V> en : m.entrySet()) {
            write(en.getKey(), 0);
            write(en.getValue(), 1);
        }
    }

    public void write(boolean[] l, int tag) {
        writeHead(TarsStructBase.LIST, tag);
        write(l.length, 0);
        for (boolean e : l)
            write(e, 0);
    }

    public void write(byte[] l, int tag) {
        if (tag >= 0 && tag < 15) {
            bs.writeShort(((tag << 4) | TarsStructBase.SIMPLE_LIST) << 8);
        } else {
            writeHead(TarsStructBase.SIMPLE_LIST, tag);
            bs.writeByte(TarsStructBase.BYTE);
        }
        write(l.length, 0);
        if (l.length > 0) {
            bs.writeBytes(l);
        }
    }

    public void write(ByteBuf l, int tag) {
        writeHead(TarsStructBase.SIMPLE_LIST, tag);
        writeHead(TarsStructBase.BYTE, 0);
        write(l.readableBytes(), 0);
        bs.writeBytes(l);
    }
    public void writBodyeHead(ByteBuf l, int tag) {
        writeHead(TarsStructBase.SIMPLE_LIST, tag);
        writeHead(TarsStructBase.BYTE, 0);
        write(l.readableBytes(), 0);
    }


    public void write(short[] l, int tag) {
        writeHead(TarsStructBase.LIST, tag);
        write(l.length, 0);
        for (short e : l)
            write(e, 0);
    }

    public void write(int[] l, int tag) {
        writeHead(TarsStructBase.LIST, tag);
        write(l.length, 0);
        for (int e : l)
            write(e, 0);
    }

    public void write(long[] l, int tag) {
        writeHead(TarsStructBase.LIST, tag);
        write(l.length, 0);
        for (long e : l)
            write(e, 0);
    }

    public void write(float[] l, int tag) {
        writeHead(TarsStructBase.LIST, tag);
        write(l.length, 0);
        for (float e : l)
            write(e, 0);
    }

    public void write(double[] l, int tag) {
        writeHead(TarsStructBase.LIST, tag);
        write(l.length, 0);
        for (double e : l)
            write(e, 0);
    }

    public <T> void write(T[] l, int tag) {
        writeArray(l, tag);
    }

    private void writeArray(Object[] l, int tag) {
        writeHead(TarsStructBase.LIST, tag);
        write(l.length, 0);
        for (Object e : l)
            write(e, 0);
    }

    public <T> void write(Collection<T> l, int tag) {
        writeHead(TarsStructBase.LIST, tag);
        if (l == null || l.isEmpty()) {
            bs.writeByte(TarsStructBase.ZERO_TAG);
            return;
        }
        int size = l.size();
        write(size, 0);
        if (l instanceof RandomAccess && l instanceof List) {
            List<?> list = (List<?>) l;
            Object first = list.get(0);
            if (first instanceof Integer) {
                write(((Integer) first).intValue(), 0);
                for (int i = 1; i < size; i++) {
                    Object e = list.get(i);
                    if (e instanceof Integer) {
                        write(((Integer) e).intValue(), 0);
                    } else {
                        write(e, 0);
                    }
                }
            } else if (first instanceof String) {
                write((String) first, 0);
                for (int i = 1; i < size; i++) {
                    Object e = list.get(i);
                    if (e instanceof String) {
                        write((String) e, 0);
                    } else {
                        write(e, 0);
                    }
                }
            } else if (first instanceof TarsStructBase) {
                write((TarsStructBase) first, 0);
                for (int i = 1; i < size; i++) {
                    Object e = list.get(i);
                    if (e instanceof TarsStructBase) {
                        write((TarsStructBase) e, 0);
                    } else {
                        write(e, 0);
                    }
                }
            } else if (first instanceof Long) {
                write(((Long) first).longValue(), 0);
                for (int i = 1; i < size; i++) {
                    Object e = list.get(i);
                    if (e instanceof Long) {
                        write(((Long) e).longValue(), 0);
                    } else {
                        write(e, 0);
                    }
                }
            } else {
                write(first, 0);
                for (int i = 1; i < size; i++) {
                    write(list.get(i), 0);
                }
            }
        } else {
            for (T e : l) {
                write(e, 0);
            }
        }
    }

    public void write(TarsStructBase o, int tag) {
        if (o == null) {
            throw new TarsEncodeException("struct is null for tag=" + tag);
        }
        writeHead(TarsStructBase.STRUCT_BEGIN, tag);
        o.writeTo(this);
        bs.writeByte(TarsStructBase.STRUCT_END);
    }

    public void write(Byte o, int tag) {
        write(o.byteValue(), tag);
    }

    public void write(Boolean o, int tag) {
        write(o.booleanValue(), tag);
    }

    public void write(Short o, int tag) {
        write(o.shortValue(), tag);
    }

    public void write(Integer o, int tag) {
        write(o.intValue(), tag);
    }

    public void write(Long o, int tag) {
        write(o.longValue(), tag);
    }

    public void write(Float o, int tag) {
        write(o.floatValue(), tag);
    }

    public void write(Double o, int tag) {
        write(o.doubleValue(), tag);
    }

    public void write(Object o, int tag) {
        if (o instanceof String) {
            write((String) o, tag);
        } else if (o instanceof Integer) {
            write(((Integer) o).intValue(), tag);
        } else if (o instanceof TarsStructBase) {
            write((TarsStructBase) o, tag);
        } else if (o instanceof Long) {
            write(((Long) o).longValue(), tag);
        } else if (o instanceof byte[]) {
            write((byte[]) o, tag);
        } else if (o instanceof List) {
            write((List<?>) o, tag);
        } else if (o instanceof Map) {
            write((Map<?, ?>) o, tag);
        } else if (o instanceof Boolean) {
            write(((Boolean) o).booleanValue(), tag);
        } else if (o instanceof Byte) {
            write(((Byte) o).byteValue(), tag);
        } else if (o instanceof Short) {
            write(((Short) o).shortValue(), tag);
        } else if (o instanceof Float) {
            write(((Float) o).floatValue(), tag);
        } else if (o instanceof Double) {
            write(((Double) o).doubleValue(), tag);
        } else if (o instanceof boolean[]) {
            write((boolean[]) o, tag);
        } else if (o instanceof short[]) {
            write((short[]) o, tag);
        } else if (o instanceof int[]) {
            write((int[]) o, tag);
        } else if (o instanceof long[]) {
            write((long[]) o, tag);
        } else if (o instanceof float[]) {
            write((float[]) o, tag);
        } else if (o instanceof double[]) {
            write((double[]) o, tag);
        } else if (o.getClass().isArray()) {
            writeArray((Object[]) o, tag);
        } else if (o instanceof Collection) {
            write((Collection<?>) o, tag);
        } else {
            throw new TarsEncodeException("unsupported type (must extend TarsStructBase): " + o.getClass().getName());
        }
    }


}
