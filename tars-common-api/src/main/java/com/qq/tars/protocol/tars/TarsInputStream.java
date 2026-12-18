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

import com.qq.tars.protocol.tars.exc.TarsDecodeException;
import com.qq.tars.protocol.util.TarsHelper;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import io.netty.util.concurrent.FastThreadLocal;
import io.netty.util.concurrent.FastThreadLocalThread;
import io.netty.util.internal.PlatformDependent;

import java.lang.invoke.MethodHandles;
import java.lang.invoke.VarHandle;
import java.nio.BufferUnderflowException;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.Map;

public final class TarsInputStream extends CodecInput {
    boolean isStampMap(Map<?, ?> map) { return map == TarsHelper.STAMP_MAP; }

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

    int remaining() {
        return (this.arr != null || this.memAddr != 0L) ? (this.limit - this.pos) : this.bs.readableBytes();
    }

    byte readByteFast() {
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

    short readShortFast() {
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

    int readIntFast() {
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

    long readLongFast() {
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

    void readBytesInto(byte[] dst) {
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

    byte readHeadType() {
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

    String readStringPayload(int len) {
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

    void skip(int len) {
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
