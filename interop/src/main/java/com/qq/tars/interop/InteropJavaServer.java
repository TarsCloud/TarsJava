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
package com.qq.tars.interop;

import com.qq.tars.client.CommunicatorConfig;
import com.qq.tars.common.support.Endpoint;
import com.qq.tars.common.support.Holder;
import com.qq.tars.interop.gen.interopapp.Color;
import com.qq.tars.interop.gen.interopapp.ComplexPayload;
import com.qq.tars.interop.gen.interopapp.InteropServiceServant;
import com.qq.tars.interop.gen.interopapp.NestedItem;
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

import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Standalone TarsJava server implementing {@code InteropApp.InteropServer.InteropObj}
 * for the 4-language (C++, Rust, Java, Go) interoperability test suite.
 */
public class InteropJavaServer {

    public static final String SERVANT_OBJ = "InteropApp.InteropServer.InteropObj";

    public static class InteropServiceImpl implements InteropServiceServant {
        private final AtomicInteger onewayCount = new AtomicInteger(0);

        @Override
        public int echoPayload(ComplexPayload req, Holder<ComplexPayload> rsp) {
            rsp.setValue(req);
            return 0;
        }

        @Override
        public String computeAndSplit(
                int a,
                long b,
                String prefix,
                Holder<Long> sum,
                Holder<String> combined,
                Holder<NestedItem> item) {
            long total = (long) a + b;
            sum.setValue(total);
            combined.setValue(prefix + ":" + total);
            NestedItem nested = new NestedItem();
            nested.id = a;
            nested.label = prefix;
            nested.payload = new byte[]{0x00, 0x01, 0x7f, (byte) 0x80, (byte) 0xff};
            nested.color = Color.COLOR_BLUE.value();
            item.setValue(nested);
            return prefix + "=" + total;
        }

        @Override
        public int echoContainers(
                byte[] data,
                List<Integer> nums,
                List<String> words,
                Map<String, String> kv,
                Map<Integer, NestedItem> itemMap,
                Holder<byte[]> outData,
                Holder<List<Integer>> outNums,
                Holder<List<String>> outWords,
                Holder<Map<String, String>> outKv,
                Holder<Map<Integer, NestedItem>> outItemMap) {
            byte[] safeData = data != null ? data : new byte[0];
            List<Integer> safeNums = nums != null ? nums : Collections.emptyList();
            List<String> safeWords = words != null ? words : Collections.emptyList();
            Map<String, String> safeKv = kv != null ? kv : Collections.emptyMap();
            Map<Integer, NestedItem> safeItems = itemMap != null ? itemMap : Collections.emptyMap();

            outData.setValue(safeData);
            outNums.setValue(safeNums);
            outWords.setValue(safeWords);
            outKv.setValue(safeKv);
            outItemMap.setValue(safeItems);
            return safeData.length + safeNums.size() + safeWords.size() + safeKv.size() + safeItems.size();
        }

        @Override
        public int checkOptionalDefaults(
                ComplexPayload partial,
                Holder<Integer> seenOptInt,
                Holder<String> seenOptStr,
                Holder<Integer> seenColor) {
            seenOptInt.setValue(partial.optInt);
            seenOptStr.setValue(partial.optStr != null ? partial.optStr : "");
            seenColor.setValue(partial.color);
            return partial.iVal;
        }

        @Override
        public int returnErrorCode(int code, String msg, Holder<String> detail) {
            detail.setValue("err:" + msg);
            return code;
        }

        @Override
        public void notifyOneway(int seq, String note) {
            onewayCount.incrementAndGet();
        }

        @Override
        public int getOnewayCount() {
            return onewayCount.get();
        }
    }

    public static void main(String[] args) throws Exception {
        String hostPort = args.length > 0 ? args[0] : "127.0.0.1:18084";
        int idx = hostPort.lastIndexOf(':');
        if (idx < 0) {
            System.err.println("usage: InteropJavaServer <host:port>");
            System.exit(2);
        }
        String host = hostPort.substring(0, idx);
        int port = Integer.parseInt(hostPort.substring(idx + 1));

        InteropServiceImpl impl = new InteropServiceImpl();
        AnalystManager.getInstance().registry("", InteropServiceServant.class, SERVANT_OBJ);

        Endpoint endpoint = new Endpoint("tcp", host, port, 60000, 0, 0, null);
        ServerConfig serverConfig = new ServerConfig();
        serverConfig.setApplication("InteropApp");
        serverConfig.setServerName("InteropServer");
        serverConfig.setLocal(endpoint);
        serverConfig.setCommunicatorConfig(new CommunicatorConfig());
        ConfigurationManager.getInstance().setServerConfig(serverConfig);

        ServantAdapterConfig adapterConfig = ServantAdapterConfig.makeServantAdapterConfig(endpoint, SERVANT_OBJ, serverConfig);
        serverConfig.getServantAdapterConfMap().put(SERVANT_OBJ, adapterConfig);

        ServantHomeSkeleton skeleton = new ServantHomeSkeleton(SERVANT_OBJ, impl, InteropServiceServant.class, 0);
        BaseAppContext appContext = new BaseAppContext() {
            @Override
            protected void loadServants() {
            }
        };
        appContext.skeletonMap.put(SERVANT_OBJ, skeleton);
        skeleton.setAppContext(appContext);
        AppContextManager.getInstance().setAppContext(appContext);

        NettyTransporterServer server = (NettyTransporterServer) new NettyTransporterFactory()
                .getTransporterServer(adapterConfig, new TarsServantProcessor());
        server.bind();
        int boundPort = server.getLocalAddress().getPort();

        CountDownLatch shutdownLatch = new CountDownLatch(1);
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            server.stop();
            shutdownLatch.countDown();
        }, "interop-java-server-shutdown"));

        System.out.println("READY " + host + ":" + boundPort);
        System.out.flush();

        shutdownLatch.await();
    }
}
