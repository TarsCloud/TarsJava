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
package com.qq.tars.transport;

import java.io.Closeable;
import java.net.InetSocketAddress;

/**
 * Transport-layer server abstraction encapsulating socket binding (with DNS/host resolution)
 * and graceful shutdown.
 */
public interface TransportServer extends Closeable {

    void bind();

    void stop();

    boolean isRunning();

    InetSocketAddress getLocalAddress();

    default int getPort() {
        InetSocketAddress addr = getLocalAddress();
        return addr != null ? addr.getPort() : -1;
    }

    @Override
    default void close() {
        stop();
    }
}
