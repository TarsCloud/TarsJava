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
package com.qq.tars.example.native_client;

import com.qq.tars.client.Communicator;
import com.qq.tars.client.CommunicatorConfig;
import com.qq.tars.client.CommunicatorFactory;
import com.qq.tars.client.ServantProxy;
import com.qq.tars.client.ServantProxyConfig;
import com.qq.tars.common.support.Holder;
import com.qq.tars.example.nativedemo.DemoItem;
import com.qq.tars.example.nativedemo.DemoPrx;
import com.qq.tars.example.nativedemo.DemoPrxCallback;
import com.qq.tars.example.nativedemo.DemoRequest;
import com.qq.tars.example.nativedemo.DemoResponse;
import com.qq.tars.example.nativedemo.PushDemoPrx;
import com.qq.tars.example.nativedemo.Status;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Zero-reflection GraalVM Native Image Tars RPC Client verification and benchmark suite.
 *
 * <p>Exercises {@link DemoPrx#PROXY}, {@link PushDemoPrx#PROXY}, DNS resolution (default host {@code localhost}),
 * {@code tars_ping}, sync RPC, complex nested structs, multiple {@code out} Holders, {@code void} + {@code routekey},
 * {@code async_*} callbacks, {@code promise_*} {@link CompletableFuture} fan-out, and {@link ServantProxy#setPushCallback}.
 */
public final class NativeClientMain {

    public static final String DEMO_OBJ = "TestApp.NativeServer.DemoObj";
    public static final String PUSH_OBJ = "TestApp.NativeServer.PushObj";
    public static final String DEFAULT_HOST = "localhost";
    public static final int DEFAULT_PORT = 18080;

    private static void assertEq(String name, Object actual, Object expected) {
        if (!Objects.deepEquals(actual, expected)) {
            throw new AssertionError("CHECK FAILED [" + name + "]: expected=" + expected + ", actual=" + actual);
        }
    }

    private static void assertTrue(String name, boolean condition) {
        if (!condition) {
            throw new AssertionError("CHECK FAILED [" + name + "]");
        }
    }

    private static byte[] bytes(int... values) {
        byte[] out = new byte[values.length];
        for (int i = 0; i < values.length; i++) {
            out[i] = (byte) values[i];
        }
        return out;
    }

    private static DemoRequest buildSampleRequest() {
        DemoRequest req = new DemoRequest();
        req.enabled = true;
        req.bVal = (byte) -42;
        req.sVal = (short) -12345;
        req.iVal = 987654321;
        req.lVal = -9000000000123L;
        req.fVal = 3.25f;
        req.dVal = -123456.7890125;
        req.requestId = "native-req-跨语言-🚀";
        req.payload = bytes(0x00, 0x01, 0x7f, 0x80, 0xfe, 0xff);
        req.status = Status.STATUS_PENDING.value();
        req.primaryItem = new DemoItem(1, "primary", bytes(0x0a, 0x0b, 0xff), Status.STATUS_OK.value());
        req.items = Arrays.asList(
                new DemoItem(10, "alpha", bytes(1, 2, 3), Status.STATUS_OK.value()),
                new DemoItem(20, "beta-中文", bytes(0x00, 0xff), Status.STATUS_PENDING.value())
        );
        Map<String, DemoItem> itemMap = new HashMap<>();
        itemMap.put("k1", new DemoItem(100, "map-one", bytes(0x10, 0x20), Status.STATUS_OK.value()));
        itemMap.put("k2", new DemoItem(200, "map-two", bytes(0x80, 0x90), Status.STATUS_FAILED.value()));
        req.itemMap = itemMap;
        return req;
    }

    private static void runVerificationChecks(DemoPrx demoPrx, PushDemoPrx pushPrx) throws Exception {
        // 1. tars_ping
        long t0 = System.nanoTime();
        ((ServantProxy) demoPrx).tars_ping();
        System.out.printf(Locale.ROOT, "[1/8] tars_ping OK (%.2f ms)%n", (System.nanoTime() - t0) / 1e6);

        // 2. Sync primitive + String RPC (hello)
        long t1 = System.nanoTime();
        String helloRsp = demoPrx.hello(42, "GraalVM Native", true, 3.14159);
        assertEq("hello", helloRsp, "hello#42:GraalVM Native:flag=true:ratio=3.142");
        System.out.printf(Locale.ROOT, "[2/8] sync hello OK -> %s (%.2f ms)%n", helloRsp, (System.nanoTime() - t1) / 1e6);

        // 3. Complex nested TarsStructBase with byte[], List, Map, Enum (echoStruct)
        long t2 = System.nanoTime();
        DemoRequest sampleReq = buildSampleRequest();
        DemoResponse echoRsp = demoPrx.echoStruct(sampleReq);
        assertTrue("echoStruct.nonNull", echoRsp != null);
        assertEq("echoStruct.code", echoRsp.code, 0);
        assertEq("echoStruct.message", echoRsp.message, "echo:" + sampleReq.requestId);
        assertEq("echoStruct.status", echoRsp.status, sampleReq.status);
        assertEq("echoStruct.echoedPayload", echoRsp.echoedPayload, sampleReq.payload);
        assertEq("echoStruct.echoedRequest", echoRsp.echoedRequest, sampleReq);
        System.out.printf(Locale.ROOT, "[3/8] echoStruct OK (%.2f ms)%n", (System.nanoTime() - t2) / 1e6);

        // 4. Multiple out Holder params (computeWithOut)
        long t3 = System.nanoTime();
        Holder<Long> sumHolder = new Holder<>();
        Holder<String> summaryHolder = new Holder<>();
        Holder<DemoItem> itemHolder = new Holder<>();
        Holder<byte[]> digestHolder = new Holder<>();
        int computeRet = demoPrx.computeWithOut(17, 5_000_000_000L, "calc", sumHolder, summaryHolder, itemHolder, digestHolder);
        long expectedTotal = 5_000_000_017L;
        assertEq("computeWithOut.ret", computeRet, 17);
        assertEq("computeWithOut.sum", sumHolder.getValue(), expectedTotal);
        assertEq("computeWithOut.summary", summaryHolder.getValue(), "calc=" + expectedTotal);
        assertTrue("computeWithOut.item.nonNull", itemHolder.getValue() != null);
        assertEq("computeWithOut.item.id", itemHolder.getValue().id, 17);
        assertEq("computeWithOut.item.name", itemHolder.getValue().name, "out:calc");
        assertEq("computeWithOut.item.raw", itemHolder.getValue().raw, bytes(0x00, 0x01, 0x7f, 0x80, 0xff));
        assertEq("computeWithOut.item.status", itemHolder.getValue().status, Status.STATUS_OK.value());
        assertEq("computeWithOut.digest", digestHolder.getValue(), new byte[]{
                (byte) (17 & 0xff),
                (byte) ((expectedTotal >>> 16) & 0xff),
                (byte) ((expectedTotal >>> 8) & 0xff),
                (byte) (expectedTotal & 0xff)
        });
        System.out.printf(Locale.ROOT, "[4/8] computeWithOut OK (%.2f ms)%n", (System.nanoTime() - t3) / 1e6);

        // 5. void return (notifyOnly) + routekey (routedEcho)
        long t4 = System.nanoTime();
        int countBefore = demoPrx.getNotifyCount();
        demoPrx.notifyOnly(1, "sync-void");
        assertEq("notifyOnly.syncCount", demoPrx.getNotifyCount(), countBefore + 1);
        demoPrx.async_notifyOnly(null, 2, "oneway-void");
        int observedCount = countBefore + 1;
        for (int i = 0; i < 100; i++) {
            observedCount = demoPrx.getNotifyCount();
            if (observedCount >= countBefore + 2) {
                break;
            }
            Thread.sleep(20L);
        }
        assertTrue("notifyOnly.onewayObserved", observedCount >= countBefore + 2);
        String routed = demoPrx.routedEcho("shard-42", "native-payload");
        assertEq("routedEcho", routed, "routed[shard-42]:native-payload");
        System.out.printf(Locale.ROOT, "[5/8] notifyOnly + routedEcho OK (%.2f ms)%n", (System.nanoTime() - t4) / 1e6);

        // 6. async_* callback (DemoPrxCallback — zero reflection direct dispatch!)
        long t5 = System.nanoTime();
        CountDownLatch asyncLatch = new CountDownLatch(2);
        AtomicReference<String> asyncHelloRef = new AtomicReference<>();
        AtomicReference<String> asyncOutSummaryRef = new AtomicReference<>();
        AtomicReference<Long> asyncOutSumRef = new AtomicReference<>();
        AtomicReference<Throwable> asyncErrRef = new AtomicReference<>();

        DemoPrxCallback cb = new DemoPrxCallback() {
            @Override
            public void callback_hello(String ret) {
                asyncHelloRef.set(ret);
                asyncLatch.countDown();
            }

            @Override
            public void callback_echoStruct(DemoResponse ret) {
            }

            @Override
            public void callback_computeWithOut(int ret, long sum, String summary, DemoItem item, byte[] digest) {
                asyncOutSumRef.set(sum);
                asyncOutSummaryRef.set(summary);
                asyncLatch.countDown();
            }

            @Override
            public void callback_notifyOnly() {
            }

            @Override
            public void callback_getNotifyCount(int ret) {
            }

            @Override
            public void callback_routedEcho(String ret) {
            }

            @Override
            public void callback_expired() {
                asyncErrRef.compareAndSet(null, new RuntimeException("async callback expired"));
                asyncLatch.countDown();
            }

            @Override
            public void callback_exception(Throwable ex) {
                asyncErrRef.compareAndSet(null, ex);
                asyncLatch.countDown();
            }
        };

        demoPrx.async_hello(cb, 7, "AsyncNative", false, 2.5);
        demoPrx.async_computeWithOut(cb, 25, 1000L, "async-out");
        assertTrue("async.await", asyncLatch.await(10, TimeUnit.SECONDS));
        if (asyncErrRef.get() != null) {
            throw new AssertionError("Async callback failed", asyncErrRef.get());
        }
        assertEq("async_hello", asyncHelloRef.get(), "hello#7:AsyncNative:flag=false:ratio=2.500");
        assertEq("async_computeWithOut.sum", asyncOutSumRef.get(), 1025L);
        assertEq("async_computeWithOut.summary", asyncOutSummaryRef.get(), "async-out=1025");
        System.out.printf(Locale.ROOT, "[6/8] async_* DemoPrxCallback OK (%.2f ms)%n", (System.nanoTime() - t5) / 1e6);

        // 7. promise_* CompletableFuture (including concurrent fan-out)
        long t6 = System.nanoTime();
        DemoResponse promisedStruct = demoPrx.promise_echoStruct(sampleReq).get(10, TimeUnit.SECONDS);
        assertEq("promise_echoStruct", promisedStruct.echoedRequest, sampleReq);

        int fanOut = 16;
        List<CompletableFuture<String>> futures = new ArrayList<>(fanOut);
        for (int i = 0; i < fanOut; i++) {
            futures.add(demoPrx.promise_hello(i, "fanout-" + i, (i & 1) == 0, i * 0.5));
        }
        CompletableFuture.allOf(futures.toArray(new CompletableFuture<?>[0])).get(10, TimeUnit.SECONDS);
        for (int i = 0; i < fanOut; i++) {
            String expected = String.format(Locale.ROOT, "hello#%d:fanout-%d:flag=%s:ratio=%.3f", i, i, (i & 1) == 0, i * 0.5);
            assertEq("promise_fanout[" + i + "]", futures.get(i).join(), expected);
        }
        System.out.printf(Locale.ROOT, "[7/8] promise_* CompletableFuture fan-out (%d calls) OK (%.2f ms)%n",
                fanOut + 1, (System.nanoTime() - t6) / 1e6);

        // 8. Push Callback (((ServantProxy) pushPrx).setPushCallback(...))
        long t7 = System.nanoTime();
        BlockingQueue<byte[]> pushedFrames = new LinkedBlockingQueue<>();
        ((ServantProxy) pushPrx).setPushCallback(pushedFrames::offer, 5000L);

        byte[] pushPayload = bytes(0x00, 0x11, 0x7f, 0x80, 0xfe, 0xff);
        String subAck = pushPrx.subscribe("native-events", pushPayload);
        assertEq("push.subscribeAck", subAck, "subscribed:native-events");

        byte[] firstFrame = pushedFrames.poll(5, TimeUnit.SECONDS);
        byte[] secondFrame = pushedFrames.poll(5, TimeUnit.SECONDS);
        assertTrue("push.frame1.nonNull", firstFrame != null);
        assertTrue("push.frame2.nonNull", secondFrame != null);

        byte[] prefix = "push-echo:native-events:".getBytes(StandardCharsets.UTF_8);
        byte[] expectedFrame1 = new byte[prefix.length + pushPayload.length];
        System.arraycopy(prefix, 0, expectedFrame1, 0, prefix.length);
        System.arraycopy(pushPayload, 0, expectedFrame1, prefix.length, pushPayload.length);
        byte[] expectedFrame2 = "push-async:native-events".getBytes(StandardCharsets.UTF_8);

        boolean matchedDirect = Arrays.equals(firstFrame, expectedFrame1) && Arrays.equals(secondFrame, expectedFrame2);
        boolean matchedSwapped = Arrays.equals(firstFrame, expectedFrame2) && Arrays.equals(secondFrame, expectedFrame1);
        assertTrue("push.framesMatch", matchedDirect || matchedSwapped);
        System.out.printf(Locale.ROOT, "[8/8] Push Callback (2 server-pushed frames) OK (%.2f ms)%n",
                (System.nanoTime() - t7) / 1e6);
    }

    private static void runBenchmark(DemoPrx demoPrx, int totalCalls, int threads, int warmupCalls) throws Exception {
        for (int i = 0; i < warmupCalls; i++) {
            demoPrx.hello(i, "warmup", true, 1.0);
        }

        long startNs = System.nanoTime();
        if (threads <= 1) {
            for (int i = 0; i < totalCalls; i++) {
                String res = demoPrx.hello(i, "bench", true, 1.0);
                if (res == null || res.isEmpty()) {
                    throw new AssertionError("Empty benchmark response at call " + i);
                }
            }
        } else {
            ExecutorService pool = Executors.newFixedThreadPool(threads);
            try {
                int base = totalCalls / threads;
                int rem = totalCalls % threads;
                List<Future<?>> workers = new ArrayList<>(threads);
                for (int t = 0; t < threads; t++) {
                    final int count = base + (t < rem ? 1 : 0);
                    final int workerId = t;
                    workers.add(pool.submit(() -> {
                        for (int i = 0; i < count; i++) {
                            String res = demoPrx.hello(workerId * 1_000_000 + i, "bench", true, 1.0);
                            if (res == null || res.isEmpty()) {
                                throw new AssertionError("Empty benchmark response");
                            }
                        }
                    }));
                }
                for (Future<?> f : workers) {
                    f.get();
                }
            } finally {
                pool.shutdownNow();
            }
        }
        long elapsedNs = System.nanoTime() - startNs;
        double elapsedMs = elapsedNs / 1e6;
        double qps = elapsedNs > 0 ? (totalCalls * 1e9 / elapsedNs) : 0.0;
        double avgUs = totalCalls > 0 ? (elapsedNs / 1e3 / totalCalls) : 0.0;
        System.out.printf(Locale.ROOT,
                "BENCH_RESULT calls=%d threads=%d elapsed_ms=%.2f qps=%.1f avg_us=%.2f%n",
                totalCalls, threads, elapsedMs, qps, avgUs);
    }

    public static void main(String[] args) {
        String host = DEFAULT_HOST;
        int port = DEFAULT_PORT;
        int benchCalls = 0;
        int benchThreads = 1;
        int warmupCalls = 200;
        boolean skipChecks = false;

        if (args != null) {
            for (int i = 0; i < args.length; i++) {
                String arg = args[i];
                if (arg == null) {
                    continue;
                }
                if (arg.startsWith("--host=")) {
                    host = arg.substring("--host=".length()).trim();
                } else if ("--host".equals(arg) && i + 1 < args.length) {
                    host = args[++i].trim();
                } else if (arg.startsWith("--port=")) {
                    port = Integer.parseInt(arg.substring("--port=".length()).trim());
                } else if ("--port".equals(arg) && i + 1 < args.length) {
                    port = Integer.parseInt(args[++i].trim());
                } else if (arg.startsWith("--bench=")) {
                    benchCalls = Integer.parseInt(arg.substring("--bench=".length()).trim());
                } else if ("--bench".equals(arg) && i + 1 < args.length) {
                    benchCalls = Integer.parseInt(args[++i].trim());
                } else if (arg.startsWith("--threads=")) {
                    benchThreads = Math.max(1, Integer.parseInt(arg.substring("--threads=".length()).trim()));
                } else if (arg.startsWith("--warmup=")) {
                    warmupCalls = Math.max(0, Integer.parseInt(arg.substring("--warmup=".length()).trim()));
                } else if ("--skip-checks".equals(arg)) {
                    skipChecks = true;
                }
            }
        }

        long totalStartNs = System.nanoTime();
        Communicator communicator = null;
        DemoPrx demoPrx = null;
        PushDemoPrx pushPrx = null;

        try {
            System.out.println("Tars Native Client connecting to " + host + ":" + port);
            CommunicatorConfig commCfg = new CommunicatorConfig();
            communicator = CommunicatorFactory.getInstance().getCommunicator(commCfg);

            ServantProxyConfig demoCfg = new ServantProxyConfig(
                    DEMO_OBJ + "@tcp -h " + host + " -p " + port + " -t 10000");
            demoCfg.setConnections(Math.max(1, Math.min(benchThreads, 4)));
            demoCfg.setConnectTimeout(5000);
            demoCfg.setSyncTimeout(10000);
            demoCfg.setAsyncTimeout(10000);
            demoPrx = communicator.stringToProxy(DemoPrx.PROXY, demoCfg);

            ServantProxyConfig pushCfg = new ServantProxyConfig(
                    PUSH_OBJ + "@tcp -h " + host + " -p " + port + " -t 10000");
            pushCfg.setConnections(1);
            pushCfg.setConnectTimeout(5000);
            pushCfg.setSyncTimeout(10000);
            pushCfg.setAsyncTimeout(10000);
            pushPrx = communicator.stringToProxy(PushDemoPrx.PROXY, pushCfg);

            if (!skipChecks) {
                runVerificationChecks(demoPrx, pushPrx);
            }
            if (benchCalls > 0) {
                runBenchmark(demoPrx, benchCalls, benchThreads, Math.min(warmupCalls, Math.max(10, benchCalls / 5)));
            }

            double totalMs = (System.nanoTime() - totalStartNs) / 1e6;
            System.out.printf(Locale.ROOT, "ALL_NATIVE_CLIENT_CHECKS_PASSED total_ms=%.2f%n", totalMs);
            System.out.flush();
        } catch (Throwable t) {
            System.err.println("NATIVE_CLIENT_FAILED: " + t.getMessage());
            t.printStackTrace(System.err);
            System.exit(1);
        } finally {
            if (pushPrx instanceof ServantProxy) {
                try {
                    ((ServantProxy) pushPrx).destroy();
                } catch (Throwable ignored) {
                }
            }
            if (demoPrx instanceof ServantProxy) {
                try {
                    ((ServantProxy) demoPrx).destroy();
                } catch (Throwable ignored) {
                }
            }
            if (communicator != null) {
                try {
                    communicator.shutdown();
                } catch (Throwable ignored) {
                }
            }
        }
        System.exit(0);
    }
}
