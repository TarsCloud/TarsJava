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
package com.qq.tars.example.native_server;

import com.qq.tars.server.core.TarsNativeServer;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;

/**
 * Zero-reflection GraalVM Native Image Tars RPC Server example backed by {@link TarsNativeServer}.
 *
 * <p>Build native executable:
 * <pre>
 * ./gradlew :examples:tars-native-server:nativeCompile --no-daemon
 * </pre>
 *
 * <p>Run:
 * <pre>
 * ./examples/tars-native-server/build/native/nativeCompile/tars-native-server --host=0.0.0.0 --port=18080
 * </pre>
 */
public final class NativeServerMain {

    public static final String APP_NAME = "TestApp";
    public static final String SERVER_NAME = "NativeServer";
    public static final String DEMO_OBJ = "TestApp.NativeServer.DemoObj";
    public static final String PUSH_OBJ = "TestApp.NativeServer.PushObj";
    public static final String DEFAULT_HOST = "0.0.0.0";
    public static final int DEFAULT_PORT = 18080;

    public static void main(String[] args) throws Exception {
        String host = DEFAULT_HOST;
        List<String> normalizedArgs = new ArrayList<>();
        if (args != null) {
            for (int i = 0; i < args.length; i++) {
                String arg = args[i];
                if (arg == null) {
                    continue;
                }
                if ("--host".equals(arg) && i + 1 < args.length) {
                    host = args[++i].trim();
                    normalizedArgs.add("--host=" + host);
                } else if (arg.startsWith("--host=")) {
                    host = arg.substring("--host=".length()).trim();
                    normalizedArgs.add(arg);
                } else if ("--port".equals(arg) && i + 1 < args.length) {
                    normalizedArgs.add("--port=" + args[++i].trim());
                } else if ("--config".equals(arg) && i + 1 < args.length) {
                    normalizedArgs.add("--config=" + args[++i].trim());
                } else if ("--app".equals(arg) && i + 1 < args.length) {
                    normalizedArgs.add("--app=" + args[++i].trim());
                } else if ("--server".equals(arg) && i + 1 < args.length) {
                    normalizedArgs.add("--server=" + args[++i].trim());
                } else {
                    normalizedArgs.add(arg);
                }
            }
        }

        CountDownLatch exitLatch = new CountDownLatch(1);
        try (TarsNativeServer server = TarsNativeServer.builder()
                .app(APP_NAME)
                .server(SERVER_NAME)
                .bind(DEFAULT_HOST, DEFAULT_PORT)
                .config(normalizedArgs.toArray(new String[0]))
                .shutdownHook(false)
                .servant(DEMO_OBJ, new DemoServantImpl())
                .servant(PUSH_OBJ, new PushDemoServantImpl())
                .build()
                .start()) {

            int boundPort = server.getBoundPort();
            String effectiveHost = server.getServerConfig().getLocalIP();
            if (effectiveHost == null || effectiveHost.isEmpty()) {
                effectiveHost = host;
            }

            Runtime.getRuntime().addShutdownHook(new Thread(() -> {
                server.stop();
                exitLatch.countDown();
            }, "tars-native-server-shutdown"));

            System.out.println("TARS_NATIVE_SERVER_READY host=" + effectiveHost + " port=" + boundPort);
            System.out.flush();

            exitLatch.await();
        }
    }
}
