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
import com.qq.tars.common.support.Endpoint;
import com.qq.tars.common.support.Holder;
import com.qq.tars.common.util.DyeingKeyCache;
import com.qq.tars.common.util.DyeingSwitch;
import com.qq.tars.context.TarsContext;
import com.qq.tars.protocol.tars.TarsInputStream;
import com.qq.tars.protocol.tars.TarsOutputStream;
import com.qq.tars.protocol.tars.TarsStructBase;
import com.qq.tars.protocol.util.TarsHelper;
import com.qq.tars.rpc.exc.ServerException;
import com.qq.tars.rpc.exc.ServerNoFuncException;
import com.qq.tars.rpc.exc.ServerNoServantException;
import com.qq.tars.rpc.exc.TimeoutException;
import com.qq.tars.rpc.netty.NettyTransporterFactory;
import com.qq.tars.rpc.netty.NettyTransporterServer;
import com.qq.tars.rpc.protocol.tars.AbstractTarsProxy;
import com.qq.tars.rpc.protocol.tars.TarsBodyWriter;
import com.qq.tars.rpc.protocol.tars.TarsDispatchableServant;
import com.qq.tars.rpc.protocol.tars.TarsProxyDescriptor;
import com.qq.tars.rpc.protocol.tars.TarsProxyInvoker;
import com.qq.tars.rpc.protocol.tars.TarsServantDispatcher;
import com.qq.tars.rpc.protocol.tars.TarsServantRequest;
import com.qq.tars.rpc.protocol.tars.TarsServantResponse;
import com.qq.tars.rpc.protocol.tars.support.TarsAbstractCallback;
import com.qq.tars.server.apps.BaseAppContext;
import com.qq.tars.server.config.ConfigurationManager;
import com.qq.tars.server.config.ServantAdapterConfig;
import com.qq.tars.server.config.ServerConfig;
import com.qq.tars.server.core.AppContextManager;
import com.qq.tars.server.core.ServantHomeSkeleton;
import com.qq.tars.server.core.TarsServantProcessor;
import com.qq.tars.support.admin.AdminFPrx;
import com.qq.tars.support.admin.AdminFServant;
import com.qq.tars.support.admin.CustomCommandHelper;
import com.qq.tars.support.admin.impl.AdminFServantImpl;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.nio.charset.Charset;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * End-to-end RPC integration tests ported from TarsCpp {@code unit-test/rpc/}
 * ({@code test_rpc.cpp}, {@code test_async_rpc.cpp}, {@code test_proxy_timeout.cpp},
 * {@code test_dyeing.cpp}, {@code test_admin.cpp}).
 */
public class TarsRpcIntegrationTest {

    private static final String ECHO_OBJ = "TestApp.RpcIntegrationServer.EchoObj";
    private static final String ADMIN_OBJ = "AdminObj";

    public static class Greeting extends TarsStructBase {
        public int seq = 0;
        public String text = "default-greeting";

        @Override
        public TarsStructBase newInit() {
            return new Greeting();
        }

        @Override
        public void writeTo(TarsOutputStream os) {
            os.write(this.seq, 0);
            if (this.text != null) {
                os.write(this.text, 1);
            }
        }

        @Override
        public void readFrom(TarsInputStream is) {
            this.seq = is.read(this.seq, 0, true);
            this.text = is.read(this.text, 1, false);
        }
    }

    public interface EchoServant extends TarsDispatchableServant {
        String echo(String msg);

        int addWithOut(int a, int b, Holder<Integer> sum, Holder<Greeting> greeting);

        String echoContext(String key);

        String slowCall(int sleepMs);

        String failCall(String reason);

        void notifyOneway(int delta);

        int getOnewayTotal();

        String dyeingCheck(String routeKey);

        @Override
        default TarsServantDispatcher<EchoServant> _tarsDispatcher() {
            return new EchoServantDispatcher(this);
        }

        @Override
        default TarsServantDispatcher<EchoServant> _tarsDispatcher(Object target) {
            return new EchoServantDispatcher((EchoServant) target);
        }
    }

    public static final class EchoServantDispatcher implements TarsServantDispatcher<EchoServant> {
        private static final Greeting CACHE_GREETING = new Greeting();
        private final EchoServant impl;

        public EchoServantDispatcher(EchoServant impl) {
            this.impl = impl;
        }

        @Override
        public Class<EchoServant> apiClass() {
            return EchoServant.class;
        }

        @Override
        public EchoServant servantImpl() {
            return impl;
        }

        @Override
        public TarsBodyWriter dispatch(TarsServantRequest req, TarsInputStream is,
                                       TarsServantResponse resp, Charset charset) {
            switch (req.getFunctionName()) {
                case "echo": {
                    String msg = is.readString(1, false);
                    final String ret = impl.echo(msg);
                    return os -> {
                        if (ret != null) {
                            os.write(ret, 0);
                        }
                    };
                }
                case "addWithOut": {
                    int a = is.read(0, 1, false);
                    int b = is.read(0, 2, false);
                    final Holder<Integer> sum = new Holder<>(is.read(0, 3, false));
                    final Holder<Greeting> greeting = new Holder<>((Greeting) is.read(CACHE_GREETING, 4, false));
                    final int ret = impl.addWithOut(a, b, sum, greeting);
                    return os -> {
                        os.write(ret, 0);
                        if (sum.value != null) {
                            os.write(sum.value.intValue(), 3);
                        }
                        if (greeting.value != null) {
                            os.write(greeting.value, 4);
                        }
                    };
                }
                case "echoContext": {
                    String key = is.readString(1, false);
                    final String ret = impl.echoContext(key);
                    return os -> {
                        if (ret != null) {
                            os.write(ret, 0);
                        }
                    };
                }
                case "slowCall": {
                    int sleepMs = is.read(0, 1, false);
                    final String ret = impl.slowCall(sleepMs);
                    return os -> {
                        if (ret != null) {
                            os.write(ret, 0);
                        }
                    };
                }
                case "failCall": {
                    String reason = is.readString(1, false);
                    final String ret = impl.failCall(reason);
                    return os -> {
                        if (ret != null) {
                            os.write(ret, 0);
                        }
                    };
                }
                case "notifyOneway": {
                    int delta = is.read(0, 1, false);
                    impl.notifyOneway(delta);
                    return null;
                }
                case "getOnewayTotal": {
                    final int ret = impl.getOnewayTotal();
                    return os -> os.write(ret, 0);
                }
                case "dyeingCheck": {
                    String routeKey = is.readString(1, false);
                    req.notifyRouteKey(routeKey);
                    final String ret = impl.dyeingCheck(routeKey);
                    return os -> {
                        if (ret != null) {
                            os.write(ret, 0);
                        }
                    };
                }
                default:
                    return TarsServantDispatcher.NO_FUNC;
            }
        }
    }

    public interface EchoPrx {
        TarsProxyDescriptor<EchoPrx> PROXY = TarsProxyDescriptor.of(EchoPrx.class, EchoPrxProxy::new);

        String echo(String msg);

        void async_echo(EchoPrxCallback callback, String msg);

        CompletableFuture<String> promise_echo(String msg);

        int addWithOut(int a, int b, Holder<Integer> sum, Holder<Greeting> greeting);

        void async_addWithOut(EchoPrxCallback callback, int a, int b);

        String echoContext(String key, Map<String, String> ctx);

        String slowCall(int sleepMs);

        void async_slowCall(EchoPrxCallback callback, int sleepMs);

        CompletableFuture<String> promise_slowCall(int sleepMs);

        String failCall(String reason);

        void async_failCall(EchoPrxCallback callback, String reason);

        CompletableFuture<String> promise_failCall(String reason);

        void async_notifyOneway(EchoPrxCallback callback, int delta);

        int getOnewayTotal();

        String dyeingCheck(String routeKey);

        String nonExistentMethod(String arg);
    }

    public static final class EchoPrxProxy extends AbstractTarsProxy implements EchoPrx {
        private static final Greeting CACHE_GREETING = new Greeting();

        public EchoPrxProxy(TarsProxyInvoker invoker) {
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
        public void async_echo(EchoPrxCallback callback, String msg) {
            invoker.invokeAsync("echo",
                    os -> { if (msg != null) os.write(msg, 1); },
                    callback,
                    callback == null ? null : is -> callback.callback_echo(is.readString(0, false)),
                    null);
        }

        @Override
        public CompletableFuture<String> promise_echo(String msg) {
            return invoker.invokePromise("echo",
                    os -> { if (msg != null) os.write(msg, 1); },
                    is -> is.readString(0, false),
                    null);
        }

        @Override
        public int addWithOut(int a, int b, Holder<Integer> sum, Holder<Greeting> greeting) {
            Integer ret = invoker.invokeSync("addWithOut",
                    os -> {
                        os.write(a, 1);
                        os.write(b, 2);
                        if (sum != null && sum.value != null) os.write(sum.value.intValue(), 3);
                        if (greeting != null && greeting.value != null) os.write(greeting.value, 4);
                    },
                    is -> {
                        int r = is.read(0, 0, false);
                        if (sum != null) sum.value = is.read(0, 3, false);
                        if (greeting != null) greeting.value = (Greeting) is.read(CACHE_GREETING, 4, false);
                        return r;
                    },
                    null);
            return ret != null ? ret : 0;
        }

        @Override
        public void async_addWithOut(EchoPrxCallback callback, int a, int b) {
            invoker.invokeAsync("addWithOut",
                    os -> {
                        os.write(a, 1);
                        os.write(b, 2);
                    },
                    callback,
                    callback == null ? null : is -> {
                        int r = is.read(0, 0, false);
                        int s = is.read(0, 3, false);
                        Greeting g = (Greeting) is.read(CACHE_GREETING, 4, false);
                        callback.callback_addWithOut(r, s, g);
                    },
                    null);
        }

        @Override
        public String echoContext(String key, Map<String, String> ctx) {
            return invoker.invokeSync("echoContext",
                    os -> { if (key != null) os.write(key, 1); },
                    is -> is.readString(0, false),
                    ctx);
        }

        @Override
        public String slowCall(int sleepMs) {
            return invoker.invokeSync("slowCall",
                    os -> os.write(sleepMs, 1),
                    is -> is.readString(0, false),
                    null);
        }

        @Override
        public void async_slowCall(EchoPrxCallback callback, int sleepMs) {
            invoker.invokeAsync("slowCall",
                    os -> os.write(sleepMs, 1),
                    callback,
                    callback == null ? null : is -> callback.callback_slowCall(is.readString(0, false)),
                    null);
        }

        @Override
        public CompletableFuture<String> promise_slowCall(int sleepMs) {
            return invoker.invokePromise("slowCall",
                    os -> os.write(sleepMs, 1),
                    is -> is.readString(0, false),
                    null);
        }

        @Override
        public String failCall(String reason) {
            return invoker.invokeSync("failCall",
                    os -> { if (reason != null) os.write(reason, 1); },
                    is -> is.readString(0, false),
                    null);
        }

        @Override
        public void async_failCall(EchoPrxCallback callback, String reason) {
            invoker.invokeAsync("failCall",
                    os -> { if (reason != null) os.write(reason, 1); },
                    callback,
                    callback == null ? null : is -> callback.callback_failCall(is.readString(0, false)),
                    null);
        }

        @Override
        public CompletableFuture<String> promise_failCall(String reason) {
            return invoker.invokePromise("failCall",
                    os -> { if (reason != null) os.write(reason, 1); },
                    is -> is.readString(0, false),
                    null);
        }

        @Override
        public void async_notifyOneway(EchoPrxCallback callback, int delta) {
            invoker.invokeAsync("notifyOneway",
                    os -> os.write(delta, 1),
                    callback,
                    callback == null ? null : is -> callback.callback_notifyOneway(),
                    null);
        }

        @Override
        public int getOnewayTotal() {
            Integer ret = invoker.invokeSync("getOnewayTotal",
                    null,
                    is -> is.read(0, 0, false),
                    null);
            return ret != null ? ret : 0;
        }

        @Override
        public String dyeingCheck(String routeKey) {
            return invoker.invokeSync("dyeingCheck",
                    os -> { if (routeKey != null) os.write(routeKey, 1); },
                    is -> is.readString(0, false),
                    withRouteKey(null, routeKey));
        }

        @Override
        public String nonExistentMethod(String arg) {
            return invoker.invokeSync("nonExistentMethod",
                    os -> { if (arg != null) os.write(arg, 1); },
                    is -> is.readString(0, false),
                    null);
        }
    }

    public abstract static class EchoPrxCallback extends TarsAbstractCallback {
        public void callback_echo(String ret) {
        }

        public void callback_addWithOut(int ret, int sum, Greeting greeting) {
        }

        public void callback_slowCall(String ret) {
        }

        public void callback_failCall(String ret) {
        }

        public void callback_notifyOneway() {
        }

        @Override
        public void callback_exception(Throwable ex) {
        }

        @Override
        public void callback_expired() {
        }
    }

    private NettyTransporterServer server;
    private int port;
    private final AtomicInteger onewayTotal = new AtomicInteger(0);
    private final List<ServantProxy> createdProxies = new ArrayList<>();

    private Communicator newCommunicator() {
        return CommunicatorFactory.getInstance().getCommunicator(new CommunicatorConfig());
    }

    private <T> T createProxy(TarsProxyDescriptor<T> descriptor, String objAtEndpoint, int syncTimeoutMs, int asyncTimeoutMs) {
        ServantProxyConfig cfg = new ServantProxyConfig(objAtEndpoint);
        cfg.setConnections(1);
        cfg.setSyncTimeout(syncTimeoutMs);
        cfg.setAsyncTimeout(asyncTimeoutMs);
        T prx = newCommunicator().stringToProxy(descriptor, cfg);
        createdProxies.add((ServantProxy) prx);
        return prx;
    }

    @Before
    public void setUp() {
        onewayTotal.set(0);

        EchoServant impl = new EchoServant() {
            @Override
            public String echo(String msg) {
                return "echo:" + msg;
            }

            @Override
            public int addWithOut(int a, int b, Holder<Integer> sum, Holder<Greeting> greeting) {
                int s = a + b;
                sum.setValue(s);
                Greeting g = new Greeting();
                g.seq = s;
                g.text = "sum=" + s;
                greeting.setValue(g);
                return 0;
            }

            @Override
            public String echoContext(String key) {
                TarsServantRequest req = (TarsServantRequest) TarsContext.current().get(TarsContext.REQUEST);
                Map<String, String> ctx = req != null ? req.getContext() : null;
                return ctx != null ? ctx.getOrDefault(key, "") : "";
            }

            @Override
            public String slowCall(int sleepMs) {
                try {
                    Thread.sleep(sleepMs);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                return "slept:" + sleepMs;
            }

            @Override
            public String failCall(String reason) {
                throw new IllegalStateException("boom:" + reason);
            }

            @Override
            public void notifyOneway(int delta) {
                onewayTotal.addAndGet(delta);
            }

            @Override
            public int getOnewayTotal() {
                return onewayTotal.get();
            }

            @Override
            public String dyeingCheck(String routeKey) {
                Boolean dyed = TarsContext.current().get(TarsContext.DYEING);
                String key = TarsContext.current().get(TarsContext.DYEING_KEY);
                String file = TarsContext.current().get(TarsContext.DYEING_FILENAME);
                return (dyed != null && dyed) + "|" + (key == null ? "" : key) + "|" + (file == null ? "" : file);
            }
        };

        Endpoint endpoint = new Endpoint("tcp", "127.0.0.1", 0, 60000, 0, 0, null);
        ServerConfig serverConfig = new ServerConfig();
        serverConfig.setApplication("TestApp");
        serverConfig.setServerName("RpcIntegrationServer");
        serverConfig.setLocal(endpoint);
        serverConfig.setCommunicatorConfig(new CommunicatorConfig());
        ConfigurationManager.getInstance().setServerConfig(serverConfig);

        ServantAdapterConfig echoAdapter = ServantAdapterConfig.makeServantAdapterConfig(endpoint, ECHO_OBJ, serverConfig);
        ServantAdapterConfig adminAdapter = ServantAdapterConfig.makeServantAdapterConfig(endpoint, ADMIN_OBJ, serverConfig);
        serverConfig.getServantAdapterConfMap().put(ECHO_OBJ, echoAdapter);
        serverConfig.getServantAdapterConfMap().put(ADMIN_OBJ, adminAdapter);

        ServantHomeSkeleton echoSkeleton = new ServantHomeSkeleton(ECHO_OBJ, impl, EchoServant.class, 0);
        ServantHomeSkeleton adminSkeleton = new ServantHomeSkeleton(ADMIN_OBJ, new AdminFServantImpl(), AdminFServant.class, 0);

        BaseAppContext appContext = new BaseAppContext() {
            @Override
            protected void loadServants() {
            }
        };
        appContext.skeletonMap.put(ECHO_OBJ, echoSkeleton);
        appContext.skeletonMap.put(ADMIN_OBJ, adminSkeleton);
        echoSkeleton.setAppContext(appContext);
        adminSkeleton.setAppContext(appContext);
        AppContextManager.getInstance().setAppContext(appContext);

        server = (NettyTransporterServer) new NettyTransporterFactory()
                .getTransporterServer(echoAdapter, new TarsServantProcessor());
        server.bind();
        port = server.getLocalAddress().getPort();
        assertTrue(port > 0);
    }

    @After
    public void tearDown() {
        TarsContext.release();
        for (ServantProxy proxy : createdProxies) {
            try {
                proxy.destroy();
            } catch (Throwable ignored) {
            }
        }
        createdProxies.clear();
        if (server != null) {
            server.stop();
        }
    }

    @Test
    public void testSyncRpcPingHoldersContextAndConcurrency() throws Exception {
        EchoPrx prx = createProxy(EchoPrx.PROXY, ECHO_OBJ + "@tcp -h 127.0.0.1 -p " + port + " -t 5000", 5000, 5000);

        // tars_ping health check
        ((ServantProxy) prx).tars_ping();

        // basic sync RPC
        assertEquals("echo:hello-tars-中文", prx.echo("hello-tars-中文"));

        // Holder out parameters (primitive + struct)
        Holder<Integer> sum = new Holder<>();
        Holder<Greeting> greeting = new Holder<>();
        int rc = prx.addWithOut(19, 23, sum, greeting);
        assertEquals(0, rc);
        assertEquals(Integer.valueOf(42), sum.getValue());
        assertNotNull(greeting.getValue());
        assertEquals(42, greeting.getValue().seq);
        assertEquals("sum=42", greeting.getValue().text);

        // @TarsContext propagation
        Map<String, String> ctx = new HashMap<>();
        ctx.put("trace-id", "req-98765");
        assertEquals("req-98765", prx.echoContext("trace-id", ctx));

        // Multi-threaded concurrent RPC calls
        int threads = 8;
        int perThread = 15;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        try {
            List<Future<Void>> futures = new ArrayList<>();
            for (int t = 0; t < threads; t++) {
                final int tid = t;
                futures.add(pool.submit(() -> {
                    for (int i = 0; i < perThread; i++) {
                        String payload = "t" + tid + "-" + i;
                        assertEquals("echo:" + payload, prx.echo(payload));
                    }
                    return null;
                }));
            }
            for (Future<Void> f : futures) {
                f.get(10, TimeUnit.SECONDS);
            }
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    public void testAsyncCallbackOnewayAndPromiseBatch() throws Exception {
        EchoPrx prx = createProxy(EchoPrx.PROXY, ECHO_OBJ + "@tcp -h 127.0.0.1 -p " + port + " -t 5000", 5000, 5000);

        // 1. async_* with callback (return value)
        CountDownLatch echoLatch = new CountDownLatch(1);
        AtomicReference<String> asyncEchoResult = new AtomicReference<>();
        prx.async_echo(new EchoPrxCallback() {
            @Override
            public void callback_echo(String ret) {
                asyncEchoResult.set(ret);
                echoLatch.countDown();
            }
        }, "async-world");
        assertTrue(echoLatch.await(3, TimeUnit.SECONDS));
        assertEquals("echo:async-world", asyncEchoResult.get());

        // 2. async_* with callback (return value + out params)
        CountDownLatch outLatch = new CountDownLatch(1);
        AtomicInteger outRet = new AtomicInteger(-1);
        AtomicInteger outSum = new AtomicInteger(-1);
        AtomicReference<Greeting> outGreeting = new AtomicReference<>();
        prx.async_addWithOut(new EchoPrxCallback() {
            @Override
            public void callback_addWithOut(int ret, int sum, Greeting greeting) {
                outRet.set(ret);
                outSum.set(sum);
                outGreeting.set(greeting);
                outLatch.countDown();
            }
        }, 100, 23);
        assertTrue(outLatch.await(3, TimeUnit.SECONDS));
        assertEquals(0, outRet.get());
        assertEquals(123, outSum.get());
        assertNotNull(outGreeting.get());
        assertEquals("sum=123", outGreeting.get().text);

        // 3. ONEWAY via async_* with null callback
        int before = prx.getOnewayTotal();
        prx.async_notifyOneway(null, 5);
        prx.async_notifyOneway(null, 7);
        int observed = before;
        for (int i = 0; i < 100; i++) {
            observed = prx.getOnewayTotal();
            if (observed >= before + 12) {
                break;
            }
            Thread.sleep(20);
        }
        assertEquals(before + 12, observed);

        // 4. promise_* batch concurrency
        List<CompletableFuture<String>> promises = new ArrayList<>();
        for (int i = 0; i < 10; i++) {
            promises.add(prx.promise_echo("p-" + i));
        }
        CompletableFuture.allOf(promises.toArray(new CompletableFuture[0])).get(5, TimeUnit.SECONDS);
        for (int i = 0; i < 10; i++) {
            assertEquals("echo:p-" + i, promises.get(i).get());
        }
    }

    @Test
    public void testSyncAsyncAndPromiseTimeouts() throws Exception {
        EchoPrx prx = createProxy(EchoPrx.PROXY, ECHO_OBJ + "@tcp -h 127.0.0.1 -p " + port + " -t 200", 150, 150);

        // Sync timeout
        try {
            prx.slowCall(500);
            fail("expected TimeoutException on sync slowCall");
        } catch (TimeoutException expected) {
            // expected
        }

        // Async callback expiration
        CountDownLatch expiredLatch = new CountDownLatch(1);
        prx.async_slowCall(new EchoPrxCallback() {
            @Override
            public void callback_expired() {
                expiredLatch.countDown();
            }
        }, 500);
        assertTrue("expected callback_expired() to fire", expiredLatch.await(3, TimeUnit.SECONDS));

        // Promise timeout
        CompletableFuture<String> promise = prx.promise_slowCall(500);
        try {
            promise.get(3, TimeUnit.SECONDS);
            fail("expected ExecutionException(TimeoutException) on promise_slowCall");
        } catch (ExecutionException e) {
            assertTrue("expected TimeoutException cause, got " + e.getCause(), e.getCause() instanceof TimeoutException);
        }
    }

    @Test
    public void testServerErrorCodesAndExceptionPropagation() throws Exception {
        EchoPrx prx = createProxy(EchoPrx.PROXY, ECHO_OBJ + "@tcp -h 127.0.0.1 -p " + port + " -t 5000", 5000, 5000);

        // 1. Missing method -> ServerNoFuncException (-3)
        try {
            prx.nonExistentMethod("x");
            fail("expected ServerNoFuncException");
        } catch (ServerNoFuncException e) {
            assertEquals(TarsHelper.SERVERNOFUNCERR, e.getRet());
        }

        // 2. Missing servant -> ServerNoServantException (-4)
        EchoPrx missingServantPrx = createProxy(EchoPrx.PROXY,
                "TestApp.RpcIntegrationServer.MissingObj@tcp -h 127.0.0.1 -p " + port + " -t 5000", 5000, 5000);
        try {
            missingServantPrx.echo("hi");
            fail("expected ServerNoServantException");
        } catch (ServerNoServantException e) {
            assertEquals(TarsHelper.SERVERNOSERVANTERR, e.getRet());
        }

        // 3. Servant uncaught exception -> ServerException (-98) with remark preserved
        try {
            prx.failCall("bad-state");
            fail("expected ServerException");
        } catch (ServerException e) {
            assertEquals(TarsHelper.SERVERUNCATCHEDERR, e.getRet());
            assertTrue("expected remark to mention boom:bad-state, got: " + e.getMessage(),
                    e.getMessage() != null && e.getMessage().contains("boom:bad-state"));
        }

        // 4. Async callback receives ServerException
        CountDownLatch errLatch = new CountDownLatch(1);
        AtomicReference<Throwable> asyncErr = new AtomicReference<>();
        prx.async_failCall(new EchoPrxCallback() {
            @Override
            public void callback_exception(Throwable ex) {
                asyncErr.set(ex);
                errLatch.countDown();
            }
        }, "async-boom");
        assertTrue(errLatch.await(3, TimeUnit.SECONDS));
        assertTrue(asyncErr.get() instanceof ServerException);

        // 5. Promise fails with ServerException
        try {
            prx.promise_failCall("promise-boom").get(3, TimeUnit.SECONDS);
            fail("expected ExecutionException(ServerException)");
        } catch (ExecutionException e) {
            assertTrue(e.getCause() instanceof ServerException);
        }
    }

    @Test
    public void testActiveAndPassiveDyeing() {
        EchoPrx prx = createProxy(EchoPrx.PROXY, ECHO_OBJ + "@tcp -h 127.0.0.1 -p " + port + " -t 5000", 5000, 5000);

        // Baseline: not dyed
        assertEquals("false||", prx.dyeingCheck("user-0"));

        // Active dyeing enabled on client thread -> propagated over wire to server
        DyeingSwitch.enableActiveDyeing("dyed-trace");
        try {
            assertEquals("true||dyed-trace", prx.dyeingCheck("ignored-when-active"));
        } finally {
            DyeingSwitch.closeActiveDyeing();
            TarsContext.release();
        }

        // Passive dyeing via server DyeingKeyCache matching @TarsRouteKey
        DyeingKeyCache.getInstance().set(ECHO_OBJ, "dyeingCheck", "route-99");
        try {
            assertEquals("true|route-99|RpcIntegrationServer", prx.dyeingCheck("route-99"));
            assertEquals("false||", prx.dyeingCheck("other-user"));
        } finally {
            DyeingKeyCache.getInstance().set(ECHO_OBJ, "dyeingCheck", "");
        }
    }

    @Test
    public void testAdminCommandsAndCustomCommand() throws Exception {
        AdminFPrx admin = createProxy(AdminFPrx.PROXY, ADMIN_OBJ + "@tcp -h 127.0.0.1 -p " + port + " -t 5000", 5000, 5000);

        String connRsp = admin.notify("tars.connection");
        assertTrue("expected Admin adapter connection info, got: " + connRsp, connRsp.contains("AdminAdapter"));

        String statusRsp = admin.notify("tars.viewstatus");
        assertTrue(statusRsp.contains("RpcIntegrationServer"));

        String dyeingRsp = admin.notify("tars.setdyeing route-777 " + ECHO_OBJ + " dyeingCheck");
        assertTrue(dyeingRsp.contains("execute success"));
        assertEquals("route-777", DyeingKeyCache.getInstance().get(ECHO_OBJ, "dyeingCheck"));
        DyeingKeyCache.getInstance().set(ECHO_OBJ, "dyeingCheck", "");

        CountDownLatch customLatch = new CountDownLatch(1);
        AtomicReference<String> customArg = new AtomicReference<>();
        CustomCommandHelper.getInstance().registerCustomHandler("tars.testcmd", (cmdName, params) -> {
            customArg.set(cmdName + ":" + params);
            customLatch.countDown();
        });
        String customRsp = admin.notify("tars.testcmd arg1");
        assertTrue(customRsp.contains("custom command"));
        assertTrue(customLatch.await(3, TimeUnit.SECONDS));
        assertEquals("tars.testcmd:arg1", customArg.get());

        String invalidRsp = admin.notify("tars.unknown_command_xyz");
        assertTrue(invalidRsp.contains("invalid command"));
    }

    @Test
    public void testMultiEndpointLoadBalancing() {
        // Start a second server adapter on a distinct ephemeral port sharing the same skeleton
        ServerConfig serverConfig = ConfigurationManager.getInstance().getServerConfig();
        Endpoint ep2 = new Endpoint("tcp", "127.0.0.1", 0, 60000, 0, 0, null);
        ServantAdapterConfig adapter2 = ServantAdapterConfig.makeServantAdapterConfig(ep2, ECHO_OBJ, serverConfig);
        AtomicInteger server2Hits = new AtomicInteger(0);
        NettyTransporterServer server2 = (NettyTransporterServer) new NettyTransporterFactory()
                .getTransporterServer(adapter2, new TarsServantProcessor() {
                    @Override
                    public com.qq.tars.client.rpc.Response process(com.qq.tars.client.rpc.Request req, io.netty.channel.Channel clientChannel) {
                        server2Hits.incrementAndGet();
                        return super.process(req, clientChannel);
                    }
                });
        server2.bind();
        int port2 = server2.getLocalAddress().getPort();
        try {
            String multiObj = ECHO_OBJ + "@tcp -h 127.0.0.1 -p " + port + " -t 5000 : tcp -h 127.0.0.1 -p " + port2 + " -t 5000";
            EchoPrx prx = createProxy(EchoPrx.PROXY, multiObj, 5000, 5000);
            int totalCalls = 20;
            for (int i = 0; i < totalCalls; i++) {
                assertEquals("echo:lb-" + i, prx.echo("lb-" + i));
            }
            assertTrue("expected second endpoint to receive traffic, hits=" + server2Hits.get(), server2Hits.get() > 0);
            assertTrue("expected first endpoint to also receive traffic, server2Hits=" + server2Hits.get(), server2Hits.get() < totalCalls);
        } finally {
            server2.stop();
        }
    }
}
