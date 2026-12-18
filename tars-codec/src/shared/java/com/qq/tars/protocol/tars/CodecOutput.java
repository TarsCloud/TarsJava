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

import com.qq.tars.common.util.HexUtil;
import com.qq.tars.protocol.tars.exc.TarsEncodeException;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.RandomAccess;

/** Field encoding shared by the byte array and Netty backends. */
public abstract class CodecOutput {
    CodecOutput() {}

    protected Charset sServerEncoding = StandardCharsets.UTF_8;

    public int setServerEncoding(Charset se) {
        this.sServerEncoding = se;
        return 0;
    }

    abstract void putByte(int value);
    abstract void putShort(int value);
    abstract void putInt(int value);
    abstract void putLong(long value);
    abstract void putFloat(float value);
    abstract void putDouble(double value);
    abstract void putBytes(byte[] value);
    public abstract void write(String value, int tag);

    public void writeHead(byte type, int tag) {
        if (tag >= 0 && tag < 15) {
            putByte((tag << 4) | type);
        } else if (tag >= 15 && tag < 256) {
            putShort(((0xf0 | type) << 8) | tag);
        } else {
            throw new TarsEncodeException("tag is too large: " + tag);
        }
    }

    public void write(boolean b, int tag) {
        if (!b) {
            writeHead(TarsStructBase.ZERO_TAG, tag);
        } else if (tag >= 0 && tag < 15) {
            putShort((((tag << 4) | TarsStructBase.BYTE) << 8) | 1);
        } else {
            writeHead(TarsStructBase.BYTE, tag);
            putByte(1);
        }
    }

    public void write(byte b, int tag) {
        if (b == 0) {
            writeHead(TarsStructBase.ZERO_TAG, tag);
        } else if (tag >= 0 && tag < 15) {
            putShort((((tag << 4) | TarsStructBase.BYTE) << 8) | (b & 0xff));
        } else {
            writeHead(TarsStructBase.BYTE, tag);
            putByte(b);
        }
    }

    public void write(short n, int tag) {
        if (n >= Byte.MIN_VALUE && n <= Byte.MAX_VALUE) {
            write((byte) n, tag);
        } else {
            writeHead(TarsStructBase.SHORT, tag);
            putShort(n);
        }
    }

    public void write(int n, int tag) {
        if (n >= Byte.MIN_VALUE && n <= Byte.MAX_VALUE) {
            write((byte) n, tag);
        } else if (n >= Short.MIN_VALUE && n <= Short.MAX_VALUE) {
            writeHead(TarsStructBase.SHORT, tag);
            putShort(n);
        } else {
            writeHead(TarsStructBase.INT, tag);
            putInt(n);
        }
    }

    public void write(long n, int tag) {
        if (n >= Integer.MIN_VALUE && n <= Integer.MAX_VALUE) {
            write((int) n, tag);
        } else {
            writeHead(TarsStructBase.LONG, tag);
            putLong(n);
        }
    }

    public void write(float n, int tag) {
        writeHead(TarsStructBase.FLOAT, tag);
        putFloat(n);
    }

    public void write(double n, int tag) {
        writeHead(TarsStructBase.DOUBLE, tag);
        putDouble(n);
    }

    public void writeStringByte(String s, int tag) {
        byte[] by = HexUtil.hexStr2Bytes(s);
        if (by.length > 255) {
            writeHead(TarsStructBase.STRING4, tag);
            //bs.putInt(by.length);
            //bs.put(by);
            putInt(by.length);
            putBytes(by);

        } else {
            writeHead(TarsStructBase.STRING1, tag);
            //bs.put((byte) by.length);
            //bs.put(by);
            putByte((byte) by.length);
            putBytes(by);
        }
    }

    public void writeByteString(String s, int tag) {
        byte[] by = HexUtil.hexStr2Bytes(s);
        if (by.length > 255) {
            writeHead(TarsStructBase.STRING4, tag);
            putInt(by.length);
            putBytes(by);
        } else {
            writeHead(TarsStructBase.STRING1, tag);
            putByte((byte) by.length);
            putBytes(by);
        }
    }
    public <K, V> void write(Map<K, V> m, int tag) {
        writeHead(TarsStructBase.MAP, tag);
        if (m == null || m.isEmpty()) {
            putByte(TarsStructBase.ZERO_TAG);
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
            putShort(((tag << 4) | TarsStructBase.SIMPLE_LIST) << 8);
        } else {
            writeHead(TarsStructBase.SIMPLE_LIST, tag);
            putByte(TarsStructBase.BYTE);
        }
        write(l.length, 0);
        if (l.length > 0) {
            putBytes(l);
        }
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
            putByte(TarsStructBase.ZERO_TAG);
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
        o.writeTo((TarsOutputStream) this);
        putByte(TarsStructBase.STRUCT_END);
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
