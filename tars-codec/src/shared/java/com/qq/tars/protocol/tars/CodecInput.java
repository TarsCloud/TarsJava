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
import com.qq.tars.protocol.tars.TarsInputStream.HeadData;
import com.qq.tars.protocol.tars.exc.TarsDecodeException;
import java.lang.reflect.Array;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;

/** Wire decoding shared by the byte array and Netty backends. */
public abstract class CodecInput {
    CodecInput() {}

    private static final byte[] EMPTY_BYTES = new byte[0];
    abstract int remaining();
    abstract void skip(int length);
    abstract byte readByteFast();
    abstract short readShortFast();
    abstract int readIntFast();
    abstract long readLongFast();
    abstract void readBytesInto(byte[] target);
    abstract String readStringPayload(int length);
    abstract byte readHeadType();
    abstract byte skipToTagAndReadType(int tag);
    abstract boolean isStampMap(Map<?, ?> map);
    public abstract boolean skipToTag(int tag);
    public abstract void readHead(HeadData head);
    public abstract void skipToStructEnd();

    final void ensureReadable(int len) {
        if (len < 0 || len > remaining()) {
            throwUnderflow(len);
        }
    }

    final void throwUnderflow(int len) {
        throw new TarsDecodeException("buffer underflow: need " + len + " bytes, remaining " + remaining());
    }

    private void skipField() {
        skipField(readHeadType());
    }

    final void skipField(byte type) {
        switch (type) {
            case TarsStructBase.BYTE:
                skip(1);
                break;
            case TarsStructBase.SHORT:
                skip(2);
                break;
            case TarsStructBase.INT:
                skip(4);
                break;
            case TarsStructBase.LONG:
                skip(8);
                break;
            case TarsStructBase.FLOAT:
                skip(4);
                break;
            case TarsStructBase.DOUBLE:
                skip(8);
                break;
            case TarsStructBase.STRING1: {
                int len = readByteFast() & 0xff;
                skip(len);
                break;
            }
            case TarsStructBase.STRING4: {
                skip(readIntFast());
                break;
            }
            case TarsStructBase.MAP: {
                int size = read(0, 0, true);
                for (int i = 0; i < size * 2; ++i)
                    skipField();
                break;
            }
            case TarsStructBase.LIST: {
                int size = read(0, 0, true);
                for (int i = 0; i < size; ++i)
                    skipField();
                break;
            }
            case TarsStructBase.SIMPLE_LIST: {
                byte elemType = readHeadType();
                if (elemType != TarsStructBase.BYTE) {
                    throw new TarsDecodeException("skipField with invalid type, type value: " + type + ", " + elemType);
                }
                int size = read(0, 0, true);
                skip(size);
                break;
            }
            case TarsStructBase.STRUCT_BEGIN:
                skipToStructEnd();
                break;
            case TarsStructBase.STRUCT_END:
            case TarsStructBase.ZERO_TAG:
                break;
            default:
                throw new TarsDecodeException("invalid type.");
        }
    }

    public boolean read(boolean b, int tag, boolean isRequire) {
        byte type = skipToTagAndReadType(tag);
        if (type >= 0) {
            switch (type) {
                case TarsStructBase.ZERO_TAG:
                    return false;
                case TarsStructBase.BYTE:
                    return readByteFast() != 0;
                default:
                    throw new TarsDecodeException("type mismatch.");
            }
        } else if (isRequire) {
            throw new TarsDecodeException("require field not exist.");
        }
        return b;
    }

    public byte read(byte c, int tag, boolean isRequire) {
        byte type = skipToTagAndReadType(tag);
        if (type >= 0) {
            switch (type) {
                case TarsStructBase.ZERO_TAG:
                    return 0x0;
                case TarsStructBase.BYTE:
                    return readByteFast();
                default:
                    throw new TarsDecodeException("type mismatch.");
            }
        } else if (isRequire) {
            throw new TarsDecodeException("require field not exist.");
        }
        return c;
    }

    public short read(short n, int tag, boolean isRequire) {
        byte type = skipToTagAndReadType(tag);
        if (type >= 0) {
            switch (type) {
                case TarsStructBase.ZERO_TAG:
                    return 0;
                case TarsStructBase.BYTE:
                    return (short) readByteFast();
                case TarsStructBase.SHORT:
                    return readShortFast();
                default:
                    throw new TarsDecodeException("type mismatch.");
            }
        } else if (isRequire) {
            throw new TarsDecodeException("require field not exist.");
        }
        return n;
    }

    public int read(int n, int tag, boolean isRequire) {
        byte type = skipToTagAndReadType(tag);
        if (type >= 0) {
            switch (type) {
                case TarsStructBase.ZERO_TAG:
                    return 0;
                case TarsStructBase.BYTE:
                    return readByteFast();
                case TarsStructBase.SHORT:
                    return readShortFast();
                case TarsStructBase.INT:
                    return readIntFast();
                default:
                    throw new TarsDecodeException("type mismatch.");
            }
        } else if (isRequire) {
            throw new TarsDecodeException("require field not exist.");
        }
        return n;
    }

    public long read(long n, int tag, boolean isRequire) {
        byte type = skipToTagAndReadType(tag);
        if (type >= 0) {
            switch (type) {
                case TarsStructBase.ZERO_TAG:
                    return 0L;
                case TarsStructBase.BYTE:
                    return readByteFast();
                case TarsStructBase.SHORT:
                    return readShortFast();
                case TarsStructBase.INT:
                    return readIntFast();
                case TarsStructBase.LONG:
                    return readLongFast();
                default:
                    throw new TarsDecodeException("type mismatch.");
            }
        } else if (isRequire) {
            throw new TarsDecodeException("require field not exist.");
        }
        return n;
    }

    public float read(float n, int tag, boolean isRequire) {
        byte type = skipToTagAndReadType(tag);
        if (type >= 0) {
            switch (type) {
                case TarsStructBase.ZERO_TAG:
                    return 0F;
                case TarsStructBase.FLOAT:
                    return Float.intBitsToFloat(readIntFast());
                default:
                    throw new TarsDecodeException("type mismatch.");
            }
        } else if (isRequire) {
            throw new TarsDecodeException("require field not exist.");
        }
        return n;
    }

    public double read(double n, int tag, boolean isRequire) {
        byte type = skipToTagAndReadType(tag);
        if (type >= 0) {
            switch (type) {
                case TarsStructBase.ZERO_TAG:
                    return 0D;
                case TarsStructBase.FLOAT:
                    return Float.intBitsToFloat(readIntFast());
                case TarsStructBase.DOUBLE:
                    return Double.longBitsToDouble(readLongFast());
                default:
                    throw new TarsDecodeException("type mismatch.");
            }
        } else if (isRequire) {
            throw new TarsDecodeException("require field not exist.");
        }
        return n;
    }

    public String readByteString(String s, int tag, boolean isRequire) {
        byte type = skipToTagAndReadType(tag);
        if (type >= 0) {
            switch (type) {
                case TarsStructBase.STRING1: {
                    int len = readByteFast() & 0xff;
                    ensureReadable(len);
                    byte[] ss = new byte[len];
                    readBytesInto(ss);
                    s = HexUtil.bytes2HexStr(ss);
                }
                break;
                case TarsStructBase.STRING4: {
                    int len = readIntFast();
                    if (len > TarsStructBase.MAX_STRING_LENGTH || len < 0 || len > remaining())
                        throw new TarsDecodeException("String too long: " + len);
                    byte[] ss = new byte[len];
                    readBytesInto(ss);
                    s = HexUtil.bytes2HexStr(ss);
                }
                break;
                default:
                    throw new TarsDecodeException("type mismatch.");
            }
        } else if (isRequire) {
            throw new TarsDecodeException("require field not exist.");
        }
        return s;
    }

    private String readStringValue(byte type) {
        switch (type) {
            case TarsStructBase.STRING1: {
                int len = readByteFast() & 0xff;
                return readStringPayload(len);
            }
            case TarsStructBase.STRING4: {
                int len = readIntFast();
                if (len > TarsStructBase.MAX_STRING_LENGTH || len < 0 || len > remaining()) {
                    throw new TarsDecodeException("String too long: " + len);
                }
                return readStringPayload(len);
            }
            default:
                throw new TarsDecodeException("type mismatch.");
        }
    }

    public String read(String s, int tag, boolean isRequire) {
        byte type = skipToTagAndReadType(tag);
        if (type >= 0) {
            return readStringValue(type);
        } else if (isRequire) {
            throw new TarsDecodeException("require field not exist.");
        }
        return s;
    }

    public String readString(int tag, boolean isRequire) {
        byte type = skipToTagAndReadType(tag);
        if (type >= 0) {
            return readStringValue(type);
        } else if (isRequire) {
            throw new TarsDecodeException("require field not exist.");
        }
        return null;
    }

    public String[] read(String[] s, int tag, boolean isRequire) {
        return readArray(s, tag, isRequire);
    }

    public Map<String, String> readStringMap(int tag, boolean isRequire) {
        byte type = skipToTagAndReadType(tag);
        if (type >= 0) {
            if (type != TarsStructBase.MAP) {
                throw new TarsDecodeException("type mismatch.");
            }
            int size = read(0, 0, true);
            if (size < 0 || size > remaining()) {
                throw new TarsDecodeException("size invalid: " + size);
            }
            if (size == 0) {
                return new HashMap<String, String>();
            }
            HashMap<String, String> mr = new HashMap<>((int) Math.ceil(size / 0.75d));
            for (int i = 0; i < size; ++i) {
                String k = readString(0, true);
                String v = readString(1, true);
                mr.put(k, v);
            }
            return mr;
        } else if (isRequire) {
            throw new TarsDecodeException("require field not exist.");
        }
        return new HashMap<String, String>();
    }

    @SuppressWarnings("unchecked")
    public <K, V> HashMap<K, V> readMap(Map<K, V> m, int tag, boolean isRequire) {
        HashMap<K, V> mr = readMapOrNull(m, tag, isRequire);
        return mr != null ? mr : new HashMap<K, V>();
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    HashMap readMapOrNull(Map m, int tag, boolean isRequire) {
        if (m == null || m.isEmpty()) {
            return new HashMap();
        }
        byte type = skipToTagAndReadType(tag);
        if (type >= 0) {
            if (type != TarsStructBase.MAP) {
                throw new TarsDecodeException("type mismatch.");
            }
            int size = read(0, 0, true);
            if (size < 0 || size > remaining()) {
                throw new TarsDecodeException("size invalid: " + size);
            }
            if (size == 0) {
                return new HashMap();
            }
            if (isStampMap(m)) {
                HashMap<String, String> mr = new HashMap<>((int) Math.ceil(size / 0.75d));
                for (int i = 0; i < size; ++i) {
                    mr.put(readString(0, true), readString(1, true));
                }
                return mr;
            }
            Iterator<Map.Entry> it = m.entrySet().iterator();
            Map.Entry en = it.next();
            Object mk = en.getKey();
            Object mv = en.getValue();
            HashMap mr = new HashMap<>((int) Math.ceil(size / 0.75d));
            if (mk instanceof String) {
                if (mv instanceof String) {
                    for (int i = 0; i < size; ++i) {
                        mr.put(readString(0, true), readString(1, true));
                    }
                } else if (mv instanceof TarsStructBase) {
                    TarsStructBase proto = (TarsStructBase) mv;
                    for (int i = 0; i < size; ++i) {
                        mr.put(readString(0, true), read(proto, 1, true));
                    }
                } else if (mv instanceof byte[]) {
                    for (int i = 0; i < size; ++i) {
                        mr.put(readString(0, true), read((byte[]) null, 1, true));
                    }
                } else if (mv instanceof Integer) {
                    for (int i = 0; i < size; ++i) {
                        mr.put(readString(0, true), Integer.valueOf(read(0, 1, true)));
                    }
                } else {
                    for (int i = 0; i < size; ++i) {
                        mr.put(readString(0, true), read(mv, 1, true));
                    }
                }
            } else if (mk instanceof Integer) {
                if (mv instanceof TarsStructBase) {
                    TarsStructBase proto = (TarsStructBase) mv;
                    for (int i = 0; i < size; ++i) {
                        mr.put(Integer.valueOf(read(0, 0, true)), read(proto, 1, true));
                    }
                } else if (mv instanceof String) {
                    for (int i = 0; i < size; ++i) {
                        mr.put(Integer.valueOf(read(0, 0, true)), readString(1, true));
                    }
                } else if (mv instanceof Integer) {
                    for (int i = 0; i < size; ++i) {
                        mr.put(Integer.valueOf(read(0, 0, true)), Integer.valueOf(read(0, 1, true)));
                    }
                } else {
                    for (int i = 0; i < size; ++i) {
                        mr.put(Integer.valueOf(read(0, 0, true)), read(mv, 1, true));
                    }
                }
            } else if (mk instanceof Long) {
                if (mv instanceof TarsStructBase) {
                    TarsStructBase proto = (TarsStructBase) mv;
                    for (int i = 0; i < size; ++i) {
                        mr.put(Long.valueOf(read(0L, 0, true)), read(proto, 1, true));
                    }
                } else if (mv instanceof String) {
                    for (int i = 0; i < size; ++i) {
                        mr.put(Long.valueOf(read(0L, 0, true)), readString(1, true));
                    }
                } else {
                    for (int i = 0; i < size; ++i) {
                        mr.put(Long.valueOf(read(0L, 0, true)), read(mv, 1, true));
                    }
                }
            } else {
                for (int i = 0; i < size; ++i) {
                    Object k = read(mk, 0, true);
                    Object v = read(mv, 1, true);
                    mr.put(k, v);
                }
            }
            return mr;
        } else if (isRequire) {
            throw new TarsDecodeException("require field not exist.");
        }
        return null;
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    public List readList(int tag, boolean isRequire) {
        List lr = new ArrayList();
        if (skipToTag(tag)) {
            HeadData hd = new HeadData();
            readHead(hd);
            switch (hd.type) {
                case TarsStructBase.LIST: {
                    int size = read(0, 0, true);
                    if (size < 0) throw new TarsDecodeException("size invalid: " + size);
                    for (int i = 0; i < size; ++i) {
                        HeadData subH = new HeadData();
                        readHead(subH);
                        switch (subH.type) {
                            case TarsStructBase.BYTE:
                                skip(1);
                                break;
                            case TarsStructBase.SHORT:
                                skip(2);
                                break;
                            case TarsStructBase.INT:
                                skip(4);
                                break;
                            case TarsStructBase.LONG:
                                skip(8);
                                break;
                            case TarsStructBase.FLOAT:
                                skip(4);
                                break;
                            case TarsStructBase.DOUBLE:
                                skip(8);
                                break;
                            case TarsStructBase.STRING1: {
                                int len = readByteFast() & 0xff;
                                skip(len);
                            }
                            break;
                            case TarsStructBase.STRING4: {
                                skip(readIntFast());
                            }
                            break;
                            case TarsStructBase.MAP: {

                            }
                            break;
                            case TarsStructBase.LIST: {

                            }
                            break;
                            case TarsStructBase.STRUCT_BEGIN:
                                throw new TarsDecodeException("cannot decode untyped struct in readList without template.");
                            case TarsStructBase.ZERO_TAG:
                                lr.add(Integer.valueOf(0));
                                break;
                            default:
                                throw new TarsDecodeException("type mismatch.");
                        }
                    }
                }
                break;
                default:
                    throw new TarsDecodeException("type mismatch.");
            }
        } else if (isRequire) {
            throw new TarsDecodeException("require field not exist.");
        }
        return lr;
    }

    public boolean[] read(boolean[] l, int tag, boolean isRequire) {
        boolean[] lr = null;
        byte type = skipToTagAndReadType(tag);
        if (type >= 0) {
            switch (type) {
                case TarsStructBase.LIST: {
                    int size = read(0, 0, true);
                    if (size < 0 || size > remaining()) throw new TarsDecodeException("size invalid: " + size);
                    lr = new boolean[size];
                    for (int i = 0; i < size; ++i)
                        lr[i] = read(false, 0, true);
                    break;
                }
                default:
                    throw new TarsDecodeException("type mismatch.");
            }
        } else if (isRequire) {
            throw new TarsDecodeException("require field not exist.");
        }
        return lr;
    }

    public byte[] read(byte[] l, int tag, boolean isRequire) {
        byte[] lr = null;
        byte outerType = skipToTagAndReadType(tag);
        if (outerType >= 0) {
            switch (outerType) {
                case TarsStructBase.SIMPLE_LIST: {
                    byte innerType = readHeadType();
                    if (innerType != TarsStructBase.BYTE) {
                        throw new TarsDecodeException("type mismatch, tag: " + tag + ", type: " + outerType + ", " + innerType);
                    }
                    int size = read(0, 0, true);
                    if (size < 0 || size > remaining())
                        throw new TarsDecodeException("invalid size, tag: " + tag + ", type: " + outerType + ", " + innerType + ", size: " + size);
                    if (size == 0) {
                        lr = EMPTY_BYTES;
                    } else {
                        lr = new byte[size];
                        readBytesInto(lr);
                    }
                    break;
                }
                case TarsStructBase.LIST: {
                    int size = read(0, 0, true);
                    if (size < 0 || size > remaining()) throw new TarsDecodeException("size invalid: " + size);
                    if (size == 0) {
                        lr = EMPTY_BYTES;
                    } else {
                        lr = new byte[size];
                        for (int i = 0; i < size; ++i)
                            lr[i] = read((byte) 0, 0, true);
                    }
                    break;
                }
                default:
                    throw new TarsDecodeException("type mismatch.");
            }
        } else if (isRequire) {
            throw new TarsDecodeException("require field not exist.");
        }
        return lr;
    }

    public short[] read(short[] l, int tag, boolean isRequire) {
        short[] lr = null;
        byte type = skipToTagAndReadType(tag);
        if (type >= 0) {
            switch (type) {
                case TarsStructBase.LIST: {
                    int size = read(0, 0, true);
                    if (size < 0 || size > remaining()) throw new TarsDecodeException("size invalid: " + size);
                    lr = new short[size];
                    for (int i = 0; i < size; ++i)
                        lr[i] = read((short) 0, 0, true);
                    break;
                }
                default:
                    throw new TarsDecodeException("type mismatch.");
            }
        } else if (isRequire) {
            throw new TarsDecodeException("require field not exist.");
        }
        return lr;
    }

    public int[] read(int[] l, int tag, boolean isRequire) {
        int[] lr = null;
        byte type = skipToTagAndReadType(tag);
        if (type >= 0) {
            switch (type) {
                case TarsStructBase.LIST: {
                    int size = read(0, 0, true);
                    if (size < 0 || size > remaining()) throw new TarsDecodeException("size invalid: " + size);
                    lr = new int[size];
                    for (int i = 0; i < size; ++i)
                        lr[i] = read(0, 0, true);
                    break;
                }
                default:
                    throw new TarsDecodeException("type mismatch.");
            }
        } else if (isRequire) {
            throw new TarsDecodeException("require field not exist.");
        }
        return lr;
    }

    public long[] read(long[] l, int tag, boolean isRequire) {
        long[] lr = null;
        byte type = skipToTagAndReadType(tag);
        if (type >= 0) {
            switch (type) {
                case TarsStructBase.LIST: {
                    int size = read(0, 0, true);
                    if (size < 0 || size > remaining()) throw new TarsDecodeException("size invalid: " + size);
                    lr = new long[size];
                    for (int i = 0; i < size; ++i)
                        lr[i] = read(0L, 0, true);
                    break;
                }
                default:
                    throw new TarsDecodeException("type mismatch.");
            }
        } else if (isRequire) {
            throw new TarsDecodeException("require field not exist.");
        }
        return lr;
    }

    public float[] read(float[] l, int tag, boolean isRequire) {
        float[] lr = null;
        byte type = skipToTagAndReadType(tag);
        if (type >= 0) {
            switch (type) {
                case TarsStructBase.LIST: {
                    int size = read(0, 0, true);
                    if (size < 0 || size > remaining()) throw new TarsDecodeException("size invalid: " + size);
                    lr = new float[size];
                    for (int i = 0; i < size; ++i)
                        lr[i] = read(0F, 0, true);
                    break;
                }
                default:
                    throw new TarsDecodeException("type mismatch.");
            }
        } else if (isRequire) {
            throw new TarsDecodeException("require field not exist.");
        }
        return lr;
    }

    public double[] read(double[] l, int tag, boolean isRequire) {
        double[] lr = null;
        byte type = skipToTagAndReadType(tag);
        if (type >= 0) {
            switch (type) {
                case TarsStructBase.LIST: {
                    int size = read(0, 0, true);
                    if (size < 0 || size > remaining()) throw new TarsDecodeException("size invalid: " + size);
                    lr = new double[size];
                    for (int i = 0; i < size; ++i)
                        lr[i] = read(0D, 0, true);
                    break;
                }
                default:
                    throw new TarsDecodeException("type mismatch.");
            }
        } else if (isRequire) {
            throw new TarsDecodeException("require field not exist.");
        }
        return lr;
    }

    public <T> T[] readArray(T[] l, int tag, boolean isRequire) {
        if (l == null || l.length == 0) throw new TarsDecodeException("unable to get type of key and value.");
        return readArrayImpl(l[0], tag, isRequire);
    }

    @SuppressWarnings("unchecked")
    public <T> List<T> readArray(List<T> l, int tag, boolean isRequire) {
        if (l == null || l.isEmpty()) {
            return new ArrayList<T>();
        }
        T mt = l.get(0);
        byte type = skipToTagAndReadType(tag);
        if (type >= 0) {
            if (type != TarsStructBase.LIST) {
                throw new TarsDecodeException("type mismatch.");
            }
            int size = read(0, 0, true);
            if (size < 0 || size > remaining()) throw new TarsDecodeException("size invalid: " + size);
            ArrayList<T> ll = new ArrayList<T>(size);
            if (mt instanceof Integer) {
                for (int i = 0; i < size; ++i) {
                    ll.add((T) Integer.valueOf(read(0, 0, true)));
                }
            } else if (mt instanceof String) {
                for (int i = 0; i < size; ++i) {
                    ll.add((T) readString(0, true));
                }
            } else if (mt instanceof TarsStructBase) {
                TarsStructBase proto = (TarsStructBase) mt;
                for (int i = 0; i < size; ++i) {
                    ll.add((T) read(proto, 0, true));
                }
            } else if (mt instanceof Long) {
                for (int i = 0; i < size; ++i) {
                    ll.add((T) Long.valueOf(read(0L, 0, true)));
                }
            } else {
                for (int i = 0; i < size; ++i) {
                    ll.add((T) read(mt, 0, true));
                }
            }
            return ll;
        } else if (isRequire) {
            throw new TarsDecodeException("require field not exist.");
        }
        return null;
    }

    @SuppressWarnings("unchecked")
    private <T> T[] readArrayImpl(T mt, int tag, boolean isRequire) {
        byte type = skipToTagAndReadType(tag);
        if (type >= 0) {
            if (type != TarsStructBase.LIST) {
                throw new TarsDecodeException("type mismatch.");
            }
            int size = read(0, 0, true);
            if (size < 0 || size > remaining()) throw new TarsDecodeException("size invalid: " + size);
            T[] lr = (T[]) Array.newInstance(mt.getClass(), size);
            for (int i = 0; i < size; ++i) {
                T t = (T) read(mt, 0, true);
                lr[i] = t;
            }
            return lr;
        } else if (isRequire) {
            throw new TarsDecodeException("require field not exist.");
        }
        return null;
    }

    public TarsStructBase directRead(TarsStructBase o, int tag, boolean isRequire) {
        TarsStructBase ref = null;
        byte type = skipToTagAndReadType(tag);
        if (type >= 0) {
            if (type != TarsStructBase.STRUCT_BEGIN) throw new TarsDecodeException("type mismatch.");
            try {
                ref = o.newInit();
            } catch (Exception e) {
                throw new TarsDecodeException(e.getMessage());
            }
            ref.readFrom((TarsInputStream) this);
            skipToStructEnd();
        } else if (isRequire) {
            throw new TarsDecodeException("require field not exist.");
        }
        return ref;
    }

    public TarsStructBase read(TarsStructBase o, int tag, boolean isRequire) {
        TarsStructBase ref = null;
        byte type = skipToTagAndReadType(tag);
        if (type >= 0) {
            if (type != TarsStructBase.STRUCT_BEGIN) throw new TarsDecodeException("type mismatch.");
            ref = o.newInit();
            if (ref == null) {
                throw new TarsDecodeException("TarsStructBase subclass must override newInit(): " + o.getClass().getName());
            }
            ref.readFrom((TarsInputStream) this);
            skipToStructEnd();
        } else if (isRequire) {
            throw new TarsDecodeException("require field not exist.");
        }
        return ref;
    }

    public TarsStructBase[] read(TarsStructBase[] o, int tag, boolean isRequire) {
        return readArray(o, tag, isRequire);
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    public <T> Object read(T o, int tag, boolean isRequire) {
        if (o instanceof TarsStructBase) {
            return read((TarsStructBase) o, tag, isRequire);
        } else if (o instanceof String) {
            return readString(tag, isRequire);
        } else if (o instanceof Integer) {
            return Integer.valueOf(read(0, tag, isRequire));
        } else if (o instanceof Long) {
            return Long.valueOf(read(0L, tag, isRequire));
        } else if (o instanceof Map) {
            return readMap((Map) o, tag, isRequire);
        } else if (o instanceof List) {
            return readArray((List) o, tag, isRequire);
        } else if (o instanceof byte[]) {
            return read((byte[]) null, tag, isRequire);
        } else if (o instanceof Boolean) {
            return Boolean.valueOf(read(false, tag, isRequire));
        } else if (o instanceof Byte) {
            return Byte.valueOf(read((byte) 0x0, tag, isRequire));
        } else if (o instanceof Short) {
            return Short.valueOf(read((short) 0, tag, isRequire));
        } else if (o instanceof Float) {
            return Float.valueOf(read(0F, tag, isRequire));
        } else if (o instanceof Double) {
            return Double.valueOf(read(0D, tag, isRequire));
        } else if (o.getClass().isArray()) {
            if (o instanceof Byte[]) {
                return read((byte[]) null, tag, isRequire);
            } else if (o instanceof boolean[]) {
                return read((boolean[]) null, tag, isRequire);
            } else if (o instanceof short[]) {
                return read((short[]) null, tag, isRequire);
            } else if (o instanceof int[]) {
                return read((int[]) null, tag, isRequire);
            } else if (o instanceof long[]) {
                return read((long[]) null, tag, isRequire);
            } else if (o instanceof float[]) {
                return read((float[]) null, tag, isRequire);
            } else if (o instanceof double[]) {
                return read((double[]) null, tag, isRequire);
            } else {
                return readArray((Object[]) o, tag, isRequire);
            }
        } else {
            throw new TarsDecodeException("unsupported type (must extend TarsStructBase): " + o.getClass().getName());
        }
    }

    protected Charset sServerEncoding = StandardCharsets.UTF_8;

    public int setServerEncoding(Charset se) {
        sServerEncoding = se;
        return 0;
    }

}
