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
import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Random;

import static org.junit.Assert.*;

/**
 * Exhaustive Tars binary codec tests ported from TarsGo {@code tars/protocol/codec/codec_test.go}.
 */
public class TarsCodecExhaustiveTest {

    private static TarsInputStream toInput(TarsOutputStream out) {
        return new TarsInputStream(out.toByteArray());
    }

    @Test
    public void testInt8ExhaustiveAcrossTags() {
        for (int tag = 0; tag < 250; tag++) {
            for (int v = Byte.MIN_VALUE; v <= Byte.MAX_VALUE; v++) {
                TarsOutputStream out = new TarsOutputStream();
                out.write((byte) v, tag);
                byte got = toInput(out).read((byte) 0, tag, true);
                assertEquals("tag=" + tag + ", v=" + v, (byte) v, got);
            }
        }
    }

    @Test
    public void testUint8RangeAsShortAcrossTags() {
        for (int tag = 0; tag < 250; tag += 5) {
            for (int v = 0; v <= 255; v++) {
                TarsOutputStream out = new TarsOutputStream();
                out.write((short) v, tag);
                short got = toInput(out).read((short) 0, tag, true);
                assertEquals("tag=" + tag + ", v=" + v, (short) v, got);
            }
        }
    }

    @Test
    public void testInt16ExhaustiveAndBoundaryValues() {
        int[] tags = new int[]{0, 1, 14, 15, 16, 127, 240};
        for (int tag : tags) {
            for (int v = Short.MIN_VALUE; v <= Short.MAX_VALUE; v++) {
                TarsOutputStream out = new TarsOutputStream();
                out.write((short) v, tag);
                short got = toInput(out).read((short) 0, tag, true);
                assertEquals("tag=" + tag + ", v=" + v, (short) v, got);
            }
        }

        // Negative -1 at tag 0 (TarsGo TestInt16_2)
        TarsOutputStream neg = new TarsOutputStream();
        neg.write((short) -1, 0);
        assertEquals((short) -1, toInput(neg).read((short) 0, 0, true));
    }

    @Test
    public void testInt32AndUnsignedInt32Widening() {
        int[] values = new int[]{
                Integer.MIN_VALUE, Integer.MIN_VALUE + 1, -65536, -32769, -32768, -129, -128, -1,
                0, 1, 127, 128, 32767, 32768, 65535, Integer.MAX_VALUE - 1, Integer.MAX_VALUE
        };
        for (int v : values) {
            TarsOutputStream out = new TarsOutputStream();
            out.write(v, 10);
            assertEquals("v=" + v, v, toInput(out).read(0, 10, true));
        }

        // Unsigned 32-bit 0xFFFFFFFF encoded as long across 200 tags (TarsGo TestUint32 / BenchmarkUint32)
        long maxUint32 = 0xFFFFFFFFL;
        TarsOutputStream bulk = new TarsOutputStream();
        for (int tag = 0; tag < 200; tag++) {
            bulk.write(maxUint32, tag);
        }
        TarsInputStream in = toInput(bulk);
        for (int tag = 0; tag < 200; tag++) {
            assertEquals(maxUint32, in.read(0L, tag, true));
        }
    }

    @Test
    public void testInt64BoundaryValues() {
        long[] values = new long[]{
                Long.MIN_VALUE,
                Long.MIN_VALUE + 1L,
                (long) Integer.MIN_VALUE - 1L,
                Integer.MIN_VALUE,
                -1L,
                0L,
                1L,
                Integer.MAX_VALUE,
                (long) Integer.MAX_VALUE + 1L,
                0xFFFFFFFFL,
                Long.MAX_VALUE - 1L,
                Long.MAX_VALUE
        };
        for (long v : values) {
            TarsOutputStream out = new TarsOutputStream();
            out.write(v, 10);
            assertEquals("v=" + v, v, toInput(out).read(0L, 10, true));
        }
    }

    @Test
    public void testBoolAndBytesRoundTrip() {
        for (boolean want : new boolean[]{true, false}) {
            TarsOutputStream out = new TarsOutputStream();
            out.write(want, 10);
            assertEquals(want, toInput(out).read(!want, 10, true));
        }

        byte[][] samples = new byte[][]{
                new byte[0],
                new byte[]{1, 2, 3, 4, 5},
                new byte[]{1, 3, 4, 5, 6, 100, (byte) 250},
                "hello world".getBytes(StandardCharsets.UTF_8)
        };
        for (byte[] want : samples) {
            TarsOutputStream out = new TarsOutputStream();
            out.write(want, 3);
            byte[] got = toInput(out).read((byte[]) null, 3, true);
            assertArrayEquals(want, got);
        }
    }

    @Test
    public void testFloatAndDouble500RandomValuesAndSpecials() {
        Random rnd = new Random(20261214L);

        for (int i = 0; i < 500; i++) {
            float want = rnd.nextFloat() * 1e6f - 5e5f;
            TarsOutputStream out = new TarsOutputStream();
            out.write(want, 3);
            float got = toInput(out).read(0.0f, 3, true);
            assertEquals(Float.floatToRawIntBits(want), Float.floatToRawIntBits(got));
        }

        for (float special : new float[]{0.0f, -0.0f, Float.MIN_VALUE, Float.MAX_VALUE, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY, Float.NaN}) {
            TarsOutputStream out = new TarsOutputStream();
            out.write(special, 3);
            float got = toInput(out).read(1.0f, 3, true);
            if (Float.isNaN(special)) {
                assertTrue(Float.isNaN(got));
            } else {
                assertEquals(special, got, 0.0f);
            }
        }

        for (int i = 0; i < 500; i++) {
            double want = rnd.nextDouble() * 1e12 - 5e11;
            TarsOutputStream out = new TarsOutputStream();
            out.write(want, 3);
            double got = toInput(out).read(0.0d, 3, true);
            assertEquals(Double.doubleToRawLongBits(want), Double.doubleToRawLongBits(got));
        }

        for (double special : new double[]{0.0d, -0.0d, Double.MIN_VALUE, Double.MAX_VALUE, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY, Double.NaN}) {
            TarsOutputStream out = new TarsOutputStream();
            out.write(special, 3);
            double got = toInput(out).read(1.0d, 3, true);
            if (Double.isNaN(special)) {
                assertTrue(Double.isNaN(got));
            } else {
                assertEquals(special, got, 0.0d);
            }
        }
    }

    @Test
    public void testSkipStringAcross200TagsCoveringString1AndString4() {
        // Ported from TarsGo TestSkipString: lengths 200..399 cross the 255-byte STRING1 -> STRING4 boundary
        TarsOutputStream out = new TarsOutputStream();
        out.setServerEncoding(StandardCharsets.UTF_8);
        for (int i = 0; i < 200; i++) {
            char[] chars = new char[200 + i];
            Arrays.fill(chars, (char) ('a' + (i % 26)));
            out.write(new String(chars), i);
        }

        TarsInputStream in = toInput(out);
        in.setServerEncoding(StandardCharsets.UTF_8);
        String got = in.readString(190, true);
        char[] expectedChars = new char[200 + 190];
        Arrays.fill(expectedChars, (char) ('a' + (190 % 26)));
        assertEquals(new String(expectedChars), got);
    }

    @Test
    public void testSkipSingleAndNestedStructsFollowedByInt64() {
        // Ported from TarsGo TestSkipStruct & TestSkipStruct2
        TarsOutputStream single = new TarsOutputStream();
        single.writeHead(TarsStructBase.STRUCT_BEGIN, 1);
        single.writeHead(TarsStructBase.STRUCT_END, 0);
        TarsInputStream singleIn = toInput(single);
        assertTrue(singleIn.skipToTag(1));
        TarsInputStream.HeadData singleHd = new TarsInputStream.HeadData();
        singleIn.readHead(singleHd);
        assertEquals(TarsStructBase.STRUCT_BEGIN, singleHd.type);
        singleIn.skipToStructEnd();

        TarsOutputStream nested = new TarsOutputStream();
        nested.writeHead(TarsStructBase.STRUCT_BEGIN, 1);
        nested.writeHead(TarsStructBase.STRUCT_BEGIN, 1);
        nested.writeHead(TarsStructBase.STRUCT_END, 0);
        nested.writeHead(TarsStructBase.STRUCT_END, 0);
        nested.write(Long.MIN_VALUE, 10);

        TarsInputStream nestedIn = toInput(nested);
        assertTrue(nestedIn.skipToTag(1));
        // Consume outer STRUCT_BEGIN header before calling skipToStructEnd()
        TarsInputStream.HeadData hd = new TarsInputStream.HeadData();
        nestedIn.readHead(hd);
        assertEquals(TarsStructBase.STRUCT_BEGIN, hd.type);
        nestedIn.skipToStructEnd();

        assertEquals(Long.MIN_VALUE, nestedIn.read(0L, 10, true));
    }

    @Test
    public void testSkipToMissingRequiredTagThrowsAndPreservesHigherTag() {
        // Ported from TarsGo TestReader_SkipToNoCheck
        TarsOutputStream out = new TarsOutputStream();
        out.write("hello", 0);
        out.write((byte) 1, 1);
        out.write(1.2f, 2);
        out.write(true, 5);

        byte[] bytes = out.toByteArray();

        // Seeking missing tag 3 (required) throws TarsDecodeException
        TarsInputStream in1 = new TarsInputStream(bytes);
        try {
            in1.read(0, 3, true);
            fail("expected TarsDecodeException for missing required tag 3");
        } catch (TarsDecodeException expected) {
        }

        // Seeking missing tag 3 (optional) leaves tag 5 readable afterward
        TarsInputStream in2 = new TarsInputStream(bytes);
        assertEquals(99, in2.read(99, 3, false));
        assertTrue(in2.read(false, 5, true));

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
