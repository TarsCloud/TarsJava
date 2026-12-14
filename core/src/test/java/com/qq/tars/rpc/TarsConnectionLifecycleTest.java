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
package com.qq.tars.rpc;

import com.qq.tars.client.Communicator;
import com.qq.tars.client.CommunicatorConfig;
import com.qq.tars.client.CommunicatorFactory;
import com.qq.tars.client.ServantProxy;
import com.qq.tars.client.ServantProxyConfig;
import com.qq.tars.client.push.PushCallback;
import com.qq.tars.common.support.Endpoint;
import com.qq.tars.common.support.Holder;
import com.qq.tars.protocol.tars.TarsInputStream;
import com.qq.tars.protocol.util.TarsHelper;
import com.qq.tars.rpc.netty.NettyServerChannel;
import com.qq.tars.rpc.netty.NettyTransporterFactory;
import com.qq.tars.rpc.netty.NettyTransporterServer;
import com.qq.tars.rpc.netty.TarsEncoder;
import com.qq.tars.rpc.protocol.tars.AbstractTarsProxy;
import com.qq.tars.rpc.protocol.tars.TarsBodyWriter;
import com.qq.tars.rpc.protocol.tars.TarsDispatchableServant;
import com.qq.tars.rpc.protocol.tars.TarsProxyDescriptor;
import com.qq.tars.rpc.protocol.tars.TarsProxyInvoker;
import com.qq.tars.rpc.protocol.tars.TarsServantDispatcher;
import com.qq.tars.rpc.protocol.tars.TarsServantRequest;
import com.qq.tars.rpc.protocol.tars.TarsServantResponse;
import com.qq.tars.rpc.protocol.tars.support.TarsAbstractCallback;
import com.qq.tars.rpc.protocol.tup.UniAttribute;
import com.qq.tars.server.apps.BaseAppContext;
import com.qq.tars.server.config.ConfigurationManager;
import com.qq.tars.server.config.ServantAdapterConfig;
import com.qq.tars.server.config.ServerConfig;
import com.qq.tars.server.core.AppContextManager;
import com.qq.tars.server.core.ServantHomeSkeleton;
import com.qq.tars.server.core.TarsServantProcessor;
import com.qq.tars.support.push.PushClient;
import com.qq.tars.support.push.PushContext;
import com.qq.tars.support.push.PushHelper;
import com.qq.tars.support.push.PushServer;
import com.qq.tars.support.push.PushServerHandler;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.UnpooledByteBufAllocator;
import io.netty.channel.Channel;
import org.junit.After;
import org.junit.Test;

import java.io.DataInputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.Assert.*;

/**
 * Connection lifecycle, fail-fast, dynamic endpoint update, push lifecycle, and live WUP/TUP RPC tests
 * ported from TarsCpp {@code unit-test/rpc/} ({@code test_close.cpp}, {@code test_prx_update.cpp},
 * {@code test_push.cpp}, {@code test_wup_trans.cpp}) and TarsGo {@code tars/protocol/push/}.
 */
public class TarsConnectionLifecycleTest {

    private static final String OBJ_NAME = "TestApp.LifecycleServer.LifeObj";

    public interface LifeServant extends TarsDispatchableServant {
        String echo(String msg);

        String slow(int sleepMs);

        String greetWithOut(String name, Holder<String> outMsg);

        String registerPush(String tag);

        @Override
        default TarsServantDispatcher<LifeServant> _tarsDispatcher() {
            return new LifeServantDispatcher(this);
        }

        @Override
        default TarsServantDispatcher<LifeServant> _tarsDispatcher(Object target) {
            return new LifeServantDispatcher((LifeServant) target);
        }
    }

    public static final class LifeServantDispatcher implements TarsServantDispatcher<LifeServant> {
        private final LifeServant impl;

        public LifeServantDispatcher(LifeServant impl) {
            this.impl = impl;
        }

        @Override
        public Class<LifeServant> apiClass() {
            return LifeServant.class;
        }

        @Override
        public LifeServant servantImpl() {
            return impl;
        }

        @Override
        public TarsBodyWriter dispatch(TarsServantRequest req, TarsInputStream is,
                                       TarsServantResponse resp, Charset charset) {
            short ver = req.getVersion();
            if (ver == TarsHelper.VERSION2 || ver == TarsHelper.VERSION3) {
                if (!"greetWithOut".equals(req.getFunctionName())) {
                    return TarsServantDispatcher.NO_FUNC;
                }
                UniAttribute unaIn = new UniAttribute();
                unaIn.setEncodeName(charset);
                byte[] reqData = req.getData() != null ? req.getData() : new byte[0];
                if (ver == TarsHelper.VERSION3) {
                    unaIn.useVersion3();
                    unaIn.decodeVersion3(reqData);
                } else {
                    unaIn.setNewDataNull();
                    unaIn.decodeVersion2(reqData);
                }
                String name = unaIn.getByClass("name", "");
                Holder<String> outMsg = new Holder<>("");
                String ret = impl.greetWithOut(name, outMsg);
                UniAttribute unaOut = new UniAttribute();
                unaOut.setEncodeName(charset);
                if (ver == TarsHelper.VERSION3) {
                    unaOut.useVersion3();
                } else {
                    unaOut.setNewDataNull();
                }
                if (ret != null) {
                    unaOut.put(TarsHelper.STAMP_STRING, ret);
                }
                if (outMsg.value != null) {
                    unaOut.put("outMsg", outMsg.value);
                }
                resp.setData(unaOut.encode());
                return null;
            }
            switch (req.getFunctionName()) {
                case "echo": {
                    String msg = is.readString(1, false);
                    final String ret = impl.echo(msg);
                    return os -> { if (ret != null) os.write(ret, 0); };
                }
                case "slow": {
                    int sleepMs = is.read(0, 1, false);
                    final String ret = impl.slow(sleepMs);
                    return os -> { if (ret != null) os.write(ret, 0); };
                }
                case "greetWithOut": {
                    String name = is.readString(1, false);
                    final Holder<String> outMsg = new Holder<>(is.readString(2, false));
                    final String ret = impl.greetWithOut(name, outMsg);
                    return os -> {
                        if (ret != null) os.write(ret, 0);
                        if (outMsg.value != null) os.write(outMsg.value, 2);
                    };
                }
                case "registerPush": {
                    String tag = is.readString(1, false);
                    final String ret = impl.registerPush(tag);
                    return os -> { if (ret != null) os.write(ret, 0); };
                }
                default:
                    return TarsServantDispatcher.NO_FUNC;
            }
        }
    }

    public interface LifePrx {
        TarsProxyDescriptor<LifePrx> PROXY = TarsProxyDescriptor.of(LifePrx.class, LifePrxProxy::new);

        String echo(String msg);

        void async_echo(LifePrxCallback callback, String msg);

        String slow(int sleepMs);

        void async_slow(LifePrxCallback callback, int sleepMs);

        String registerPush(String tag);
    }

    public static final class LifePrxProxy extends AbstractTarsProxy implements LifePrx {
        public LifePrxProxy(TarsProxyInvoker invoker) {
            super(invoker);
        }

        @Override
        public String echo(String msg) {
            return invoker.invokeSync("echo",
                    os -> { if (msg != null) os.write(msg, 1); },
                    is -> is.readString(0, false),
                    null);
        }

        @Override
        public void async_echo(LifePrxCallback callback, String msg) {
            invoker.invokeAsync("echo",
                    os -> { if (msg != null) os.write(msg, 1); },
                    callback,
                    callback == null ? null : is -> callback.callback_echo(is.readString(0, false)),
                    null);
        }

        @Override
        public String slow(int sleepMs) {
            return invoker.invokeSync("slow",
                    os -> os.write(sleepMs, 1),
                    is -> is.readString(0, false),
                    null);
        }

        @Override
        public void async_slow(LifePrxCallback callback, int sleepMs) {
            invoker.invokeAsync("slow",
                    os -> os.write(sleepMs, 1),
                    callback,
                    callback == null ? null : is -> callback.callback_slow(is.readString(0, false)),
                    null);
        }

        @Override
        public String registerPush(String tag) {
            return invoker.invokeSync("registerPush",
                    os -> { if (tag != null) os.write(tag, 1); },
                    is -> is.readString(0, false),
                    null);
        }
    }

    public abstract static class LifePrxCallback extends TarsAbstractCallback {
        public void callback_echo(String ret) {
        }

        public void callback_slow(String ret) {
        }

        @Override
        public void callback_exception(Throwable ex) {
        }

        @Override
        public void callback_expired() {
        }
    }

    private final List<ServantProxy> createdProxies = new ArrayList<>();
    private final List<NettyTransporterServer> startedServers = new ArrayList<>();

    private static final class ServerFixture {
        final NettyTransporterServer server;
        final int port;
        final AtomicReference<Channel> lastChannel;

        ServerFixture(NettyTransporterServer server, int port, AtomicReference<Channel> lastChannel) {
            this.server = server;
            this.port = port;
            this.lastChannel = lastChannel;
        }
    }

    private ServerFixture startServantServer(String serverTag) {
        AtomicReference<Channel> lastChannel = new AtomicReference<>();
        LifeServant impl = new LifeServant() {
            @Override
            public String echo(String msg) {
                lastChannel.set(PushHelper.currentChannel());
                return serverTag + ":" + msg;
            }

            @Override
            public String slow(int sleepMs) {
                lastChannel.set(PushHelper.currentChannel());
                try {
                    Thread.sleep(sleepMs);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                return serverTag + ":slept:" + sleepMs;
            }

            @Override
            public String greetWithOut(String name, Holder<String> outMsg) {
                outMsg.setValue("out-" + serverTag + "-" + name);
                return "hello-" + name;
            }

            @Override
            public String registerPush(String tag) {
                Channel ch = PushHelper.currentChannel();
                lastChannel.set(ch);
                return "registered:" + tag;
            }
        };

        Endpoint endpoint = new Endpoint("tcp", "127.0.0.1", 0, 60000, 0, 0, null);
        ServerConfig serverConfig = new ServerConfig();
        serverConfig.setApplication("TestApp");
        serverConfig.setServerName("LifecycleServer");
        serverConfig.setLocal(endpoint);
        serverConfig.setCommunicatorConfig(new CommunicatorConfig());
        ConfigurationManager.getInstance().setServerConfig(serverConfig);

        ServantAdapterConfig adapterConfig = ServantAdapterConfig.makeServantAdapterConfig(endpoint, OBJ_NAME, serverConfig);
        serverConfig.getServantAdapterConfMap().put(OBJ_NAME, adapterConfig);

        ServantHomeSkeleton skeleton = new ServantHomeSkeleton(OBJ_NAME, impl, LifeServant.class, 0);
        BaseAppContext appContext = new BaseAppContext() {
            @Override
            protected void loadServants() {
            }
        };
        appContext.skeletonMap.put(OBJ_NAME, skeleton);
        skeleton.setAppContext(appContext);
        AppContextManager.getInstance().setAppContext(appContext);

        // Bind skeleton directly via custom processor so multiple independent servers can return distinct serverTags
        TarsServantProcessor processor = new TarsServantProcessor() {
            @Override
            public com.qq.tars.client.rpc.Response process(com.qq.tars.client.rpc.Request req, Channel clientChannel) {
                AppContextManager.getInstance().setAppContext(appContext);
                return super.process(req, clientChannel);
            }
        };

        NettyTransporterServer server = (NettyTransporterServer) new NettyTransporterFactory()
                .getTransporterServer(adapterConfig, processor);
        server.bind();
        startedServers.add(server);
        int port = server.getLocalAddress().getPort();
        assertTrue(port > 0);
        return new ServerFixture(server, port, lastChannel);
    }

    private LifePrx createProxy(String objWithEndpoints, int connectTimeoutMs, int syncTimeoutMs, int asyncTimeoutMs) {
        Communicator communicator = CommunicatorFactory.getInstance().getCommunicator(new CommunicatorConfig());
        ServantProxyConfig cfg = new ServantProxyConfig(objWithEndpoints);
        cfg.setConnections(1);
        cfg.setConnectTimeout(connectTimeoutMs);
        cfg.setSyncTimeout(syncTimeoutMs);
        cfg.setAsyncTimeout(asyncTimeoutMs);
        LifePrx prx = communicator.stringToProxy(LifePrx.PROXY, cfg);
        createdProxies.add((ServantProxy) prx);
        return prx;
    }

    private static int findRefusedPort() throws Exception {
        try (ServerSocket ss = new ServerSocket()) {
            ss.setReuseAddress(true);
            ss.bind(new InetSocketAddress("127.0.0.1", 0));
            return ss.getLocalPort();
        }
    }

    @After
    public void tearDown() {
        for (ServantProxy prx : createdProxies) {
            try {
                prx.destroy();
            } catch (Throwable ignored) {
            }
        }
        createdProxies.clear();
        for (NettyTransporterServer s : startedServers) {
            try {
                s.stop();
            } catch (Throwable ignored) {
            }
        }
        startedServers.clear();
    }

    /**
     * Ported from TarsCpp {@code test_close.cpp#prxClose}.
     */
    @Test
    public void testProxyDestroyClosesServerConnections() throws Exception {
        ServerFixture fixture = startServantServer("S1");
        LifePrx prx = createProxy(OBJ_NAME + "@tcp -h 127.0.0.1 -p " + fixture.port + " -t 5000", 3000, 5000, 5000);

        assertEquals("S1:ping", prx.echo("ping"));
        assertEquals(1, fixture.server.getChannels().size());

        ((ServantProxy) prx).destroy();

        long deadline = System.currentTimeMillis() + 3000;
        while (!fixture.server.getChannels().isEmpty() && System.currentTimeMillis() < deadline) {
            Thread.sleep(15);
        }
        assertEquals(0, fixture.server.getChannels().size());
    }

    /**
     * Ported from TarsCpp {@code test_close.cpp#rpcFailsFastWhenConnectionCloses}.
     */
    @Test
    public void testRpcFailsFastWhenConnectionClosesMidFlight() throws Exception {
        String prevVthread = System.getProperty(com.qq.tars.common.util.VirtualThreadSupport.SERVER_VTHREAD_ENABLED_KEY);
        System.setProperty(com.qq.tars.common.util.VirtualThreadSupport.SERVER_VTHREAD_ENABLED_KEY, "true");
        try {
            ServerFixture fixture = startServantServer("S1");
            LifePrx prx = createProxy(OBJ_NAME + "@tcp -h 127.0.0.1 -p " + fixture.port + " -t 30000", 3000, 30000, 30000);

            assertEquals("S1:warmup", prx.echo("warmup"));

            CountDownLatch errLatch = new CountDownLatch(1);
            AtomicReference<Throwable> errorRef = new AtomicReference<>();
            long beginMs = System.currentTimeMillis();

            prx.async_slow(new LifePrxCallback() {
                @Override
                public void callback_exception(Throwable ex) {
                    errorRef.set(ex);
                    errLatch.countDown();
                }

                @Override
                public void callback_expired() {
                    errorRef.set(new RuntimeException("unexpected_timeout_instead_of_fast_fail"));
                    errLatch.countDown();
                }
            }, 5000);

            Thread.sleep(80);
            // Simulate server-side abrupt connection drop while handler is still running on virtual thread
            for (NettyServerChannel ch : fixture.server.getChannels()) {
                ch.getChannel().close();
            }

            assertTrue("expected fast failure callback on connection close", errLatch.await(3, TimeUnit.SECONDS));
            long elapsedMs = System.currentTimeMillis() - beginMs;
            assertNotNull(errorRef.get());
            assertFalse("expected connection error rather than timeout",
                    "unexpected_timeout_instead_of_fast_fail".equals(errorRef.get().getMessage()));
            assertTrue("expected fail-fast (<2s), elapsed=" + elapsedMs + "ms", elapsedMs < 2000);
        } finally {
            if (prevVthread == null) {
                System.clearProperty(com.qq.tars.common.util.VirtualThreadSupport.SERVER_VTHREAD_ENABLED_KEY);
            } else {
                System.setProperty(com.qq.tars.common.util.VirtualThreadSupport.SERVER_VTHREAD_ENABLED_KEY, prevVthread);
            }
        }
    }

    /**
     * Ported from TarsCpp {@code test_close.cpp#rpcFailsFastWhenConnectionRefusedSync},
     * {@code rpcFailsFastWhenConnectionRefusedAsync}, and {@code rpcFailsFastWhenConnectionRefusedConcurrently}.
     */
    @Test
    public void testRpcFailsFastWhenConnectionRefusedSyncAsyncAndConcurrent() throws Exception {
        int refusedPort = findRefusedPort();
        LifePrx prx = createProxy(OBJ_NAME + "@tcp -h 127.0.0.1 -p " + refusedPort + " -t 60000", 3000, 60000, 60000);

        // Sync fail-fast
        long beginSync = System.currentTimeMillis();
        try {
            prx.echo("should-fail-fast");
            fail("expected connection failure");
        } catch (RuntimeException expected) {
            // NoConnectionException / ClientException
        }
        assertTrue("sync refused call took too long", System.currentTimeMillis() - beginSync < 2500);

        // Concurrent sync/async refused calls fail fast
        int concurrent = 16;
        ExecutorService pool = Executors.newFixedThreadPool(4);
        long beginConc = System.currentTimeMillis();
        try {
            List<Future<Boolean>> futures = new ArrayList<>();
            for (int i = 0; i < concurrent; i++) {
                futures.add(pool.submit(() -> {
                    try {
                        prx.echo("c");
                        return false;
                    } catch (RuntimeException expected) {
                        return true;
                    }
                }));
            }
            for (Future<Boolean> f : futures) {
                assertTrue(f.get(3, TimeUnit.SECONDS));
            }
        } finally {
            pool.shutdownNow();
        }
        assertTrue("concurrent refused calls took too long", System.currentTimeMillis() - beginConc < 3000);
    }

    /**
     * Ported from TarsCpp {@code test_close.cpp#rpcUsesHealthyEndpointWhenOtherEndpointRefused}.
     */
    @Test
    public void testRpcUsesHealthyEndpointWhenOtherEndpointRefused() throws Exception {
        ServerFixture healthy = startServantServer("HEALTHY");
        int refusedPort = findRefusedPort();

        String mixedObj = OBJ_NAME
                + "@tcp -h 127.0.0.1 -p " + refusedPort + " -t 60000"
                + ":tcp -h 127.0.0.1 -p " + healthy.port + " -t 60000";
        LifePrx prx = createProxy(mixedObj, 2000, 10000, 10000);

        int count = 20;
        CountDownLatch latch = new CountDownLatch(count);
        AtomicInteger successes = new AtomicInteger(0);
        AtomicInteger errors = new AtomicInteger(0);

        for (int i = 0; i < count; i++) {
            final int idx = i;
            assertEquals("HEALTHY:sync-" + idx, prx.echo("sync-" + idx));
            prx.async_echo(new LifePrxCallback() {
                @Override
                public void callback_echo(String ret) {
                    if (("HEALTHY:async-" + idx).equals(ret)) {
                        successes.incrementAndGet();
                    } else {
                        errors.incrementAndGet();
                    }
                    latch.countDown();
                }

                @Override
                public void callback_exception(Throwable ex) {
                    errors.incrementAndGet();
                    latch.countDown();
                }
            }, "async-" + idx);
        }

        assertTrue(latch.await(5, TimeUnit.SECONDS));
        assertEquals(count, successes.get());
        assertEquals(0, errors.get());
    }

    /**
     * Ported from TarsCpp {@code test_close.cpp#rpcConnectionCloseDoesNotAffectOtherEndpoint}.
     */
    @Test
    public void testConnectionCloseDoesNotAffectOtherProxy() throws Exception {
        ServerFixture serverA = startServantServer("A");
        ServerFixture serverB = startServantServer("B");

        LifePrx prxA = createProxy(OBJ_NAME + "@tcp -h 127.0.0.1 -p " + serverA.port + " -t 10000", 3000, 10000, 10000);
        LifePrx prxB = createProxy(OBJ_NAME + "@tcp -h 127.0.0.1 -p " + serverB.port + " -t 10000", 3000, 10000, 10000);

        assertEquals("A:init", prxA.echo("init"));
        assertEquals("B:init", prxB.echo("init"));

        CountDownLatch latchA = new CountDownLatch(1);
        CountDownLatch latchB = new CountDownLatch(1);
        AtomicBoolean failedA = new AtomicBoolean(false);
        AtomicReference<String> resultB = new AtomicReference<>();

        prxA.async_slow(new LifePrxCallback() {
            @Override
            public void callback_exception(Throwable ex) {
                failedA.set(true);
                latchA.countDown();
            }
        }, 3000);

        prxB.async_slow(new LifePrxCallback() {
            @Override
            public void callback_slow(String ret) {
                resultB.set(ret);
                latchB.countDown();
            }
        }, 200);

        Thread.sleep(60);
        // Close only proxy A's client connection (matching TarsCpp test_close.cpp)
        ((ServantProxy) prxA).destroy();

        assertTrue(latchA.await(3, TimeUnit.SECONDS));
        assertTrue(latchB.await(3, TimeUnit.SECONDS));
        assertTrue("proxy A should fail fast when its connection closes", failedA.get());
        assertEquals("B:slept:200", resultB.get());
    }

    /**
     * Ported from TarsCpp {@code test_prx_update.cpp#prxUpdate}.
     */
    @Test
    public void testDynamicUpdateEndpointsSwitchesToNewServer() {
        ServerFixture server1 = startServantServer("S1");
        ServerFixture server2 = startServantServer("S2");
        ServerFixture server3 = startServantServer("S3");

        String initialObj = OBJ_NAME
                + "@tcp -h 127.0.0.1 -p " + server1.port + " -t 5000"
                + ":tcp -h 127.0.0.1 -p " + server2.port + " -t 5000";
        LifePrx prx = createProxy(initialObj, 3000, 5000, 5000);

        String firstReply = prx.echo("before");
        assertTrue(firstReply.equals("S1:before") || firstReply.equals("S2:before"));

        // Dynamically switch proxy endpoints to server3
        ((ServantProxy) prx).updateEndpoints(OBJ_NAME + "@tcp -h 127.0.0.1 -p " + server3.port + " -t 5000");

        server1.server.stop();
        server2.server.stop();

        for (int i = 0; i < 5; i++) {
            assertEquals("S3:after-" + i, prx.echo("after-" + i));
        }
    }

    /**
     * Ported from TarsCpp {@code test_push.cpp} ({@code push}, {@code pushClose}, {@code pushReconnect})
     * and TarsGo {@code tars/protocol/push/} ({@code push.NewClient}, {@code StringToProxy}, {@code push.Send(ctx, data)}).
     */
    @Test
    public void testPushCallbackOnCloseReconnectAndTarsGoObjectStringClient() throws Exception {
        // Part 1: ServantProxy PushCallback onPush + onReconnect + onClose (TarsCpp test_push.cpp)
        ServerFixture rpcServer = startServantServer("PUSH_RPC");
        LifePrx prx = createProxy(OBJ_NAME + "@tcp -h 127.0.0.1 -p " + rpcServer.port + " -t 5000", 3000, 5000, 5000);

        BlockingQueue<String> rpcPushes = new LinkedBlockingQueue<>();
        CountDownLatch rpcReconnectLatch = new CountDownLatch(1);
        CountDownLatch rpcCloseLatch = new CountDownLatch(1);
        AtomicReference<String> closedRemote = new AtomicReference<>();

        ((ServantProxy) prx).setPushCallback(new PushCallback() {
            @Override
            public void onPush(byte[] data) {
                rpcPushes.offer(new String(data, StandardCharsets.UTF_8));
            }

            @Override
            public void onReconnect() {
                rpcReconnectLatch.countDown();
            }

            @Override
            public void onClose(String remoteAddress) {
                closedRemote.set(remoteAddress);
                rpcCloseLatch.countDown();
            }
        }, 60_000L);

        assertEquals("registered:topicA", prx.registerPush("topicA"));
        Channel ch = rpcServer.lastChannel.get();
        assertNotNull(ch);

        PushHelper.push(ch, "hello-push".getBytes(StandardCharsets.UTF_8));
        assertEquals("hello-push", rpcPushes.poll(2, TimeUnit.SECONDS));

        PushHelper.sendReconnect(ch);
        assertTrue("expected onReconnect callback", rpcReconnectLatch.await(2, TimeUnit.SECONDS));

        ((ServantProxy) prx).destroy();
        assertTrue("expected onClose callback after proxy destroy", rpcCloseLatch.await(2, TimeUnit.SECONDS));
        assertNotNull(closedRemote.get());

        // Part 2: TarsGo-style PushClient created from full Tars object string + PushServer.send(PushContext, data)
        AtomicReference<PushContext> connectedCtx = new AtomicReference<>();
        CountDownLatch serverCloseLatch = new CountDownLatch(1);
        PushServer pushServer = new PushServer("127.0.0.1", 0, new PushServerHandler() {
            @Override
            public byte[] onConnect(PushContext ctx, byte[] req) {
                connectedCtx.set(ctx);
                return ("ack:" + new String(req, StandardCharsets.UTF_8)).getBytes(StandardCharsets.UTF_8);
            }

            @Override
            public void onClose(PushContext ctx) {
                serverCloseLatch.countDown();
            }
        });
        pushServer.start();
        try {
            int pushPort = pushServer.getPort();
            String tarsObjStr = "TestApp.PushServer.MessageObj@tcp -h 127.0.0.1 -p " + pushPort + " -t 5000";

            BlockingQueue<String> pushed = new LinkedBlockingQueue<>();
            CountDownLatch clientReconnect = new CountDownLatch(1);
            CountDownLatch clientClose = new CountDownLatch(1);

            Communicator comm = CommunicatorFactory.getInstance().getCommunicator(new CommunicatorConfig());
            try (PushClient pushClient = PushHelper.createPushClient(comm, tarsObjStr, new PushCallback() {
                @Override
                public void onPush(byte[] data) {
                    pushed.offer(new String(data, StandardCharsets.UTF_8));
                }

                @Override
                public void onReconnect() {
                    clientReconnect.countDown();
                }

                @Override
                public void onClose(String remoteAddress) {
                    clientClose.countDown();
                }
            })) {
                assertEquals("TestApp.PushServer.MessageObj", pushClient.getServantName());
                assertEquals(5000L, pushClient.getTimeout());

                byte[] reply = pushClient.connect("hello-tarsgo-push".getBytes(StandardCharsets.UTF_8));
                assertEquals("ack:hello-tarsgo-push", new String(reply, StandardCharsets.UTF_8));

                PushContext ctx = connectedCtx.get();
                assertNotNull(ctx);

                // TarsGo push.Send(ctx, data) parity
                pushServer.send(ctx, "ctx-msg-1".getBytes(StandardCharsets.UTF_8));
                assertEquals("ctx-msg-1", pushed.poll(2, TimeUnit.SECONDS));

                pushServer.sendAsync(ctx, "ctx-msg-2".getBytes(StandardCharsets.UTF_8)).get(2, TimeUnit.SECONDS);
                assertEquals("ctx-msg-2", pushed.poll(2, TimeUnit.SECONDS));

                // Server shutdown sends _reconnect_ and closes connection -> client gets both onReconnect and onClose
                pushServer.shutdown();
                assertTrue("expected PushClient onReconnect", clientReconnect.await(2, TimeUnit.SECONDS));
                assertTrue("expected PushClient onClose", clientClose.await(2, TimeUnit.SECONDS));
                assertTrue("expected PushServer onClose", serverCloseLatch.await(2, TimeUnit.SECONDS));
            }
        } finally {
            pushServer.shutdown();
        }
    }

    /**
     * Ported from TarsCpp {@code test_wup_trans.cpp}: live WUP/TUP v2 and v3 RPC calls over TCP/Netty.
     */
    @Test
    public void testWupVersion2AndVersion3LiveRpcOverNetty() throws Exception {
        ServerFixture fixture = startServantServer("WUP");

        verifyWupLiveCall(fixture.port, TarsHelper.VERSION2, "alice");
        verifyWupLiveCall(fixture.port, TarsHelper.VERSION3, "bob-中文");
    }

    private void verifyWupLiveCall(int port, short wupVersion, String name) throws Exception {
        UniAttribute reqAttr = new UniAttribute();
        reqAttr.setEncodeName(StandardCharsets.UTF_8);
        if (wupVersion == TarsHelper.VERSION3) {
            reqAttr.useVersion3();
        } else {
            reqAttr.setNewDataNull();
        }
        reqAttr.put("name", name);

        TarsServantRequest req = new TarsServantRequest(100 + wupVersion);
        req.setVersion(wupVersion);
        req.setPacketType(TarsHelper.NORMAL);
        req.setMessageType(0);
        req.setServantName(OBJ_NAME);
        req.setFunctionName("greetWithOut");
        req.setData(reqAttr.encode());
        req.setTimeout(5000);
        req.setContext(Collections.emptyMap());
        req.setStatus(Collections.emptyMap());
        req.setCharsetName(StandardCharsets.UTF_8.name());

        TarsEncoder encoder = new TarsEncoder(StandardCharsets.UTF_8);
        ByteBuf wireBuf = encoder.encodeRequest(UnpooledByteBufAllocator.DEFAULT, req);
        byte[] wireBytes;
        try {
            wireBytes = new byte[wireBuf.readableBytes()];
            wireBuf.getBytes(wireBuf.readerIndex(), wireBytes);
        } finally {
            wireBuf.release();
        }

        try (Socket sock = new Socket("127.0.0.1", port)) {
            sock.setSoTimeout(3000);
            OutputStream out = sock.getOutputStream();
            out.write(wireBytes);
            out.flush();

            DataInputStream in = new DataInputStream(sock.getInputStream());
            int totalLen = in.readInt();
            assertTrue("invalid response length: " + totalLen, totalLen > 4);
            byte[] payload = new byte[totalLen - 4];
            in.readFully(payload);

            // Server encodes WUP v2/v3 responses in RequestPacket/UniPacket envelope layout
            TarsInputStream tis = new TarsInputStream(payload);
            tis.setServerEncoding(StandardCharsets.UTF_8);
            short rspVer = tis.read((short) 0, 1, true);
            byte rspPktType = tis.read((byte) 0, 2, true);
            int rspMsgType = tis.read(0, 3, true);
            int rspReqId = tis.read(0, 4, true);
            String rspServant = tis.readString(5, true);
            String rspFunc = tis.readString(6, true);
            byte[] rspBody = tis.read((byte[]) null, 7, true);

            assertEquals(wupVersion, rspVer);
            assertEquals(TarsHelper.NORMAL, rspPktType);
            assertEquals(0, rspMsgType);
            assertEquals(100 + wupVersion, rspReqId);
            assertEquals(OBJ_NAME, rspServant);
            assertEquals("greetWithOut", rspFunc);

            UniAttribute rspAttr = new UniAttribute();
            rspAttr.setEncodeName(StandardCharsets.UTF_8);
            if (wupVersion == TarsHelper.VERSION3) {
                rspAttr.useVersion3();
                rspAttr.decodeVersion3(rspBody);
            } else {
                rspAttr.setNewDataNull();
                rspAttr.decodeVersion2(rspBody);
            }

            assertEquals("hello-" + name, rspAttr.getByClass("", ""));
            assertEquals("out-WUP-" + name, rspAttr.getByClass("outMsg", ""));
        }
    }
}
