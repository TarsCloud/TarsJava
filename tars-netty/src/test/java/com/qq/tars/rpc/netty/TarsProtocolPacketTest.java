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
import com.qq.tars.protocol.tars.TarsOutputStream;
import com.qq.tars.protocol.util.TarsHelper;
import com.qq.tars.rpc.protocol.tars.TarsServantRequest;
import com.qq.tars.rpc.protocol.tars.TarsServantResponse;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.PooledByteBufAllocator;
import io.netty.buffer.Unpooled;
import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;

import static org.junit.Assert.*;

/**
 * Tars RequestPacket / ResponsePacket pack-unpack and framing state tests
 * ported from TarsGo {@code tars/protocol/tarsprotocol_test.go}.
 */
public class TarsProtocolPacketTest {

    @Test
    public void testRequestPacketFullFieldsPackAndUnpack() throws Exception {
        Map<String, String> context = new HashMap<>();
        context.put("hello", "tars");
        Map<String, String> status = new HashMap<>();
        status.put("hello", "tarser");

        TarsServantRequest req = new TarsServantRequest(3);
        req.setVersion(TarsHelper.VERSION);
        req.setPacketType((byte) 1);
        req.setMessageType(2);
        req.setServantName("unittest");
        req.setFunctionName("RequestPack");
        req.setData(new byte[]{1, 2, 3, 4, 5, 6, 7, 8});
        req.setTimeout(4);
        req.setContext(context);
        req.setStatus(status);
        req.setCharsetName(StandardCharsets.UTF_8.name());

        TarsEncoder encoder = new TarsEncoder(StandardCharsets.UTF_8);
        TarsDecoder serverDecoder = new TarsDecoder(StandardCharsets.UTF_8, true, true);

        ByteBuf encoded = encoder.encodeRequest(PooledByteBufAllocator.DEFAULT, req);
        try {
            int totalLength = encoded.getInt(encoded.readerIndex());
            assertEquals(encoded.readableBytes(), totalLength);

            TarsServantRequest decoded = (TarsServantRequest) serverDecoder.decodeRequest(encoded);
            assertNotNull(decoded);
            assertEquals(0, encoded.readableBytes());
            assertEquals(TarsHelper.VERSION, decoded.getVersion());
            assertEquals((byte) 1, decoded.getPacketType());
            assertEquals(2, decoded.getMessageType());
            assertEquals(3, decoded.getRequestId());
            assertEquals("unittest", decoded.getServantName());
            assertEquals("RequestPack", decoded.getFunctionName());
            assertArrayEquals(new byte[]{1, 2, 3, 4, 5, 6, 7, 8}, decoded.getData());
            assertEquals(4, decoded.getTimeout());
            assertEquals(context, decoded.getContext());
            assertEquals(status, decoded.getStatus());
        } finally {
            encoded.release();
        }
    }

    @Test
    public void testResponsePacketFullFieldsPackAndUnpack() throws Exception {
        Map<String, String> context = Collections.singletonMap("hello", "tars");
        Map<String, String> status = Collections.singletonMap("hello", "tarser");

        TarsServantResponse rsp = new TarsServantResponse(2);
        rsp.setVersion(TarsHelper.VERSION);
        rsp.setPacketType((byte) 0);
        rsp.setMessageType(3);
        rsp.setRet(4);
        rsp.setData(new byte[]{1, 2, 3, 4, 5, 6, 7, 8});
        rsp.setStatus(status);
        rsp.setRemark("succ");
        rsp.setContext(context);
        rsp.setCharsetName(StandardCharsets.UTF_8);

        TarsEncoder encoder = new TarsEncoder(StandardCharsets.UTF_8);
        TarsDecoder clientDecoder = new TarsDecoder(StandardCharsets.UTF_8, false, true);

        ByteBuf encoded = encoder.encodeResponse(PooledByteBufAllocator.DEFAULT, rsp);
        try {
            int totalLength = encoded.getInt(encoded.readerIndex());
            assertEquals(encoded.readableBytes(), totalLength);

            TarsServantResponse decoded = (TarsServantResponse) clientDecoder.decodeResponse(encoded);
            assertNotNull(decoded);
            assertEquals(0, encoded.readableBytes());
            assertEquals(TarsHelper.VERSION, decoded.getVersion());
            assertEquals((byte) 0, decoded.getPacketType());
            assertEquals(2, decoded.getRequestId());
            assertEquals(3, decoded.getMessageType());
            assertEquals(4, decoded.getRet());
            assertArrayEquals(new byte[]{1, 2, 3, 4, 5, 6, 7, 8}, decoded.getData());
            assertEquals(status, decoded.getStatus());
            assertEquals("succ", decoded.getRemark());
            assertEquals(context, decoded.getContext());
        } finally {
            encoded.release();
        }
    }

    /**
     * Verifies wire compatibility with TarsGo {@code push.Send(ctx, data)}, which encodes a
     * {@code ResponsePacket} with {@code iVersion=0, cPacketType=0, iRequestId=0, iMessageType=0, iRet=0}.
     */
    @Test
    public void testTarsGoPushZeroVersionResponsePacketUnpack() throws Exception {
        byte[] payload = "tarsgo-push-payload".getBytes(StandardCharsets.UTF_8);
        TarsOutputStream body = new TarsOutputStream();
        body.setServerEncoding(StandardCharsets.UTF_8);
        body.write((short) 0, 1);
        body.write((byte) 0, 2);
        body.write(0, 3);
        body.write(0, 4);
        body.write(0, 5);
        body.write(payload, 6);
        byte[] encodedBody = body.toByteArray();

        ByteBuf frame = PooledByteBufAllocator.DEFAULT.directBuffer(4 + encodedBody.length);
        try {
            frame.writeInt(4 + encodedBody.length);
            frame.writeBytes(encodedBody);

            TarsDecoder decoder = new TarsDecoder(StandardCharsets.UTF_8, false, false);
            TarsServantResponse rsp = (TarsServantResponse) decoder.decodeResponse(frame);
            assertNotNull(rsp);
            assertTrue(rsp.isPushResponse());
            assertFalse(rsp.isReconnectMessage());
            assertEquals(0, rsp.getRequestId());
            assertEquals((short) 0, rsp.getVersion());
            assertArrayEquals(payload, rsp.getData());
            assertEquals(0, frame.readableBytes());
        } finally {
            frame.release();
        }
    }

    @Test
    public void testParsePackageFramingStates() throws Exception {
        TarsDecoder decoder = new TarsDecoder(StandardCharsets.UTF_8, false, true);

        // 1. Less than 4-byte length header -> PACKAGE_LESS (null), readerIndex preserved
        ByteBuf lessHeader = Unpooled.wrappedBuffer(new byte[]{1, 3});
        try {
            assertNull(decoder.decodeResponse(lessHeader));
            assertEquals(0, lessHeader.readerIndex());
        } finally {
            lessHeader.release();
        }

        // 2. 4-byte length header with incomplete body -> PACKAGE_LESS (null), readerIndex preserved
        ByteBuf incompleteBody = Unpooled.wrappedBuffer(new byte[]{0, 0, 0, 12, 1, 2});
        try {
            assertNull(decoder.decodeResponse(incompleteBody));
            assertEquals(0, incompleteBody.readerIndex());
        } finally {
            incompleteBody.release();
        }

        // 3. Invalid length (<= 4 or > PACKAGE_MAX_LENGTH) -> ProtocolException
        ByteBuf tooSmall = Unpooled.wrappedBuffer(new byte[]{0, 0, 0, 4});
        try {
            decoder.decodeResponse(tooSmall);
            fail("expected ProtocolException for frame length <= 4");
        } catch (ProtocolException expected) {
        } finally {
            tooSmall.release();
        }

        ByteBuf tooLarge = Unpooled.buffer(8);
        try {
            tooLarge.writeInt(TarsHelper.PACKAGE_MAX_LENGTH + 100);
            tooLarge.writeInt(0);
            decoder.decodeResponse(tooLarge);
            fail("expected ProtocolException for frame exceeding PACKAGE_MAX_LENGTH");
        } catch (ProtocolException expected) {
        } finally {
            tooLarge.release();
        }

        // 4. Full frame followed by trailing partial bytes of next frame -> decodes 1st, retains remainder
        TarsEncoder encoder = new TarsEncoder(StandardCharsets.UTF_8);
        TarsServantResponse pushRsp = TarsServantResponse.createPushResponse("frame-1".getBytes(StandardCharsets.UTF_8));
        ByteBuf frame1 = encoder.encodeResponse(Unpooled.EMPTY_BUFFER.alloc(), pushRsp);
        ByteBuf combined = Unpooled.buffer(frame1.readableBytes() + 3);
        try {
            combined.writeBytes(frame1);
            combined.writeBytes(new byte[]{0, 0, 0}); // 3 trailing bytes of next packet

            TarsServantResponse decoded = (TarsServantResponse) decoder.decodeResponse(combined);
            assertNotNull(decoded);
            assertEquals("frame-1", new String(decoded.getData(), StandardCharsets.UTF_8));
            assertEquals(3, combined.readableBytes());
            assertNull(decoder.decodeResponse(combined));
            assertEquals(3, combined.readableBytes());
        } finally {
            frame1.release();
            combined.release();
        }
    }
}
