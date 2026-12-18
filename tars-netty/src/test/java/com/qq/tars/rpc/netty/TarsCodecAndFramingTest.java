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
package com.qq.tars.rpc.netty;

import com.qq.tars.client.rpc.ProtocolException;
import com.qq.tars.client.rpc.TicketFeature;
import com.qq.tars.common.support.Holder;
import com.qq.tars.protocol.tars.TarsInputStream;
import com.qq.tars.protocol.tars.TarsOutputStream;
import com.qq.tars.protocol.tars.TarsStructBase;
import com.qq.tars.protocol.tars.exc.TarsDecodeException;
import com.qq.tars.protocol.util.TarsHelper;
import com.qq.tars.rpc.protocol.tars.TarsBodyWriter;
import com.qq.tars.rpc.protocol.tars.TarsDispatchableServant;
import com.qq.tars.rpc.protocol.tars.TarsServantDispatcher;
import com.qq.tars.rpc.protocol.tars.TarsServantRequest;
import com.qq.tars.rpc.protocol.tars.TarsServantResponse;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.PooledByteBufAllocator;
import io.netty.buffer.Unpooled;
import io.netty.buffer.UnpooledByteBufAllocator;
import io.netty.channel.embedded.EmbeddedChannel;
import io.netty.handler.codec.DecoderException;
import org.junit.Test;

import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * Wire-format, codec, and TCP framing tests ported from TarsCpp {@code unit-test/rpc/test_response_decode.cpp}.
 */
public class TarsCodecAndFramingTest {
    @Test
    public void disconnectOnlyFailsTicketsOnThatChannel() {
        EmbeddedChannel first = new EmbeddedChannel();
        EmbeddedChannel second = new EmbeddedChannel();
        TarsServantRequest request = new TarsServantRequest();
        TicketFeature old = TicketFeature.createFeature(first, request, 5000);
        TicketFeature other = TicketFeature.createFeature(second, new TarsServantRequest(), 5000);
        try {
            TicketFeature.failChannelFeatures(first, new java.io.IOException("disconnected"));
            assertTrue(old.isCompletedExceptionally());
            assertNull(TicketFeature.getFeature(old.getId()));
            assertFalse(other.isDone());
            assertSame(other, TicketFeature.getFeature(other.getId()));

            TicketFeature replacement = TicketFeature.createFeature(second, request, 5000);
            old.cancel();
            assertSame(replacement, TicketFeature.getFeature(old.getId()));
        } finally {
            TicketFeature.removeFeature(old.getId());
            other.cancel();
            first.finishAndReleaseAll();
            second.finishAndReleaseAll();
        }
    }


    public static class SampleStruct extends TarsStructBase {
        private static final SampleStruct CACHE_CHILD = new SampleStruct();

        public int id = 0;
        public int optInt = 42;
        public String optStr = "tars-default";
        public boolean optBool = true;
        public SampleStruct child = null;

        @Override
        public TarsStructBase newInit() {
            return new SampleStruct();
        }

        @Override
        public void writeTo(TarsOutputStream os) {
            os.write(this.id, 0);
            os.write(this.optInt, 1);
            if (this.optStr != null) {
                os.write(this.optStr, 2);
            }
            os.write(this.optBool, 3);
            if (this.child != null) {
                os.write(this.child, 4);
            }
        }

        @Override
        public void readFrom(TarsInputStream is) {
            this.id = is.read(this.id, 0, true);
            this.optInt = is.read(this.optInt, 1, false);
            this.optStr = is.read(this.optStr, 2, false);
            this.optBool = is.read(this.optBool, 3, false);
            this.child = (SampleStruct) is.read(CACHE_CHILD, 4, false);
        }
    }

    private static TarsServantResponse sampleResponse(byte[] payload) {
        TarsServantResponse rsp = new TarsServantResponse(0x12345678);
        rsp.setVersion(TarsHelper.VERSION);
        rsp.setPacketType(TarsHelper.NORMAL);
        rsp.setMessageType(0x23456789);
        rsp.setRet(TarsHelper.SERVERSUCCESS);
        rsp.setData(payload);
        Map<String, String> status = new HashMap<>();
        status.put("status", "ok");
        rsp.setStatus(status);
        Map<String, String> ctx = new HashMap<>();
        ctx.put("key", "value");
        rsp.setContext(ctx);
        rsp.setRemark("response");
        return rsp;
    }

    private static byte[] encodeResponseWire(TarsServantResponse rsp) throws Exception {
        TarsEncoder encoder = new TarsEncoder(StandardCharsets.UTF_8);
        ByteBuf buf = encoder.encodeResponse(UnpooledByteBufAllocator.DEFAULT, rsp);
        try {
            byte[] out = new byte[buf.readableBytes()];
            buf.readBytes(out);
            return out;
        } finally {
            buf.release();
        }
    }

    @Test
    public void testScalarWireFormatAndUnalignedRead() {
        TarsOutputStream os = new TarsOutputStream();
        os.write((short) 0x1234, 0);
        os.write(0x12345678, 1);
        os.write(0x0102030405060708L, 2);
        os.write(1.0f, 3);
        os.write(1.0d, 4);

        byte[] expected = new byte[]{
                0x01, 0x12, 0x34,
                0x12, 0x12, 0x34, 0x56, 0x78,
                0x23, 1, 2, 3, 4, 5, 6, 7, 8,
                0x34, 0x3f, (byte) 0x80, 0, 0,
                0x45, 0x3f, (byte) 0xf0, 0, 0, 0, 0, 0, 0
        };
        byte[] actual = os.toByteArray();
        assertArrayEquals(expected, actual);

        for (int pad = 0; pad < 8; pad++) {
            byte[] padded = new byte[pad + actual.length];
            Arrays.fill(padded, 0, pad, (byte) 'x');
            System.arraycopy(actual, 0, padded, pad, actual.length);

            TarsInputStream is = new TarsInputStream(padded, pad);
            assertEquals((short) 0x1234, is.read((short) 0, 0, true));
            assertEquals(0x12345678, is.read(0, 1, true));
            assertEquals(0x0102030405060708L, is.read(0L, 2, true));
            assertEquals(1.0f, is.read(0.0f, 3, true), 0.0f);
            assertEquals(1.0d, is.read(0.0d, 4, true), 0.0d);
        }
    }

    @Test
    public void testExtendedTagsCursorAndTruncation() {
        TarsOutputStream out = new TarsOutputStream();
        out.write(15, 15);
        out.write(42, 255);
        out.writeHead(TarsStructBase.STRUCT_END, 0);
        byte[] wire = out.toByteArray();

        TarsInputStream in = new TarsInputStream(wire);
        assertEquals(-1, in.read(-1, 14, false));
        assertEquals(0, in.getBs().readerIndex());
        assertEquals(15, in.read(0, 15, true));
        assertEquals(3, in.getBs().readerIndex());
        assertEquals(42, in.read(0, 255, true));
        assertEquals(42, in.read(42, 0, false));
        assertEquals(wire.length - 1, in.getBs().readerIndex());
        in.skipToStructEnd();
        assertEquals(0, in.getBs().readableBytes());

        // Truncated 1-byte extended tag header: optional keeps default, required throws
        TarsInputStream truncated = new TarsInputStream(Arrays.copyOf(wire, 1));
        assertEquals(99, truncated.read(99, 15, false));
        assertEquals(0, truncated.getBs().readerIndex());
        try {
            truncated.read(0, 15, true);
            fail("expected TarsDecodeException for missing required field on truncated header");
        } catch (TarsDecodeException expected) {
            // expected
        }
    }

    @Test
    public void testEmptyTruncatedAndLegacyByteLists() {
        // SIMPLE_LIST (type 13) of BYTE (0) with ZERO_TAG length (12) -> empty byte[]
        byte[] empty = new byte[]{13, 0, 12};
        TarsInputStream is = new TarsInputStream(empty);
        byte[] decoded = is.read(new byte[]{9}, 0, true);
        assertNotNull(decoded);
        assertEquals(0, decoded.length);

        // Truncated SIMPLE_LIST claiming 3 bytes with only 1 byte present -> TarsDecodeException
        byte[] truncated = new byte[]{13, 0, 0, 3, 'a'};
        is = new TarsInputStream(truncated);
        try {
            is.read(new byte[0], 0, true);
            fail("expected TarsDecodeException for truncated SIMPLE_LIST");
        } catch (TarsDecodeException expected) {
            // expected
        }

        // Legacy LIST (type 9) of BYTE elements -> "ab"
        byte[] legacy = new byte[]{9, 0, 2, 0, 'a', 0, 'b'};
        is = new TarsInputStream(legacy);
        decoded = is.read(new byte[0], 0, true);
        assertEquals("ab", new String(decoded, StandardCharsets.UTF_8));
    }

    @Test
    public void testInt32ListBoundariesAndTruncation() {
        TarsOutputStream out = new TarsOutputStream();
        int[] values = new int[]{0, -100, -300, 40000, -70000};
        out.write(values, 0);
        out.write(42, 1);

        TarsInputStream in = new TarsInputStream(out.toByteArray());
        assertArrayEquals(values, in.read(new int[0], 0, true));
        assertEquals(42, in.read(0, 1, true));

        // Extended tag 0 encoded via 2-byte header (0xf0, 0x00)
        byte[] extended = new byte[]{9, 0, 1, (byte) 0xf0, 0, 7};
        in = new TarsInputStream(extended);
        assertArrayEquals(new int[]{7}, in.read(new int[0], 0, true));

        // Truncated int32 element (claims 4-byte INT type=2, only 2 bytes present)
        byte[] truncated = new byte[]{9, 0, 1, 2, 0, 1};
        in = new TarsInputStream(truncated);
        try {
            in.read(new int[0], 0, true);
            fail("expected TarsDecodeException for truncated int32 list");
        } catch (TarsDecodeException expected) {
            // expected
        }
    }

    @Test
    public void testStructOptionalDefaultsAndRecursiveRoundTrip() {
        // Encode ONLY required field tag 0 (omitting optional tags 1, 2, 3, 4)
        TarsOutputStream partialOut = new TarsOutputStream();
        partialOut.writeHead(TarsStructBase.STRUCT_BEGIN, 0);
        partialOut.write(77, 0);
        partialOut.writeHead(TarsStructBase.STRUCT_END, 0);

        TarsInputStream partialIn = new TarsInputStream(partialOut.toByteArray());
        SampleStruct decodedPartial = (SampleStruct) partialIn.read(new SampleStruct(), 0, true);
        assertEquals(77, decodedPartial.id);
        assertEquals(42, decodedPartial.optInt);
        assertEquals("tars-default", decodedPartial.optStr);
        assertTrue(decodedPartial.optBool);
        assertNull(decodedPartial.child);

        // Explicit zero/empty/false values must override non-zero defaults
        SampleStruct full = new SampleStruct();
        full.id = 10;
        full.optInt = 0;
        full.optStr = "";
        full.optBool = false;
        full.child = new SampleStruct();
        full.child.id = 20;
        full.child.optInt = 999;
        full.child.optStr = "nested";
        full.child.optBool = true;

        TarsOutputStream fullOut = new TarsOutputStream();
        fullOut.write(full, 0);
        TarsInputStream fullIn = new TarsInputStream(fullOut.toByteArray());
        SampleStruct decodedFull = (SampleStruct) fullIn.read(new SampleStruct(), 0, true);
        assertEquals(10, decodedFull.id);
        assertEquals(0, decodedFull.optInt);
        assertEquals("", decodedFull.optStr);
        assertFalse(decodedFull.optBool);
        assertNotNull(decodedFull.child);
        assertEquals(20, decodedFull.child.id);
        assertEquals(999, decodedFull.child.optInt);
        assertEquals("nested", decodedFull.child.optStr);
        assertTrue(decodedFull.child.optBool);
    }

    @Test
    public void testEverySplitAndCoalescedResponseFrames() throws Exception {
        byte[] payload = new byte[]{'a', 0, 'b', (byte) 0xff};
        TarsServantResponse expected = sampleResponse(payload);
        byte[] wire = encodeResponseWire(expected);

        for (int split = 0; split < wire.length; split++) {
            EmbeddedChannel ch = new EmbeddedChannel(new TarsDecoder(StandardCharsets.UTF_8, false, true));
            try {
                if (split > 0) {
                    assertFalse("split=" + split + " must not decode incomplete frame",
                            ch.writeInbound(Unpooled.wrappedBuffer(wire, 0, split)));
                    assertNull(ch.readInbound());
                }
                byte[] restAndSecond = new byte[(wire.length - split) + wire.length];
                System.arraycopy(wire, split, restAndSecond, 0, wire.length - split);
                System.arraycopy(wire, 0, restAndSecond, wire.length - split, wire.length);

                assertTrue(ch.writeInbound(Unpooled.wrappedBuffer(restAndSecond)));
                TarsServantResponse first = ch.readInbound();
                TarsServantResponse second = ch.readInbound();
                assertNotNull("first response missing at split=" + split, first);
                assertNotNull("second coalesced response missing at split=" + split, second);
                assertNull(ch.readInbound());

                assertResponseEquals(expected, first);
                assertResponseEquals(expected, second);
            } finally {
                ch.finishAndReleaseAll();
            }
        }
    }

    @Test
    public void testOneByteAtATimeStreamingResponse() throws Exception {
        byte[] payload = new byte[400];
        Arrays.fill(payload, (byte) 'y');
        TarsServantResponse expected = sampleResponse(payload);
        char[] descChars = new char[300];
        Arrays.fill(descChars, 'x');
        expected.setRemark(new String(descChars));
        char[] ctxChars = new char[512];
        Arrays.fill(ctxChars, 'z');
        expected.getContext().put("large", new String(ctxChars));

        byte[] wire = encodeResponseWire(expected);
        EmbeddedChannel ch = new EmbeddedChannel(new TarsDecoder(StandardCharsets.UTF_8, false, true));
        try {
            for (int i = 0; i < wire.length - 1; i++) {
                ch.writeInbound(Unpooled.wrappedBuffer(new byte[]{wire[i]}));
                assertNull("unexpected early decode at byte " + i, ch.readInbound());
            }
            ch.writeInbound(Unpooled.wrappedBuffer(new byte[]{wire[wire.length - 1]}));
            TarsServantResponse decoded = ch.readInbound();
            assertNotNull(decoded);
            assertResponseEquals(expected, decoded);
            assertEquals(expected.getRemark(), decoded.getRemark());
            assertEquals(expected.getContext(), decoded.getContext());
        } finally {
            ch.finishAndReleaseAll();
        }
    }

    @Test
    public void testLargeAndEmptyPayloadsOwnBuffer() throws Exception {
        for (int size : new int[]{0, 65536}) {
            byte[] payload = new byte[size];
            Arrays.fill(payload, (byte) 'r');
            TarsServantResponse expected = sampleResponse(payload);
            byte[] wire = encodeResponseWire(expected);

            EmbeddedChannel ch = new EmbeddedChannel(new TarsDecoder(StandardCharsets.UTF_8, false, true));
            try {
                ByteBuf buf = Unpooled.copiedBuffer(wire);
                assertTrue(ch.writeInbound(buf));
                TarsServantResponse decoded = ch.readInbound();
                assertNotNull(decoded);
                assertResponseEquals(expected, decoded);
            } finally {
                ch.finishAndReleaseAll();
            }
        }
    }

    @Test
    public void testRejectInvalidFrameLengths() {
        int[] badLengths = new int[]{0, 4, -1, TarsHelper.PACKAGE_MAX_LENGTH + 5};
        for (boolean isServer : new boolean[]{false, true}) {
            for (int badLen : badLengths) {
                EmbeddedChannel ch = new EmbeddedChannel(new TarsDecoder(StandardCharsets.UTF_8, isServer, true));
                try {
                    ByteBuf buf = Unpooled.buffer(4);
                    buf.writeInt(badLen);
                    try {
                        ch.writeInbound(buf);
                        fail("expected DecoderException(ProtocolException) for length=" + badLen + " isServer=" + isServer);
                    } catch (DecoderException e) {
                        assertTrue("expected ProtocolException cause, got " + e.getCause(),
                                e.getCause() instanceof ProtocolException);
                    }
                } finally {
                    ch.finishAndReleaseAll();
                }
            }
        }
    }

    public interface ZeroCopyEchoServant extends TarsDispatchableServant {
        String echo(String msg, Holder<Integer> len);

        @Override
        default TarsServantDispatcher<ZeroCopyEchoServant> _tarsDispatcher() {
            return new TarsServantDispatcher<ZeroCopyEchoServant>() {
                @Override
                public Class<ZeroCopyEchoServant> apiClass() {
                    return ZeroCopyEchoServant.class;
                }

                @Override
                public ZeroCopyEchoServant servantImpl() {
                    return ZeroCopyEchoServant.this;
                }

                @Override
                public TarsBodyWriter dispatch(TarsServantRequest req, TarsInputStream bodyIn,
                                               TarsServantResponse resp, Charset charset) {
                    if (!"echo".equals(req.getFunctionName())) {
                        return TarsServantDispatcher.NO_FUNC;
                    }
                    String msg = bodyIn.readString(1, false);
                    Holder<Integer> len = new Holder<>(bodyIn.read(0, 2, false));
                    final String ret = ZeroCopyEchoServant.this.echo(msg, len);
                    return os -> {
                        if (ret != null) {
                            os.write(ret, 0);
                        }
                        if (len.value != null) {
                            os.write(len.value.intValue(), 2);
                        }
                    };
                }
            };
        }
    }

    @Test
    public void testReadBytesSliceSharesBackingBufferZeroCopy() {
        byte[] payload = "zero-copy-tars-payload".getBytes(StandardCharsets.UTF_8);
        TarsOutputStream out = new TarsOutputStream();
        out.write(payload, 0);
        out.write(777, 1);
        byte[] encoded = out.toByteArray();

        // 1. Heap ByteBuf: returned slice must share the exact same backing byte[]
        ByteBuf heapBuf = Unpooled.wrappedBuffer(encoded);
        TarsInputStream heapIn = TarsInputStream.fromSlice(heapBuf);
        ByteBuf heapSlice = heapIn.readBytesSlice(0, true);
        assertNotNull(heapSlice);
        assertTrue(heapSlice.hasArray());
        assertSame("heap readBytesSlice must share backing array without copy", heapBuf.array(), heapSlice.array());
        assertEquals("zero-copy-tars-payload", heapSlice.toString(StandardCharsets.UTF_8));
        assertEquals(777, heapIn.read(0, 1, true));

        // 2. Pooled Direct ByteBuf: returned slice must share the exact off-heap buffer
        ByteBuf directBuf = PooledByteBufAllocator.DEFAULT.directBuffer(encoded.length);
        try {
            directBuf.writeBytes(encoded);
            TarsInputStream directIn = TarsInputStream.fromSlice(directBuf);
            ByteBuf directSlice = directIn.readBytesSlice(0, true);
            assertNotNull(directSlice);
            assertTrue("direct readBytesSlice must remain direct without copying to heap", directSlice.isDirect());
            assertEquals("zero-copy-tars-payload", directSlice.toString(StandardCharsets.UTF_8));
            assertEquals(777, directIn.read(0, 1, true));
        } finally {
            directBuf.release();
        }
    }

    @Test
    public void testZeroCopyRequestAndResponseDecodeFromPooledDirectByteBuf() throws Throwable {
        String servantObj = "ZeroCopyApp.ZeroCopyServer.EchoObj";
        ZeroCopyEchoServant impl = (msg, len) -> {
            len.setValue(msg.length());
            return "ok:" + msg;
        };
        TarsServantDispatcher<?> dispatcher = impl._tarsDispatcher();

        TarsEncoder encoder = new TarsEncoder(StandardCharsets.UTF_8);

        // 1. Encode Request with TarsBodyWriter and decode from pooled Direct ByteBuf on server side
        Holder<Integer> clientLenHolder = new Holder<>();
        TarsServantRequest outReq = new TarsServantRequest();
        outReq.setVersion(TarsHelper.VERSION);
        outReq.setPacketType(TarsHelper.NORMAL);
        outReq.setMessageType(TarsHelper.MESSAGETYPENULL);
        outReq.setServantName(servantObj);
        outReq.setFunctionName("echo");
        outReq.setApi(ZeroCopyEchoServant.class);
        outReq.setBodyWriter(os -> os.write("hello-zero-copy-直接内存", 1));
        outReq.setBodyReader(is -> {
            String ret = is.readString(0, false);
            clientLenHolder.setValue(is.read(0, 2, false));
            return ret;
        });
        outReq.setTimeout(5000);

        ByteBuf encodedReq = encoder.encodeRequest(UnpooledByteBufAllocator.DEFAULT, outReq);
        ByteBuf directReqBuf = PooledByteBufAllocator.DEFAULT.directBuffer(encodedReq.readableBytes());
        try {
            directReqBuf.writeBytes(encodedReq);
        } finally {
            encodedReq.release();
        }

        EmbeddedChannel serverChannel = new EmbeddedChannel(new TarsDecoder(StandardCharsets.UTF_8, true, false));
        TarsServantRequest decodedReq = null;
        try {
            assertTrue(serverChannel.writeInbound(directReqBuf));

            decodedReq = serverChannel.readInbound();
            assertNotNull(decodedReq);
            assertEquals(TarsHelper.SERVERSUCCESS, decodedReq.getRet());
            assertEquals("echo", decodedReq.getFunctionName());
            assertNull("normal Tars v1 request decode must not copy sBuffer into request.data", decodedReq.getData());
            assertNull("decoded request must not retain borrowed ByteBuf inputStream", decodedReq.getInputStream());
            assertNotNull("zero-copy retained direct bodyBuffer expected", decodedReq.getBodyBuffer());
            assertTrue("bodyBuffer must stay direct without heap copy", decodedReq.getBodyBuffer().isDirect());

            // Dispatch zero-copy directly from retained direct ByteBuf slice and release it
            TarsServantResponse outRsp = new TarsServantResponse(outReq.getRequestId());
            outRsp.setVersion(TarsHelper.VERSION);
            outRsp.setPacketType(TarsHelper.NORMAL);
            outRsp.setMessageType(TarsHelper.MESSAGETYPENULL);
            outRsp.setRet(TarsHelper.SERVERSUCCESS);
            outRsp.setRequest(decodedReq);
            TarsBodyWriter rspWriter;
            try {
                TarsInputStream bodyIn = TarsInputStream.fromSlice(decodedReq.getBodyBuffer());
                bodyIn.setServerEncoding(StandardCharsets.UTF_8);
                rspWriter = dispatcher.dispatch(decodedReq, bodyIn, outRsp, StandardCharsets.UTF_8);
            } finally {
                decodedReq.releaseBody();
            }
            assertEquals("pooled direct request ByteBuf must be fully released after dispatch", 0, directReqBuf.refCnt());
            outRsp.setBodyWriter(rspWriter);

            // 2. Encode Response with TarsBodyWriter and decode from pooled Direct ByteBuf on client side
            ByteBuf encodedRsp = encoder.encodeResponse(UnpooledByteBufAllocator.DEFAULT, outRsp);
            ByteBuf directRspBuf = PooledByteBufAllocator.DEFAULT.directBuffer(encodedRsp.readableBytes());
            try {
                directRspBuf.writeBytes(encodedRsp);
            } finally {
                encodedRsp.release();
            }

            EmbeddedChannel clientChannel = new EmbeddedChannel(new TarsDecoder(StandardCharsets.UTF_8, false, false));
            TicketFeature.createFeature(clientChannel, outReq, 5000);
            try {
                assertTrue(clientChannel.writeInbound(directRspBuf));
                assertEquals("pooled direct response ByteBuf must be fully released after decode", 0, directRspBuf.refCnt());

                TarsServantResponse decodedRsp = clientChannel.readInbound();
                assertNotNull(decodedRsp);
                assertEquals(TarsHelper.SERVERSUCCESS, decodedRsp.getRet());
                assertEquals("ok:hello-zero-copy-直接内存", decodedRsp.getResult());
                assertEquals(Integer.valueOf(20), clientLenHolder.getValue());
                assertNull("normal Tars v1 response decode must not copy sBuffer into response.data", decodedRsp.getData());
                assertNull("decoded response must not retain borrowed ByteBuf inputStream", decodedRsp.getInputStream());
            } finally {
                TicketFeature.removeFeature(outReq.getRequestId());
                clientChannel.finishAndReleaseAll();
            }
        } finally {
            if (decodedReq != null) {
                decodedReq.releaseBody();
            }
            serverChannel.finishAndReleaseAll();
        }
    }

    @Test
    public void testFragmentedPooledDirectBuffersWithCompositeCumulatorReleaseCleanly() throws Exception {
        byte[] payload = new byte[65536];
        for (int i = 0; i < payload.length; i++) {
            payload[i] = (byte) (i & 0xff);
        }
        TarsServantResponse expected = sampleResponse(payload);
        byte[] wire = encodeResponseWire(expected);

        int chunks = 8;
        ByteBuf[] directChunks = new ByteBuf[chunks];
        int chunkSize = wire.length / chunks;
        for (int i = 0; i < chunks; i++) {
            int start = i * chunkSize;
            int len = (i == chunks - 1) ? (wire.length - start) : chunkSize;
            ByteBuf buf = PooledByteBufAllocator.DEFAULT.directBuffer(len);
            buf.writeBytes(wire, start, len);
            directChunks[i] = buf;
        }

        EmbeddedChannel ch = new EmbeddedChannel(new TarsDecoder(StandardCharsets.UTF_8, false, true));
        try {
            for (int i = 0; i < chunks - 1; i++) {
                assertFalse(ch.writeInbound(directChunks[i]));
                assertNull(ch.readInbound());
            }
            assertTrue(ch.writeInbound(directChunks[chunks - 1]));
            TarsServantResponse decoded = ch.readInbound();
            assertNotNull(decoded);
            assertNull(decoded.getInputStream());
            assertResponseEquals(expected, decoded);

            for (int i = 0; i < chunks; i++) {
                assertEquals("fragmented direct chunk " + i + " leaked", 0, directChunks[i].refCnt());
            }
        } finally {
            ch.finishAndReleaseAll();
        }
    }

    @Test
    public void testDirectBufferOverwriteAfterRawDecodeDoesNotCorruptOwnedPayload() throws Exception {
        byte[] payload = "push-owned-payload-bytes".getBytes(StandardCharsets.UTF_8);
        TarsServantResponse expected = TarsServantResponse.createPushResponse(payload);
        byte[] wire = encodeResponseWire(expected);

        ByteBuf backing = Unpooled.buffer(wire.length);
        backing.writeBytes(wire);
        backing.retain(); // keep alive to overwrite after decode

        EmbeddedChannel ch = new EmbeddedChannel(new TarsDecoder(StandardCharsets.UTF_8, false, false));
        try {
            assertTrue(ch.writeInbound(backing));
            TarsServantResponse decoded = ch.readInbound();
            assertNotNull(decoded);
            // Overwrite original buffer completely to prove decoded push data is safely isolated
            for (int i = 0; i < backing.capacity(); i++) {
                backing.setByte(i, 'Z');
            }
            assertArrayEquals(payload, decoded.getData());
        } finally {
            backing.release();
            ch.finishAndReleaseAll();
        }
    }

    private static void assertResponseEquals(TarsServantResponse expected, TarsServantResponse actual) {
        assertEquals(expected.getVersion(), actual.getVersion());
        assertEquals(expected.getPacketType(), actual.getPacketType());
        assertEquals(expected.getRequestId(), actual.getRequestId());
        assertEquals(expected.getMessageType(), actual.getMessageType());
        assertEquals(expected.getRet(), actual.getRet());
        assertArrayEquals(expected.getData(), actual.getData());
        assertEquals(expected.getStatus(), actual.getStatus());
        assertEquals(expected.getContext(), actual.getContext());
    }
}
