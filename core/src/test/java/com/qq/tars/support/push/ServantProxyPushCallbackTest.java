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

import com.qq.tars.client.Communicator;
import com.qq.tars.client.CommunicatorConfig;
import com.qq.tars.client.CommunicatorFactory;
import com.qq.tars.client.ServantProxy;
import com.qq.tars.client.ServantProxyConfig;
import com.qq.tars.client.push.PushCallback;
import com.qq.tars.common.support.Endpoint;
import com.qq.tars.protocol.annotation.Servant;
import com.qq.tars.rpc.netty.NettyTransporterFactory;
import com.qq.tars.rpc.netty.NettyTransporterServer;
import com.qq.tars.rpc.protocol.tars.support.AnalystManager;
import com.qq.tars.server.apps.BaseAppContext;
import com.qq.tars.server.config.ConfigurationManager;
import com.qq.tars.server.config.ServantAdapterConfig;
import com.qq.tars.server.config.ServerConfig;
import com.qq.tars.server.core.AppContextManager;
import com.qq.tars.server.core.ServantHomeSkeleton;
import com.qq.tars.server.core.TarsServantProcessor;
import io.netty.channel.Channel;
import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.Assert.*;

/**
 * End-to-end test verifying {@link ServantProxy#setPushCallback(PushCallback)} and {@link PushHelper}
 * over a standard Tars RPC server and {@link Communicator#stringToProxy(Class, ServantProxyConfig)}.
 */
public class ServantProxyPushCallbackTest {

    @Servant
    public interface SubscribeServant {
        String subscribe(String topic);
    }

    @Servant
    public interface SubscribePrx {
        String subscribe(String topic);
    }

    @Test
    public void testServantProxySetPushCallbackReceivesServerPush() throws Exception {
        String objName = "TestApp.PushTestServer.SubscribeObj";
        AtomicReference<Channel> capturedClientChannel = new AtomicReference<>();

        SubscribeServant impl = topic -> {
            Channel ch = PushHelper.currentChannel();
            capturedClientChannel.set(ch);
            return "subscribed:" + topic;
        };

        AnalystManager.getInstance().registry("", SubscribeServant.class, objName);

        Endpoint endpoint = new Endpoint("tcp", "127.0.0.1", 0, 60000, 0, 0, null);
        ServerConfig serverConfig = new ServerConfig();
        ConfigurationManager.getInstance().setServerConfig(serverConfig);
        ServantAdapterConfig adapterConfig = ServantAdapterConfig.makeServantAdapterConfig(endpoint, objName, serverConfig);
        serverConfig.getServantAdapterConfMap().put(objName, adapterConfig);

        ServantHomeSkeleton skeleton = new ServantHomeSkeleton(objName, impl, SubscribeServant.class, 0);
        BaseAppContext appContext = new BaseAppContext() {
            @Override
            protected void loadServants() {
            }
        };
        appContext.skeletonMap.put(objName, skeleton);
        skeleton.setAppContext(appContext);
        AppContextManager.getInstance().setAppContext(appContext);

        NettyTransporterServer server = (NettyTransporterServer) new NettyTransporterFactory()
                .getTransporterServer(adapterConfig, new TarsServantProcessor());
        server.bind();
        int port = server.getLocalAddress().getPort();
        assertTrue(port > 0);

        Communicator communicator = CommunicatorFactory.getInstance().getCommunicator(new CommunicatorConfig());
        ServantProxyConfig proxyConfig = new ServantProxyConfig(objName + "@tcp -h 127.0.0.1 -p " + port + " -t 60000");
        proxyConfig.setConnections(1);
        SubscribePrx prx = communicator.stringToProxy(SubscribePrx.class, proxyConfig);

        try {
            BlockingQueue<String> pushedMessages = new LinkedBlockingQueue<>();
            PushCallback callback = data -> pushedMessages.offer(new String(data, StandardCharsets.UTF_8));
            ((ServantProxy) prx).setPushCallback(callback, 500L);
            assertSame(callback, ((ServantProxy) prx).getPushCallback());
            assertSame(callback, PushHelper.getPushCallback(prx));

            // Perform standard RPC call
            String result = prx.subscribe("quotes");
            assertEquals("subscribed:quotes", result);

            Channel clientChannel = capturedClientChannel.get();
            assertNotNull("server should have captured client channel via PushHelper.currentChannel()", clientChannel);

            // Server pushes two messages over the existing RPC connection (iRequestId == 0)
            PushHelper.push(clientChannel, "BTC:100000".getBytes(StandardCharsets.UTF_8));
            assertEquals("BTC:100000", pushedMessages.poll(2, TimeUnit.SECONDS));

            PushHelper.pushAsync(clientChannel, "ETH:5000".getBytes(StandardCharsets.UTF_8)).get(2, TimeUnit.SECONDS);
            assertEquals("ETH:5000", pushedMessages.poll(2, TimeUnit.SECONDS));

            // Subsequent normal RPC call continues working after server push frames
            assertEquals("subscribed:alerts", prx.subscribe("alerts"));
        } finally {
            ((ServantProxy) prx).destroy();
            server.stop();
        }
    }
}
