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
import io.netty.buffer.Unpooled;
import org.junit.Test;

import static org.junit.Assert.*;

public class TarsDirectBufferTest {
    @Test
    public void testDirectSlice() {
        TarsOutputStream out = new TarsOutputStream();
        out.write("hello", 0);
        out.write((byte) 1, 1);
        out.write(1.2f, 2);
        out.write(true, 5);

        byte[] bytes = out.toByteArray();

        // Direct ByteBuf slice parity via fromSlice
        ByteBuf direct = Unpooled.directBuffer(bytes.length);
        try {
            direct.writeBytes(bytes);
            TarsInputStream sliceIn = TarsInputStream.fromSlice(direct.slice());
            assertEquals("hello", sliceIn.readString(0, true));
            assertEquals((byte) 1, sliceIn.read((byte) 0, 1, true));
            assertEquals(1.2f, sliceIn.read(0.0f, 2, true), 1e-6f);
            assertTrue(sliceIn.read(false, 5, true));
        } finally {
            direct.release();
        }
    }
}
