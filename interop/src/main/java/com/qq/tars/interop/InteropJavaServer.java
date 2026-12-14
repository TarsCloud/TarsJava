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

import com.qq.tars.common.support.Holder;
import com.qq.tars.interop.gen.interopapp.Color;
import com.qq.tars.interop.gen.interopapp.ComplexPayload;
import com.qq.tars.interop.gen.interopapp.InteropServiceServant;
import com.qq.tars.interop.gen.interopapp.NestedItem;
import com.qq.tars.server.core.TarsNativeServer;

import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Standalone zero-reflection TarsJava server implementing {@code InteropApp.InteropServer.InteropObj}
 * via {@link TarsNativeServer} for the 4-language (C++, Rust, Java, Go) interoperability test suite.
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

        CountDownLatch shutdownLatch = new CountDownLatch(1);
        try (TarsNativeServer server = TarsNativeServer.builder()
                .app("InteropApp")
                .server("InteropServer")
                .bind(host, port)
                .shutdownHook(false)
                .servant(SERVANT_OBJ, new InteropServiceImpl())
                .build()
                .start()) {
            int boundPort = server.getBoundPort();

            Runtime.getRuntime().addShutdownHook(new Thread(() -> {
                server.stop();
                shutdownLatch.countDown();
            }, "interop-java-server-shutdown"));

            System.out.println("READY " + host + ":" + boundPort);
            System.out.flush();

            shutdownLatch.await();
        }
    }
}
