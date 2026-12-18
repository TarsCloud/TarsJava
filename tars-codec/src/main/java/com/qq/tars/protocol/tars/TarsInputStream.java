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

import java.nio.ByteBuffer;
import java.util.Map;

public class TarsInputStream extends CodecInput {
    private ByteBuffer input;

    public static class HeadData {
        public byte type;
        public int tag;

        public void clear() {
            type = 0;
            tag = 0;
        }
    }

    public TarsInputStream() {}

    // Legacy package adapters must advance the same cursor for nested structs.
    protected TarsInputStream(TarsInputStream source) {
        input = source.input;
        sServerEncoding = source.sServerEncoding;
    }

    public TarsInputStream(byte[] bs) {
        initFromByteArray(bs, 0);
    }

    public TarsInputStream(byte[] bs, int pos) {
        initFromByteArray(bs, pos);
    }

    public void warp(byte[] bs) {
        wrap(bs);
    }

    public void wrap(byte[] bs) {
        initFromByteArray(bs, 0);
    }

    private void initFromByteArray(byte[] data, int offset) {
        input = ByteBuffer.wrap(data, offset, data.length - offset);
    }

    boolean isStampMap(Map<?, ?> map) { return false; }
    int remaining() { return input.remaining(); }
    byte readByteFast() { ensureReadable(1); return input.get(); }
    short readShortFast() { ensureReadable(2); return input.getShort(); }
    int readIntFast() { ensureReadable(4); return input.getInt(); }
    long readLongFast() { ensureReadable(8); return input.getLong(); }
    void readBytesInto(byte[] target) { ensureReadable(target.length); input.get(target); }

    void skip(int length) {
        ensureReadable(length);
        input.position(input.position() + length);
    }

    String readStringPayload(int length) {
        ensureReadable(length);
        String value = new String(input.array(), input.position(), length, sServerEncoding);
        skip(length);
        return value;
    }

    public void readHead(HeadData head) {
        int b = readByteFast() & 255;
        head.type = (byte) (b & 15);
        head.tag = b >>> 4;
        if (head.tag == 15) head.tag = readByteFast() & 255;
    }

    byte readHeadType() {
        int b = readByteFast() & 255;
        if (b >= 240) skip(1);
        return (byte) (b & 15);
    }

    public boolean skipToTag(int tag) {
        while (remaining() > 0) {
            int pos = input.position();
            int b = input.get(pos) & 255;
            byte type = (byte) (b & 15);
            if (type == TarsStructBase.STRUCT_END) return false;
            int field = b >>> 4;
            if (field == 15) {
                ensureReadable(2);
                field = input.get(pos + 1) & 255;
            }
            if (field >= tag) return field == tag;
            skip(b >= 240 ? 2 : 1);
            skipField(type);
        }
        return false;
    }

    byte skipToTagAndReadType(int tag) {
        return skipToTag(tag) ? readHeadType() : -1;
    }

    public void skipToStructEnd() {
        byte type;
        while ((type = readHeadType()) != TarsStructBase.STRUCT_END) skipField(type);
    }

    public byte[] toByteArray() {
        byte[] bytes = new byte[remaining()];
        readBytesInto(bytes);
        return bytes;
    }
}
