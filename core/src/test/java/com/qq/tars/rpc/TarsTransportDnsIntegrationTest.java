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
import com.qq.tars.protocol.tars.TarsInputStream;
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
import com.qq.tars.server.apps.BaseAppContext;
import com.qq.tars.server.config.ConfigurationManager;
import com.qq.tars.server.config.ServantAdapterConfig;
import com.qq.tars.server.config.ServerConfig;
import com.qq.tars.server.core.AppContextManager;
import com.qq.tars.server.core.ServantHomeSkeleton;
import com.qq.tars.server.core.TarsServantProcessor;
import com.qq.tars.support.push.PushClient;
import com.qq.tars.support.push.PushContext;
import com.qq.tars.support.push.PushServer;
import com.qq.tars.support.push.PushServerHandler;
import com.qq.tars.transport.DnsResolver;
import com.qq.tars.transport.netty.NettyTransportSupport;
import org.junit.Test;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Collections;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.Assert.*;

/**
 * End-to-end integration test verifying that both Tars RPC ({@link NettyTransporterServer} /
 * {@link com.qq.tars.rpc.netty.NettyServantClient}) and Push ({@link PushServer} / {@link PushClient})
 * resolve custom hostnames and fail over across multi-IP DNS answers through the unified
 * {@code com.qq.tars.transport} layer.
 */
public class TarsTransportDnsIntegrationTest {

    private static final String DNS_OBJ = "TestApp.DnsServer.DnsObj";

    public interface DnsEchoServant extends TarsDispatchableServant {
        String pingHost(String msg);

        @Override
        default TarsServantDispatcher<DnsEchoServant> _tarsDispatcher() {
            return new TarsServantDispatcher<DnsEchoServant>() {
                @Override
                public Class<DnsEchoServant> apiClass() {
                    return DnsEchoServant.class;
                }

                @Override
                public DnsEchoServant servantImpl() {
                    return DnsEchoServant.this;
                }

                @Override
                public TarsBodyWriter dispatch(TarsServantRequest req, TarsInputStream is,
                                               TarsServantResponse resp, Charset charset) {
                    if (!"pingHost".equals(req.getFunctionName())) {
                        return TarsServantDispatcher.NO_FUNC;
                    }
                    String msg = is.readString(1, false);
                    final String ret = DnsEchoServant.this.pingHost(msg);
                    return os -> { if (ret != null) os.write(ret, 0); };
                }
            };
        }
    }

    public interface DnsEchoPrx {
        TarsProxyDescriptor<DnsEchoPrx> PROXY = TarsProxyDescriptor.of(DnsEchoPrx.class, DnsEchoPrxProxy::new);

        String pingHost(String msg);
    }

    public static final class DnsEchoPrxProxy extends AbstractTarsProxy implements DnsEchoPrx {
        public DnsEchoPrxProxy(TarsProxyInvoker invoker) {
            super(invoker);
        }

        @Override
        public String pingHost(String msg) {
            return invoker.invokeSync("pingHost",
                    os -> { if (msg != null) os.write(msg, 1); },
                    is -> is.readString(0, false),
                    null);
        }
    }

    @Test
    public void testRpcAndPushClientsResolveHostnamesViaTransportDnsLayer() throws Exception {
        AtomicInteger rpcLookups = new AtomicInteger(0);
        AtomicInteger pushLookups = new AtomicInteger(0);
        InetAddress ipv6Loopback = InetAddress.getByName("::1");
        InetAddress ipv4Loopback = InetAddress.getByAddress("127.0.0.1", new byte[]{127, 0, 0, 1});

        DnsResolver customResolver = host -> {
            String normalized = DnsResolver.normalizeHost(host);
            if ("rpc-svc.tars.test".equalsIgnoreCase(normalized)) {
                rpcLookups.incrementAndGet();
                // Multi-IP answer: ::1 (refused on IPv4-only server) followed by 127.0.0.1 (healthy)
                return Arrays.asList(ipv6Loopback, ipv4Loopback);
            }
            if ("push-svc.tars.test".equalsIgnoreCase(normalized)) {
                pushLookups.incrementAndGet();
                return Arrays.asList(ipv6Loopback, ipv4Loopback);
            }
            if ("127.0.0.1".equals(normalized)) {
                return Collections.singletonList(ipv4Loopback);
            }
            throw new UnknownHostException("Unmapped test host: " + host);
        };

        NettyTransportSupport.setDefaultDnsResolver(customResolver);
        NettyTransporterServer rpcServer = null;
        ServantProxy rpcProxy = null;
        PushServer pushServer = null;
        try {
            // 1. Start Tars RPC server on IPv4 127.0.0.1 and call via custom DNS hostname
            DnsEchoServant impl = msg -> "dns-rpc:" + msg;

            Endpoint ep = new Endpoint("tcp", "127.0.0.1", 0, 60000, 0, 0, null);
            ServerConfig serverConfig = new ServerConfig();
            serverConfig.setApplication("TestApp");
            serverConfig.setServerName("DnsServer");
            serverConfig.setLocal(ep);
            serverConfig.setCommunicatorConfig(new CommunicatorConfig());
            ConfigurationManager.getInstance().setServerConfig(serverConfig);

            ServantAdapterConfig adapter = ServantAdapterConfig.makeServantAdapterConfig(ep, DNS_OBJ, serverConfig);
            serverConfig.getServantAdapterConfMap().put(DNS_OBJ, adapter);

            ServantHomeSkeleton skeleton = new ServantHomeSkeleton(DNS_OBJ, impl, DnsEchoServant.class, 0);
            BaseAppContext ctx = new BaseAppContext() {
                @Override
                protected void loadServants() {
                }
            };
            ctx.skeletonMap.put(DNS_OBJ, skeleton);
            skeleton.setAppContext(ctx);
            AppContextManager.getInstance().setAppContext(ctx);

            rpcServer = (NettyTransporterServer) new NettyTransporterFactory()
                    .getTransporterServer(adapter, new TarsServantProcessor());
            rpcServer.bind();
            int rpcPort = rpcServer.getLocalAddress().getPort();

            Communicator comm = CommunicatorFactory.getInstance().getCommunicator(new CommunicatorConfig());
            ServantProxyConfig prxCfg = new ServantProxyConfig(
                    DNS_OBJ + "@tcp -h rpc-svc.tars.test -p " + rpcPort + " -t 5000");
            prxCfg.setConnections(1);
            DnsEchoPrx prx = comm.stringToProxy(DnsEchoPrx.PROXY, prxCfg);
            rpcProxy = (ServantProxy) prx;

            assertEquals("dns-rpc:hello-dns", prx.pingHost("hello-dns"));
            assertTrue("expected DNS resolver to be invoked for rpc-svc.tars.test", rpcLookups.get() >= 1);

            // 2. Start PushServer on IPv4 127.0.0.1 and connect PushClient via custom DNS hostname
            AtomicReference<PushContext> pushCtx = new AtomicReference<>();
            pushServer = new PushServer("127.0.0.1", 0, new PushServerHandler() {
                @Override
                public byte[] onConnect(PushContext c, byte[] req) {
                    pushCtx.set(c);
                    return ("dns-push-ack:" + new String(req, StandardCharsets.UTF_8)).getBytes(StandardCharsets.UTF_8);
                }
            });
            pushServer.start();
            int pushPort = pushServer.getPort();

            BlockingQueue<String> received = new LinkedBlockingQueue<>();
            try (PushClient pushClient = new PushClient(
                    "TestApp.DnsPush.MsgObj@tcp -h push-svc.tars.test -p " + pushPort + " -t 5000",
                    data -> received.offer(new String(data, StandardCharsets.UTF_8)))) {
                byte[] ack = pushClient.connect("hi-push".getBytes(StandardCharsets.UTF_8));
                assertEquals("dns-push-ack:hi-push", new String(ack, StandardCharsets.UTF_8));
                assertTrue("expected DNS resolver to be invoked for push-svc.tars.test", pushLookups.get() >= 1);

                pushServer.send(pushCtx.get(), "pushed-via-dns".getBytes(StandardCharsets.UTF_8));
                assertEquals("pushed-via-dns", received.poll(2, TimeUnit.SECONDS));
            }
        } finally {
            if (rpcProxy != null) {
                rpcProxy.destroy();
            }
            if (rpcServer != null) {
                rpcServer.stop();
            }
            if (pushServer != null) {
                pushServer.shutdown();
            }
            NettyTransportSupport.setDefaultDnsResolver(null);
        }
    }
}
