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
package com.qq.tars.server.core;

import com.qq.tars.client.Communicator;
import com.qq.tars.client.CommunicatorConfig;
import com.qq.tars.client.CommunicatorFactory;
import com.qq.tars.client.ServantProxy;
import com.qq.tars.client.ServantProxyConfig;
import com.qq.tars.protocol.tars.TarsInputStream;
import com.qq.tars.rpc.protocol.tars.AbstractTarsProxy;
import com.qq.tars.rpc.protocol.tars.TarsBodyWriter;
import com.qq.tars.rpc.protocol.tars.TarsDispatchableServant;
import com.qq.tars.rpc.protocol.tars.TarsProxyDescriptor;
import com.qq.tars.rpc.protocol.tars.TarsProxyInvoker;
import com.qq.tars.rpc.protocol.tars.TarsServantDispatcher;
import com.qq.tars.rpc.protocol.tars.TarsServantRequest;
import com.qq.tars.rpc.protocol.tars.TarsServantResponse;
import com.qq.tars.support.admin.AdminFPrx;
import com.qq.tars.support.om.OmConstants;
import com.qq.tars.support.push.PushClient;
import com.qq.tars.support.push.PushContext;
import com.qq.tars.support.push.PushHelper;
import com.qq.tars.support.push.PushServerHandler;
import org.junit.Test;

import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.Assert.*;

/**
 * End-to-end tests for {@link TarsNativeServer} (fluent builder, zero-reflection dispatch,
 * static proxy + registry lookup, AdminObj, server.conf loading, and push servant).
 */
public class TarsNativeServerTest {

    public interface HelloServant extends TarsDispatchableServant {
        String hello(String name);

        @Override
        default TarsServantDispatcher<HelloServant> _tarsDispatcher() {
            return new TarsServantDispatcher<HelloServant>() {
                @Override
                public Class<HelloServant> apiClass() {
                    return HelloServant.class;
                }

                @Override
                public HelloServant servantImpl() {
                    return HelloServant.this;
                }

                @Override
                public TarsBodyWriter dispatch(TarsServantRequest req, TarsInputStream is,
                                               TarsServantResponse resp, Charset charset) {
                    if (!"hello".equals(req.getFunctionName())) {
                        return TarsServantDispatcher.NO_FUNC;
                    }
                    String name = is.readString(1, false);
                    final String ret = HelloServant.this.hello(name);
                    return os -> {
                        if (ret != null) {
                            os.write(ret, 0);
                        }
                    };
                }
            };
        }
    }

    public interface HelloPrx {
        TarsProxyDescriptor<HelloPrx> PROXY = TarsProxyDescriptor.of(HelloPrx.class, HelloPrxProxy::new);

        String hello(String name);

        CompletableFuture<String> promise_hello(String name);
    }

    public static final class HelloPrxProxy extends AbstractTarsProxy implements HelloPrx {
        public HelloPrxProxy(TarsProxyInvoker invoker) {
            super(invoker);
        }

        @Override
        public String hello(String name) {
            return invoker.invokeSync("hello",
                    os -> { if (name != null) os.write(name, 1); },
                    is -> is.readString(0, false),
                    null);
        }

        @Override
        public CompletableFuture<String> promise_hello(String name) {
            return invoker.invokePromise("hello",
                    os -> { if (name != null) os.write(name, 1); },
                    is -> is.readString(0, false),
                    null);
        }
    }

    @Test
    public void testNativeServerRpcAdminAndPushEndToEnd() throws Exception {
        String helloObj = "NativeApp.NativeServer.HelloObj";
        String pushObj = "NativeApp.NativeServer.PushObj";
        AtomicReference<PushContext> pushCtxRef = new AtomicReference<>();

        try (TarsNativeServer server = TarsNativeServer.builder()
                .app("NativeApp")
                .server("NativeServer")
                .bind("127.0.0.1", 0)
                .adminBind("127.0.0.1", 0)
                .shutdownHook(false)
                .servant(helloObj, (HelloServant) name -> "native-hello:" + name)
                .pushServant(pushObj, new PushServerHandler() {
                    @Override
                    public byte[] onConnect(PushContext ctx, byte[] req) {
                        pushCtxRef.set(ctx);
                        return ("push-ack:" + new String(req, StandardCharsets.UTF_8)).getBytes(StandardCharsets.UTF_8);
                    }
                })
                .build()
                .start()) {

            assertTrue(server.isRunning());
            int port = server.getBoundPort();
            int adminPort = server.getAdminPort();
            assertTrue("expected bound port > 0", port > 0);
            assertTrue("expected admin port > 0", adminPort > 0);
            assertEquals(port, server.getBoundPort(helloObj));
            assertEquals(port, server.getBoundPort(pushObj));

            Communicator comm = CommunicatorFactory.getInstance().getCommunicator(new CommunicatorConfig());
            ServantProxyConfig helloCfg = new ServantProxyConfig(helloObj + "@tcp -h 127.0.0.1 -p " + port + " -t 5000");
            helloCfg.setConnections(1);
            HelloPrx prx = comm.stringToProxy(HelloPrx.PROXY, helloCfg);
            try {
                ((ServantProxy) prx).tars_ping();
                assertEquals("native-hello:graalvm", prx.hello("graalvm"));
                assertEquals("native-hello:promise", prx.promise_hello("promise").get(3, TimeUnit.SECONDS));

                // Class<T>-based lookup via TarsProxyRegistry (no reflection, no dynamic proxy)
                HelloPrx byClass = comm.stringToProxy(HelloPrx.class, helloCfg);
                assertSame(prx, byClass);
            } finally {
                ((ServantProxy) prx).destroy();
            }

            // AdminFServantImpl via generated AdminFPrx.PROXY
            ServantProxyConfig adminCfg = new ServantProxyConfig(
                    OmConstants.AdminServant + "@tcp -h 127.0.0.1 -p " + adminPort + " -t 5000");
            adminCfg.setConnections(1);
            AdminFPrx adminPrx = comm.stringToProxy(AdminFPrx.PROXY, adminCfg);
            try {
                String status = adminPrx.notify("tars.viewstatus");
                assertTrue("expected NativeServer in admin viewstatus, got: " + status,
                        status.contains("NativeServer"));
            } finally {
                ((ServantProxy) adminPrx).destroy();
            }

            // PushClient over same port via pushServant
            BlockingQueue<String> pushed = new LinkedBlockingQueue<>();
            try (PushClient pushClient = new PushClient(
                    pushObj + "@tcp -h 127.0.0.1 -p " + port + " -t 5000",
                    data -> pushed.offer(new String(data, StandardCharsets.UTF_8)))) {
                byte[] ack = pushClient.connect("sub-native".getBytes(StandardCharsets.UTF_8));
                assertEquals("push-ack:sub-native", new String(ack, StandardCharsets.UTF_8));
                assertNotNull(pushCtxRef.get());
                PushHelper.push(pushCtxRef.get().getChannel(), "push-event-1".getBytes(StandardCharsets.UTF_8));
                assertEquals("push-event-1", pushed.poll(2, TimeUnit.SECONDS));
            }
        }
    }

    @Test
    public void testNativeServerConfigFileLoading() throws Exception {
        Path confFile = Files.createTempFile("tars-native-server-", ".conf");
        try {
            String conf = "<tars>\n"
                    + "  <application>\n"
                    + "    <server>\n"
                    + "      app=ConfApp\n"
                    + "      server=ConfServer\n"
                    + "      localip=127.0.0.1\n"
                    + "      local=tcp -h 127.0.0.1 -p 0 -t 3000\n"
                    + "      <ConfApp.ConfServer.HelloObjAdapter>\n"
                    + "        endpoint=tcp -h 127.0.0.1 -p 0 -t 5000\n"
                    + "        servant=ConfApp.ConfServer.HelloObj\n"
                    + "        protocol=tars\n"
                    + "        threads=2\n"
                    + "      </ConfApp.ConfServer.HelloObjAdapter>\n"
                    + "    </server>\n"
                    + "    <client>\n"
                    + "      sync-invoke-timeout=3000\n"
                    + "      async-invoke-timeout=3000\n"
                    + "    </client>\n"
                    + "  </application>\n"
                    + "</tars>\n";
            Files.writeString(confFile, conf, StandardCharsets.UTF_8);

            try (TarsNativeServer server = TarsNativeServer.builder()
                    .config("--config=" + confFile.toAbsolutePath())
                    .shutdownHook(false)
                    .servant("ConfApp.ConfServer.HelloObj", (HelloServant) name -> "conf:" + name)
                    .build()
                    .start()) {
                assertEquals("ConfApp", server.getServerConfig().getApplication());
                assertEquals("ConfServer", server.getServerConfig().getServerName());
                int port = server.getBoundPort("ConfApp.ConfServer.HelloObj");
                assertTrue(port > 0);

                Communicator comm = CommunicatorFactory.getInstance().getCommunicator(new CommunicatorConfig());
                ServantProxyConfig cfg = new ServantProxyConfig(
                        "ConfApp.ConfServer.HelloObj@tcp -h 127.0.0.1 -p " + port + " -t 5000");
                cfg.setConnections(1);
                HelloPrx prx = comm.stringToProxy(HelloPrx.PROXY, cfg);
                try {
                    assertEquals("conf:world", prx.hello("world"));
                } finally {
                    ((ServantProxy) prx).destroy();
                }
            }
        } finally {
            Files.deleteIfExists(confFile);
        }
    }
}
