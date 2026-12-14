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
import com.qq.tars.protocol.tars.exc.TarsDecodeException;
import com.qq.tars.protocol.util.TarsHelper;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import io.netty.util.concurrent.FastThreadLocal;
import io.netty.util.concurrent.FastThreadLocalThread;
import io.netty.util.internal.PlatformDependent;

import java.lang.invoke.MethodHandles;
import java.lang.invoke.VarHandle;
import java.lang.reflect.Array;
import java.nio.BufferUnderflowException;
import java.nio.ByteOrder;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;

public final class TarsInputStream {
    private static final byte[] EMPTY_BYTES = new byte[0];
    private static final boolean BIG_ENDIAN = ByteOrder.nativeOrder() == ByteOrder.BIG_ENDIAN;
    private static final boolean FAST_DIRECT = PlatformDependent.hasUnsafe() && PlatformDependent.isUnaligned();
    private static final VarHandle SHORT_BE = MethodHandles.byteArrayViewVarHandle(short[].class, ByteOrder.BIG_ENDIAN);
    private static final VarHandle INT_BE = MethodHandles.byteArrayViewVarHandle(int[].class, ByteOrder.BIG_ENDIAN);
    private static final VarHandle LONG_BE = MethodHandles.byteArrayViewVarHandle(long[].class, ByteOrder.BIG_ENDIAN);
    private static final FastThreadLocal<byte[]> THREAD_LOCAL_STR_BUF = new FastThreadLocal<byte[]>() {
        @Override
        protected byte[] initialValue() {
            return new byte[1024];
        }
    };

    private ByteBuf bs;
    private byte[] arr;
    private int arrOffset;
    private long memAddr;
    private int pos;
    private int limit;
    private byte[] strBuf;

    public static class HeadData {
        public byte type;
        public int tag;

        public void clear() {
            type = 0;
            tag = 0;
        }
    }

    public TarsInputStream() {

    }

    public TarsInputStream(ByteBuf bs) {
        bs.resetReaderIndex();
        initFromByteBuf(bs);
    }

    public TarsInputStream(byte[] bs) {
        initFromByteArray(bs, 0);
    }

    public TarsInputStream(byte[] bs, int pos) {
        initFromByteArray(bs, pos);
    }

    /**
     * Create a zero-copy {@link TarsInputStream} reading directly from {@code slice}
     * at its current {@code readerIndex} without copying or mutating marks.
     */
    public static TarsInputStream fromSlice(ByteBuf slice) {
        TarsInputStream stream = new TarsInputStream();
        stream.initFromByteBuf(slice != null ? slice : Unpooled.EMPTY_BUFFER);
        return stream;
    }

    public void warp(byte[] bs) {
        wrap(bs);
    }

    public void wrap(byte[] bs) {
        initFromByteArray(bs, 0);
    }

    /**
     * Reuse this stream over a {@link ByteBuf} slice with zero copy.
     */
    public void wrap(ByteBuf bs) {
        initFromByteBuf(bs != null ? bs : Unpooled.EMPTY_BUFFER);
    }

    private void initFromByteArray(byte[] arr, int startPos) {
        if (arr == null) {
            throw new NullPointerException("bs");
        }
        if (startPos < 0 || startPos > arr.length) {
            throw new IndexOutOfBoundsException("pos: " + startPos + ", length: " + arr.length);
        }
        this.bs = null;
        this.arr = arr;
        this.arrOffset = 0;
        this.memAddr = 0L;
        this.pos = startPos;
        this.limit = arr.length;
    }

    private void initFromByteBuf(ByteBuf buf) {
        this.bs = buf;
        if (buf != null) {
            if (buf.hasArray()) {
                this.arr = buf.array();
                this.arrOffset = buf.arrayOffset();
                this.memAddr = 0L;
                this.pos = buf.readerIndex();
                this.limit = buf.writerIndex();
                return;
            }
            if (FAST_DIRECT && buf.hasMemoryAddress()) {
                this.arr = null;
                this.arrOffset = 0;
                this.memAddr = buf.memoryAddress();
                this.pos = buf.readerIndex();
                this.limit = buf.writerIndex();
                return;
            }
        }
        this.arr = null;
        this.arrOffset = 0;
        this.memAddr = 0L;
        this.pos = 0;
        this.limit = 0;
    }

    private int remaining() {
        return (this.arr != null || this.memAddr != 0L) ? (this.limit - this.pos) : this.bs.readableBytes();
    }

    private byte readByteFast() {
        byte[] a = this.arr;
        if (a != null) {
            int p = this.pos;
            if (p >= this.limit) {
                throwUnderflow(1);
            }
            this.pos = p + 1;
            return a[this.arrOffset + p];
        }
        long addr = this.memAddr;
        if (addr != 0L) {
            int p = this.pos;
            if (p >= this.limit) {
                throwUnderflow(1);
            }
            this.pos = p + 1;
            return PlatformDependent.getByte(addr + p);
        }
        ensureReadable(1);
        return bs.readByte();
    }

    private short readShortFast() {
        byte[] a = this.arr;
        if (a != null) {
            int p = this.pos;
            if (this.limit - p < 2) {
                throwUnderflow(2);
            }
            this.pos = p + 2;
            return (short) SHORT_BE.get(a, this.arrOffset + p);
        }
        long addr = this.memAddr;
        if (addr != 0L) {
            int p = this.pos;
            if (this.limit - p < 2) {
                throwUnderflow(2);
            }
            this.pos = p + 2;
            short v = PlatformDependent.getShort(addr + p);
            return BIG_ENDIAN ? v : Short.reverseBytes(v);
        }
        ensureReadable(2);
        return bs.readShort();
    }

    private int readIntFast() {
        byte[] a = this.arr;
        if (a != null) {
            int p = this.pos;
            if (this.limit - p < 4) {
                throwUnderflow(4);
            }
            this.pos = p + 4;
            return (int) INT_BE.get(a, this.arrOffset + p);
        }
        long addr = this.memAddr;
        if (addr != 0L) {
            int p = this.pos;
            if (this.limit - p < 4) {
                throwUnderflow(4);
            }
            this.pos = p + 4;
            int v = PlatformDependent.getInt(addr + p);
            return BIG_ENDIAN ? v : Integer.reverseBytes(v);
        }
        ensureReadable(4);
        return bs.readInt();
    }

    private long readLongFast() {
        byte[] a = this.arr;
        if (a != null) {
            int p = this.pos;
            if (this.limit - p < 8) {
                throwUnderflow(8);
            }
            this.pos = p + 8;
            return (long) LONG_BE.get(a, this.arrOffset + p);
        }
        long addr = this.memAddr;
        if (addr != 0L) {
            int p = this.pos;
            if (this.limit - p < 8) {
                throwUnderflow(8);
            }
            this.pos = p + 8;
            long v = PlatformDependent.getLong(addr + p);
            return BIG_ENDIAN ? v : Long.reverseBytes(v);
        }
        ensureReadable(8);
        return bs.readLong();
    }

    private void readBytesInto(byte[] dst) {
        int len = dst.length;
        byte[] a = this.arr;
        if (a != null) {
            int p = this.pos;
            if (len > this.limit - p) {
                throwUnderflow(len);
            }
            if (len > 0) {
                System.arraycopy(a, this.arrOffset + p, dst, 0, len);
                this.pos = p + len;
            }
            return;
        }
        long addr = this.memAddr;
        if (addr != 0L) {
            int p = this.pos;
            if (len > this.limit - p) {
                throwUnderflow(len);
            }
            if (len > 0) {
                PlatformDependent.copyMemory(addr + p, dst, 0, len);
                this.pos = p + len;
            }
            return;
        }
        ensureReadable(len);
        bs.readBytes(dst);
    }

    public static int readHead(HeadData hd, ByteBuf bb) {
        if (bb.readableBytes() < 1) {
            throw new TarsDecodeException("buffer underflow while reading head.");
        }
        byte b = bb.readByte();
        hd.type = (byte) (b & 15);
        hd.tag = ((b & (15 << 4)) >> 4);
        if (hd.tag == 15) {
            if (bb.readableBytes() < 1) {
                throw new TarsDecodeException("buffer underflow while reading extended tag.");
            }
            hd.tag = (bb.readByte() & 0x00ff);
            return 2;
        }
        return 1;
    }

    public void readHead(HeadData hd) {
        byte[] a = this.arr;
        if (a != null) {
            int p = this.pos;
            if (p >= this.limit) {
                throw new TarsDecodeException("buffer underflow while reading head.");
            }
            int off = this.arrOffset;
            byte b = a[off + p];
            hd.type = (byte) (b & 15);
            hd.tag = ((b & (15 << 4)) >> 4);
            if (hd.tag == 15) {
                if (this.limit - p < 2) {
                    throw new TarsDecodeException("buffer underflow while reading extended tag.");
                }
                hd.tag = a[off + p + 1] & 0x00ff;
                this.pos = p + 2;
                return;
            }
            this.pos = p + 1;
            return;
        }
        long addr = this.memAddr;
        if (addr != 0L) {
            int p = this.pos;
            if (p >= this.limit) {
                throw new TarsDecodeException("buffer underflow while reading head.");
            }
            byte b = PlatformDependent.getByte(addr + p);
            hd.type = (byte) (b & 15);
            hd.tag = ((b & (15 << 4)) >> 4);
            if (hd.tag == 15) {
                if (this.limit - p < 2) {
                    throw new TarsDecodeException("buffer underflow while reading extended tag.");
                }
                hd.tag = PlatformDependent.getByte(addr + p + 1) & 0x00ff;
                this.pos = p + 2;
                return;
            }
            this.pos = p + 1;
            return;
        }
        readHead(hd, bs);
    }

    private byte readHeadType() {
        byte[] a = this.arr;
        if (a != null) {
            int p = this.pos;
            if (p >= this.limit) {
                throw new TarsDecodeException("buffer underflow while reading head.");
            }
            byte b = a[this.arrOffset + p];
            byte type = (byte) (b & 15);
            int tag = (b & 0xf0) >>> 4;
            if (tag == 15) {
                if (this.limit - p < 2) {
                    throw new TarsDecodeException("buffer underflow while reading extended tag.");
                }
                this.pos = p + 2;
                return type;
            }
            this.pos = p + 1;
            return type;
        }
        long addr = this.memAddr;
        if (addr != 0L) {
            int p = this.pos;
            if (p >= this.limit) {
                throw new TarsDecodeException("buffer underflow while reading head.");
            }
            byte b = PlatformDependent.getByte(addr + p);
            byte type = (byte) (b & 15);
            int tag = (b & 0xf0) >>> 4;
            if (tag == 15) {
                if (this.limit - p < 2) {
                    throw new TarsDecodeException("buffer underflow while reading extended tag.");
                }
                this.pos = p + 2;
                return type;
            }
            this.pos = p + 1;
            return type;
        }
        if (bs.readableBytes() < 1) {
            throw new TarsDecodeException("buffer underflow while reading head.");
        }
        byte b = bs.readByte();
        byte type = (byte) (b & 15);
        int tag = (b & 0xf0) >>> 4;
        if (tag == 15) {
            if (bs.readableBytes() < 1) {
                throw new TarsDecodeException("buffer underflow while reading extended tag.");
            }
            bs.readByte();
        }
        return type;
    }

    private String readStringPayload(int len) {
        if (len == 0) {
            return "";
        }
        byte[] a = this.arr;
        if (a != null) {
            int p = this.pos;
            if (len < 0 || len > this.limit - p) {
                throwUnderflow(len);
            }
            this.pos = p + len;
            return new String(a, this.arrOffset + p, len, sServerEncoding);
        }
        long addr = this.memAddr;
        if (addr != 0L) {
            int p = this.pos;
            if (len < 0 || len > this.limit - p) {
                throwUnderflow(len);
            }
            this.pos = p + len;
            byte[] tmp;
            if (len <= 1024 && FastThreadLocalThread.currentThreadHasFastThreadLocal()) {
                tmp = THREAD_LOCAL_STR_BUF.get();
            } else if (len <= 256) {
                tmp = this.strBuf;
                if (tmp == null || tmp.length < len) {
                    tmp = new byte[Math.max(len, 64)];
                    this.strBuf = tmp;
                }
            } else {
                tmp = new byte[len];
            }
            PlatformDependent.copyMemory(addr + p, tmp, 0, len);
            return new String(tmp, 0, len, sServerEncoding);
        }
        ensureReadable(len);
        ByteBuf buf = this.bs;
        int idx = buf.readerIndex();
        String s;
        if (buf.hasArray() && (sServerEncoding == StandardCharsets.UTF_8 || StandardCharsets.UTF_8.equals(sServerEncoding))) {
            s = new String(buf.array(), buf.arrayOffset() + idx, len, StandardCharsets.UTF_8);
        } else {
            s = buf.toString(idx, len, sServerEncoding);
        }
        buf.readerIndex(idx + len);
        return s;
    }

    private void ensureReadable(int len) {
        if (len < 0 || len > remaining()) {
            throwUnderflow(len);
        }
    }

    private void throwUnderflow(int len) {
        throw new TarsDecodeException("buffer underflow: need " + len + " bytes, remaining " + remaining());
    }

    private void skip(int len) {
        if (this.arr != null || this.memAddr != 0L) {
            if (len < 0 || len > this.limit - this.pos) {
                throwUnderflow(len);
            }
            this.pos += len;
            return;
        }
        ensureReadable(len);
        bs.readerIndex(bs.readerIndex() + len);
    }

    byte skipToTagAndReadType(int tag) {
        byte[] a = this.arr;
        if (a != null) {
            int p = this.pos;
            if (p >= this.limit) {
                return -1;
            }
            byte b = a[this.arrOffset + p];
            byte type = (byte) (b & 15);
            int fieldTag = (b & 0xf0) >>> 4;
            if (fieldTag < 15) {
                if (type == TarsStructBase.STRUCT_END) {
                    return -1;
                }
                if (fieldTag == tag) {
                    this.pos = p + 1;
                    return type;
                }
                if (tag < fieldTag) {
                    return -1;
                }
            }
            return skipToTagAndReadTypeSlowArray(tag);
        }
        long addr = this.memAddr;
        if (addr != 0L) {
            int p = this.pos;
            if (p >= this.limit) {
                return -1;
            }
            byte b = PlatformDependent.getByte(addr + p);
            byte type = (byte) (b & 15);
            int fieldTag = (b & 0xf0) >>> 4;
            if (fieldTag < 15) {
                if (type == TarsStructBase.STRUCT_END) {
                    return -1;
                }
                if (fieldTag == tag) {
                    this.pos = p + 1;
                    return type;
                }
                if (tag < fieldTag) {
                    return -1;
                }
            }
            return skipToTagAndReadTypeSlowDirect(tag);
        }
        return skipToTagAndReadTypeBuf(tag);
    }

    private byte skipToTagAndReadTypeSlowArray(int tag) {
        try {
            byte[] a = this.arr;
            int off = this.arrOffset;
            while (this.pos < this.limit) {
                int p = this.pos;
                byte b = a[off + p];
                byte type = (byte) (b & 15);
                int fieldTag = (b & 0xf0) >>> 4;
                int headLen = 1;
                if (fieldTag == 15) {
                    if (this.limit - p < 2) {
                        return -1;
                    }
                    fieldTag = a[off + p + 1] & 0xff;
                    headLen = 2;
                }
                if (type == TarsStructBase.STRUCT_END) {
                    return -1;
                }
                if (tag <= fieldTag) {
                    if (tag == fieldTag) {
                        this.pos = p + headLen;
                        return type;
                    }
                    return -1;
                }
                this.pos = p + headLen;
                skipField(type);
            }
        } catch (TarsDecodeException | BufferUnderflowException | IndexOutOfBoundsException e) {
        }
        return -1;
    }

    private byte skipToTagAndReadTypeSlowDirect(int tag) {
        try {
            long addr = this.memAddr;
            while (this.pos < this.limit) {
                int p = this.pos;
                byte b = PlatformDependent.getByte(addr + p);
                byte type = (byte) (b & 15);
                int fieldTag = (b & 0xf0) >>> 4;
                int headLen = 1;
                if (fieldTag == 15) {
                    if (this.limit - p < 2) {
                        return -1;
                    }
                    fieldTag = PlatformDependent.getByte(addr + p + 1) & 0xff;
                    headLen = 2;
                }
                if (type == TarsStructBase.STRUCT_END) {
                    return -1;
                }
                if (tag <= fieldTag) {
                    if (tag == fieldTag) {
                        this.pos = p + headLen;
                        return type;
                    }
                    return -1;
                }
                this.pos = p + headLen;
                skipField(type);
            }
        } catch (TarsDecodeException | BufferUnderflowException | IndexOutOfBoundsException e) {
        }
        return -1;
    }

    private byte skipToTagAndReadTypeBuf(int tag) {
        try {
            ByteBuf buf = this.bs;
            while (buf.isReadable()) {
                int idx = buf.readerIndex();
                byte b = buf.getByte(idx);
                byte type = (byte) (b & 15);
                int fieldTag = (b & 0xf0) >>> 4;
                int headLen = 1;
                if (fieldTag == 15) {
                    if (buf.readableBytes() < 2) {
                        return -1;
                    }
                    fieldTag = buf.getByte(idx + 1) & 0xff;
                    headLen = 2;
                }
                if (type == TarsStructBase.STRUCT_END) {
                    return -1;
                }
                if (tag <= fieldTag) {
                    if (tag == fieldTag) {
                        buf.readerIndex(idx + headLen);
                        return type;
                    }
                    return -1;
                }
                buf.readerIndex(idx + headLen);
                skipField(type);
            }
        } catch (TarsDecodeException | BufferUnderflowException | IndexOutOfBoundsException e) {
        }
        return -1;
    }

    public boolean skipToTag(int tag) {
        byte[] a = this.arr;
        if (a != null) {
            try {
                int off = this.arrOffset;
                while (this.pos < this.limit) {
                    int p = this.pos;
                    byte b = a[off + p];
                    byte type = (byte) (b & 15);
                    int fieldTag = (b & 0xf0) >>> 4;
                    int headLen = 1;
                    if (fieldTag == 15) {
                        if (this.limit - p < 2) {
                            return false;
                        }
                        fieldTag = a[off + p + 1] & 0xff;
                        headLen = 2;
                    }
                    if (type == TarsStructBase.STRUCT_END) {
                        return false;
                    }
                    if (tag <= fieldTag) {
                        return tag == fieldTag;
                    }
                    this.pos = p + headLen;
                    skipField(type);
                }
            } catch (TarsDecodeException | BufferUnderflowException | IndexOutOfBoundsException e) {
            }
            return false;
        }
        long addr = this.memAddr;
        if (addr != 0L) {
            try {
                while (this.pos < this.limit) {
                    int p = this.pos;
                    byte b = PlatformDependent.getByte(addr + p);
                    byte type = (byte) (b & 15);
                    int fieldTag = (b & 0xf0) >>> 4;
                    int headLen = 1;
                    if (fieldTag == 15) {
                        if (this.limit - p < 2) {
                            return false;
                        }
                        fieldTag = PlatformDependent.getByte(addr + p + 1) & 0xff;
                        headLen = 2;
                    }
                    if (type == TarsStructBase.STRUCT_END) {
                        return false;
                    }
                    if (tag <= fieldTag) {
                        return tag == fieldTag;
                    }
                    this.pos = p + headLen;
                    skipField(type);
                }
            } catch (TarsDecodeException | BufferUnderflowException | IndexOutOfBoundsException e) {
            }
            return false;
        }
        try {
            while (bs.isReadable()) {
                int idx = bs.readerIndex();
                int readable = bs.readableBytes();
                byte b = bs.getByte(idx);
                byte type = (byte) (b & 15);
                int fieldTag = (b & 0xf0) >>> 4;
                int headLen = 1;
                if (fieldTag == 15) {
                    if (readable < 2) {
                        return false;
                    }
                    fieldTag = bs.getByte(idx + 1) & 0xff;
                    headLen = 2;
                }
                if (type == TarsStructBase.STRUCT_END) {
                    return false;
                }
                if (tag <= fieldTag) {
                    return tag == fieldTag;
                }
                bs.readerIndex(idx + headLen);
                skipField(type);
            }
        } catch (TarsDecodeException | BufferUnderflowException | IndexOutOfBoundsException e) {
        }
        return false;
    }

    public void skipToStructEnd() {
        byte[] a = this.arr;
        if (a != null) {
            int p = this.pos;
            if (p < this.limit && a[this.arrOffset + p] == TarsStructBase.STRUCT_END) {
                this.pos = p + 1;
                return;
            }
        } else {
            long addr = this.memAddr;
            if (addr != 0L) {
                int p = this.pos;
                if (p < this.limit && PlatformDependent.getByte(addr + p) == TarsStructBase.STRUCT_END) {
                    this.pos = p + 1;
                    return;
                }
            } else if (bs.isReadable()) {
                int idx = bs.readerIndex();
                if (bs.getByte(idx) == TarsStructBase.STRUCT_END) {
                    bs.readerIndex(idx + 1);
                    return;
                }
            }
        }
        byte type;
        while ((type = readHeadType()) != TarsStructBase.STRUCT_END) {
            skipField(type);
        }
    }

    private void skipField() {
        skipField(readHeadType());
    }

    private void skipField(byte type) {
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
            HashMap<String, String> mr = HashMap.newHashMap(size);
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
            if (m == TarsHelper.STAMP_MAP) {
                HashMap<String, String> mr = HashMap.newHashMap(size);
                for (int i = 0; i < size; ++i) {
                    mr.put(readString(0, true), readString(1, true));
                }
                return mr;
            }
            Iterator<Map.Entry> it = m.entrySet().iterator();
            Map.Entry en = it.next();
            Object mk = en.getKey();
            Object mv = en.getValue();
            HashMap mr = HashMap.newHashMap(size);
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

    /**
     * Read a {@code vector<byte>} field as a zero-copy {@link ByteBuf} slice when encoded as
     * {@code SIMPLE_LIST} (the standard Tars wire format), falling back to a wrapped heap buffer
     * only for legacy {@code LIST} of {@code BYTE}.
     * <p>
     * The returned slice shares memory with this stream's underlying {@link ByteBuf}; callers must
     * finish reading or explicitly copy it before the underlying Netty buffer is released/recycled.
     */
    public ByteBuf readBytesSlice(int tag, boolean isRequire) {
        byte outerType = skipToTagAndReadType(tag);
        if (outerType >= 0) {
            switch (outerType) {
                case TarsStructBase.SIMPLE_LIST: {
                    byte innerType = readHeadType();
                    if (innerType != TarsStructBase.BYTE) {
                        throw new TarsDecodeException("type mismatch, tag: " + tag + ", type: " + outerType + ", " + innerType);
                    }
                    int size = read(0, 0, true);
                    if (size < 0 || size > remaining()) {
                        throw new TarsDecodeException("invalid size, tag: " + tag + ", type: " + outerType + ", " + innerType + ", size: " + size);
                    }
                    if (size == 0) {
                        return Unpooled.EMPTY_BUFFER;
                    }
                    if (this.arr != null) {
                        int p = this.pos;
                        this.pos = p + size;
                        if (this.bs == null) {
                            return Unpooled.wrappedBuffer(this.arr, this.arrOffset + p, size);
                        }
                        return this.bs.slice(p, size);
                    }
                    if (this.memAddr != 0L) {
                        int p = this.pos;
                        this.pos = p + size;
                        return this.bs.slice(p, size);
                    }
                    return bs.readSlice(size);
                }
                case TarsStructBase.LIST: {
                    int size = read(0, 0, true);
                    if (size < 0 || size > remaining()) {
                        throw new TarsDecodeException("size invalid: " + size);
                    }
                    if (size == 0) {
                        return Unpooled.EMPTY_BUFFER;
                    }
                    byte[] lr = new byte[size];
                    for (int i = 0; i < size; ++i) {
                        lr[i] = read((byte) 0, 0, true);
                    }
                    return Unpooled.wrappedBuffer(lr);
                }
                default:
                    throw new TarsDecodeException("type mismatch.");
            }
        } else if (isRequire) {
            throw new TarsDecodeException("require field not exist.");
        }
        return null;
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
            ref.readFrom(this);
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
            ref.readFrom(this);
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


    public ByteBuf getBs() {
        if (this.arr != null) {
            if (this.bs == null) {
                this.bs = Unpooled.wrappedBuffer(this.arr);
            }
            this.bs.readerIndex(this.pos);
            this.arr = null;
            this.arrOffset = 0;
        } else if (this.memAddr != 0L) {
            if (this.bs != null) {
                this.bs.readerIndex(this.pos);
            }
            this.memAddr = 0L;
        }
        return this.bs;
    }

    public byte[] toByteArray() {
        byte[] a = this.arr;
        if (a != null) {
            int len = this.limit - this.pos;
            byte[] byteArrays = new byte[len];
            if (len > 0) {
                System.arraycopy(a, this.arrOffset + this.pos, byteArrays, 0, len);
                this.pos = this.limit;
            }
            return byteArrays;
        }
        long addr = this.memAddr;
        if (addr != 0L) {
            int len = this.limit - this.pos;
            byte[] byteArrays = new byte[len];
            if (len > 0) {
                PlatformDependent.copyMemory(addr + this.pos, byteArrays, 0, len);
                this.pos = this.limit;
            }
            return byteArrays;
        }
        final byte[] byteArrays = new byte[bs.readableBytes()];
        bs.readBytes(byteArrays);
        return byteArrays;
    }
}

