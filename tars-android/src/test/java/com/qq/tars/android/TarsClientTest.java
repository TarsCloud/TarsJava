package com.qq.tars.android;

import com.qq.tars.protocol.tars.TarsInputStream;
import com.qq.tars.protocol.tars.TarsOutputStream;
import com.qq.tars.rpc.protocol.tars.TarsPacketHeader;
import org.junit.Test;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.LinkedHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.Assert.*;

public class TarsClientTest {
    private static ServerSocket listen() throws IOException {
        ServerSocket server = new ServerSocket(0, 5, InetAddress.getByName("127.0.0.1"));
        server.setSoTimeout(3000);
        return server;
    }

    private static TarsClient client(ServerSocket server, int timeout) {
        return new TarsClient("127.0.0.1", server.getLocalPort(), "Demo.App.Obj", timeout);
    }

    private static Future<Integer> call(TarsClient client) {
        return client.invokeAsync("echo", out -> out.write(123, 1), in -> in.read(0, 0, true),
                Collections.singletonMap("trace", "abc"));
    }

    private static int request(Socket socket) throws IOException {
        return request(socket, null);
    }

    private static int request(Socket socket, Map<Integer, Integer> values) throws IOException {
        socket.setSoTimeout(3000);
        DataInputStream input = new DataInputStream(socket.getInputStream());
        byte[] packet = new byte[input.readInt() - 4];
        input.readFully(packet);
        TarsInputStream in = new TarsInputStream(packet);
        assertEquals(1, in.read(0, 1, true));
        assertEquals(0, in.read(0, 2, true));
        assertEquals(0, in.read(0, 3, true));
        int id = in.read(0, 4, true);
        assertEquals("Demo.App.Obj", in.readString(5, true));
        assertEquals("echo", in.readString(6, true));
        byte[] body = in.read((byte[]) null, 7, true);
        if (values == null) assertArrayEquals(new byte[]{16, 123}, body);
        else assertNull(values.put(id, new TarsInputStream(body).read(0, 1, true)));
        assertTrue(in.read(0, 8, true) > 0);
        assertEquals("abc", in.readStringMap(9, true).get("trace"));
        assertTrue(in.readStringMap(10, true).isEmpty());
        return id;
    }

    private static void reply(Socket socket, int id) throws IOException {
        reply(socket, id, 123);
    }

    private static void reply(Socket socket, int id, int value) throws IOException {
        TarsOutputStream body = new TarsOutputStream();
        body.write(value, 0);
        TarsOutputStream out = new TarsOutputStream();
        out.write(1, 1);
        out.write(0, 2);
        out.write(id, 3);
        out.write(0, 4);
        out.write(0, 5);
        out.write(body.toByteArray(), 6);
        DataOutputStream sink = new DataOutputStream(socket.getOutputStream());
        byte[] packet = out.toByteArray();
        sink.writeInt(packet.length + 4);
        sink.write(packet, 0, 2);
        sink.write(packet, 2, packet.length - 2);
    }

    private static Throwable failure(Future<?> result) {
        return assertThrows(ExecutionException.class, () -> result.get(3, TimeUnit.SECONDS)).getCause();
    }

    @Test public void concurrentSyncCallersShareOneConnection() throws Exception {
        ExecutorService callers = Executors.newFixedThreadPool(8);
        try (ServerSocket server = listen(); TarsClient client = client(server, 5000)) {
            List<Future<Integer>> results = new ArrayList<>();
            for (int i = 0; i < 8; i++) {
                int value = 1000 + i;
                results.add(callers.submit(() -> client.invokeSync("echo", out -> out.write(value, 1),
                        in -> in.read(0, 0, true), Collections.singletonMap("trace", "abc"))));
            }
            try (Socket socket = server.accept()) {
                Map<Integer, Integer> values = new LinkedHashMap<>();
                for (int i = 0; i < results.size(); i++) request(socket, values);
                List<Integer> ids = new ArrayList<>(values.keySet());
                Collections.reverse(ids);
                for (int id : ids) reply(socket, id, values.get(id));
                for (int i = 0; i < results.size(); i++) {
                    assertEquals(1000 + i, (int) results.get(i).get(3, TimeUnit.SECONDS));
                }
            }
        } finally {
            callers.shutdownNow();
        }
    }

    @Test public void reconnectNoticeIsNeverDeliveredAsData() throws Exception {
        try (ServerSocket server = listen(); TarsClient client = client(server, 3000)) {
            java.util.concurrent.LinkedBlockingQueue<String> events = new java.util.concurrent.LinkedBlockingQueue<>();
            client.setPushCallback(new com.qq.tars.client.push.PushCallback() {
                @Override public void onPush(byte[] data) { events.offer("data"); }
                @Override public void onClose(String remote) { events.offer("closed"); }
                @Override public void onReconnect() { events.offer("reconnect"); }
            });
            Future<Integer> first = call(client);
            try (Socket socket = server.accept()) {
                request(socket);
                TarsOutputStream out = new TarsOutputStream();
                out.write(1, 1);
                for (int tag = 2; tag <= 5; tag++) out.write(0, tag);
                out.write(new byte[0], 6);
                out.write("_reconnect_", 8);
                DataOutputStream sink = new DataOutputStream(socket.getOutputStream());
                byte[] packet = out.toByteArray();
                sink.writeInt(packet.length + 4);
                sink.write(packet);
                assertNotNull(failure(first));
                assertEquals("reconnect", events.poll(3, TimeUnit.SECONDS));
                assertEquals("closed", events.poll(3, TimeUnit.SECONDS));
            }
        }
    }

    @Test public void pushIsIndependentOfPendingCallsAndSurvivesReconnect() throws Exception {
        try (ServerSocket server = listen(); TarsClient client = client(server, 3000)) {
            java.util.concurrent.LinkedBlockingQueue<Integer> pushes = new java.util.concurrent.LinkedBlockingQueue<>();
            client.setPushCallback(data -> {
                int n = new TarsInputStream(data).read(0, 0, true);
                if (n == 1) throw new IllegalArgumentException("subscriber failed");
                pushes.offer(n);
            });
            for (int i = 0; i < 2; i++) {
                Future<Integer> first = call(client);
                try (Socket socket = server.accept()) {
                    int id = request(socket);
                    Future<Integer> second = call(client);
                    int other = request(socket);
                    reply(socket, 0, 1);
                    reply(socket, other, 456);
                    reply(socket, 0, 20 + i);
                    reply(socket, id, 123);
                    assertEquals(123, (int) first.get(3, TimeUnit.SECONDS));
                    assertEquals(456, (int) second.get(3, TimeUnit.SECONDS));
                    assertEquals(Integer.valueOf(20 + i), pushes.poll(3, TimeUnit.SECONDS));
                    if (i == 1) {
                        client.setPushCallback(null);
                        reply(socket, 0, 99);
                        Future<Integer> last = call(client);
                        reply(socket, request(socket));
                        assertEquals(123, (int) last.get(3, TimeUnit.SECONDS));
                        assertTrue(pushes.isEmpty());
                    }
                    Future<Integer> interrupted = call(client);
                    request(socket);
                    socket.shutdownOutput();
                    assertNotNull(failure(interrupted));
                }
            }
        }
    }

    @Test public void reusesConnectionAndRejectsMismatchedReply() throws Exception {
        try (ServerSocket server = listen(); TarsClient client = client(server, 3000)) {
            Future<Integer> first = call(client);
            try (Socket socket = server.accept()) {
                int id = request(socket);
                reply(socket, id);
                assertEquals(123, (int) first.get(3, TimeUnit.SECONDS));
                Future<Integer> second = call(client);
                int secondId = request(socket);
                assertNotEquals(id, secondId);
                reply(socket, id, -1); // A duplicate must not satisfy the next request.
                reply(socket, secondId + 1); // Never sent.
                assertTrue(failure(second) instanceof IOException);
                assertEquals(-1, socket.getInputStream().read());
            }
            Future<Integer> third = call(client);
            try (Socket socket = server.accept()) {
                assertEquals(3, request(socket));
                reply(socket, 3);
                assertEquals(123, (int) third.get(3, TimeUnit.SECONDS));
            }
        }
    }

    @Test public void timeoutDiscardsConnectionAndDoesNotReplay() throws Exception {
        try (ServerSocket server = listen(); TarsClient client = client(server, 500)) {
            Future<Integer> first = call(client);
            try (Socket socket = server.accept()) {
                request(socket);
                assertTrue(failure(first) instanceof SocketTimeoutException);
                assertEquals(-1, socket.getInputStream().read());
            }
            server.setSoTimeout(150);
            assertThrows(SocketTimeoutException.class, server::accept);
        }
    }

    @Test public void cancellationAndShutdownCompletePendingCalls() throws Exception {
        try (ServerSocket server = listen(); TarsClient client = client(server, 3000)) {
            Future<Integer> first = call(client);
            try (Socket socket = server.accept()) {
                request(socket);
                Future<Integer> queued = call(client);
                assertTrue(queued.cancel(false));
                assertTrue(first.cancel(true));
                assertEquals(-1, socket.getInputStream().read());
            }
            Future<Integer> next = call(client);
            try (Socket socket = server.accept()) {
                assertEquals(3, request(socket));
                Future<Integer> pending = call(client);
                client.close();
                assertTrue(next.isCancelled());
                assertTrue(pending.isCancelled());
                assertThrows(IllegalStateException.class, () -> call(client));
            }
        }
    }

    @Test public void invalidFramesAndEofFailWithoutWaitingForAnotherResponse() throws Exception {
        try (ServerSocket server = listen(); TarsClient client = client(server, 3000)) {
            for (int length : new int[]{-1, 4, TarsPacketHeader.MAX_LENGTH + 1, 20}) {
                Future<Integer> result = call(client);
                try (Socket socket = server.accept()) {
                    request(socket);
                    new DataOutputStream(socket.getOutputStream()).writeInt(length);
                }
                assertTrue(failure(result) instanceof IOException);
            }
        }
    }

    @Test public void matchesReverseRepliesOnOneConnectionAndBoundsOutstandingWork() throws Exception {
        try (ServerSocket server = listen();
             TarsClient client = new TarsClient("127.0.0.1", server.getLocalPort(), "Demo.App.Obj", 5000, 32)) {
            List<Future<Integer>> calls = new ArrayList<>();
            for (int i = 0; i < 32; i++) calls.add(call(client));
            try (Socket socket = server.accept()) {
                // Deliberately send nothing until every request has arrived on this socket.
                int[] ids = new int[calls.size()];
                for (int i = 0; i < ids.length; i++) ids[i] = request(socket);
                assertThrows(RejectedExecutionException.class, () -> call(client));
                for (int i = ids.length - 1; i >= 0; i--) {
                    reply(socket, ids[i], i + 1000);
                    assertEquals(i + 1000, (int) calls.get(i).get(2, TimeUnit.SECONDS));
                    if (i > 0) assertFalse(calls.get(i - 1).isDone());
                }
                Future<Integer> next = call(client);
                reply(socket, request(socket));
                assertEquals(123, (int) next.get(2, TimeUnit.SECONDS));
            }
        }
    }

    @Test public void cancellationAndLateRepliesDoNotDisturbPeers() throws Exception {
        try (ServerSocket server = listen(); TarsClient client = client(server, 3000)) {
            Future<Integer> first = call(client);
            Future<Integer> second = call(client);
            try (Socket socket = server.accept()) {
                int cancelled = request(socket);
                int live = request(socket);
                assertTrue(first.cancel(true));
                reply(socket, cancelled, -1);
                reply(socket, live, 42);
                assertEquals(42, (int) second.get(2, TimeUnit.SECONDS));
                Future<Integer> third = call(client);
                reply(socket, live, -2);
                reply(socket, request(socket), 43);
                assertEquals(43, (int) third.get(2, TimeUnit.SECONDS));
            }
        }
    }

    @Test public void oneTimeoutDoesNotCloseSharedConnection() throws Exception {
        try (ServerSocket server = listen(); TarsClient client = client(server, 1000)) {
            Future<Integer> first = call(client);
            try (Socket socket = server.accept()) {
                int expired = request(socket);
                Thread.sleep(500); // Stagger the two deadlines.
                Future<Integer> second = call(client);
                int live = request(socket);
                assertTrue(failure(first) instanceof SocketTimeoutException);
                reply(socket, expired, -1);
                reply(socket, live, 45);
                assertEquals(45, (int) second.get(2, TimeUnit.SECONDS));
            }
        }
    }

    @Test public void disconnectFailsAllSentRequestsAndNextCallReconnects() throws Exception {
        try (ServerSocket server = listen(); TarsClient client = client(server, 5000)) {
            List<Future<Integer>> calls = new ArrayList<>();
            for (int i = 0; i < 8; i++) calls.add(call(client));
            try (Socket socket = server.accept()) {
                for (int i = 0; i < calls.size(); i++) request(socket);
            }
            for (Future<Integer> pending : calls) {
                Throwable cause = failure(pending);
                assertTrue(cause instanceof IOException && !(cause instanceof SocketTimeoutException));
            }
            Future<Integer> next = call(client);
            try (Socket socket = server.accept()) {
                int id = request(socket);
                assertEquals(9, id);
                reply(socket, id);
                assertEquals(123, (int) next.get(2, TimeUnit.SECONDS));
            }
        }
    }

    @Test public void brokenBodyOnlyFailsItsOwnRequest() throws Exception {
        try (ServerSocket server = listen(); TarsClient client = client(server, 3000)) {
            Future<Integer> broken = client.invokeAsync("echo", out -> out.write(123, 1),
                    in -> in.read(0, 7, true), Collections.singletonMap("trace", "abc"));
            Future<Integer> good = call(client);
            try (Socket socket = server.accept()) {
                int badId = request(socket);
                int goodId = request(socket);
                reply(socket, badId);
                reply(socket, goodId);
                assertTrue(failure(broken) instanceof com.qq.tars.protocol.tars.exc.TarsDecodeException);
                assertEquals(123, (int) good.get(2, TimeUnit.SECONDS));
            }
        }
    }
}
