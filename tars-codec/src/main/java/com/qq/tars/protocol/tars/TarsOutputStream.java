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

import java.io.ByteArrayOutputStream;

public class TarsOutputStream extends CodecOutput {
    private final ByteArrayOutputStream buffer;

    public TarsOutputStream() { this(128); }
    public TarsOutputStream(int capacity) { buffer = new ByteArrayOutputStream(capacity); }
    public byte[] toByteArray() { return buffer.toByteArray(); }

    protected TarsOutputStream(TarsOutputStream source) {
        buffer = source.buffer;
        sServerEncoding = source.sServerEncoding;
    }

    void putByte(int value) { buffer.write(value); }
    void putShort(int value) { putByte(value >>> 8); putByte(value); }
    void putInt(int value) { putShort(value >>> 16); putShort(value); }
    void putLong(long value) { putInt((int) (value >>> 32)); putInt((int) value); }
    void putFloat(float value) { putInt(Float.floatToRawIntBits(value)); }
    void putDouble(double value) { putLong(Double.doubleToRawLongBits(value)); }
    void putBytes(byte[] value) { buffer.write(value, 0, value.length); }

    public void write(String s, int tag) {
        byte[] by = s.getBytes(sServerEncoding);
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

}
