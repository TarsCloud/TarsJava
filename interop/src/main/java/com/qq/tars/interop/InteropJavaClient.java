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

import com.qq.tars.client.Communicator;
import com.qq.tars.client.CommunicatorConfig;
import com.qq.tars.client.CommunicatorFactory;
import com.qq.tars.client.ServantProxy;
import com.qq.tars.client.ServantProxyConfig;
import com.qq.tars.common.support.Holder;
import com.qq.tars.interop.gen.interopapp.Color;
import com.qq.tars.interop.gen.interopapp.ComplexPayload;
import com.qq.tars.interop.gen.interopapp.InteropServicePrx;
import com.qq.tars.interop.gen.interopapp.NestedItem;

import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Standalone TarsJava client executing all 7 cross-language interop scenarios
 * against any Tars server (Java, Rust, Go, or C++).
 */
public class InteropJavaClient {

    public static final String SERVANT_OBJ = "InteropApp.InteropServer.InteropObj";

    private static void assertEq(String name, Object got, Object want) {
        if (!Objects.deepEquals(got, want)) {
            throw new AssertionError("ASSERTION FAILED [" + name + "]: got=" + got + ", want=" + want);
        }
    }

    private static void assertFloatEq(String name, double got, double want, double eps) {
        if (Math.abs(got - want) > eps) {
            throw new AssertionError("ASSERTION FAILED [" + name + "]: got=" + got + ", want=" + want);
        }
    }

    private static byte[] bytes(int... vals) {
        byte[] out = new byte[vals.length];
        for (int i = 0; i < vals.length; i++) {
            out[i] = (byte) vals[i];
        }
        return out;
    }

    private static ComplexPayload buildSamplePayload() {
        ComplexPayload p = new ComplexPayload();
        p.flag = true;
        p.bVal = (byte) -42;
        p.sVal = (short) -12345;
        p.iVal = 987654321;
        p.lVal = -9000000000123L;
        p.fVal = 3.25f;
        p.dVal = -123456.7890125;
        p.strVal = "hello-tars-跨语言-🚀";
        p.optInt = 777;
        p.optStr = "custom-opt";
        p.color = Color.COLOR_BLUE.value();

        NestedItem nested = new NestedItem();
        nested.id = 101;
        nested.label = "inner-node";
        nested.payload = bytes(0x00, 0x01, 0x02, 0x7f, 0x80, 0xff);
        nested.color = Color.COLOR_RED.value();
        p.nested = nested;

        p.rawBytes = bytes(0x00, 0x01, 0x02, 0x7f, 0x80, 0xfe, 0xff);
        p.numbers = Arrays.asList(-10, 0, 42, 100000);
        p.tags = Arrays.asList("alpha", "", "gamma-中文");

        Map<String, String> meta = new HashMap<>();
        meta.put("env", "interop");
        meta.put("lang", "tri");
        meta.put("empty", "");
        p.meta = meta;

        Map<Integer, NestedItem> items = new HashMap<>();
        items.put(1, new NestedItem(1, "one", bytes(10, 20), Color.COLOR_RED.value()));
        items.put(2, new NestedItem(2, "two", bytes(0xff, 0x00), Color.COLOR_GREEN.value()));
        p.items = items;

        return p;
    }

    public static void runSuite(String hostPort) throws Exception {
        int idx = hostPort.lastIndexOf(':');
        if (idx < 0) {
            throw new IllegalArgumentException("invalid host:port: " + hostPort);
        }
        String host = hostPort.substring(0, idx);
        String port = hostPort.substring(idx + 1);

        Communicator comm = CommunicatorFactory.getInstance().getCommunicator(new CommunicatorConfig());
        String obj = SERVANT_OBJ + "@tcp -h " + host + " -p " + port + " -t 10000";
        ServantProxyConfig cfg = new ServantProxyConfig(obj);
        cfg.setConnections(1);
        cfg.setConnectTimeout(5000);
        cfg.setSyncTimeout(10000);
        cfg.setAsyncTimeout(10000);
        InteropServicePrx prx = comm.stringToProxy(InteropServicePrx.PROXY, cfg);

        try {
            // 1. tars_ping
            ((ServantProxy) prx).tars_ping();

            // 2. echoPayload
            ComplexPayload req = buildSamplePayload();
            Holder<ComplexPayload> rspHolder = new Holder<>();
            int ret = prx.echoPayload(req, rspHolder);
            assertEq("echoPayload.ret", ret, 0);
            ComplexPayload rsp = rspHolder.getValue();
            if (rsp == null) {
                throw new AssertionError("echoPayload.rsp is null");
            }
            assertFloatEq("echoPayload.fVal", rsp.fVal, req.fVal, 1e-6);
            assertFloatEq("echoPayload.dVal", rsp.dVal, req.dVal, 1e-9);
            assertEq("echoPayload.rsp", rsp, req);

            // 3. computeAndSplit
            Holder<Long> sumHolder = new Holder<>();
            Holder<String> combinedHolder = new Holder<>();
            Holder<NestedItem> itemHolder = new Holder<>();
            String retStr = prx.computeAndSplit(17, 5000000000L, "calc", sumHolder, combinedHolder, itemHolder);
            assertEq("computeAndSplit.ret", retStr, "calc=5000000017");
            assertEq("computeAndSplit.sum", sumHolder.getValue(), 5000000017L);
            assertEq("computeAndSplit.combined", combinedHolder.getValue(), "calc:5000000017");
            NestedItem item = itemHolder.getValue();
            if (item == null) {
                throw new AssertionError("computeAndSplit.item is null");
            }
            assertEq("computeAndSplit.item.id", item.id, 17);
            assertEq("computeAndSplit.item.label", item.label, "calc");
            assertEq("computeAndSplit.item.payload", item.payload, bytes(0x00, 0x01, 0x7f, 0x80, 0xff));
            assertEq("computeAndSplit.item.color", item.color, Color.COLOR_BLUE.value());

            // 4. echoContainers
            byte[] inData = bytes(0x00, 0x11, 0x7f, 0x80, 0xfe, 0xff);
            List<Integer> inNums = Arrays.asList(-100, 0, 1, 99999);
            List<String> inWords = Arrays.asList("one", "", "三");
            Map<String, String> inKv = new HashMap<>();
            inKv.put("k1", "v1");
            inKv.put("k2", "值2");
            Map<Integer, NestedItem> inItems = new HashMap<>();
            inItems.put(10, new NestedItem(10, "ten", bytes(1, 2, 3), Color.COLOR_RED.value()));
            inItems.put(20, new NestedItem(20, "twenty", bytes(0xaa, 0xbb), Color.COLOR_GREEN.value()));

            Holder<byte[]> outData = new Holder<>();
            Holder<List<Integer>> outNums = new Holder<>();
            Holder<List<String>> outWords = new Holder<>();
            Holder<Map<String, String>> outKv = new Holder<>();
            Holder<Map<Integer, NestedItem>> outItems = new Holder<>();

            int total = prx.echoContainers(
                    inData, inNums, inWords, inKv, inItems,
                    outData, outNums, outWords, outKv, outItems);
            int expectedTotal = inData.length + inNums.size() + inWords.size() + inKv.size() + inItems.size();
            assertEq("echoContainers.total", total, expectedTotal);
            assertEq("echoContainers.data", outData.getValue(), inData);
            assertEq("echoContainers.nums", outNums.getValue(), inNums);
            assertEq("echoContainers.words", outWords.getValue(), inWords);
            assertEq("echoContainers.kv", outKv.getValue(), inKv);
            assertEq("echoContainers.items", outItems.getValue(), inItems);

            // 5a. checkOptionalDefaults (default values)
            ComplexPayload partial = new ComplexPayload();
            partial.flag = false;
            partial.bVal = 1;
            partial.sVal = 2;
            partial.iVal = 303;
            partial.lVal = 4;
            partial.fVal = 0.5f;
            partial.dVal = 1.5;
            partial.strVal = "req-only";

            Holder<Integer> seenOptInt = new Holder<>();
            Holder<String> seenOptStr = new Holder<>();
            Holder<Integer> seenColor = new Holder<>();
            int seenIVal = prx.checkOptionalDefaults(partial, seenOptInt, seenOptStr, seenColor);
            assertEq("checkOptionalDefaults.iVal", seenIVal, 303);
            assertEq("checkOptionalDefaults.optInt", seenOptInt.getValue(), 42);
            assertEq("checkOptionalDefaults.optStr", seenOptStr.getValue(), "tars-default");
            assertEq("checkOptionalDefaults.color", seenColor.getValue(), Color.COLOR_GREEN.value());

            // 5b. checkOptionalDefaults (explicit zeros overriding defaults)
            partial.optInt = 0;
            partial.optStr = "";
            partial.color = Color.COLOR_RED.value();
            int seenIVal2 = prx.checkOptionalDefaults(partial, seenOptInt, seenOptStr, seenColor);
            assertEq("checkOptionalDefaultsZero.iVal", seenIVal2, 303);
            assertEq("checkOptionalDefaultsZero.optInt", seenOptInt.getValue(), 0);
            assertEq("checkOptionalDefaultsZero.optStr", seenOptStr.getValue(), "");
            assertEq("checkOptionalDefaultsZero.color", seenColor.getValue(), Color.COLOR_RED.value());

            // 6. returnErrorCode
            Holder<String> detail = new Holder<>();
            int errCode = prx.returnErrorCode(-1007, "bad_input", detail);
            assertEq("returnErrorCode.code", errCode, -1007);
            assertEq("returnErrorCode.detail", detail.getValue(), "err:bad_input");

            // 7. notifyOneway + getOnewayCount
            int before = prx.getOnewayCount();
            prx.async_notifyOneway(null, 4, "java-oneway");
            int observed = before;
            for (int i = 0; i < 100; i++) {
                observed = prx.getOnewayCount();
                if (observed >= before + 1) {
                    break;
                }
                Thread.sleep(20);
            }
            if (observed < before + 1) {
                throw new AssertionError("oneway call not observed: before=" + before + ", after=" + observed);
            }
        } finally {
            ((ServantProxy) prx).destroy();
            comm.shutdown();
        }
    }

    public static void main(String[] args) {
        if (args.length < 1) {
            System.err.println("usage: InteropJavaClient <host:port>");
            System.exit(2);
        }
        String hostPort = args[0];
        try {
            runSuite(hostPort);
            System.out.println("JAVA_CLIENT_OK " + hostPort);
            System.out.flush();
            System.exit(0);
        } catch (Throwable t) {
            t.printStackTrace(System.err);
            System.exit(1);
        }
    }
}
