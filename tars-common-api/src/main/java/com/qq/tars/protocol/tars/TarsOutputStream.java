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

import io.netty.buffer.ByteBuf;
import io.netty.buffer.ByteBufUtil;
import io.netty.buffer.Unpooled;
import java.nio.charset.StandardCharsets;

public class TarsOutputStream extends CodecOutput {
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

    final void putByte(int value) { bs.writeByte(value); }
    final void putShort(int value) { bs.writeShort(value); }
    final void putInt(int value) { bs.writeInt(value); }
    final void putLong(long value) { bs.writeLong(value); }
    final void putFloat(float value) { bs.writeFloat(value); }
    final void putDouble(double value) { bs.writeDouble(value); }
    final void putBytes(byte[] value) { bs.writeBytes(value); }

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

}
