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
package com.qq.tars.quickstart.server;

import com.qq.tars.quickstart.server.testapp.impl.HelloServantImpl;
import com.qq.tars.server.core.TarsNativeServer;

/**
 * Standalone zero-reflection Quickstart Tars RPC server backed by {@link TarsNativeServer}.
 */
public final class QuickstartServerMain {

    public static void main(String[] args) throws Exception {
        TarsNativeServer server = TarsNativeServer.builder()
                .app("TestApp")
                .server("HelloServer")
                .bind("0.0.0.0", 18601)
                .config(args)
                .servant("TestApp.HelloServer.HelloObj", new HelloServantImpl())
                .build();
        server.startAndAwait();
    }
}
