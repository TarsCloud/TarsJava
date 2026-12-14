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
package com.qq.tars.support.push;

import org.junit.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.*;

/**
 * End-to-end tests for {@link PushServer} and {@link PushClient},
 * matching TarsRust {@code test_push_server_and_client_end_to_end}.
 */
public class PushProtocolTest {

    @Test
    public void testPushServerAndClientEndToEnd() throws Exception {
        BlockingQueue<Long> connectedQueue = new LinkedBlockingQueue<>();
        BlockingQueue<Long> closedQueue = new LinkedBlockingQueue<>();

        PushServerHandler handler = new PushServerHandler() {
            @Override
            public byte[] onConnect(PushContext ctx, byte[] req) {
                connectedQueue.offer(ctx.getConnId());
                String s = "welcome:" + new String(req, StandardCharsets.UTF_8);
                return s.getBytes(StandardCharsets.UTF_8);
            }

            @Override
            public byte[] onRequest(PushContext ctx, byte[] req) {
                String s = "ack:" + new String(req, StandardCharsets.UTF_8);
                return s.getBytes(StandardCharsets.UTF_8);
            }

            @Override
            public void onClose(PushContext ctx) {
                closedQueue.offer(ctx.getConnId());
            }
        };

        try (PushServer server = new PushServer("127.0.0.1", 0, handler)) {
            server.start();
            int port = server.getPort();
            assertTrue("ephemeral port should be bound", port > 0);

            BlockingQueue<byte[]> pushedQueue = new LinkedBlockingQueue<>();
            try (PushClient client = new PushClient("127.0.0.1", port, pushedQueue::offer)) {
                // 1. Client connects and exchanges initial handshake
                byte[] handshakeRsp = client.connect("sub:news".getBytes(StandardCharsets.UTF_8));
                assertEquals("welcome:sub:news", new String(handshakeRsp, StandardCharsets.UTF_8));
                assertTrue(client.isConnected());

                Long connId = connectedQueue.poll(2, TimeUnit.SECONDS);
                assertNotNull("server should record connected connId", connId);
                assertEquals(1, server.getConnectionCount());
                assertEquals(Collections.singletonList(connId), server.getConnectedIds());

                // 2. Server pushes message directly to connId
                server.send(connId, "breaking:item1".getBytes(StandardCharsets.UTF_8));
                byte[] msg1 = pushedQueue.poll(2, TimeUnit.SECONDS);
                assertNotNull("client should receive direct push", msg1);
                assertEquals("breaking:item1", new String(msg1, StandardCharsets.UTF_8));

                // 3. Server broadcasts message to all connected clients
                assertEquals(1, server.broadcast("broadcast:item2".getBytes(StandardCharsets.UTF_8)));
                byte[] msg2 = pushedQueue.poll(2, TimeUnit.SECONDS);
                assertNotNull("client should receive broadcast push", msg2);
                assertEquals("broadcast:item2", new String(msg2, StandardCharsets.UTF_8));

                // 4. Subsequent request routed to onRequest + ping + auto keep-alive
                byte[] reqRsp = client.request("custom", "hello".getBytes(StandardCharsets.UTF_8));
                assertEquals("ack:hello", new String(reqRsp, StandardCharsets.UTF_8));
                client.ping();

                client.startAutoKeepAlive(40);
                Thread.sleep(100);

                // 5. Client disconnect triggers server onClose
                client.close();
                assertTrue(client.isClosed());

                Long closedId = closedQueue.poll(2, TimeUnit.SECONDS);
                assertEquals(connId, closedId);
                assertEquals(0, server.getConnectionCount());
            }
        }
    }

    @Test
    public void testBroadcastMultipleClientsAndGracefulReconnectShutdown() throws Exception {
        CountDownLatch twoConnected = new CountDownLatch(2);
        PushServerHandler handler = new PushServerHandler() {
            @Override
            public byte[] onConnect(PushContext ctx, byte[] req) {
                twoConnected.countDown();
                return "ok".getBytes(StandardCharsets.UTF_8);
            }
        };

        PushServer server = new PushServer("127.0.0.1", 0, handler);
        server.start();
        int port = server.getPort();

        BlockingQueue<String> c1Msgs = new LinkedBlockingQueue<>();
        BlockingQueue<String> c2Msgs = new LinkedBlockingQueue<>();
        AtomicInteger reconnectCount = new AtomicInteger(0);
        CountDownLatch reconnectLatch = new CountDownLatch(2);

        try (PushClient c1 = new PushClient("127.0.0.1:" + port, d -> c1Msgs.offer(new String(d, StandardCharsets.UTF_8)));
             PushClient c2 = new PushClient("127.0.0.1:" + port, d -> c2Msgs.offer(new String(d, StandardCharsets.UTF_8)))) {
            c1.setReconnectListener(() -> {
                reconnectCount.incrementAndGet();
                reconnectLatch.countDown();
            });
            c2.setReconnectListener(() -> {
                reconnectCount.incrementAndGet();
                reconnectLatch.countDown();
            });

            assertEquals("ok", new String(c1.connect("c1".getBytes(StandardCharsets.UTF_8)), StandardCharsets.UTF_8));
            assertEquals("ok", new String(c2.connect("c2".getBytes(StandardCharsets.UTF_8)), StandardCharsets.UTF_8));
            assertTrue(twoConnected.await(2, TimeUnit.SECONDS));
            assertEquals(2, server.getConnectionCount());

            assertEquals(2, server.broadcast("hello-all".getBytes(StandardCharsets.UTF_8)));
            assertEquals("hello-all", c1Msgs.poll(2, TimeUnit.SECONDS));
            assertEquals("hello-all", c2Msgs.poll(2, TimeUnit.SECONDS));

            // Shutdown sends _reconnect_ notice (not delivered to PushCallback!)
            server.shutdown();
            assertTrue(server.isClosed());
            assertTrue("both clients should receive _reconnect_ notice", reconnectLatch.await(2, TimeUnit.SECONDS));
            assertEquals(2, reconnectCount.get());
            assertNull("_reconnect_ must not be dispatched to PushCallback", c1Msgs.poll(150, TimeUnit.MILLISECONDS));
            assertNull("_reconnect_ must not be dispatched to PushCallback", c2Msgs.poll(150, TimeUnit.MILLISECONDS));
        }
    }

    @Test
    public void testSendToUnknownConnectionFailsAndEncodeHelpersWork() throws Exception {
        byte[] pushFrame = PushServer.encodePushPacket("ping-data".getBytes(StandardCharsets.UTF_8));
        assertTrue(pushFrame.length > 4);
        byte[] closeFrame = PushServer.encodeClosePacket();
        assertTrue(closeFrame.length > 4);

        try (PushServer server = new PushServer("127.0.0.1", 0, (ctx, req) -> req)) {
            server.start();
            try {
                server.send(99999L, "nope".getBytes(StandardCharsets.UTF_8));
                fail("expected IOException for unknown connId");
            } catch (IOException expected) {
                assertTrue(expected.getMessage().contains("99999"));
            }
        }
    }
}
